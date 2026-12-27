package dev.mongocamp.server.tests

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.server.auth.AuthHolder
import dev.mongocamp.server.auth.TokenCache
import dev.mongocamp.server.config.DefaultConfigurations
import dev.mongocamp.server.database.MongoDaoHolder.tokenCacheDao
import dev.mongocamp.server.exception.MongoCampException
import dev.mongocamp.server.model.auth.UserInformation
import dev.mongocamp.server.route.AuthRoutes
import dev.mongocamp.server.service.ConfigurationService
import dev.mongocamp.server.test.MongoCampBaseServerSuite
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.LockSupport
import java.util.concurrent.ThreadLocalRandom
import org.joda.time.DateTime
import scala.concurrent.duration.DurationInt
import scala.concurrent.Await
import sttp.model.StatusCode

// tokens and users that change while other requests check the same token
class TokenRaceSuite extends MongoCampBaseServerSuite {

  private val userId       = "tokenRaceUser"
  private val rounds       = 60
  private lazy val handler = AuthHolder.editableHandler

  private def withUser(body: UserInformation => Unit): Unit = {
    val user = handler.addUser(UserInformation(userId, "password-1", None, List("test")))
    try body(user)
    finally handler.deleteUser(userId)
  }

  // 0s: every check reads the database. 1h: every check uses the copy in the memory, if there is one
  private def revalidateAfter(duration: String): Unit =
    ConfigurationService.updateConfig(DefaultConfigurations.ConfigKeyAuthRevalidateDuration, duration)

  private def savedToken(user: UserInformation, round: Int): String = {
    val token = s"race-token-$round-${System.nanoTime()}"
    TokenCache.saveToken(token, user, new DateTime().plusHours(1))
    token
  }

  /** Runs the change while other threads check the token. They end at a random time of the change: a check after it would correct the copy in the memory. */
  private def whileChecked(token: String)(change: => Unit): Unit = {
    revalidateAfter("0s")
    val stop = new AtomicBoolean(false)
    val checkers = List.fill(8)(
      Thread
        .ofVirtual()
        .start(
          () => while (!stop.get()) TokenCache.validateToken(token)
        )
    )
    try {
      Thread.sleep(2)
      val end = Thread
        .ofVirtual()
        .start(
          () => {
            LockSupport.parkNanos(ThreadLocalRandom.current().nextLong(3000000))
            stop.set(true)
          }
        )
      change
      end.join()
    }
    finally {
      stop.set(true)
      checkers.foreach(_.join())
      revalidateAfter("1h")
    }
  }

  private def race(body: Int => Unit): Unit =
    try (1 to rounds).foreach(body)
    finally revalidateAfter("15s")

  test("a revoked token does not come back into the memory by a check that runs at the same time".tag(ServerInProcess)) {
    withUser(
      user =>
        race {
          round =>
            val token = savedToken(user, round)
            whileChecked(token)(TokenCache.invalidateUserTokens(userId))
            assertEquals(TokenCache.validateToken(token), None, s"round $round")
        }
    )
  }

  test("a logout is not undone by a check that runs at the same time".tag(ServerInProcess)) {
    withUser(
      user =>
        race {
          round =>
            val token = savedToken(user, round)
            whileChecked(token)(TokenCache.invalidateToken(token))
            assertEquals(TokenCache.validateToken(token), None, s"round $round")
        }
    )
  }

  test("a check that runs at the same time does not bring the old roles back".tag(ServerInProcess)) {
    withUser(
      user =>
        race {
          round =>
            val token = savedToken(user, round)
            val roles = List(s"role-$round")
            whileChecked(token)(handler.updateUsersRoles(userId, roles))
            assertEquals(TokenCache.validateToken(token).map(_.roles), Some(roles), s"round $round")
        }
    )
  }

  test("a changed user does not bring a token back that ends at the same time".tag(ServerInProcess)) {
    withUser(
      user =>
        race {
          round =>
            revalidateAfter("1h")
            val tokens = (1 to 20)
              .map(
                _ => savedToken(user, round)
              )
              .toList
            val changes = Thread
              .ofVirtual()
              .start(
                () =>
                  (1 to 200).foreach(
                    _ => TokenCache.refreshUserTokens(user)
                  )
              )
            tokens.foreach(TokenCache.invalidateToken)
            changes.join()
            assertEquals(tokens.filter(TokenCache.validateToken(_).isDefined), Nil, s"round $round")
        }
    )
  }

  // the token was still valid when the request came in, the password changed before the new token was made
  test("a refresh gets no new token if its token was revoked in the meantime".tag(ServerInProcess)) {
    withUser {
      user =>
        val token = savedToken(user, 0)
        TokenCache.invalidateUserTokens(userId)
        assertRefreshIsRefused(user, Some(token))
    }
  }

  test("a refresh with a password gets no token if the password was changed in the meantime".tag(ServerInProcess)) {
    withUser {
      user =>
        handler.updatePasswordForUser(userId, "password-2", None)
        assertRefreshIsRefused(user, None)
    }
  }

  private def assertRefreshIsRefused(user: UserInformation, token: Option[String]): Unit = {
    val refused = intercept[MongoCampException](Await.result(AuthRoutes.refreshAuthToken(user, token), 10.seconds))
    assertEquals(refused.statusCode, StatusCode.Unauthorized)
    assertEquals(tokenCacheDao.count(Map(TokenCache.keyUserId -> userId)).result(), 0L, "a token stayed in the database")
  }

  test("a token that another instance ended is valid for AUTH_REVALIDATE_DURATION at most".tag(ServerInProcess)) {
    try
      withUser {
        user =>
          revalidateAfter("2s")
          val token = savedToken(user, 0)
          // the other instance only changes the database
          tokenCacheDao.deleteMany(Map("userId" -> userId)).result()
          assert(TokenCache.validateToken(token).isDefined, "the copy in the memory is not used")
          Thread.sleep(2100)
          assertEquals(TokenCache.validateToken(token), None)
      }
    finally revalidateAfter("15s")
  }

  test("the database decides whether a token of another instance is valid".tag(ServerInProcess)) {
    try
      withUser {
        user =>
          revalidateAfter("1h")
          val token = savedToken(user, 0)
          // like on an instance that did not make the token
          TokenCache.forget(token)
          assertEquals(TokenCache.validateToken(token).map(_.userId), Some(userId))
          assert(TokenCache.isActive(token))
          tokenCacheDao.deleteMany(Map("userId" -> userId)).result()
          assert(TokenCache.validateToken(token).isDefined, "the copy in the memory is not used")
          assert(!TokenCache.isActive(token), "a refresh would extend a token that was ended")
      }
    finally revalidateAfter("15s")
  }

  test("without AUTH_CACHE_DB an unknown token is not active".tag(ServerInProcess)) {
    withUser {
      user =>
        ConfigurationService.updateConfig(DefaultConfigurations.ConfigKeyAuthCacheDb, false)
        try {
          val token = savedToken(user, 0)
          assert(TokenCache.isActive(token))
          TokenCache.invalidateToken(token)
          assert(!TokenCache.isActive(token))
          assertEquals(TokenCache.validateToken(token), None)
        }
        finally ConfigurationService.updateConfig(DefaultConfigurations.ConfigKeyAuthCacheDb, true)
    }
  }

  test("two refreshs of a token at the same time both get a token that works".tag(ServerInProcess)) {
    withUser {
      user =>
        val token   = savedToken(user, 0)
        val results = List.fill(2)(AuthRoutes.refreshAuthToken(user, Some(token))).map(Await.result(_, 10.seconds)).flatMap(_.toOption).map(_.authToken)
        assertEquals(results.distinct.size, 2)
        assertEquals(results.map(TokenCache.validateToken(_).map(_.userId)), List(Some(userId), Some(userId)))
        // still valid for the grace period
        assertEquals(TokenCache.validateToken(token).map(_.userId), Some(userId))
    }
  }
}
