# FileApi

All URIs are relative to *http://localhost*

| Method | HTTP request | Description |
|------------- | ------------- | -------------|
| [**deleteFile**](FileApi.md#deleteFile) | **DELETE** /mongodb/buckets/{bucketName}/files/{fileId} | Delete File from Bucket |
| [**findFiles**](FileApi.md#findFiles) | **POST** /mongodb/buckets/{bucketName}/files | Files in Bucket |
| [**getFile**](FileApi.md#getFile) | **GET** /mongodb/buckets/{bucketName}/files/{fileId}/file | File from Bucket |
| [**getFileInformation**](FileApi.md#getFileInformation) | **GET** /mongodb/buckets/{bucketName}/files/{fileId} | FileInformation from Bucket |
| [**insertFile**](FileApi.md#insertFile) | **PUT** /mongodb/buckets/{bucketName}/files | Insert File |
| [**listFiles**](FileApi.md#listFiles) | **GET** /mongodb/buckets/{bucketName}/files | Files in Bucket |
| [**updateFileInformation**](FileApi.md#updateFileInformation) | **PATCH** /mongodb/buckets/{bucketName}/files/{fileId} | Update FileInformation in Bucket |
| [**createFileLink**](FileApi.md#createfilelink) | **POST** /mongodb/buckets/{bucketName}/files/{fileId}/link | Signed link to a file |
| [**revokeFileLinks**](FileApi.md#revokefilelinks) | **DELETE** /mongodb/buckets/{bucketName}/links | Revoke all links |
| [**getSignedFile**](FileApi.md#getsignedfile) | **GET** /files/signed/{token} | File of a signed link |


<a name="deleteFile"></a>
# **deleteFile**
> DeleteResponse deleteFile(bucketName, fileId)

Delete File from Bucket

    Delete one File from given Bucket

### Parameters

|Name | Type | Description  | Notes |
|------------- | ------------- | ------------- | -------------|
| **bucketName** | **String**| The name of your MongoDb Collection | [default to null] |
| **fileId** | **String**| fileId to delete | [default to null] |

### Return type

[**DeleteResponse**](../Models/DeleteResponse.md)

### Authorization

[httpAuth1](../README.md#httpAuth1), [httpAuth](../README.md#httpAuth), [apiKeyAuth](../README.md#apiKeyAuth)

### HTTP request headers

- **Content-Type**: Not defined
- **Accept**: application/json

<a name="findFiles"></a>
# **findFiles**
> List findFiles(bucketName, MongoFindRequest, rowsPerPage, page)

Files in Bucket

    Alternative to GET Route for more complex queries and URL max. Length

### Parameters

|Name | Type | Description  | Notes |
|------------- | ------------- | ------------- | -------------|
| **bucketName** | **String**| The name of your MongoDb Collection | [default to null] |
| **MongoFindRequest** | [**MongoFindRequest**](../Models/MongoFindRequest.md)|  | |
| **rowsPerPage** | **Long**| Count elements per page | [optional] [default to null] |
| **page** | **Long**| Requested page of the ResultSets | [optional] [default to null] |

### Return type

[**List**](../Models/FileInformation.md)

### Authorization

[httpAuth1](../README.md#httpAuth1), [httpAuth](../README.md#httpAuth), [apiKeyAuth](../README.md#apiKeyAuth)

### HTTP request headers

- **Content-Type**: application/json
- **Accept**: application/json, text/plain

<a name="getFile"></a>
# **getFile**
> File getFile(bucketName, fileId, Range, If-Range, If-None-Match)

File from Bucket

    Get File from given Bucket, or a part of it with the header Range

### Parameters

|Name | Type | Description  | Notes |
|------------- | ------------- | ------------- | -------------|
| **bucketName** | **String**| The name of your MongoDb Collection | [default to null] |
| **fileId** | **String**| FileId to read | [default to null] |
| **Range** | **String**| Only a part of the file, like bytes=0-1023 | [optional] [default to null] |
| **If-Range** | **String**| Use Range only if the file still has this ETag | [optional] [default to null] |
| **If-None-Match** | **String**| No content if the file still has this ETag | [optional] [default to null] |

### Return type

**File**

### Authorization

[httpAuth1](../README.md#httpAuth1), [httpAuth](../README.md#httpAuth), [apiKeyAuth](../README.md#apiKeyAuth)

### HTTP request headers

- **Content-Type**: Not defined
- **Accept**: application/octet-stream, application/json

<a name="getFileInformation"></a>
# **getFileInformation**
> FileInformation getFileInformation(bucketName, fileId)

FileInformation from Bucket

    Get one FileInformation from given Bucket

### Parameters

|Name | Type | Description  | Notes |
|------------- | ------------- | ------------- | -------------|
| **bucketName** | **String**| The name of your MongoDb Collection | [default to null] |
| **fileId** | **String**| fileId to read | [default to null] |

### Return type

[**FileInformation**](../Models/FileInformation.md)

### Authorization

[httpAuth1](../README.md#httpAuth1), [httpAuth](../README.md#httpAuth), [apiKeyAuth](../README.md#apiKeyAuth)

### HTTP request headers

- **Content-Type**: Not defined
- **Accept**: application/json

<a name="insertFile"></a>
# **insertFile**
> InsertResponse insertFile(bucketName, file, metaData, fileName)

Insert File

    Insert one File in given Bucket

### Parameters

|Name | Type | Description  | Notes |
|------------- | ------------- | ------------- | -------------|
| **bucketName** | **String**| The name of your MongoDb Collection | [default to null] |
| **file** | **File**|  | [default to null] |
| **metaData** | **String**|  | [default to null] |
| **fileName** | **String**| override filename of uploaded file | [optional] [default to null] |

### Return type

[**InsertResponse**](../Models/InsertResponse.md)

### Authorization

[httpAuth1](../README.md#httpAuth1), [httpAuth](../README.md#httpAuth), [apiKeyAuth](../README.md#apiKeyAuth)

### HTTP request headers

- **Content-Type**: multipart/form-data
- **Accept**: application/json, text/plain

<a name="listFiles"></a>
# **listFiles**
> List listFiles(bucketName, filter, sort, projection, rowsPerPage, page)

Files in Bucket

    Get Files paginated from given Bucket

### Parameters

|Name | Type | Description  | Notes |
|------------- | ------------- | ------------- | -------------|
| **bucketName** | **String**| The name of your MongoDb Collection | [default to null] |
| **filter** | **String**| MongoDB Filter Query by Default all filter | [optional] [default to null] |
| **sort** | **String**| MongoDB sorting | [optional] [default to null] |
| **projection** | **String**| MongoDB projection | [optional] [default to null] |
| **rowsPerPage** | **Long**| Count elements per page | [optional] [default to null] |
| **page** | **Long**| Requested page of the ResultSets | [optional] [default to null] |

### Return type

[**List**](../Models/FileInformation.md)

### Authorization

[httpAuth1](../README.md#httpAuth1), [httpAuth](../README.md#httpAuth), [apiKeyAuth](../README.md#apiKeyAuth)

### HTTP request headers

- **Content-Type**: Not defined
- **Accept**: application/json, text/plain

<a name="updateFileInformation"></a>
# **updateFileInformation**
> UpdateResponse updateFileInformation(bucketName, fileId, UpdateFileInformationRequest)

Update FileInformation in Bucket

    Replace MetaData and potential update FileName

### Parameters

|Name | Type | Description  | Notes |
|------------- | ------------- | ------------- | -------------|
| **bucketName** | **String**| The name of your MongoDb Collection | [default to null] |
| **fileId** | **String**| fileId to update | [default to null] |
| **UpdateFileInformationRequest** | [**UpdateFileInformationRequest**](../Models/UpdateFileInformationRequest.md)|  | |

### Return type

[**UpdateResponse**](../Models/UpdateResponse.md)

### Authorization

[httpAuth1](../README.md#httpAuth1), [httpAuth](../README.md#httpAuth), [apiKeyAuth](../README.md#apiKeyAuth)

### HTTP request headers

- **Content-Type**: application/json
- **Accept**: application/json, text/plain

<a name="createFileLink"></a>
# **createFileLink**
> FileLink createFileLink(bucketName, fileId, FileLinkRequest)

Signed link to a file

    A link that downloads this file without a login until it expires. Whoever has the link can download the file.

### Parameters

|Name | Type | Description  | Notes |
|------------- | ------------- | ------------- | -------------|
| **bucketName** | **String**| The name of your Bucket | [path] |
| **fileId** | **String**| Id of the file | [path] |
| **FileLinkRequest** | [**FileLinkRequest**](../Models/FileLinkRequest.md)| Optional lifetime, at most `FILE_LINK_MAX_DURATION` | [body] |

### Return type

[**FileLink**](../Models/FileLink.md)

### Authorization

[httpAuth1](../README.md#httpAuth1), [httpAuth](../README.md#httpAuth), [apiKeyAuth](../README.md#apiKeyAuth)

### HTTP request headers

- **Content-Type**: application/json
- **Accept**: application/json


<a name="revokeFileLinks"></a>
# **revokeFileLinks**
> JsonValue_Boolean revokeFileLinks(bucketName)

Revoke all links

    End all signed links to the files of the bucket, needs the administrate right

### Parameters

|Name | Type | Description  | Notes |
|------------- | ------------- | ------------- | -------------|
| **bucketName** | **String**| The name of your Bucket | [path] |

### Return type

[**JsonValue_Boolean**](../Models/JsonValue_Boolean.md)

### Authorization

[httpAuth1](../README.md#httpAuth1), [httpAuth](../README.md#httpAuth), [apiKeyAuth](../README.md#apiKeyAuth)

### HTTP request headers

- **Content-Type**: Not defined
- **Accept**: application/json


<a name="getSignedFile"></a>
# **getSignedFile**
> File getSignedFile(token, Range, If-Range, If-None-Match, wait)

File of a signed link

    Download the file of a signed link, or a part of it. `403` for a changed or revoked link, `410` for an expired one.

### Parameters

|Name | Type | Description  | Notes |
|------------- | ------------- | ------------- | -------------|
| **token** | **String**| Token of the link | [path] |
| **Range** | **String**| Only a part of the file, like `bytes=0-1023` | [header] |
| **If-Range** | **String**| Use `Range` only if the file still has this ETag | [header] |
| **If-None-Match** | **String**| No content if the file still has this ETag | [header] |
| **wait** | **Boolean**| Wait longer if the server has no memory for a further transfer, then `503` | [query, default to false] |

### Return type

**File**

### Authorization

No authorization required

### HTTP request headers

- **Content-Type**: Not defined
- **Accept**: application/octet-stream

