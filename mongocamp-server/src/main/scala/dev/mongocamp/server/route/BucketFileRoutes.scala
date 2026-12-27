package dev.mongocamp.server.route

import better.files.File
import dev.mongocamp.driver.mongodb._
import dev.mongocamp.server.converter.CirceSchema
import dev.mongocamp.server.converter.MongoCampBsonConverter.convertFields
import dev.mongocamp.server.converter.MongoCampBsonConverter.convertIdField
import dev.mongocamp.server.database.paging.MongoPaginatedFilter
import dev.mongocamp.server.database.paging.PaginationInfo
import dev.mongocamp.server.database.FileInformationDao
import dev.mongocamp.server.event.file.CreateFileEvent
import dev.mongocamp.server.event.file.DeleteFileEvent
import dev.mongocamp.server.event.file.UpdateFileEvent
import dev.mongocamp.server.event.EventSystem
import dev.mongocamp.server.exception.ErrorDescription
import dev.mongocamp.server.exception.MongoCampException
import dev.mongocamp.server.file.FileAdapterHolder
import dev.mongocamp.server.file.RequestMemory
import dev.mongocamp.server.model._
import dev.mongocamp.server.model.auth.AuthorizedCollectionRequest
import dev.mongocamp.server.plugin.RoutesPlugin
import dev.mongocamp.server.route.file.FileAnswer
import dev.mongocamp.server.route.file.FileFunctions
import dev.mongocamp.server.route.file.FileRequest
import dev.mongocamp.server.route.parameter.paging.Paging
import dev.mongocamp.server.route.parameter.paging.PagingFunctions
import dev.mongocamp.server.route.JsonBody.jsonBody
import dev.mongocamp.server.service.ExistingResourceService
import dev.mongocamp.server.service.FilterOperatorGuard
import io.circe.parser.decode
import org.bson.types.ObjectId
import scala.concurrent.Future
import sttp.capabilities
import sttp.capabilities.pekko.PekkoStreams
import sttp.model.Method
import sttp.model.Part
import sttp.model.StatusCode
import sttp.tapir._
import sttp.tapir.server.ServerEndpoint

object BucketFileRoutes extends BucketBaseRoute with RoutesPlugin {
  val apiName = "File"

  val findAllEndpoint = readBucketEndpoint
    .in("files")
    .in(query[Option[String]]("filter").description("MongoDB Filter Query by Default all filter").example(Some("{}")))
    .in(query[Option[String]]("sort").description("MongoDB sorting").example(Some("{}")))
    .in(query[Option[String]]("projection").description("MongoDB projection").example(Some("{}")))
    .in(PagingFunctions.pagingWithCountParameter)
    .in(RequestMemory.input)
    .out(jsonBody[List[FileInformation]])
    .out(PagingFunctions.pagingOptionalCountOutput)
    .summary("Files in Bucket")
    .description("Get Files paginated from given Bucket")
    .tag(apiName)
    .method(Method.GET)
    .name("listFiles")
    .serverLogic(
      bucketRequest => parameter => findAllInBucket(bucketRequest, (parameter._1, parameter._2, parameter._3, parameter._4), parameter._5)
    )

  private def readJsonMap(text: String): Map[String, Any] = {
    if (CirceSchema.isTooDeep(text)) throw MongoCampException.badRequestException(s"the JSON has more than ${CirceSchema.MaxJsonDepth} nested levels")
    if (text.isBlank) Map[String, Any]()
    else decode[Map[String, Any]](text).getOrElse(throw MongoCampException.badRequestException("the filter, sort and projection have to be JSON objects"))
  }

  def findAllInBucket(
    authorizedCollectionRequest: AuthorizedCollectionRequest,
    parameter: (Option[String], Option[String], Option[String], Paging),
    memory: RequestMemory = RequestMemory.unlimited
  ): Future[Either[(StatusCode, ErrorDescription, ErrorDescription), (List[FileInformation], PaginationInfo)]] = {
    val filter: Map[String, Any] = parameter._1
      .map(
        value => readJsonMap(value)
      )
      .getOrElse(Map[String, Any]())
    val sort: Map[String, Any] = parameter._2
      .map(
        value => readJsonMap(value)
      )
      .getOrElse(Map[String, Any]())
    val projection: Map[String, Any] = parameter._3
      .map(
        value => readJsonMap(value)
      )
      .getOrElse(Map[String, Any]())
    findInBucket(authorizedCollectionRequest, (MongoFindRequest(filter, sort, projection), parameter._4), memory)
  }

  val findPostEndpoint = readBucketEndpoint
    .in("files")
    .in(
      jsonBody[MongoFindRequest].example(
        MongoFindRequest(Map("filename" -> "myfile.json", "uploadDate" -> Map("$gte" -> "2022-03-15T00:00:00.000Z")), Map("uploadDate" -> -1), Map())
      )
    )
    .in(PagingFunctions.pagingWithCountParameter)
    .in(RequestMemory.input)
    .out(jsonBody[List[FileInformation]])
    .out(PagingFunctions.pagingOptionalCountOutput)
    .summary("Files in Bucket")
    .description("Alternative to GET Route for more complex queries and URL max. Length")
    .tag(apiName)
    .method(Method.POST)
    .name("findFiles")
    .serverLogic(
      bucketRequest => parameter => findInBucket(bucketRequest, (parameter._1, parameter._2), parameter._3)
    )

  def findInBucket(
    authorizedCollectionRequest: AuthorizedCollectionRequest,
    parameter: (MongoFindRequest, Paging),
    memory: RequestMemory = RequestMemory.unlimited
  ): Future[Either[(StatusCode, ErrorDescription, ErrorDescription), (List[FileInformation], PaginationInfo)]] = {
    handle {
      val searchRequest = parameter._1

      FilterOperatorGuard.check(searchRequest.filter, searchRequest.projection)
      val mongoPaginatedFilter = MongoPaginatedFilter(
        FileInformationDao(authorizedCollectionRequest.collection),
        convertFields(searchRequest.filter),
        searchRequest.sort,
        searchRequest.projection
      )

      val findResult = mongoPaginatedFilter.paginate(parameter._2, memory)
      (
        findResult.databaseObjects.map(
          dbFile => FileInformation(dbFile)
        ),
        findResult.paginationInfo
      )
    }
  }

  val insertEndpoint = writeBucketEndpoint
    .in("files")
    .in(
      multipartBody(using FileUploadForm.codec)
        .example(FileUploadForm(Part("testFile", new java.io.File("testFile.txt")), "{\"metakey\":\"value1\"}"))
        .description("The file and its metadata as JSON")
    )
    .in(query[Option[String]]("fileName").description("override filename of uploaded file"))
    // read before the body, see UploadSlot
    .in(
      FileFunctions.waitInput.map(
        _ => ()
      )(
        _ => false
      )
    )
    .out(jsonBody[InsertResponse])
    .summary("Insert File")
    .description("Insert one File in given Bucket")
    .tag(apiName)
    .method(Method.PUT)
    .name("insertFile")
    .serverLogic(
      login => insert => insertInBucket(login, insert)
    )

  def insertInBucket(
    authorizedCollectionRequest: AuthorizedCollectionRequest,
    parameter: (FileUploadForm, Option[String])
  ): Future[Either[(StatusCode, ErrorDescription, ErrorDescription), InsertResponse]] = {
    handle {
      val metadata: Map[String, Any] = convertFields(readJsonMap(parameter._1.metaData))
      val uploadedFile               = better.files.File(parameter._1.file.body.getPath)
      val fileName                   = parameter._2.getOrElse(parameter._1.file.otherDispositionParams.getOrElse("filename", uploadedFile.name))
      val insertedResult             = FileAdapterHolder.handler.storeFile(authorizedCollectionRequest.collection, fileName, uploadedFile, metadata)
      EventSystem.publish(CreateFileEvent(authorizedCollectionRequest.userInformation, insertedResult))
      insertedResult
    }
  }

  val getFileInfosEndpoint = readBucketEndpoint
    .in("files")
    .in(path[String]("fileId").description("fileId to read"))
    .out(jsonBody[FileInformation])
    .summary("FileInformation from Bucket")
    .description("Get one FileInformation from given Bucket")
    .tag(apiName)
    .method(Method.GET)
    .name("getFileInformation")
    .serverLogic(
      collectionRequest => parameter => findById(collectionRequest, parameter)
    )

  def findById(
    authorizedCollectionRequest: AuthorizedCollectionRequest,
    parameter: String
  ): Future[Either[(StatusCode, ErrorDescription, ErrorDescription), FileInformation]] = {
    handle {
      getFileInformation(authorizedCollectionRequest.collection, parameter)
    }
  }

  private def checkFileId(fileId: String): Unit =
    if (!ObjectId.isValid(fileId)) {
      throw MongoCampException.badRequestException("the id is not a valid ObjectId, it must be a string with 24 hexadecimal characters")
    }

  def getFileInformation(bucketName: String, fileId: String): FileInformation = {
    checkFileId(fileId)
    val result = FileInformationDao(bucketName).findById(new ObjectId(fileId)).resultOption()
    result
      .map(
        dbFile => FileInformation(dbFile)
      )
      .getOrElse(throw MongoCampException("could not find document", StatusCode.NotFound))
  }

  val getFileEndpoint = readBucketEndpoint
    .in("files")
    .in(path[String]("fileId").description("FileId to read"))
    .in("file")
    .in(FileFunctions.fileRequest)
    .out(FileFunctions.fileAnswer)
    .summary("File from Bucket")
    .description("Get File from given Bucket, or a part of it with the header `Range`")
    .tag(apiName)
    .method(Method.GET)
    .name("getFile")
    .serverLogic(
      collectionRequest => parameter => getFileById(collectionRequest, parameter)
    )

  def getFileById(
    authorizedCollectionRequest: AuthorizedCollectionRequest,
    parameter: (String, FileRequest)
  ): Future[Either[(StatusCode, ErrorDescription, ErrorDescription), FileAnswer]] = {
    handle {
      val (fileId, request) = parameter
      val fileInformation   = getFileInformation(authorizedCollectionRequest.collection, fileId)
      FileFunctions.answer(request, fileInformation, FileAdapterHolder.handler.getFileContent(authorizedCollectionRequest.collection, fileInformation))
    }
  }

  val deleteFileEndpoint = writeBucketEndpoint
    .in("files")
    .in(path[String]("fileId").description("fileId to delete"))
    .out(jsonBody[DeleteResponse])
    .summary("Delete File from Bucket")
    .description("Delete one File from given Bucket")
    .tag(apiName)
    .method(Method.DELETE)
    .name("deleteFile")
    .serverLogic(
      collectionRequest => parameter => deleteById(collectionRequest, parameter)
    )

  def deleteById(
    authorizedCollectionRequest: AuthorizedCollectionRequest,
    parameter: String
  ): Future[Either[(StatusCode, ErrorDescription, ErrorDescription), DeleteResponse]] = {
    handle {
      checkFileId(parameter)
      val fileInformationDao = FileInformationDao(authorizedCollectionRequest.collection)
      val fileFilter         = Map("_id" -> convertIdField(parameter))
      if (fileInformationDao.find(fileFilter).resultOption().isEmpty) throw ExistingResourceService.documentNotFound
      // the content first: if that fails, the file is still in the list and can be deleted again
      val fileDeleted          = FileAdapterHolder.handler.deleteFile(authorizedCollectionRequest.collection, parameter)
      val fileCollectionDelete = fileInformationDao.deleteOne(fileFilter).result()
      if (fileCollectionDelete.getDeletedCount == 0) throw ExistingResourceService.documentNotFound
      val deleteResponse = DeleteResponse(fileCollectionDelete.wasAcknowledged() && fileDeleted, fileCollectionDelete.getDeletedCount)
      EventSystem.publish(DeleteFileEvent(authorizedCollectionRequest.userInformation, deleteResponse))
      deleteResponse
    }
  }

  val updateFileInfosEndpoint = writeBucketEndpoint
    .in("files")
    .in(path[String]("fileId").description("fileId to update"))
    .in(jsonBody[UpdateFileInformationRequest])
    .out(jsonBody[UpdateResponse])
    .summary("Update FileInformation in Bucket")
    .description("Replace MetaData and potential update FileName")
    .tag(apiName)
    .method(Method.PATCH)
    .name("updateFileInformation")
    .serverLogic(
      collectionRequest => parameter => updateById(collectionRequest, parameter)
    )

  def updateById(
    authorizedCollectionRequest: AuthorizedCollectionRequest,
    parameter: (String, UpdateFileInformationRequest)
  ): Future[Either[(StatusCode, ErrorDescription, ErrorDescription), UpdateResponse]] = {
    handle {
      val fileId = parameter._1
      checkFileId(fileId)
      // only these fields: the file can have more fields than this server knows
      val changes: Map[String, Any] =
        parameter._2.metadata
          .map(
            data => "metadata" -> convertFields(data)
          )
          .toMap ++ parameter._2.filename.map(
          fileName => "filename" -> fileName
        )
      if (changes.isEmpty) throw MongoCampException.badRequestException("the filename or the metadata is needed")

      val dao    = FileInformationDao(authorizedCollectionRequest.collection)
      val result = dao.updateOne(Map("_id" -> convertIdField(fileId)), Map("$set" -> changes)).result()
      if (result.getMatchedCount == 0) throw ExistingResourceService.documentNotFound
      val maybeValue: Option[ObjectId] = if (result.getModifiedCount == 1 && result.getUpsertedId == null) {
        Some(new ObjectId(fileId))
      }
      else {
        Option(result.getUpsertedId).map(
          value => value.asObjectId().getValue
        )
      }
      val updateResponse = UpdateResponse(
        result.wasAcknowledged(),
        maybeValue
          .map(
            value => value.toHexString
          )
          .toList,
        result.getModifiedCount,
        result.getMatchedCount
      )
      EventSystem.publish(UpdateFileEvent(authorizedCollectionRequest.userInformation, updateResponse))
      updateResponse
    }
  }

  override def endpoints: List[ServerEndpoint[PekkoStreams & capabilities.WebSockets, Future]] =
    List(findAllEndpoint, findPostEndpoint) ++
      List(insertEndpoint, updateFileInfosEndpoint, getFileInfosEndpoint, getFileEndpoint, deleteFileEndpoint)

}
