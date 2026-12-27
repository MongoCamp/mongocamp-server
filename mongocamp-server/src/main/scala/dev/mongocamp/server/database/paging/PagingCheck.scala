package dev.mongocamp.server.database.paging

import dev.mongocamp.server.config.DefaultConfigurations
import dev.mongocamp.server.exception.MongoCampException
import dev.mongocamp.server.service.ConfigurationService

object PagingCheck {

  /** The rows of a page are in the memory of the server as a whole, so their number is limited by the configuration PAGING_MAX_ROWS. */
  def check(rows: Long, page: Long): Unit = {
    checkRange(rows, page)
    val maxRows = ConfigurationService.getConfigValue[Long](DefaultConfigurations.ConfigKeyPagingMaxRows)
    if (rows > maxRows) {
      throw MongoCampException.badRequestException(s"rows per page must not be greater than $maxRows, use the export for all documents")
    }
  }

  /** Enough for a list that is in the memory anyway. */
  def checkRange(rows: Long, page: Long): Unit = {
    if (rows <= 0) {
      throw MongoCampException.badRequestException("rows per page must be greater than 0.")
    }
    if (page <= 0) {
      throw MongoCampException.badRequestException("page must be greater than 0.")
    }
    // the driver takes the number of the skipped documents as Int
    if (page - 1 > Int.MaxValue / rows) {
      throw MongoCampException.badRequestException("page is too great.")
    }
  }

}
