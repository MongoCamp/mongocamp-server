package dev.mongocamp.server.jobs

import com.mongodb.MongoWriteException
import com.typesafe.scalalogging.LazyLogging
import dev.mongocamp.driver.mongodb._
import dev.mongocamp.server.database.MongoDatabase
import dev.mongocamp.server.service.FailureCounter
import java.sql.Connection
import java.util.concurrent.locks.ReentrantLock
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.ThreadLocalRandom
import java.util.concurrent.TimeUnit
import java.util.Date
import java.util.UUID
import org.mongodb.scala.bson.collection.immutable.Document
import org.mongodb.scala.bson.BsonArray
import org.mongodb.scala.bson.BsonInt64
import org.mongodb.scala.bson.BsonString
import org.mongodb.scala.model.UpdateOptions
import org.quartz.impl.jdbcjobstore.LockException
import org.quartz.impl.jdbcjobstore.Semaphore
import org.quartz.impl.jdbcjobstore.TablePrefixAware
import scala.util.control.NonFatal

/** Cluster lock of Quartz (configured in quartz.properties).
  *
  * The locks of Quartz need `SELECT ... FOR UPDATE` in a transaction, the JDBC driver supports neither. A lock is a document that is taken with one atomic
  * update and expires, so a crashed instance does not block the others. While a lock is held its lease is extended. All times are taken from the database
  * server (`$$NOW`), the clocks of the instances do not matter.
  */
class MongoDbLockHandler extends Semaphore with TablePrefixAware with LazyLogging {

  import MongoDbLockHandler._

  private class HeldLock(val owner: String, val renewal: ScheduledFuture[_])

  private var tablePrefix: String   = ""
  private var schedulerName: String = ""
  private var leaseMillis: Long     = DefaultLeaseMillis

  // threads of this instance wait here, only one of them asks the database
  private val localLocks = new ConcurrentHashMap[String, ReentrantLock]()
  private val heldLocks  = new ConcurrentHashMap[String, HeldLock]()

  private lazy val renewalExecutor = {
    val executor = new ScheduledThreadPoolExecutor(
      1,
      (runnable: Runnable) => {
        val thread = new Thread(runnable, "mongocamp-job-lock-renewal")
        thread.setDaemon(true)
        thread
      }
    )
    executor.setRemoveOnCancelPolicy(true)
    executor.setKeepAliveTime(10, TimeUnit.SECONDS)
    executor.allowCoreThreadTimeOut(true)
    executor
  }

  override def setTablePrefix(prefix: String): Unit = tablePrefix = prefix

  override def setSchedName(name: String): Unit = schedulerName = name

  def setLeaseMillis(millis: Long): Unit = leaseMillis = millis

  override def requiresConnection(): Boolean = false

  override def obtainLock(connection: Connection, lockName: String): Boolean = {
    val localLock = localLocks.computeIfAbsent(lockName, _ => new ReentrantLock())
    if (!localLock.isHeldByCurrentThread) {
      try {
        localLock.lockInterruptibly()
        val owner = UUID.randomUUID().toString
        while (!tryAcquire(lockName, owner)) {
          createLockDocument(lockName)
          Thread.sleep(ThreadLocalRandom.current().nextLong(MinRetryMillis, MaxRetryMillis))
        }
        val renewInterval = math.max(1, leaseMillis / 3)
        val renewal       = renewalExecutor.scheduleWithFixedDelay(() => renew(lockName, owner), renewInterval, renewInterval, TimeUnit.MILLISECONDS)
        heldLocks.put(lockName, new HeldLock(owner, renewal))
      }
      catch {
        case e: InterruptedException =>
          unlockLocal(localLock)
          Thread.currentThread().interrupt()
          throw new LockException(s"interrupted while waiting for lock $lockName", e)
        case NonFatal(e) =>
          unlockLocal(localLock)
          throw new LockException(s"could not obtain lock $lockName: ${e.getMessage}", e)
      }
    }
    true
  }

  override def releaseLock(lockName: String): Unit = {
    val localLock = localLocks.get(lockName)
    if (localLock != null && localLock.isHeldByCurrentThread) {
      try {
        val heldLock = heldLocks.remove(lockName)
        if (heldLock != null) {
          heldLock.renewal.cancel(false)
          collection
            .updateOne(
              Document("_id" -> lockId(lockName), "owner" -> heldLock.owner),
              Document("$set" -> Document("expiresAt" -> new Date(0)), "$unset" -> Document("owner" -> ""))
            )
            .result()
        }
      }
      catch {
        case NonFatal(e) => logger.warn(s"could not release lock $lockName, it expires after $leaseMillis ms", e)
      }
      finally localLock.unlock()
    }
  }

  private def unlockLocal(localLock: ReentrantLock): Unit = {
    if (localLock.isHeldByCurrentThread) {
      localLock.unlock()
    }
  }

  private def collection = MongoDatabase.databaseProvider.collection(s"${tablePrefix}LOCKS")

  private def lockId(lockName: String): String = s"$schedulerName:$lockName"

  private def leaseUpdate(owner: String) = {
    Seq(Document("$set" -> Document("owner" -> owner, "expiresAt" -> Document("$add" -> BsonArray(BsonString("$$NOW"), BsonInt64(leaseMillis))))))
  }

  private def tryAcquire(lockName: String, owner: String): Boolean = {
    val expired = Document("_id" -> lockId(lockName), "$expr" -> Document("$lte" -> Seq("$expiresAt", "$$NOW")))
    collection.updateOne(expired, leaseUpdate(owner)).result().getMatchedCount == 1
  }

  // $expr is not allowed in an upsert, so the document is created separately
  private def createLockDocument(lockName: String): Unit = {
    try
      collection
        .updateOne(
          Document("_id" -> lockId(lockName)),
          Document("$setOnInsert" -> Document("expiresAt" -> new Date(0))),
          UpdateOptions().upsert(true)
        )
        .result()
    catch {
      case e: MongoWriteException if e.getError.getCode == DuplicateKeyCode => // created by another instance
    }
  }

  private def renew(lockName: String, owner: String): Unit = {
    try {
      val renewed = collection.updateOne(Document("_id" -> lockId(lockName), "owner" -> owner), leaseUpdate(owner)).result().getMatchedCount == 1
      val held    = heldLocks.get(lockName)
      if (!renewed && held != null && held.owner == owner) {
        FailureCounter.JobLock.increment()
        logger.error(s"lock $lockName expired while it was held, another instance may have taken it")
      }
    }
    catch {
      case NonFatal(e) => logger.warn(s"could not extend lock $lockName", e)
    }
  }

}

object MongoDbLockHandler {
  val DefaultLeaseMillis: Long     = 30000
  private val MinRetryMillis: Long = 20
  private val MaxRetryMillis: Long = 60
  private val DuplicateKeyCode     = 11000
}
