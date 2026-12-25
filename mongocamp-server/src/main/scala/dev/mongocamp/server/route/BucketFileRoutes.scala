package dev.mongocamp.server.route

import better.files.File
import dev.mongocamp.driver.mongodb._
import dev.mongocamp.server.converter.CirceSchema
import dev.mongocamp.server.converter.MongoCampBsonConverter.convertFields
import dev.mongocamp.server.converter.MongoCampBsonConverter.convertIdField
import dev.mongocamp.server.database.LongOperation
import dev.mongocamp.server.database.paging.MongoPaginatedFilter
import dev.mongocamp.server.database.paging.PaginationInfo
import dev.mongocamp.server.database.FileInformationDao
import dev.mongocamp.server.database.MongoDatabase
import dev.mongocamp.server.event.file.CreateFileEvent
import dev.mongocamp.server.event.file.DeleteFileEvent
import dev.mongocamp.server.event.file.UpdateFileEvent
import dev.mongocamp.server.event.EventSystem
import dev.mongocamp.server.exception.ErrorDescription
import dev.mongocamp.server.exception.MongoCampException
import dev.mongocamp.server.file.FileAdapterHolder
import dev.mongocamp.server.model._
import dev.mongocamp.server.model.auth.AuthorizedCollectionRequest
import dev.mongocamp.server.plugin.RoutesPlugin
import dev.mongocamp.server.route.file.FileFunctions.fileResult
import dev.mongocamp.server.route.file.FileResult
import dev.mongocamp.server.route.JsonBody.jsonBody
import dev.mongocamp.server.route.parameter.paging.Paging
import dev.mongocamp.server.route.parameter.paging.PagingFunctions
import dev.mongocamp.server.service.FilterOperatorGuard
import dev.mongocamp.server.service.ExistingResourceService
import io.circe.parser.decode
import java.util.Date
import org.bson.types.ObjectId
import scala.concurrent.Future
import scala.util.control.NonFatal
import scala.util.Try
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
    .out(jsonBody[List[FileInformation]])
    .out(PagingFunctions.pagingOptionalCountOutput)
    .summary("Files in Bucket")
    .description("Get Files paginated from given Bucket")
    .tag(apiName)
    .method(Method.GET)
    .name("listFiles")
    .serverLogic(
      bucketRequest => parameter => findAllInBucket(bucketRequest, parameter)
    )

  private def readJsonMap(text: String): Map[String, Any] = {
    if (CirceSchema.isTooDeep(text)) throw MongoCampException.badRequestException(s"the JSON has more than ${CirceSchema.MaxJsonDepth} nested levels")
    if (text.isBlank) Map[String, Any]()
    else decode[Map[String, Any]](text).getOrElse(throw MongoCampException.badRequestException("the filter, sort and projection have to be JSON objects"))
  }

  def findAllInBucket(
    authorizedCollectionRequest: AuthorizedCollectionRequest,
    parameter: (Option[String], Option[String], Option[String], Paging)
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
    findInBucket(authorizedCollectionRequest, (MongoFindRequest(filter, sort, projection), parameter._4))
  }

  val findPostEndpoint = readBucketEndpoint
    .in("files")
    .in(
      jsonBody[MongoFindRequest].example(
        MongoFindRequest(Map("filename" -> "myfile.json", "uploadDate" -> Map("$gte" -> "2022-03-15T00:00:00.000Z")), Map("uploadDate" -> -1), Map())
      )
    )
    .in(PagingFunctions.pagingWithCountParameter)
    .out(jsonBody[List[FileInformation]])
    .out(PagingFunctions.pagingOptionalCountOutput)
    .summary("Files in Bucket")
    .description("Alternative to GET Route for more complex queries and URL max. Length")
    .tag(apiName)
    .method(Method.POST)
    .name("findFiles")
    .serverLogic(
      bucketRequest => parameter => findInBucket(bucketRequest, parameter)
    )

  def findInBucket(
    authorizedCollectionRequest: AuthorizedCollectionRequest,
    parameter: (MongoFindRequest, Paging)
  ): Future[Either[(StatusCode, ErrorDescription, ErrorDescription), (List[FileInformation], PaginationInfo)]] = {
    Future.successful(Right {
      val searchRequest = parameter._1
      val pagingInfo    = parameter._2
      val rowsPerPage   = pagingInfo.rowsPerPage.getOrElse(PagingFunctions.DefaultRowsPerPage)
      val page          = pagingInfo.page.getOrElse(1L)

      FilterOperatorGuard.check(searchRequest.filter, searchRequest.projection)
      val mongoPaginatedFilter = MongoPaginatedFilter(
        FileInformationDao(authorizedCollectionRequest.collection),
        convertFields(searchRequest.filter),
        searchRequest.sort,
        searchRequest.projection
      )

      val findResult = mongoPaginatedFilter.paginate(rowsPerPage, page, pagingInfo.count)
      (
        findResult.databaseObjects.map(
          dbFile => FileInformation(dbFile)
        ),
        findResult.paginationInfo
      )
    })
  }

  val insertEndpoint = writeBucketEndpoint
    .in("files")
    .in(
      multipartBody(using FileUploadForm.codec)
        .example(FileUploadForm(Part("testFile", new java.io.File("testFile.txt")), "{\"metakey\":\"value1\"}"))
        .description("Request um neue Einträge mittels einer Datei anzulegen")
    )
    .in(query[Option[String]]("fileName").description("override filename of uploaded file"))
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
    Future.successful(Right {
      val metadata: Map[String, Any] = convertFields(readJsonMap(parameter._1.metaData))
      val uploadedFile               = better.files.File(parameter._1.file.body.getPath)
      val fileName                   = parameter._2.getOrElse(parameter._1.file.otherDispositionParams.getOrElse("filename", uploadedFile.name))
      if (FileAdapterHolder.isGridfsHolder) {
        object FilesDAO extends GridFSDAO(MongoDatabase.databaseProvider, authorizedCollectionRequest.collection)
        val result         = FilesDAO.uploadFile(fileName, uploadedFile, documentFromScalaMap(metadata)).result(LongOperation.MaxWait)
        val insertedResult = InsertResponse(wasAcknowledged = true, List(result.toHexString))
        EventSystem.publish(CreateFileEvent(authorizedCollectionRequest.userInformation, insertedResult))
        insertedResult
      }
      else {
        val fileInformationDao = FileInformationDao(authorizedCollectionRequest.collection)
        val fileId             = new ObjectId()
        val insertResponse = fileInformationDao
          .insertOne(DBFileInformation(fileId, fileName, uploadedFile.size(), 0, new Date(), Some(documentFromScalaMap(metadata))))
          .result()
        // without its content the file must not stay in the list. An error of the cleanup must not hide the first one
        def discard(): Unit = {
          Try(FileAdapterHolder.handler.deleteFile(authorizedCollectionRequest.collection, fileId.toHexString))
          Try(fileInformationDao.deleteOne(Map("_id" -> fileId)).result())
        }
        val stored =
          try FileAdapterHolder.handler.putFile(authorizedCollectionRequest.collection, fileId.toHexString, uploadedFile)
          catch {
            case NonFatal(e) =>
              discard()
              throw e
          }
        if (!stored) {
          discard()
          throw MongoCampException("the file could not be stored", StatusCode.InternalServerError)
        }
        val insertedResult = InsertResponse(insertResponse.wasAcknowledged(), List(fileId.toHexString))
        EventSystem.publish(CreateFileEvent(authorizedCollectionRequest.userInformation, insertedResult))

        insertedResult
      }
    })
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
    Future.successful(Right {
      getFileInformation(authorizedCollectionRequest.collection, parameter)
    })
  }

  private def checkFileId(fileId: String): Unit =
    if (!ObjectId.isValid(fileId)) {
      throw MongoCampException.badRequestException("the id is not a valid ObjectId, it must be a string with 24 hexadecimal characters")
    }

  def getFileInformation(bucketName: String, fileId: String): FileInformation = {
    checkFileId(fileId)
    val result = FileInformationDao(bucketName).findById(fileId).resultOption()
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
    .out(fileResult)
    .summary("File from Bucket")
    .description("Get File from given Bucket")
    .tag(apiName)
    .method(Method.GET)
    .name("getFile")
    .serverLogic(
      collectionRequest => parameter => getFileById(collectionRequest, parameter)
    )

  def getFileById(
    authorizedCollectionRequest: AuthorizedCollectionRequest,
    parameter: String
  ): Future[Either[(StatusCode, ErrorDescription, ErrorDescription), FileResult]] = {
    Future.successful(Right {
      val fileInformation = getFileInformation(authorizedCollectionRequest.collection, parameter)
      FileResult(FileAdapterHolder.handler.getFileContent(authorizedCollectionRequest.collection, fileInformation), fileInformation.filename)
    })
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
    Future.successful(Right {
      checkFileId(parameter)
      val fileCollectionDelete = FileInformationDao(authorizedCollectionRequest.collection).deleteOne(Map("_id" -> convertIdField(parameter))).result()
      if (fileCollectionDelete.getDeletedCount == 0) throw ExistingResourceService.documentNotFound
      val fileDeleted          = FileAdapterHolder.handler.deleteFile(authorizedCollectionRequest.collection, parameter)
      val deleteResponse       = DeleteResponse(fileCollectionDelete.wasAcknowledged() && fileDeleted, fileCollectionDelete.getDeletedCount)
      EventSystem.publish(DeleteFileEvent(authorizedCollectionRequest.userInformation, deleteResponse))
      deleteResponse
    })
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
    Future.successful(Right {
      val fileId = parameter._1
      checkFileId(fileId)
      var fileInformation = FileInformationDao(authorizedCollectionRequest.collection)
        .findById(fileId)
        .resultOption()
        .getOrElse(throw MongoCampException("could not find document", StatusCode.NotFound))

      parameter._2.metadata.foreach(
        data => fileInformation = fileInformation.copy(metadata = Some(data))
      )
      parameter._2.filename.foreach(
        fileName => fileInformation = fileInformation.copy(filename = fileName)
      )

      val dao    = FileInformationDao(authorizedCollectionRequest.collection)
      val result = dao.replaceOne(fileInformation).result()
      val maybeValue: Option[ObjectId] = if (result.getModifiedCount == 1 && result.getUpsertedId == null) {
        Some(fileId)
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
    })
  }

  override def endpoints: List[ServerEndpoint[PekkoStreams with capabilities.WebSockets, Future]] =
    List(findAllEndpoint, findPostEndpoint) ++
      List(insertEndpoint, updateFileInfosEndpoint, getFileInfosEndpoint, getFileEndpoint, deleteFileEndpoint)

}
