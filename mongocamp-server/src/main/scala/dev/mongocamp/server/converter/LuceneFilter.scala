package dev.mongocamp.server.converter

import org.apache.lucene.search.Query

/** The Lucene filter of a request.
  *
  * @param caseInsensitive
  *   wildcards and prefixes ignore the case (`filterCaseInsensitive`)
  */
case class LuceneFilter(query: Query, caseInsensitive: Boolean = false)
