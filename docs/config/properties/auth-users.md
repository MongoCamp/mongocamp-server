# Auth Users
The list of users to log in to your MongoCamp Server Instance, if you have configured as Static Login Handler.  

::: tip
This Configuration is only needed for `AUTH_HANDLER` is `static`.
:::

Type: List[String]

## Sample
Replace the placeholders. Every user needs an own password and an own API key, the `apiKey` can be left out.

```json
[
  "{\"userId\":\"admin\", \"password\":\"<admin password>\", \"apiKey\":\"<admin api key>\", \"roles\" : [\"admin\"]}",
  "{\"userId\":\"test\", \"password\":\"<test password>\", \"apiKey\":\"<test api key>\", \"roles\" : [\"test\"]}"
]
```

The roles are configured in [Auth Roles](auth-roles.md).
