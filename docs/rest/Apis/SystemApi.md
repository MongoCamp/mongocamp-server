# SystemApi

All URIs are relative to *http://localhost*

| Method | HTTP request | Description |
|------------- | ------------- | -------------|
| [**viewCluster**](SystemApi.md#viewcluster) | **GET** /system/cluster | Cluster Information |
| [**systemInfo**](SystemApi.md#systeminfo) | **GET** /system/info | System Information |
| [**systemStats**](SystemApi.md#systemstats) | **GET** /system/stats | System Statistics |
| [**systemCapabilities**](SystemApi.md#systemcapabilities) | **GET** /system/capabilities | System Capabilities |


<a name="viewCluster"></a>
# **viewCluster**
> ClusterInformation viewCluster()

Cluster Information

    Information about the cluster of the MongoCamp servers, administrators only

### Parameters
This endpoint does not need any parameter.

### Return type

[**ClusterInformation**](../Models/ClusterInformation.md)

### Authorization

[httpAuth1](../README.md#httpAuth1), [httpAuth](../README.md#httpAuth), [apiKeyAuth](../README.md#apiKeyAuth)

### HTTP request headers

- **Content-Type**: Not defined
- **Accept**: application/json


<a name="systemInfo"></a>
# **systemInfo**
> SystemInfo systemInfo()

System Information

    Version of the MongoDB server, administrators only

### Parameters
This endpoint does not need any parameter.

### Return type

[**SystemInfo**](../Models/SystemInfo.md)

### Authorization

[httpAuth1](../README.md#httpAuth1), [httpAuth](../README.md#httpAuth), [apiKeyAuth](../README.md#apiKeyAuth)

### HTTP request headers

- **Content-Type**: Not defined
- **Accept**: application/json


<a name="systemStats"></a>
# **systemStats**
> SystemStats systemStats()

System Statistics

    Uptime, connections, operation counters and state of the replica set, administrators only. A database user without the role `clusterMonitor` gets `partial: true` and no uptime, connections and counters.

### Parameters
This endpoint does not need any parameter.

### Return type

[**SystemStats**](../Models/SystemStats.md)

### Authorization

[httpAuth1](../README.md#httpAuth1), [httpAuth](../README.md#httpAuth), [apiKeyAuth](../README.md#apiKeyAuth)

### HTTP request headers

- **Content-Type**: Not defined
- **Accept**: application/json


<a name="systemCapabilities"></a>
# **systemCapabilities**
> Capabilities systemCapabilities()

System Capabilities

    What this server can do, for every logged in user: features, major version of MongoDB, limits and denied operators

### Parameters
This endpoint does not need any parameter.

### Return type

[**Capabilities**](../Models/Capabilities.md)

### Authorization

[httpAuth1](../README.md#httpAuth1), [httpAuth](../README.md#httpAuth), [apiKeyAuth](../README.md#apiKeyAuth)

### HTTP request headers

- **Content-Type**: Not defined
- **Accept**: application/json

