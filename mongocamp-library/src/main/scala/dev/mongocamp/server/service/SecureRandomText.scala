package dev.mongocamp.server.service

import java.security.SecureRandom

/** Random texts that nobody can predict, for passwords, keys and ids. `scala.util.Random` is not made for them: its next values can be calculated from former
  * ones.
  */
object SecureRandomText {

  private val Characters = (('a' to 'z') ++ ('A' to 'Z') ++ ('0' to '9')).mkString

  private val random = new SecureRandom()

  def alphanumeric(length: Int): String = Iterator.continually(Characters(random.nextInt(Characters.length))).take(length).mkString
}
