# InformationApi

All URIs are relative to *http://localhost*

| Method | HTTP request | Description |
|------------- | ------------- | -------------|
| [**version**](InformationApi.md#version) | **GET** /version | Version Information |
| [**health**](InformationApi.md#health) | **GET** /health | Health |
| [**ready**](InformationApi.md#ready) | **GET** /ready | Readiness |


<a name="version"></a>
# **version**
> Version version()

Version Information

    Version Info of the MongoCamp API

### Parameters
This endpoint does not need any parameter.

### Return type

[**Version**](../Models/Version.md)

### Authorization

No authorization required

### HTTP request headers

- **Content-Type**: Not defined
- **Accept**: application/json

<a name="health"></a>
# **health**
> JsonValue_String health()

Health

    The server answers requests, also if the database is not available

### Parameters
This endpoint does not need any parameter.

### Return type

[**JsonValue_String**](../Models/JsonValue_String.md)

### Authorization

No authorization required

### HTTP request headers

- **Content-Type**: Not defined
- **Accept**: application/json


<a name="ready"></a>
# **ready**
> JsonValue_String ready()

Readiness

    The server answers requests and reaches its database, `503` if not

### Parameters
This endpoint does not need any parameter.

### Return type

[**JsonValue_String**](../Models/JsonValue_String.md)

### Authorization

No authorization required

### HTTP request headers

- **Content-Type**: Not defined
- **Accept**: application/json

