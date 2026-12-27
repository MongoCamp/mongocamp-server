# DocumentApi

All URIs are relative to *http://localhost*

| Method | HTTP request | Description |
|------------- | ------------- | -------------|
| [**delete**](DocumentApi.md#delete) | **DELETE** /mongodb/collections/{collectionName}/documents/{documentId} | Delete Document from Collection |
| [**deleteMany**](DocumentApi.md#deleteMany) | **DELETE** /mongodb/collections/{collectionName}/documents/many/delete | Delete Many in Collection |
| [**find**](DocumentApi.md#find) | **POST** /mongodb/collections/{collectionName}/documents | Documents in Collection |
| [**getDocument**](DocumentApi.md#getDocument) | **GET** /mongodb/collections/{collectionName}/documents/{documentId} | Document from Collection |
| [**insert**](DocumentApi.md#insert) | **PUT** /mongodb/collections/{collectionName}/documents | Insert Document |
| [**insertMany**](DocumentApi.md#insertMany) | **PUT** /mongodb/collections/{collectionName}/documents/many/insert | Insert many Documents |
| [**listDocuments**](DocumentApi.md#listDocuments) | **GET** /mongodb/collections/{collectionName}/documents | Documents in Collection |
| [**update**](DocumentApi.md#update) | **PATCH** /mongodb/collections/{collectionName}/documents/{documentId} | Update Document in Collection |
| [**updateDocumentPartial**](DocumentApi.md#updateDocumentPartial) | **PATCH** /mongodb/collections/{collectionName}/documents/{documentId}/partial | Update Document Parts in Collection |
| [**updateMany**](DocumentApi.md#updateMany) | **PATCH** /mongodb/collections/{collectionName}/documents/many/update | Update many in Collection |
| [**searchDocuments**](DocumentApi.md#searchdocuments) | **POST** /mongodb/collections/{collectionName}/documents/search | Search Documents in Collection |
| [**countDocuments**](DocumentApi.md#countdocuments) | **GET** /mongodb/collections/{collectionName}/documents/count | Count Documents in Collection |
| [**exportDocuments**](DocumentApi.md#exportdocuments) | **GET** /mongodb/collections/{collectionName}/documents/export | Export Documents of a Collection |
| [**importDocuments**](DocumentApi.md#importdocuments) | **POST** /mongodb/collections/{collectionName}/documents/import | Import Documents into a Collection |


<a name="delete"></a>
# **delete**
> DeleteResponse delete(collectionName, documentId)

Delete Document from Collection

    Delete one Document from given Collection

### Parameters

|Name | Type | Description  | Notes |
|------------- | ------------- | ------------- | -------------|
| **collectionName** | **String**| The name of your MongoDb Collection | [default to null] |
| **documentId** | **String**| DocumentId to delete | [default to null] |

### Return type

[**DeleteResponse**](../Models/DeleteResponse.md)

### Authorization

[httpAuth1](../README.md#httpAuth1), [httpAuth](../README.md#httpAuth), [apiKeyAuth](../README.md#apiKeyAuth)

### HTTP request headers

- **Content-Type**: Not defined
- **Accept**: application/json

<a name="deleteMany"></a>
# **deleteMany**
> DeleteResponse deleteMany(collectionName, request\_body)

Delete Many in Collection

    Delete many Document in given Collection

### Parameters

|Name | Type | Description  | Notes |
|------------- | ------------- | ------------- | -------------|
| **collectionName** | **String**| The name of your MongoDb Collection | [default to null] |
| **request\_body** | [**Map**](../Models/string.md)|  | |

### Return type

[**DeleteResponse**](../Models/DeleteResponse.md)

### Authorization

[httpAuth1](../README.md#httpAuth1), [httpAuth](../README.md#httpAuth), [apiKeyAuth](../README.md#apiKeyAuth)

### HTTP request headers

- **Content-Type**: application/json
- **Accept**: application/json, text/plain

<a name="find"></a>
# **find**
> List find(collectionName, MongoFindRequest, rowsPerPage, page)

Documents in Collection

    Alternative to GET Route for more complex queries and URL max. Length

### Parameters

|Name | Type | Description  | Notes |
|------------- | ------------- | ------------- | -------------|
| **collectionName** | **String**| The name of your MongoDb Collection | [default to null] |
| **MongoFindRequest** | [**MongoFindRequest**](../Models/MongoFindRequest.md)|  | |
| **rowsPerPage** | **Long**| Count elements per page | [optional] [default to null] |
| **page** | **Long**| Requested page of the ResultSets | [optional] [default to null] |

### Return type

[**List**](../Models/map.md)

### Authorization

[httpAuth1](../README.md#httpAuth1), [httpAuth](../README.md#httpAuth), [apiKeyAuth](../README.md#apiKeyAuth)

### HTTP request headers

- **Content-Type**: application/json
- **Accept**: application/json, text/plain

<a name="getDocument"></a>
# **getDocument**
> Map getDocument(collectionName, documentId)

Document from Collection

    Get one Document from given Collection

### Parameters

|Name | Type | Description  | Notes |
|------------- | ------------- | ------------- | -------------|
| **collectionName** | **String**| The name of your MongoDb Collection | [default to null] |
| **documentId** | **String**| DocumentId to read | [default to null] |

### Return type

**Map**

### Authorization

[httpAuth1](../README.md#httpAuth1), [httpAuth](../README.md#httpAuth), [apiKeyAuth](../README.md#apiKeyAuth)

### HTTP request headers

- **Content-Type**: Not defined
- **Accept**: application/json

<a name="insert"></a>
# **insert**
> InsertResponse insert(collectionName, request\_body)

Insert Document

    Insert one Document in given Collection

### Parameters

|Name | Type | Description  | Notes |
|------------- | ------------- | ------------- | -------------|
| **collectionName** | **String**| The name of your MongoDb Collection | [default to null] |
| **request\_body** | [**Map**](../Models/string.md)| JSON Representation for your Document. | |

### Return type

[**InsertResponse**](../Models/InsertResponse.md)

### Authorization

[httpAuth1](../README.md#httpAuth1), [httpAuth](../README.md#httpAuth), [apiKeyAuth](../README.md#apiKeyAuth)

### HTTP request headers

- **Content-Type**: application/json
- **Accept**: application/json, text/plain

<a name="insertMany"></a>
# **insertMany**
> InsertResponse insertMany(collectionName, request\_body)

Insert many Documents

    Insert many documents in given Collection

### Parameters

|Name | Type | Description  | Notes |
|------------- | ------------- | ------------- | -------------|
| **collectionName** | **String**| The name of your MongoDb Collection | [default to null] |
| **request\_body** | [**List**](../Models/map.md)|  | [optional] |

### Return type

[**InsertResponse**](../Models/InsertResponse.md)

### Authorization

[httpAuth1](../README.md#httpAuth1), [httpAuth](../README.md#httpAuth), [apiKeyAuth](../README.md#apiKeyAuth)

### HTTP request headers

- **Content-Type**: application/json
- **Accept**: application/json, text/plain

<a name="listDocuments"></a>
# **listDocuments**
> List listDocuments(collectionName, filter, sort, projection, rowsPerPage, page)

Documents in Collection

    Get Documents paginated from given Collection

### Parameters

|Name | Type | Description  | Notes |
|------------- | ------------- | ------------- | -------------|
| **collectionName** | **String**| The name of your MongoDb Collection | [default to null] |
| **filter** | **String**| MongoDB Filter Query by Default all filter | [optional] [default to null] |
| **sort** | **String**| MongoDB sorting | [optional] [default to null] |
| **projection** | **String**| MongoDB projection | [optional] [default to null] |
| **rowsPerPage** | **Long**| Count elements per page | [optional] [default to null] |
| **page** | **Long**| Requested page of the ResultSets | [optional] [default to null] |

### Return type

[**List**](../Models/map.md)

### Authorization

[httpAuth1](../README.md#httpAuth1), [httpAuth](../README.md#httpAuth), [apiKeyAuth](../README.md#apiKeyAuth)

### HTTP request headers

- **Content-Type**: Not defined
- **Accept**: application/json, text/plain

<a name="update"></a>
# **update**
> UpdateResponse update(collectionName, documentId, request\_body)

Update Document in Collection

    &#39;Replace&#39; one Document with the new document from Request in Collection

### Parameters

|Name | Type | Description  | Notes |
|------------- | ------------- | ------------- | -------------|
| **collectionName** | **String**| The name of your MongoDb Collection | [default to null] |
| **documentId** | **String**| DocumentId to update | [default to null] |
| **request\_body** | [**Map**](../Models/string.md)|  | |

### Return type

[**UpdateResponse**](../Models/UpdateResponse.md)

### Authorization

[httpAuth1](../README.md#httpAuth1), [httpAuth](../README.md#httpAuth), [apiKeyAuth](../README.md#apiKeyAuth)

### HTTP request headers

- **Content-Type**: application/json
- **Accept**: application/json, text/plain

<a name="updateDocumentPartial"></a>
# **updateDocumentPartial**
> UpdateResponse updateDocumentPartial(collectionName, documentId, request\_body)

Update Document Parts in Collection

    Update the document Parts with the values from the Request

### Parameters

|Name | Type | Description  | Notes |
|------------- | ------------- | ------------- | -------------|
| **collectionName** | **String**| The name of your MongoDb Collection | [default to null] |
| **documentId** | **String**| DocumentId to update | [default to null] |
| **request\_body** | [**Map**](../Models/string.md)|  | |

### Return type

[**UpdateResponse**](../Models/UpdateResponse.md)

### Authorization

[httpAuth1](../README.md#httpAuth1), [httpAuth](../README.md#httpAuth), [apiKeyAuth](../README.md#apiKeyAuth)

### HTTP request headers

- **Content-Type**: application/json
- **Accept**: application/json, text/plain

<a name="updateMany"></a>
# **updateMany**
> UpdateResponse updateMany(collectionName, UpdateRequest)

Update many in Collection

    Update many Document in given Collection

### Parameters

|Name | Type | Description  | Notes |
|------------- | ------------- | ------------- | -------------|
| **collectionName** | **String**| The name of your MongoDb Collection | [default to null] |
| **UpdateRequest** | [**UpdateRequest**](../Models/UpdateRequest.md)|  | |

### Return type

[**UpdateResponse**](../Models/UpdateResponse.md)

### Authorization

[httpAuth1](../README.md#httpAuth1), [httpAuth](../README.md#httpAuth), [apiKeyAuth](../README.md#apiKeyAuth)

### HTTP request headers

- **Content-Type**: application/json
- **Accept**: application/json, text/plain

<a name="searchDocuments"></a>
# **searchDocuments**
> List searchDocuments(collectionName, SearchRequest, filterCaseInsensitive, rowsPerPage, page, count, after, extendedJson)

Search Documents in Collection

    The list of documents with filter, sort and projection in the body, for filters that are too long for the URL. The filter is a Lucene query.

### Parameters

|Name | Type | Description  | Notes |
|------------- | ------------- | ------------- | -------------|
| **collectionName** | **String**| The name of your MongoDb Collection | [path] |
| **SearchRequest** | [**SearchRequest**](../Models/SearchRequest.md)| Filter, sort and projection | [body] |
| **filterCaseInsensitive** | **Boolean**| Wildcards and prefixes of the filter ignore the case | [query, default to false] |
| **rowsPerPage** | **Long**| Count elements per page | [query] |
| **page** | **Long**| Requested page | [query] |
| **count** | **String**| `exact` (default) or `none`. With `none` the headers with the number of elements and pages are missing | [query] |
| **after** | **String**| Cursor: empty for the first page, then the value of the header for the next page. Not together with `page` | [query] |
| **extendedJson** | **String**| relaxed (default), canonical or plain | [query] |

### Return type

**List** of **Map**

### Authorization

[httpAuth1](../README.md#httpAuth1), [httpAuth](../README.md#httpAuth), [apiKeyAuth](../README.md#apiKeyAuth)

### HTTP request headers

- **Content-Type**: application/json
- **Accept**: application/json


<a name="countDocuments"></a>
# **countDocuments**
> CountResponse countDocuments(collectionName, filter, filterCaseInsensitive)

Count Documents in Collection

    Count the documents that match the filter without loading them

### Parameters

|Name | Type | Description  | Notes |
|------------- | ------------- | ------------- | -------------|
| **collectionName** | **String**| The name of your MongoDb Collection | [path] |
| **filter** | **String**| Lucene filter, by default all documents | [query] |
| **filterCaseInsensitive** | **Boolean**| Wildcards and prefixes of the filter ignore the case | [query, default to false] |

### Return type

[**CountResponse**](../Models/CountResponse.md)

### Authorization

[httpAuth1](../README.md#httpAuth1), [httpAuth](../README.md#httpAuth), [apiKeyAuth](../README.md#apiKeyAuth)

### HTTP request headers

- **Content-Type**: Not defined
- **Accept**: application/json


<a name="exportDocuments"></a>
# **exportDocuments**
> String exportDocuments(collectionName, format, filter, filterCaseInsensitive, sort, projection, limit, extendedJson, escapeFormulas, wait)

Export Documents of a Collection

    Download the documents as a stream. The status is `200` also if the stream fails later.

### Parameters

|Name | Type | Description  | Notes |
|------------- | ------------- | ------------- | -------------|
| **collectionName** | **String**| The name of your MongoDb Collection | [path] |
| **format** | **String**| `ndjson`, `json` or `csv` | [query, default to ndjson] |
| **filter** | **String**| Lucene filter, by default all documents | [query] |
| **filterCaseInsensitive** | **Boolean**| Wildcards and prefixes of the filter ignore the case | [query, default to false] |
| **sort** | **List** of **String**| Sorting, a leading `-` sorts descending | [query] |
| **projection** | **List** of **String**| Fields to export, for csv the columns in this order | [query] |
| **limit** | **Integer**| Greatest number of documents | [query] |
| **extendedJson** | **String**| relaxed (default), canonical or plain | [query] |
| **escapeFormulas** | **Boolean**| csv only: prefix texts that a spreadsheet would run as a formula with an apostrophe | [query, default to true] |
| **wait** | **Boolean**| Wait longer if the server has no memory for a further transfer, then `503` | [query, default to false] |

### Return type

**String**

### Authorization

[httpAuth1](../README.md#httpAuth1), [httpAuth](../README.md#httpAuth), [apiKeyAuth](../README.md#apiKeyAuth)

### HTTP request headers

- **Content-Type**: Not defined
- **Accept**: text/plain


<a name="importDocuments"></a>
# **importDocuments**
> ImportResponse importDocuments(collectionName, body)

Import Documents into a Collection

    One JSON document per line (NDJSON). A failed line does not stop the others. The size of the body is limited by `IMPORT_MAX_BYTES` (`413` above).

### Parameters

|Name | Type | Description  | Notes |
|------------- | ------------- | ------------- | -------------|
| **collectionName** | **String**| The name of your MongoDb Collection | [path] |
| **body** | **String**| NDJSON documents | [body] |

### Return type

[**ImportResponse**](../Models/ImportResponse.md)

### Authorization

[httpAuth1](../README.md#httpAuth1), [httpAuth](../README.md#httpAuth), [apiKeyAuth](../README.md#apiKeyAuth)

### HTTP request headers

- **Content-Type**: text/plain
- **Accept**: application/json

