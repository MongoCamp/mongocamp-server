# CollectionApi

All URIs are relative to *http://localhost*

| Method | HTTP request | Description |
|------------- | ------------- | -------------|
| [**aggregate**](CollectionApi.md#aggregate) | **POST** /mongodb/collections/{collectionName}/aggregate | Aggregate in Collection |
| [**clearCollection**](CollectionApi.md#clearCollection) | **DELETE** /mongodb/collections/{collectionName}/clear | Clear Collection |
| [**deleteCollection**](CollectionApi.md#deleteCollection) | **DELETE** /mongodb/collections/{collectionName} | Delete Collection |
| [**distinct**](CollectionApi.md#distinct) | **POST** /mongodb/collections/{collectionName}/distinct/{field} | Distinct in Collection |
| [**getCollectionFields**](CollectionApi.md#getCollectionFields) | **GET** /mongodb/collections/{collectionName}/fields | Collection Fields |
| [**getCollectionInformation**](CollectionApi.md#getCollectionInformation) | **GET** /mongodb/collections/{collectionName} | Collection Information |
| [**getJsonSchema**](CollectionApi.md#getJsonSchema) | **GET** /mongodb/collections/{collectionName}/schema | JSON Schema of a Collection |
| [**getSchemaAnalysis**](CollectionApi.md#getSchemaAnalysis) | **GET** /mongodb/collections/{collectionName}/schema/analysis | Schema Analysis of a Collection |
| [**listCollections**](CollectionApi.md#listCollections) | **GET** /mongodb/collections | List of Collections |
| [**listCollectionsByDatabase**](CollectionApi.md#listCollectionsByDatabase) | **GET** /mongodb/databases/{databaseName}/collections | List of Collections |
| [**listCollectionInformation**](CollectionApi.md#listcollectioninformation) | **GET** /mongodb/collections/info | Information of all Collections |
| [**createCollection**](CollectionApi.md#createcollection) | **PUT** /mongodb/collections/{collectionName} | Create Collection |
| [**getCollectionOptions**](CollectionApi.md#getcollectionoptions) | **GET** /mongodb/collections/{collectionName}/options | Collection Options |
| [**modifyCollectionOptions**](CollectionApi.md#modifycollectionoptions) | **PATCH** /mongodb/collections/{collectionName}/options | Change the Validation of a Collection |
| [**renameCollection**](CollectionApi.md#renamecollection) | **POST** /mongodb/collections/{collectionName}/rename | Rename Collection |
| [**copyCollection**](CollectionApi.md#copycollection) | **POST** /mongodb/collections/{collectionName}/copy | Copy Collection |
| [**getFieldDetails**](CollectionApi.md#getfielddetails) | **GET** /mongodb/collections/{collectionName}/fields/detail | Fields of a Collection with types |


<a name="aggregate"></a>
# **aggregate**
> List aggregate(collectionName, MongoAggregateRequest, rowsPerPage, page)

Aggregate in Collection

    Aggregate in a given Collection

### Parameters

|Name | Type | Description  | Notes |
|------------- | ------------- | ------------- | -------------|
| **collectionName** | **String**| The name of your MongoDb Collection | [default to null] |
| **MongoAggregateRequest** | [**MongoAggregateRequest**](../Models/MongoAggregateRequest.md)|  | |
| **rowsPerPage** | **Long**| Count elements per page | [optional] [default to null] |
| **page** | **Long**| Requested page of the ResultSets | [optional] [default to null] |

### Return type

[**List**](../Models/map.md)

### Authorization

[httpAuth1](../README.md#httpAuth1), [httpAuth](../README.md#httpAuth), [apiKeyAuth](../README.md#apiKeyAuth)

### HTTP request headers

- **Content-Type**: application/json
- **Accept**: application/json, text/plain

<a name="clearCollection"></a>
# **clearCollection**
> JsonValue_Boolean clearCollection(collectionName)

Clear Collection

    Delete all Document in Collection

### Parameters

|Name | Type | Description  | Notes |
|------------- | ------------- | ------------- | -------------|
| **collectionName** | **String**| The name of your MongoDb Collection | [default to null] |

### Return type

[**JsonValue_Boolean**](../Models/JsonValue_Boolean.md)

### Authorization

[httpAuth1](../README.md#httpAuth1), [httpAuth](../README.md#httpAuth), [apiKeyAuth](../README.md#apiKeyAuth)

### HTTP request headers

- **Content-Type**: Not defined
- **Accept**: application/json

<a name="deleteCollection"></a>
# **deleteCollection**
> JsonValue_Boolean deleteCollection(collectionName)

Delete Collection

    Delete a given Collection

### Parameters

|Name | Type | Description  | Notes |
|------------- | ------------- | ------------- | -------------|
| **collectionName** | **String**| The name of your MongoDb Collection | [default to null] |

### Return type

[**JsonValue_Boolean**](../Models/JsonValue_Boolean.md)

### Authorization

[httpAuth1](../README.md#httpAuth1), [httpAuth](../README.md#httpAuth), [apiKeyAuth](../README.md#apiKeyAuth)

### HTTP request headers

- **Content-Type**: Not defined
- **Accept**: application/json

<a name="distinct"></a>
# **distinct**
> List distinct(collectionName, field, rowsPerPage, page)

Distinct in Collection

    Distinct for Field in a given Collection

### Parameters

|Name | Type | Description  | Notes |
|------------- | ------------- | ------------- | -------------|
| **collectionName** | **String**| The name of your MongoDb Collection | [default to null] |
| **field** | **String**| The field for your distinct Request. | [default to null] |
| **rowsPerPage** | **Long**| Count elements per page | [optional] [default to null] |
| **page** | **Long**| Requested page of the ResultSets | [optional] [default to null] |

### Return type

**List**

### Authorization

[httpAuth1](../README.md#httpAuth1), [httpAuth](../README.md#httpAuth), [apiKeyAuth](../README.md#apiKeyAuth)

### HTTP request headers

- **Content-Type**: Not defined
- **Accept**: application/json, text/plain

<a name="getCollectionFields"></a>
# **getCollectionFields**
> List getCollectionFields(collectionName, sample size)

Collection Fields

    List the Fields in a given collection

### Parameters

|Name | Type | Description  | Notes |
|------------- | ------------- | ------------- | -------------|
| **collectionName** | **String**| The name of your MongoDb Collection | [default to null] |
| **sample size** | **Integer**| Use sample size greater 0 (e.g. 1000) for better performance on big collections | [optional] [default to null] |

### Return type

**List**

### Authorization

[httpAuth1](../README.md#httpAuth1), [httpAuth](../README.md#httpAuth), [apiKeyAuth](../README.md#apiKeyAuth)

### HTTP request headers

- **Content-Type**: Not defined
- **Accept**: application/json, text/plain

<a name="getCollectionInformation"></a>
# **getCollectionInformation**
> CollectionStatus getCollectionInformation(collectionName, includeDetails)

Collection Information

    All Information about a single Collection

### Parameters

|Name | Type | Description  | Notes |
|------------- | ------------- | ------------- | -------------|
| **collectionName** | **String**| The name of your MongoDb Collection | [default to null] |
| **includeDetails** | **Boolean**| Include all details for the Collection | [optional] [default to false] |

### Return type

[**CollectionStatus**](../Models/CollectionStatus.md)

### Authorization

[httpAuth1](../README.md#httpAuth1), [httpAuth](../README.md#httpAuth), [apiKeyAuth](../README.md#apiKeyAuth)

### HTTP request headers

- **Content-Type**: Not defined
- **Accept**: application/json, text/plain

<a name="getJsonSchema"></a>
# **getJsonSchema**
> JsonSchema getJsonSchema(collectionName, sampleSize, depth)

JSON Schema of a Collection

    JSON Schema of the documents in a given collection, detected from a sample

### Parameters

|Name | Type | Description  | Notes |
|------------- | ------------- | ------------- | -------------|
| **collectionName** | **String**| The name of your MongoDb Collection | [default to null] |
| **sampleSize** | **Integer**| Use sample size greater 0 (e.g. 5000) for better performance on big collections | [optional] [default to null] |
| **depth** | **Integer**| How deep should the objects extracted | [optional] [default to 3] |

### Return type

[**JsonSchema**](../Models/JsonSchema.md)

### Authorization

[httpAuth1](../README.md#httpAuth1), [httpAuth](../README.md#httpAuth), [apiKeyAuth](../README.md#apiKeyAuth)

### HTTP request headers

- **Content-Type**: Not defined
- **Accept**: application/json, text/plain

<a name="getSchemaAnalysis"></a>
# **getSchemaAnalysis**
> SchemaAnalysis getSchemaAnalysis(collectionName, sampleSize, depth)

Schema Analysis of a Collection

    Fields of the documents in a given collection with their types and how often they occur

### Parameters

|Name | Type | Description  | Notes |
|------------- | ------------- | ------------- | -------------|
| **collectionName** | **String**| The name of your MongoDb Collection | [default to null] |
| **sampleSize** | **Integer**| Use sample size greater 0 (e.g. 5000) for better performance on big collections | [optional] [default to null] |
| **depth** | **Integer**| How deep should the objects extracted | [optional] [default to 3] |

### Return type

[**SchemaAnalysis**](../Models/SchemaAnalysis.md)

### Authorization

[httpAuth1](../README.md#httpAuth1), [httpAuth](../README.md#httpAuth), [apiKeyAuth](../README.md#apiKeyAuth)

### HTTP request headers

- **Content-Type**: Not defined
- **Accept**: application/json, text/plain

<a name="listCollections"></a>
# **listCollections**
> List listCollections()

List of Collections

    List of all Collections of the default database

### Parameters
This endpoint does not need any parameter.

### Return type

**List**

### Authorization

[httpAuth1](../README.md#httpAuth1), [httpAuth](../README.md#httpAuth), [apiKeyAuth](../README.md#apiKeyAuth)

### HTTP request headers

- **Content-Type**: Not defined
- **Accept**: application/json

<a name="listCollectionsByDatabase"></a>
# **listCollectionsByDatabase**
> List listCollectionsByDatabase(databaseName)

List of Collections

    List of all Collections of the given database

### Parameters

|Name | Type | Description  | Notes |
|------------- | ------------- | ------------- | -------------|
| **databaseName** | **String**| Name of your Database | [default to null] |

### Return type

**List**

### Authorization

[httpAuth1](../README.md#httpAuth1), [httpAuth](../README.md#httpAuth), [apiKeyAuth](../README.md#apiKeyAuth)

### HTTP request headers

- **Content-Type**: Not defined
- **Accept**: application/json

<a name="listCollectionInformation"></a>
# **listCollectionInformation**
> List listCollectionInformation(name, database)

Information of all Collections

    Count, size and indices of all collections that the user may read

### Parameters

|Name | Type | Description  | Notes |
|------------- | ------------- | ------------- | -------------|
| **name** | **List** of **String**| Only these collections | [query] |
| **database** | **String**| Collections of this database, by default the default database | [query] |

### Return type

**List** of [**CollectionSummary**](../Models/CollectionSummary.md)

### Authorization

[httpAuth1](../README.md#httpAuth1), [httpAuth](../README.md#httpAuth), [apiKeyAuth](../README.md#apiKeyAuth)

### HTTP request headers

- **Content-Type**: Not defined
- **Accept**: application/json


<a name="createCollection"></a>
# **createCollection**
> CreateCollectionResponse createCollection(collectionName, CollectionOptions)

Create Collection

    Create a collection with options (capped, validator, collation). Needs the administrate grant. `409` if it exists.

### Parameters

|Name | Type | Description  | Notes |
|------------- | ------------- | ------------- | -------------|
| **collectionName** | **String**| The name of your MongoDb Collection | [path] |
| **CollectionOptions** | [**CollectionOptions**](../Models/CollectionOptions.md)| Optional options of the collection | [body] |

### Return type

[**CreateCollectionResponse**](../Models/CreateCollectionResponse.md)

### Authorization

[httpAuth1](../README.md#httpAuth1), [httpAuth](../README.md#httpAuth), [apiKeyAuth](../README.md#apiKeyAuth)

### HTTP request headers

- **Content-Type**: application/json
- **Accept**: application/json


<a name="getCollectionOptions"></a>
# **getCollectionOptions**
> CollectionOptions getCollectionOptions(collectionName)

Collection Options

    Capped, validator with level and action, collation. `404` if the collection does not exist.

### Parameters

|Name | Type | Description  | Notes |
|------------- | ------------- | ------------- | -------------|
| **collectionName** | **String**| The name of your MongoDb Collection | [path] |

### Return type

[**CollectionOptions**](../Models/CollectionOptions.md)

### Authorization

[httpAuth1](../README.md#httpAuth1), [httpAuth](../README.md#httpAuth), [apiKeyAuth](../README.md#apiKeyAuth)

### HTTP request headers

- **Content-Type**: Not defined
- **Accept**: application/json


<a name="modifyCollectionOptions"></a>
# **modifyCollectionOptions**
> CollectionOptions modifyCollectionOptions(collectionName, CollectionOptions)

Change the Validation of a Collection

    Change validator, `validationLevel` and `validationAction`. Capped and collation cannot be changed. Needs the administrate grant.

### Parameters

|Name | Type | Description  | Notes |
|------------- | ------------- | ------------- | -------------|
| **collectionName** | **String**| The name of your MongoDb Collection | [path] |
| **CollectionOptions** | [**CollectionOptions**](../Models/CollectionOptions.md)| The new validation | [body] |

### Return type

[**CollectionOptions**](../Models/CollectionOptions.md)

### Authorization

[httpAuth1](../README.md#httpAuth1), [httpAuth](../README.md#httpAuth), [apiKeyAuth](../README.md#apiKeyAuth)

### HTTP request headers

- **Content-Type**: application/json
- **Accept**: application/json


<a name="renameCollection"></a>
# **renameCollection**
> RenameResponse renameCollection(collectionName, RenameRequest)

Rename Collection

    Needs the administrate grant for the collection and the write grant for the target. `409` if the target exists, unless `dropTarget` is true and the user may administrate it.

### Parameters

|Name | Type | Description  | Notes |
|------------- | ------------- | ------------- | -------------|
| **collectionName** | **String**| The name of your MongoDb Collection | [path] |
| **RenameRequest** | [**RenameRequest**](../Models/RenameRequest.md)| Target name | [body] |

### Return type

[**RenameResponse**](../Models/RenameResponse.md)

### Authorization

[httpAuth1](../README.md#httpAuth1), [httpAuth](../README.md#httpAuth), [apiKeyAuth](../README.md#apiKeyAuth)

### HTTP request headers

- **Content-Type**: application/json
- **Accept**: application/json


<a name="copyCollection"></a>
# **copyCollection**
> CopyResponse copyCollection(collectionName, CopyRequest, filterCaseInsensitive)

Copy Collection

    Copy a collection, optionally filtered, with its indices. Needs the read grant for the collection and the write grant for the target. `409` if the target exists, unless `dropTarget` is true and the user may administrate it.

### Parameters

|Name | Type | Description  | Notes |
|------------- | ------------- | ------------- | -------------|
| **collectionName** | **String**| The name of your MongoDb Collection | [path] |
| **CopyRequest** | [**CopyRequest**](../Models/CopyRequest.md)| Target and filter | [body] |
| **filterCaseInsensitive** | **Boolean**| Wildcards and prefixes of the filter ignore the case | [query, default to false] |

### Return type

[**CopyResponse**](../Models/CopyResponse.md)

### Authorization

[httpAuth1](../README.md#httpAuth1), [httpAuth](../README.md#httpAuth), [apiKeyAuth](../README.md#apiKeyAuth)

### HTTP request headers

- **Content-Type**: application/json
- **Accept**: application/json


<a name="getFieldDetails"></a>
# **getFieldDetails**
> List getFieldDetails(collectionName, sampleSize, depth)

Fields of a Collection with types

    All fields as a flat list with their types and how often every type was found

### Parameters

|Name | Type | Description  | Notes |
|------------- | ------------- | ------------- | -------------|
| **collectionName** | **String**| The name of your MongoDb Collection | [path] |
| **sampleSize** | **Integer**| Number of analysed documents, 0 for all | [query, default to 1000] |
| **depth** | **Integer**| How deep objects are extracted, 8 at most | [query, default to 3] |

### Return type

**List** of [**FieldInfo**](../Models/FieldInfo.md)

### Authorization

[httpAuth1](../README.md#httpAuth1), [httpAuth](../README.md#httpAuth), [apiKeyAuth](../README.md#apiKeyAuth)

### HTTP request headers

- **Content-Type**: Not defined
- **Accept**: application/json

