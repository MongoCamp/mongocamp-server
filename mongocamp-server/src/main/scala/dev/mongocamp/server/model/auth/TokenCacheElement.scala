package dev.mongocamp.server.model.auth

import org.joda.time.DateTime

/** @param sessionStart
  *   the time of the login, a refresh keeps it. None for a token of an older version
  */
case class TokenCacheElement(token: String, userId: String, validTo: DateTime, sessionStart: Option[DateTime] = None)
