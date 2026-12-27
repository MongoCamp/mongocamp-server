package dev.mongocamp.server.plugin

import com.typesafe.scalalogging.LazyLogging
import dev.mongocamp.server.config.DefaultConfigurations
import dev.mongocamp.server.database.MongoDatabase
import dev.mongocamp.server.event.job._
import dev.mongocamp.server.event.EventSystem
import dev.mongocamp.server.exception.ErrorCodes.jobAlreadyAdded
import dev.mongocamp.server.exception.ErrorCodes.jobClassNotFound
import dev.mongocamp.server.exception.ErrorCodes.jobCouldNotFound
import dev.mongocamp.server.exception.MongoCampException
import dev.mongocamp.server.jobs.BrokenTriggers
import dev.mongocamp.server.jobs.CronExpressions
import dev.mongocamp.server.jobs.FailedJobListener
import dev.mongocamp.server.model.auth.UserInformation
import dev.mongocamp.server.model.JobConfig
import dev.mongocamp.server.model.JobInformation
import dev.mongocamp.server.service.ConfigurationRead
import dev.mongocamp.server.service.ReflectionService
import dev.mongocamp.server.Server
import java.net.URLEncoder
import java.nio.charset.StandardCharsets.UTF_8
import java.util.Date
import org.quartz._
import org.quartz.impl.matchers.GroupMatcher
import org.quartz.impl.StdSchedulerFactory
import org.quartz.utils.DBConnectionManager
import org.quartz.utils.HikariCpPoolingConnectionProvider
import org.quartz.JobBuilder._
import org.quartz.TriggerBuilder._
import scala.concurrent.duration.DurationInt
import scala.jdk.CollectionConverters.CollectionHasAsScala
import scala.jdk.CollectionConverters.ListHasAsScala
import sttp.model.StatusCode

object JobPlugin extends ServerPlugin with LazyLogging {
  // the 4 threads of the jobs (quartz.properties), the threads of the scheduler and of the cluster, the requests of the job routes
  private[server] val MaxConnections = 8

  // a job that does not end must not keep the server from its end
  private val MaxWaitForJobs = 30.seconds

  private[server] var provider: HikariCpPoolingConnectionProvider = scala.compiletime.uninitialized
  private lazy val scheduler = {
    val configRead         = ConfigurationRead.noPublishReader
    val connectionDatabase = configRead.getConfigValue[String](DefaultConfigurations.ConfigKeyConnectionDatabase)
    val connectionHost     = configRead.getConfigValue[String](DefaultConfigurations.ConfigKeyConnectionHost)
    val connectionPort     = configRead.getConfigValue[Long](DefaultConfigurations.ConfigKeyConnectionPort).toInt
    val connectionAuthDb   = configRead.getConfigValue[String](DefaultConfigurations.ConfigKeyConnectionAuthDb)
    val connectionUri      = MongoDatabase.connectionUri
    val settingsUrl        = s"jdbc:mongodb://$connectionHost:$connectionPort/$connectionDatabase?authSource=${URLEncoder.encode(connectionAuthDb, UTF_8)}"
    val jdbcUrl = connectionUri
      .map(
        uri => s"jdbc:$uri"
      )
      .getOrElse(settingsUrl)
    // the login is a part of the uri
    def login(key: String) = if (connectionUri.isDefined) "" else configRead.getConfigValue[Option[String]](key).getOrElse("")
    val userName           = login(DefaultConfigurations.ConfigKeyConnectionUsername)
    val password           = login(DefaultConfigurations.ConfigKeyConnectionPassword)

    // every connection has its own MongoClient. Without a query Hikari tests a connection with isValid (a ping)
    provider = new HikariCpPoolingConnectionProvider("dev.mongocamp.driver.mongodb.jdbc.MongoJdbcDriver", jdbcUrl, userName, password, MaxConnections, null)
    provider.getDataSource.setMinimumIdle(1)
    provider.getDataSource.setIdleTimeout(10.minutes.toMillis)
    DBConnectionManager.getInstance().addConnectionProvider("quartzJdbc", provider)
    StdSchedulerFactory.getDefaultScheduler
  }

  override def activate(): Unit = {
    scheduler.getListenerManager.addJobListener(new FailedJobListener)
    BrokenTriggers.releaseOnce(scheduler)
    scheduler.startDelayed(1)
    Server.registerServerShutdownCallBacks(
      () => {
        logger.info(s"Shutdown for Job Scheduler triggered. Wait at most $MaxWaitForJobs for Jobs to be completed")
        val waitForJobs = new Thread(() => scheduler.shutdown(true), "job-scheduler-shutdown")
        waitForJobs.setDaemon(true)
        waitForJobs.start()
        waitForJobs.join(MaxWaitForJobs.toMillis)
        if (provider != null) {
          provider.shutdown()
        }
      }
    )
  }

  def convertToJobInformation(
    jobGroup: String,
    jobName: String,
    className: String,
    description: String,
    cronExpression: Option[String] = None
  ): JobInformation = {
    val schedulerTriggerList         = JobPlugin.getTriggerList(jobGroup, jobName)
    var nextFireTime: Option[Date]   = None
    var lastFireTime: Option[Date]   = None
    var scheduleInfo: Option[String] = None
    var priority: Int                = Int.MaxValue
    var triggerCron: String          = ""
    if (schedulerTriggerList.nonEmpty) {
      nextFireTime = schedulerTriggerList
        .flatMap(
          trigger => Option(trigger.getNextFireTime)
        )
        .minOption
      lastFireTime = schedulerTriggerList
        .flatMap(
          trigger => Option(trigger.getPreviousFireTime)
        )
        .maxOption
      priority = schedulerTriggerList.map(_.getPriority).min
      // the description is the expression as it was sent, triggers written before 2.0 have none
      triggerCron = schedulerTriggerList
        .collectFirst {
          case trigger: CronTrigger => Option(trigger.getDescription).filterNot(_.isBlank).getOrElse(trigger.getCronExpression)
        }
        .getOrElse("")
    }
    else {
      scheduleInfo = Some(s"Job `${jobName}` in group `${jobGroup}` is not scheduled.")
    }
    JobInformation(
      jobName,
      jobGroup,
      className,
      Option(description).filterNot(_.trim.isEmpty),
      cronExpression.getOrElse(triggerCron),
      priority,
      lastFireTime,
      nextFireTime,
      scheduleInfo
    )
  }

  def convertToJobInformation(jobConfig: JobConfig): JobInformation = {
    convertToJobInformation(jobConfig.group, jobConfig.name, jobConfig.className, jobConfig.description, Option(jobConfig.cronExpression))
  }

  def addJob(jobConfig: JobConfig, userInformationOption: Option[UserInformation] = None, sendEvent: Boolean = true): Boolean = {
    val jobClass = getJobClass(jobConfig)
    checkCronExpression(jobConfig)
    try {
      scheduleJob(withName(jobConfig, jobClass))
      if (sendEvent) {
        userInformationOption.foreach(
          userInformation => EventSystem.publish(CreateJobEvent(userInformation, jobConfig))
        )
      }
      true
    }
    catch {
      case _: ObjectAlreadyExistsException => throw alreadyAdded(jobConfig)
      case e: SchedulerException           => throw MongoCampException.badRequestException(s"${jobConfig.name} could not be scheduled: ${e.getMessage}")
    }
  }

  private def withName(jobConfig: JobConfig, jobClass: Class[? <: Job]): JobConfig =
    if (jobConfig.name.isBlank) jobConfig.copy(name = jobClass.getSimpleName) else jobConfig

  private def alreadyAdded(jobConfig: JobConfig): MongoCampException =
    MongoCampException(s"${jobConfig.name} with group ${jobConfig.group} is already added.", StatusCode.PreconditionFailed, jobAlreadyAdded)

  private def checkCronExpression(jobConfig: JobConfig): Unit = {
    try CronExpressions.toQuartz(jobConfig.cronExpression)
    catch {
      case e: IllegalArgumentException => throw MongoCampException.badRequestException(e.getMessage)
    }
  }

  /** Empty for a job that does not exist. */
  def getTriggerList(groupName: String, jobName: String): List[Trigger] = scheduler.getTriggersOfJob(new JobKey(jobName, groupName)).asScala.toList

  def getJobClass(jobConfig: JobConfig) = {
    var jobClass: Class[? <: Job] = null
    try
      jobClass = ReflectionService.getClassByName(jobConfig.className).asInstanceOf[Class[? <: Job]]
    catch {
      case _: ClassNotFoundException =>
        throw MongoCampException(
          s"${jobConfig.className} for ${jobConfig.name} with group ${jobConfig.group} not found.",
          StatusCode.NotFound,
          jobClassNotFound
        )
    }
    jobClass
  }

  def jobsList(): List[JobInformation] = {
    val jobList = scheduler.getJobGroupNames.asScala
      .filter(
        s => Option(s).nonEmpty
      )
      .flatMap(
        jobGroup => {
          scheduler
            .getJobKeys(GroupMatcher.jobGroupEquals(jobGroup))
            .asScala
            .map(
              jobKey => {
                val jobDetail = scheduler.getJobDetail(jobKey)
                convertToJobInformation(jobDetail.getKey.getGroup, jobDetail.getKey.getName, jobDetail.getJobClass.getName, jobDetail.getDescription)
              }
            )
        }
      )
    jobList.toList
  }

  def updateJob(userInformation: UserInformation, groupName: String, jobName: String, jobConfig: JobConfig): Boolean = {
    val jobKey = new JobKey(jobName, groupName)
    scheduler.getJobDetail(jobKey) match {
      case null =>
        throw MongoCampException(s"$jobName with group $groupName does not exists.", StatusCode.NotFound, jobCouldNotFound)
      case _ =>
        val newJob = withName(jobConfig, getJobClass(jobConfig))
        checkCronExpression(newJob)
        val newKey = new JobKey(newJob.name, newJob.group)
        if (newKey != jobKey) {
          // the old job is only deleted when the new one is there: a failure must not lose it
          addJob(newJob, Some(userInformation), sendEvent = false)
          deleteJob(userInformation, groupName, jobName, sendEvent = false)
        }
        else {
          try scheduleJob(newJob, replace = true)
          catch {
            // an error of the database is no wrong request
            case e: JobPersistenceException => throw e
            case e: SchedulerException      => throw MongoCampException.badRequestException(s"${newJob.name} could not be scheduled: ${e.getMessage}")
          }
          true
        }
    }
  }

  def deleteJob(userInformation: UserInformation, groupName: String, jobName: String, sendEvent: Boolean = true): Boolean = {
    // also removes the triggers of the job, without its last trigger Quartz deletes the job itself and deleteJob would answer false
    val response = scheduler.deleteJob(new JobKey(jobName, groupName))
    if (sendEvent && response) {
      EventSystem.publish(DeleteJobEvent(userInformation, jobName, groupName))
    }
    response
  }

  def executeJob(groupName: String, jobName: String): Boolean = {
    val jobKey = new JobKey(jobName, groupName)
    if (!scheduler.checkExists(jobKey)) throw MongoCampException(s"$jobName with group $groupName not found", StatusCode.NotFound, jobCouldNotFound)
    scheduler.triggerJob(jobKey)
    true
  }

  private def scheduleJob(dbJob: JobConfig, replace: Boolean = false): Unit = {
    try {
      val jobClass = ReflectionService.getClassByName(dbJob.className).asInstanceOf[Class[? <: Job]]
      val job      = newJob(jobClass).withIdentity(dbJob.name, dbJob.group).build
      val trigger = newTrigger()
        .withIdentity(s"${dbJob.name}Trigger", dbJob.group)
        .withDescription(dbJob.cronExpression)
        .withSchedule(CronScheduleBuilder.cronSchedule(CronExpressions.toQuartz(dbJob.cronExpression)))
        .withPriority(dbJob.priority)
        .forJob(job)
        .build()
      if (replace) scheduler.scheduleJob(job, java.util.Set.of(trigger), true) else scheduler.scheduleJob(job, trigger)
    }
    catch {
      case _: ClassNotFoundException =>
        logger.error(s"job ${dbJob.name} for group ${dbJob.group} class (${dbJob.className}) not found ")
    }
  }
}
