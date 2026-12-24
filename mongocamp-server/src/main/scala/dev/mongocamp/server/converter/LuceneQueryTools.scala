package dev.mongocamp.server.converter

import dev.mongocamp.driver.mongodb.lucene.LuceneQueryConverter
import dev.mongocamp.driver.mongodb.lucene.LuceneQueryOptions
import dev.mongocamp.server.service.FilterOperatorGuard
import dev.mongocamp.server.service.FilterTimeZone
import dev.mongocamp.server.service.SecretFieldService
import java.util.TimeZone
import dev.mongocamp.server.exception.MongoCampException
import org.apache.lucene.search.Query
import org.joda.time.IllegalFieldValueException
import sttp.model.StatusCode
import sttp.tapir._
import sttp.tapir.CodecFormat.TextPlain

object LuceneQueryTools {
  def validateLuceneQuery(luceneQueryInput: String, defaultField: String): LuceneQueryValidation = {
    try {
      LuceneQueryConverter.parse(luceneQueryInput, defaultField)
      LuceneQueryValidation(valid = true, luceneQueryInput, None)
    }
    catch {
      case e: IllegalFieldValueException =>
        validationResultFromException(luceneQueryInput, e)
      case e: IllegalArgumentException =>
        validationResultFromException(luceneQueryInput, e)
    }
  }

  private def validationResultFromException(luceneQueryInput: String, e: Exception): LuceneQueryValidation = {
    LuceneQueryValidation(valid = false, luceneQueryInput, Some(e.getMessage))
  }

  /** A filter that cannot be parsed or that the driver cannot convert (for example open ranges, which fail with a NullPointerException there). */
  case class InvalidFilterException(reason: String) extends RuntimeException(reason)

  /** The parser is recursive for every parenthesis. All of them are counted, not the nested levels: a parenthesis in a text or in a regular expression cannot be
    * told apart without the parser.
    */
  private val MaxParentheses = 1000

  /** Parses a filter string. The conversion is part of the check, it is run again for the request. Every failure is an [[InvalidFilterException]]. */
  def parseFilter(input: String): Query = {
    if (input.count(_ == '(') > MaxParentheses) {
      throw InvalidFilterException(s"the filter has more than $MaxParentheses opening parentheses")
    }
    try {
      val query = LuceneQueryConverter.parse(input, "")
      LuceneQueryConverter.toDocument(query)
      query
    }
    catch {
      case e: InvalidFilterException => throw e
      case e: Exception              =>
        // a header cannot carry a multi line message, and the parser messages have several lines
        val reason = Option(e.getMessage).flatMap(_.linesIterator.map(_.trim).find(_.nonEmpty)).getOrElse("the filter syntax is not supported")
        throw InvalidFilterException(reason)
    }
  }

  /** The filter of a parsed query as a map for the database, an empty map without a query. The `_id` and date conversion of the document routes is applied
    * afterwards by `MongoCampBsonConverter.convertFields`, as for every other filter.
    */
  def toFilterMap(filter: Option[LuceneFilter], collection: String): Map[String, Any] =
    filter
      .map(
        f => {
          val converted = LuceneQueryConverter.toDocument(f.query, options(f.caseInsensitive, SecretFieldService.hasSecrets(collection), FilterTimeZone.current))
          val filterMap = MongoCampBsonConverter.documentToMap(converted.toBsonDocument)
          FilterOperatorGuard.check(filterMap)
          filterMap
        }
      )
      .getOrElse(Map())

  // Patterns on numbers and ids are expressions, which are refused for a collection with secret fields. Its patterns only match texts.
  private[converter] def options(caseInsensitive: Boolean, hasSecrets: Boolean, timeZone: TimeZone): LuceneQueryOptions =
    LuceneQueryOptions(
      caseSensitive = !caseInsensitive,
      numberWildcards = !hasSecrets,
      objectIdWildcards = !hasSecrets,
      exactQuotedValues = true,
      fullDatesOnly = true,
      wholeDayUpperBound = true,
      timeZone = timeZone
    )

  /** Decodes the raw filter string. The result of the parse is not validated again: a tapir validator would run on the decoded query, which renders without the
    * quotes of the original (`city:"x:y"` becomes `city:x:y`) and does not parse again.
    */
  val filterCodec: Codec[String, Query, TextPlain] =
    Codec.string.mapDecode(
      (input: String) =>
        try DecodeResult.Value(parseFilter(input))
        catch {
          case e: InvalidFilterException => DecodeResult.Error(input, e)
        }
    )(_.toString)

  /** The filter as query parameter, a blank one is no filter. */
  private val optionalFilterCodec: Codec[List[String], Option[Query], TextPlain] =
    Codec
      .listHeadOption(Codec.string)
      .mapDecode(
        (input: Option[String]) =>
          input.filterNot(_.isBlank) match {
            case Some(text) => filterCodec.decode(text).map(Option(_))
            case None       => DecodeResult.Value(None)
          }
      )(_.map(_.toString))

  val caseInsensitiveInput: EndpointInput.Query[Boolean] =
    query[Boolean]("filterCaseInsensitive")
      .description("Wildcards and prefixes of the filter (`name:Jo*`) ignore the case. They cannot use the bounds of an index then.")
      .default(false)

  /** The query parameters `filter` and `filterCaseInsensitive`. */
  def filterInput(description: String): EndpointInput[Option[LuceneFilter]] =
    query[Option[Query]]("filter")(using optionalFilterCodec)
      .description(description)
      .default(None)
      .and(caseInsensitiveInput)
      .map[Option[LuceneFilter]](
        (input: (Option[Query], Boolean)) => input._1.map(LuceneFilter(_, input._2))
      )(
        filter => (filter.map(_.query), filter.exists(_.caseInsensitive))
      )

  /** The filter in a request body, a blank one is no filter. */
  def bodyFilter(input: Option[String], caseInsensitive: Boolean): Option[LuceneFilter] =
    input
      .filterNot(_.isBlank)
      .map(
        text =>
          try LuceneFilter(parseFilter(text), caseInsensitive)
          catch {
            // the same answer as for an invalid query parameter
            case InvalidFilterException(reason) => throw MongoCampException("Invalid value for: filter", StatusCode.BadRequest, 4001, reason)
          }
      )

  def luceneQueryValidator(defaultField: String): Validator[String] = Validator.custom {
    (x: String) =>
      val validation = LuceneQueryTools.validateLuceneQuery(x, defaultField)
      if (validation.valid) {
        ValidationResult.Valid
      }
      else {
        ValidationResult.Invalid(validation.validationError.get)
      }
  }

  case class LuceneQueryValidation(valid: Boolean, queryString: String, validationError: Option[String])

}
