package dev.mongocamp.server.tests

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.server.auth.AuthHolder
import dev.mongocamp.server.auth.SecretHash
import dev.mongocamp.server.database.MongoDaoHolder.userDao
import dev.mongocamp.server.event.user.UpdatePasswordEvent
import dev.mongocamp.server.event.Event
import dev.mongocamp.server.event.EventSystem
import dev.mongocamp.server.exception.MongoCampException
import dev.mongocamp.server.model.auth.Login
import dev.mongocamp.server.model.auth.UserInformation
import dev.mongocamp.server.route.AuthRoutes
import dev.mongocamp.server.test.MongoCampBaseServerSuite
import java.util.concurrent.CopyOnWriteArrayList
import org.apache.pekko.actor.Actor
import org.apache.pekko.actor.Props
import scala.concurrent.duration.DurationInt
import scala.concurrent.Await
import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.jdk.CollectionConverters._
import scala.util.Try

class PasswordEventListener(received: CopyOnWriteArrayList[String]) extends Actor {
  def receive: Receive = {
    case event: UpdatePasswordEvent => received.add(event.changedUserId)
  }
}

class AuthRouteSuite extends MongoCampBaseServerSuite {

  override protected def onlyServerInProcess: Boolean = true

  private def withUser(body: String => Unit): Unit = {
    val userId = s"authRouteUser-${System.nanoTime()}"
    AuthHolder.editableHandler.addUser(UserInformation(userId, "password-before", None, Nil))
    try body(userId)
    finally {
      Try(AuthHolder.editableHandler.deleteUser(userId))
      ()
    }
  }

  test("a logout without a token is answered with true") {
    val result = Await.result(AuthRoutes.logout(None), 10.seconds)
    assertEquals(result.map(_.value), Right(true))
  }

  test("a changed password is published as event") {
    withUser {
      userId =>
        val received = new CopyOnWriteArrayList[String]()
        val listener = EventSystem.startActor(Props(new PasswordEventListener(received)), s"passwordListener-${System.nanoTime()}")
        EventSystem.subscribe(listener, classOf[UpdatePasswordEvent])
        val user = AuthHolder.handler.findUser(userId)
        Await.result(
          AuthRoutes.updatePassword(user, dev.mongocamp.server.model.auth.OwnPasswordUpdateRequest("password-after", "password-before"), None, "1.2.3.4"),
          20.seconds
        )
        val end = System.currentTimeMillis() + 10000
        while (!received.contains(userId) && System.currentTimeMillis() < end) Thread.sleep(50)
        assert(received.contains(userId), "no event")
    }
  }

  private def isHashing: Boolean =
    Thread.getAllStackTraces.values().asScala.exists(_.exists(_.getClassName.endsWith(".SCrypt")))

  // The password is hashed slowly on purpose, so the user can be changed while a login is checked.
  // `false` if the login was faster than the change, then the round says nothing.
  private def loginDuring(change: String => Unit): Boolean = {
    var isDuringLogin = false
    withUser {
      userId =>
        val login = Future(Await.result(AuthRoutes.generateAuthToken(Login(userId, "password-before"), "1.2.3.4"), 20.seconds))
        // the stored password is read before the hash is calculated
        while (!isHashing && !login.isCompleted) Thread.sleep(1)
        change(userId)
        isDuringLogin = !login.isCompleted
        val result = Try(Await.result(login, 30.seconds))
        if (isDuringLogin)
          assert(result.failed.toOption.exists(_.isInstanceOf[MongoCampException]), s"the login of the former password succeeded: $result")
    }
    isDuringLogin
  }

  private def threeTimesDuringLogin(change: String => Unit): Unit =
    assertEquals(Iterator.continually(loginDuring(change)).take(30).filter(identity).take(3).size, 3, "every login was faster than the change")

  test("a login does not survive a password that is changed while it is checked") {
    val hash = SecretHash.hashPassword("password-after")
    threeTimesDuringLogin {
      userId =>
        userDao.updateOne(Map("userId" -> userId), Map("$set" -> Map("password" -> hash))).result()
        ()
    }
  }

  test("a login does not survive a user that is deleted while it is checked") {
    threeTimesDuringLogin {
      userId =>
        userDao.deleteOne(Map("userId" -> userId)).result()
        ()
    }
  }
}
