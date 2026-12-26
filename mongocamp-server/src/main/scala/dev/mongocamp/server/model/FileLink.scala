package dev.mongocamp.server.model

import java.util.Date

/** @param url
  *   the path of the download on this server
  */
case class FileLink(token: String, url: String, expiresAt: Date)
