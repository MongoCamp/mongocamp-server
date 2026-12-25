package dev.mongocamp.server.service

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.server.converter.MongoCampBsonConverter.convertFields
import dev.mongocamp.server.converter.TapirSchema
import dev.mongocamp.server.database.MongoDatabase
import dev.mongocamp.server.model
import dev.mongocamp.server.model._
import dev.mongocamp.server.model.auth.AuthorizedCollectionRequest
import dev.mongocamp.server.service.AggregationService.convertToBsonPipeline
import org.bson.conversions.Bson
import org.mongodb.scala.documentToUntypedDocument
import scala.collection.mutable
import scala.collection.mutable.ArrayBuffer
import scala.concurrent.duration.DurationInt

object SchemaService extends TapirSchema {
  private val NameSeparator: String = "."
  private val FieldSplitter: String = "_/_"
  private val ArrayItemMark: String = "[]"
  private val KeyFieldType          = "$$t"
  private val ObjectName            = "xl"
  private val ArrayName             = "xa"
  private val ArrayElementText      = "[array element]"

  private def schemaAggregation(depth: Int, sampleSize: Option[Int]): List[PipelineStage] = {
    val buffer = ArrayBuffer[PipelineStage]()
    buffer.addAll(
      sampleSize.map(
        size => PipelineStage("sample", Map("size" -> size))
      )
    )

    buffer.addOne(PipelineStage("project", Map("_" -> processObject(depth, 0, "$$ROOT", List()), "_id" -> 0)))

    (0 to depth).foreach(
      _ => {
        buffer.addOne(PipelineStage("unwind", Map("path" -> "$_", "preserveNullAndEmptyArrays" -> true)))
        buffer.addOne(PipelineStage("replaceRoot", Map("newRoot" -> Map("$cond" -> List(Map("$eq" -> List("$_", null)), "$$ROOT", "$_")))))
      }
    )

    buffer.addAll(
      List(
        PipelineStage("project", Map("_" -> 0)),
        PipelineStage("project", Map("l" -> "$$REMOVE", "n" -> 1, "t" -> 1, "v" -> "$$REMOVE")),
        PipelineStage("group", Map("_id" -> Map("n" -> "$n", "t" -> "$t"), "c" -> Map("$sum" -> 1))),
        PipelineStage("facet", Map("bS" -> List(Map("$project" -> Map("_id" -> Map("n" -> "$_id.n", "sT" -> "bS", "t" -> "$_id.t"), "c" -> 1))))),
        PipelineStage("project", Map("data" -> Map("$concatArrays" -> List("$bS")))),
        PipelineStage("unwind", "$data"),
        PipelineStage("replaceRoot", Map("newRoot" -> "$data")),
        PipelineStage("group", SystemFileService.readJson("schema_stage11_group.json")),
        PipelineStage("replaceRoot", Map("newRoot" -> Map("$mergeObjects" -> "$S"))),
        PipelineStage("sort", Map("t" -> 1)),
        PipelineStage("group", Map("T" -> Map("$push" -> "$$ROOT"), "_id" -> Map("n" -> "$n"), "c" -> Map("$sum" -> "$c"))),
        PipelineStage("project", Map("T" -> 1, "_id" -> 0, "c" -> 1, "n" -> "$_id.n")),
        PipelineStage("sort", Map("n" -> 1))
      )
    )
    buffer.toList
  }

  case class AggregationField(name: String, value: String, level: Int)

  def createBranch(`case`: Bson, `then`: Bson): Bson = Map("case" -> `case`, "then" -> `then`)
  def createLet(in: Bson, vars: Bson): Bson          = Map("$let" -> Map("in" -> in, "vars" -> vars))

  def fieldValue(fieldName: String, fieldLevel: Int) = {
    Map("_" -> null, "e" -> fieldLevel, "n" -> generateFieldName(fieldName), "t" -> KeyFieldType)
  }

  def generateFieldName(fieldName: String): Any = {
    val field = fieldName
      .replace("$$", "")
      .replace(ObjectName, FieldSplitter ++ ObjectName)
      .replace(ArrayName, FieldSplitter + ArrayName)
      .replace(ArrayItemMark, FieldSplitter + ArrayItemMark)
    val fields = field
      .split(FieldSplitter)
      .filterNot(
        s => s == null || s.isEmpty || s.isBlank
      )
    val responseArray: ArrayBuffer[String] = ArrayBuffer()
    fields.toList
      .map(
        string => string.replace(ObjectName, "$$" ++ ObjectName)
      )
      .foreach(
        string => {
          var fieldName = string
          if (fieldName.startsWith(NameSeparator)) {
            responseArray.addOne(NameSeparator)
            fieldName = fieldName.substring(1)
          }
          val hasEndingSeperator: Boolean = if (fieldName.endsWith(NameSeparator)) {
            fieldName = fieldName.substring(0, fieldName.length - 1)
            true
          }
          else {
            false
          }
          responseArray.addOne(fieldName)
          if (hasEndingSeperator) {
            responseArray.addOne(NameSeparator)
          }
        }
      )

    if (responseArray.size == 1) {
      var result = responseArray.head
      if (!result.startsWith("$$")) {
        result = "$$%s".format(result)
      }
      result
    }
    else {
      Map("$concat" -> responseArray.toList)
    }
  }

  def processField(maxLevel: Int, field: AggregationField, parents: List[String]): Bson = {
    val newParents       = addToParents(parents, field.name)
    val fullName: String = if (parents.isEmpty) field.name else newParents.mkString
    val stringBranch     = createBranch(Map("$eq" -> List(KeyFieldType, "string")), fieldValue(fullName, field.level))
    val arrayBranch      = createBranch(Map("$eq" -> List(KeyFieldType, "array")), processArrayField(maxLevel, fullName, field, parents))
    val objectBranch     = createBranch(Map("$eq" -> List(KeyFieldType, "object")), processObjectField(maxLevel, fullName, field, parents))
    Map("$switch" -> Map("branches" -> List(stringBranch, arrayBranch, objectBranch), "default" -> fieldValue(fullName, field.level)))
  }

  def processArrayField(maxLevel: Int, fullName: String, field: AggregationField, parents: List[String]): Bson = {
    val nestedObject = if (field.level >= maxLevel) {
      null
    }
    else {
      Map("$concatArrays" -> List(List(null), processArray(maxLevel, field, parents)))
    }
    Map("_" -> nestedObject, "n" -> generateFieldName(fullName), "t" -> KeyFieldType, "e" -> field.level)
  }
  def processArray(maxLevel: Int, field: AggregationField, parents: List[String]): Bson = {
    val level   = field.level
    val itemVar = s"$ArrayName$level"
    val item    = AggregationField(ArrayItemMark, itemVar, level + 1)
    Map(
      "$map" -> Map(
        "as"    -> itemVar,
        "in"    -> createLet(processField(maxLevel, item, addToParents(parents, field.name)), createTypeField(item)),
        "input" -> generateFieldName(field.value)
      )
    )
  }

  def addToParents(list: List[String], newElement: String): List[String] = {
    if (!list.contains(newElement) || newElement.equalsIgnoreCase(ArrayItemMark)) {
      if (list.isEmpty) {
        List(newElement)
      }
      else {
        list ++ List(NameSeparator, newElement)
      }
    }
    else {
      list
    }
  }

  def processObjectField(maxLevel: Int, fullName: String, field: AggregationField, parents: List[String]): Bson = {
    val nestedObject = if (field.level >= maxLevel) {
      null
    }
    else {
      Map("$concatArrays" -> List(List(null), processObject(maxLevel, field.level + 1, field.value, addToParents(parents, field.name))))
    }
    Map("_" -> nestedObject, "n" -> generateFieldName(fullName), "t" -> KeyFieldType, "e" -> field.level)
  }

  def processObject(maxLevel: Int, level: Int, objectName: String, parents: List[String]): Bson = {
    val itemVar            = s"$ObjectName$level"
    val field              = AggregationField(s"$itemVar.k", s"$itemVar.v", level)
    val objectNameFunction = if (objectName.startsWith("$$")) objectName else "$$" + objectName
    Map(
      "$map" -> Map(
        "as"    -> itemVar,
        "in"    -> createLet(processField(maxLevel, field, parents), createTypeField(field)),
        "input" -> Map("$objectToArray" -> objectNameFunction)
      )
    )
  }

  def createTypeField(field: AggregationField): Map[String, Any] = {
    val fieldValue = if (field.value.startsWith("$$")) field.value else "$$" + field.value
    Map("t" -> Map("$type" -> fieldValue))
  }

  // must be a def: copy() is shallow, so with a shared val every field created from it shares the same mutable subFields buffer
  // and the fields of all earlier requests (and of all other collections) would be returned
  def emptyField = model.SchemaAnalysisField("ROOT", "", List(), -1, -1, ArrayBuffer())

  def analyzeSchema(authorizedCollectionRequest: AuthorizedCollectionRequest, depth: Int, sample: Option[Int]): SchemaAnalysis = {
    val dao           = MongoDatabase.databaseProvider.dao(authorizedCollectionRequest.collection)
    val dbResponse    = dao.findAggregated(convertToBsonPipeline(schemaAggregation(depth, sample)), allowDiskUse = true).resultList(3.minutes.toSeconds.toInt)
    val countResponse = dao.count().result()
    val sampledDataCountOption: Option[Long] = dbResponse
      .find(
        document => document.getString("n").equalsIgnoreCase("_id")
      )
      .map(_.getLongValue("c"))
    val sampledDataCount = sampledDataCountOption.getOrElse(-1L)
    val fieldsMap        = mutable.Map[String, model.SchemaAnalysisField]()
    fieldsMap.put(emptyField.name, emptyField.copy(count = sampledDataCount))
    dbResponse.foreach(
      document => {
        val documentMap        = mapFromDocument(document)
        val fullName           = documentMap.get("n").map(_.toString).getOrElse("")
        var name: String       = fullName
        var parentName: String = emptyField.name
        var percentage: Double = 0
        val fieldCount         = document.getLongValue("c")

        if (fullName.contains(NameSeparator)) {
          val fieldNames = fullName.split(NameSeparator.charAt(0))
          name = fieldNames.last
          val parentFields = fieldNames.splitAt(fieldNames.length - 1)
          parentName = parentFields._1.mkString(".")
        }
        else {
          percentage = fieldCount / sampledDataCount.toDouble
        }

        val parent = fieldsMap.getOrElse(
          parentName, {
            val newF = emptyField.copy(name = parentName)
            fieldsMap.put(parentName, newF)
            newF
          }
        )

        if (fullName.contains(NameSeparator)) {
          percentage = fieldCount.toDouble / parent.count.toDouble
        }
        val types: List[SchemaAnalysisFieldType] = documentMap
          .get("T")
          .map(_.asInstanceOf[List[Map[String, Any]]])
          .getOrElse(List())
          .map(
            typeDocument => {
              val doc                         = documentFromScalaMap(convertFields(typeDocument))
              val count                       = doc.getLongValue("c")
              val fieldTypePercentage: Double = count.toDouble / parent.count.toDouble
              SchemaAnalysisFieldType(doc.getStringValue("t"), count, fieldTypePercentage)
            }
          )

        val newField = model.SchemaAnalysisField(name.replace(ArrayItemMark, ArrayElementText), fullName, types, fieldCount, percentage, ArrayBuffer())

        parent.subFields.addOne(newField)
        fieldsMap.put(s"$parentName$NameSeparator$name".replace("ROOT.", ""), newField)
      }
    )

    // both are Long: without toDouble every sample that is smaller than the collection gave 0
    val fieldPercentage: Double = if (countResponse != 0) sampledDataCount.toDouble / countResponse else 0
    model.SchemaAnalysis(countResponse, sampledDataCount, fieldPercentage, fieldsMap.get("ROOT").map(_.subFields).getOrElse(ArrayBuffer()))
  }

  /** The fields of the analysis as a flat list: one entry per path with the types of its values and how often they were found. */
  def flattenFields(fields: Iterable[SchemaAnalysisField]): List[FieldInfo] =
    fields.toList.flatMap(
      field =>
        FieldInfo(
          field.fullName.replace(NameSeparator + ArrayItemMark, ArrayItemMark),
          field.fieldTypes.map(
            fieldType => FieldTypeCount(fieldType.fieldType, fieldType.count)
          )
        ) :: flattenFields(field.subFields)
    )

  def fieldInfos(authorizedCollectionRequest: AuthorizedCollectionRequest, depth: Int, sample: Option[Int]): List[FieldInfo] =
    flattenFields(analyzeSchema(authorizedCollectionRequest, depth, sample).fields)

  def detectSchema(authorizedCollectionRequest: AuthorizedCollectionRequest, depth: Int, sample: Option[Int]): JsonSchema = {
    val names      = mutable.Map[String, Int]()
    val objectName = uniqueObjectName(authorizedCollectionRequest.collection, names)
    val analysis   = analyzeSchema(authorizedCollectionRequest, depth, sample)
    val map        = mutable.Map[String, JsonSchemaDefinition]()
    fieldsToJsonSchemaDefinition(map, names, objectName, analysis.fields.toList)
    JsonSchema(objectName, map.toMap)
  }

  private def fieldsToJsonSchemaDefinition(
    map: mutable.Map[String, JsonSchemaDefinition],
    names: mutable.Map[String, Int],
    objectName: String,
    fields: List[SchemaAnalysisField]
  ): Unit = {
    val requiredFields = ArrayBuffer[String]()
    val properties     = mutable.Map[String, Map[String, Any]]()
    fields.foreach(
      field => {
        val fieldMap = mutable.Map[String, Any]()
        // only a field with an object gets a definition and uses up a name
        lazy val fieldObjectName = uniqueObjectName(field.name, names)
        if (field.percentageOfParent == 1.0) {
          requiredFields.addOne(field.name)
        }
        if (field.fieldTypes.size == 1) {
          val t                  = field.fieldTypes.head
          val convertedFieldType = convertFieldType(t.fieldType)
          fieldMap.put("type", convertedFieldType.name)
          convertedFieldType.pattern.foreach(
            value => fieldMap.put("pattern", value)
          )
          convertedFieldType.format.foreach(
            value => fieldMap.put("format", value)
          )
          val mapping: Map[String, Any] = if (t.fieldType.equalsIgnoreCase("array")) {
            val items = {
              // only empty arrays: nothing is known about the items, an empty schema allows all of them
              val itemTypes = field.subFields.headOption.map(_.fieldTypes.size).getOrElse(0)
              lazy val subField = field.subFields.head
              if (itemTypes == 0) {
                Map[String, Any]()
              }
              else if (itemTypes == 1) {
                if (subField.fieldTypes.head.fieldType.equalsIgnoreCase("object")) {
                  fieldsToJsonSchemaDefinition(map, names, fieldObjectName, subField.subFields.toList)
                  Map("$ref" -> s"#/definitions/$fieldObjectName")
                }
                else {
                  val convertedFieldType = convertFieldType(subField.fieldTypes.head.fieldType)
                  val mutableMap         = mutable.Map[String, Any]()
                  mutableMap.put("type", convertedFieldType.name)
                  convertedFieldType.pattern.foreach(
                    value => mutableMap.put("pattern", value)
                  )
                  convertedFieldType.format.foreach(
                    value => mutableMap.put("format", value)
                  )
                  mutableMap.toMap
                }
              }
              else {
                Map("oneOf" -> getOneOfMapping(field, fieldObjectName, map, names))
              }
            }
            Map("type" -> "array", "items" -> items)
          }
          else if (t.fieldType.equalsIgnoreCase("object")) {
            fieldsToJsonSchemaDefinition(map, names, fieldObjectName, field.subFields.toList)
            Map("$ref" -> s"#/definitions/$fieldObjectName")
          }
          else {
            val convertedFieldType = convertFieldType(t.fieldType)
            val mutableMap         = mutable.Map[String, Any]()
            mutableMap.put("type", convertedFieldType.name)
            convertedFieldType.pattern.foreach(
              value => mutableMap.put("pattern", value)
            )
            convertedFieldType.format.foreach(
              value => mutableMap.put("format", value)
            )
            mutableMap.toMap
          }
          mapping.foreach(
            element => fieldMap.put(element._1, element._2)
          )
        }
        else {
          fieldMap.put("oneOf", getOneOfMapping(field, fieldObjectName, map, names))
        }
        properties.put(field.name, fieldMap.toMap)
      }
    )
    val jsonSchemaDefinition = JsonSchemaDefinition("object", objectName, additionalProperties = false, requiredFields.toList, properties.toMap)
    map.put(objectName, jsonSchemaDefinition)
  }

  case class JsonSchemaFieldType(name: String, pattern: Option[String] = None, format: Option[String] = None)

  def convertFieldType(fieldType: String): JsonSchemaFieldType = {
    val numberTypes     = List("double", "float")
    val fullNumberTypes = List("int", "long")
    if (fieldType.equalsIgnoreCase("objectId")) {
      JsonSchemaFieldType("string", Some("^[0-9a-fA-F]{24}$"))
    }
    else if (fieldType.equalsIgnoreCase("date")) {
      JsonSchemaFieldType("string", None, Some("date-time"))
    }
    else if (fullNumberTypes.exists(_.equalsIgnoreCase(fieldType))) {
      JsonSchemaFieldType("integer")
    }
    else if (numberTypes.exists(_.equalsIgnoreCase(fieldType))) {
      JsonSchemaFieldType("number")
    }
    else {
      JsonSchemaFieldType(fieldType)
    }
  }

  private def getOneOfMapping(
    field: SchemaAnalysisField,
    fieldObjectName: => String,
    map: mutable.Map[String, JsonSchemaDefinition],
    names: mutable.Map[String, Int]
  ) = {
    field.fieldTypes
      .map(
        t => {
          if (t.fieldType.equalsIgnoreCase("array")) {
            if (t.fieldType.equalsIgnoreCase("object")) {
              fieldsToJsonSchemaDefinition(map, names, fieldObjectName, field.subFields.toList)
              Map("type" -> "array", "items" -> Map("$ref" -> s"#/definitions/$fieldObjectName"))
            }
            else {
              val arrayItemType      = field.subFields.find(_.name.equalsIgnoreCase(ArrayElementText)).map(_.fieldTypes.head.fieldType).getOrElse("Error")
              val convertedFieldType = convertFieldType(arrayItemType)
              val mutableMap         = mutable.Map[String, Any]()
              mutableMap.put("type", convertedFieldType.name)
              convertedFieldType.pattern.foreach(
                value => mutableMap.put("pattern", value)
              )
              convertedFieldType.format.foreach(
                value => mutableMap.put("format", value)
              )
              mutableMap.toMap
            }
          }
          else if (t.fieldType.equalsIgnoreCase("object")) {
            fieldsToJsonSchemaDefinition(map, names, fieldObjectName, field.subFields.toList)
            Map("$ref" -> s"#/definitions/$fieldObjectName")
          }
          else {
            val convertedFieldType = convertFieldType(t.fieldType)
            val mutableMap         = mutable.Map[String, Any]()
            mutableMap.put("type", convertedFieldType.name)
            convertedFieldType.pattern.foreach(
              value => mutableMap.put("pattern", value)
            )
            convertedFieldType.format.foreach(
              value => mutableMap.put("format", value)
            )
            mutableMap.toMap
          }
        }
      )
      .distinct
  }

  /** The name of a definition: letters only, `_1`, `_2`, … for a name that is already used. `names` counts the uses. */
  private def uniqueObjectName(fieldName: String, names: mutable.Map[String, Int]): String = {
    // nothing is left of a name of digits, for example the keys of a map by id
    val objectName = Option(camelCaseObjectName(fieldName)).filter(_.nonEmpty).getOrElse("Object")
    val uses       = names.getOrElse(objectName, 0)
    names.put(objectName, uses + 1)
    if (uses == 0) objectName else s"${objectName}_$uses"
  }

  private def camelCaseObjectName(objectName: String) = {
    objectName.split("[^a-zA-Z]").map(_.capitalize).mkString.trim
  }

}
