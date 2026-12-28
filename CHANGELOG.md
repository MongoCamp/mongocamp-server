## [v2.0.0] - 2026-12-28
### :boom: BREAKING CHANGES
- due to [`afdf922`](https://github.com/MongoCamp/mongocamp-server/commit/afdf9225008a8a03b65babab339b6b8ddf9f8c9b) - store passwords as scrypt hashes and api keys as hashes:

  PATCH /auth/profile/password and /auth/profile/apikey need currentPassword, an api key is only returned when it is generated, and older servers cannot check the new hashes.

- due to [`feca6a8`](https://github.com/MongoCamp/mongocamp-server/commit/feca6a859c0c67e839b108c1d20b404b712a21e8) - answer 404 for missing resources and 403 for missing grants:

  a collection, document, bucket, file, index, database, user,  
  role, job or configuration that does not exist is answered with 404 instead of  
  200. A configuration that cannot be changed at runtime is a 400. A missing  
  grant is answered with 403 instead of 401, a stored 401 that no update set is  
  replaced at the start. AUTH_GRANT_DENIED_STATUS=401 restores the old status.

- due to [`6985ed3`](https://github.com/MongoCamp/mongocamp-server/commit/6985ed3d52114cc34e17de8a8ee1bdaa8241f246) - return documents as relaxed Extended JSON by default:

  an ObjectId is {"$oid": ...}, a date {"$date": ...} and an  
  integer beyond 2^53 {"$numberLong": ...} in the answers of the document and  
  aggregation routes and in the ndjson and json export. extendedJson=plain  
  returns the format of 1.x, a csv export stays plain.

- due to [`f529ee7`](https://github.com/MongoCamp/mongocamp-server/commit/f529ee7b5f2f46c4c91bed9973de31f809207047) - convert lucene filters like nuxt-mongocamp-server:

  wildcards are case-sensitive and dates without an offset are  
  read in UTC. The schema routes have the parameters depth and sampleSize, which  
  is 1000 by default.

- due to [`6031c38`](https://github.com/MongoCamp/mongocamp-server/commit/6031c380f63ac0127623fe5d75aa025afecb6d21) - run the server only on the JVM, with a start script and an AOT cache:

  run the server only on the JVM, with a start script and an AOT cache

- due to [`eac4d65`](https://github.com/MongoCamp/mongocamp-server/commit/eac4d659affda79f9ddaec11bd6b63800f8f32e6) - close the findings of the security review:

  close the findings of the security review

- due to [`65b4752`](https://github.com/MongoCamp/mongocamp-server/commit/65b475225a5f6d1079fcf6cc6d4be5f94794273f) - analyse the schema of a collection with the mongodb-driver instead of own code:

  analyse the schema of a collection with the mongodb-driver instead of own code

- due to [`7230425`](https://github.com/MongoCamp/mongocamp-server/commit/72304258f879df5a4b9f14f16da9447108696dc4) - stricter names, passwords and sessions, exact ids, sorts and numbers, routes for health and readiness:

  stricter names, passwords and sessions, exact ids, sorts and numbers, routes for health and readiness

- due to [`6449404`](https://github.com/MongoCamp/mongocamp-server/commit/64494047a962169addab79d572d7666fc05e2820) - remove functions without a caller and branches that never run:

  remove functions without a caller and branches that never run


### :sparkles: New Features
- [`afdf922`](https://github.com/MongoCamp/mongocamp-server/commit/afdf9225008a8a03b65babab339b6b8ddf9f8c9b) - **auth**: store passwords as scrypt hashes and api keys as hashes
- [`7809354`](https://github.com/MongoCamp/mongocamp-server/commit/78093549fcddbe221e3662d26a6ad75fa6781827) - **auth**: limit failed logins per user and address
- [`23af11a`](https://github.com/MongoCamp/mongocamp-server/commit/23af11ab911b232f82cca099c9967084bee885ca) - **auth**: read the client address behind a number of trusted proxies
- [`feca6a8`](https://github.com/MongoCamp/mongocamp-server/commit/feca6a859c0c67e839b108c1d20b404b712a21e8) - answer 404 for missing resources and 403 for missing grants
- [`6985ed3`](https://github.com/MongoCamp/mongocamp-server/commit/6985ed3d52114cc34e17de8a8ee1bdaa8241f246) - return documents as relaxed Extended JSON by default
- [`4086bd5`](https://github.com/MongoCamp/mongocamp-server/commit/4086bd53686acabc19fb05174033ccfadb76d5fe) - **jobs**: accept cron expressions in the format of nuxt-mongocamp-server
- [`f529ee7`](https://github.com/MongoCamp/mongocamp-server/commit/f529ee7b5f2f46c4c91bed9973de31f809207047) - **filter**: convert lucene filters like nuxt-mongocamp-server
- [`c5d7e58`](https://github.com/MongoCamp/mongocamp-server/commit/c5d7e58547b752224e35daeb7c5201049ff9165f) - **auth**: limit the tokens of a user and count failed logins across instances
- [`72c6289`](https://github.com/MongoCamp/mongocamp-server/commit/72c628933155d998e92834c523c5636e85387470) - **auth**: revalidate tokens, refuse disabled users and answer 404 for unknown routes
- [`bc38eac`](https://github.com/MongoCamp/mongocamp-server/commit/bc38eaca46a0d70b3c1845354950f32a86f4c47a) - accept uploads to a bucket up to FILE_UPLOAD_MAX_BYTES (4 GiB)
- [`d936f15`](https://github.com/MongoCamp/mongocamp-server/commit/d936f15043e29dc1edaf940f5edc6671fb4c11a8) - publish all former documents of update and delete many
- [`dd080a3`](https://github.com/MongoCamp/mongocamp-server/commit/dd080a3702108168f7dc00335527d9d3defd4069) - configurable operators in filters and time limits for reads
- [`343f0a2`](https://github.com/MongoCamp/mongocamp-server/commit/343f0a26bbc75aaa9bef24d5ec6aebf6a35fea0c) - finish running requests and downloads before the server stops
- [`7b3851a`](https://github.com/MongoCamp/mongocamp-server/commit/7b3851a4905f0d72ebad288976d3e2f4f6a6940c) - request a restart of the server with an exit code
- [`6031c38`](https://github.com/MongoCamp/mongocamp-server/commit/6031c380f63ac0127623fe5d75aa025afecb6d21) - run the server only on the JVM, with a start script and an AOT cache
- [`1327c14`](https://github.com/MongoCamp/mongocamp-server/commit/1327c14a7745828986677559750fd1f935b33723) - size the heap by the memory limit of the container without a fixed cap
- [`c61324d`](https://github.com/MongoCamp/mongocamp-server/commit/c61324d6f1bf04ebb590df1ca908d750fbfb40ca) - limit logins per address and user, end sessions and keep the last admin
- [`7d53e43`](https://github.com/MongoCamp/mongocamp-server/commit/7d53e435a173b338bd6415c2dea95e0eb3719096) - calculate the heap from the limit and the need of the server besides it
- [`7230425`](https://github.com/MongoCamp/mongocamp-server/commit/72304258f879df5a4b9f14f16da9447108696dc4) - stricter names, passwords and sessions, exact ids, sorts and numbers, routes for health and readiness
- [`a4f3e7c`](https://github.com/MongoCamp/mongocamp-server/commit/a4f3e7cdc9bce59f24ed7cfcd6d78b1c4c4a8a90) - send parts of a file (Range) and answer a known file without content (ETag)
- [`e9979c0`](https://github.com/MongoCamp/mongocamp-server/commit/e9979c0cd5317b55051a1c24671753a541cb6b78) - pages behind a cursor, signed links to files and a faster overview of the collections
- [`6fbe275`](https://github.com/MongoCamp/mongocamp-server/commit/6fbe27595a5c55aeadf7822b970688d60532f2df) - plugin that stores files in S3
- [`e521fee`](https://github.com/MongoCamp/mongocamp-server/commit/e521feec6da143780a382ea364199174d92a3698) - failures of jobs, locks, events and the database are counted and shown as metrics
- [`ad1e4a3`](https://github.com/MongoCamp/mongocamp-server/commit/ad1e4a300659c09d124dd5269832f11e0513e9a0) - uploads and downloads of files wait for memory instead of filling it
- [`142af5d`](https://github.com/MongoCamp/mongocamp-server/commit/142af5de4ff1414e27c35896cd45b4cd8287d5d4) - memory for transfers from the limit of the container, metrics and docs
- [`98748fa`](https://github.com/MongoCamp/mongocamp-server/commit/98748fa00bae82badfacccc1906f3fe58f1d5646) - large JSON bodies, pages and aggregations wait for memory
- [`9f370a9`](https://github.com/MongoCamp/mongocamp-server/commit/9f370a98352012ec806e076afa281d9bd5d5c3c4) - CONNECTION_URI for TLS and replica sets, PLUGINS_PUBLIC_REPOSITORIES, a wrong boolean stops the start

### :bug: Bug Fixes
- [`d61fecf`](https://github.com/MongoCamp/mongocamp-server/commit/d61fecff657fc7cfb189a818ed03f9f7384c918d) - **jobs**: run scheduled jobs only once in a cluster
- [`1f05943`](https://github.com/MongoCamp/mongocamp-server/commit/1f059430aafc6ab2a1e6084fba790da12c71584b) - **native**: start the native image with the updated dependencies
- [`213c221`](https://github.com/MongoCamp/mongocamp-server/commit/213c221f9c1fb95d11869edeaf1303084fcbfa4a) - **auth**: do not answer password hashes and api keys of the users collection
- [`9b8324c`](https://github.com/MongoCamp/mongocamp-server/commit/9b8324c8d3f75c71fc6eba7715a920774f0dc019) - **config**: mask secret values and refuse values of the wrong type
- [`8a3f976`](https://github.com/MongoCamp/mongocamp-server/commit/8a3f9765a7e9bd96bade49326b04db1cb4bc856d) - answer 400 for invalid file ids and index durations
- [`ebb4fb2`](https://github.com/MongoCamp/mongocamp-server/commit/ebb4fb2f8b63bbaef0b74e255d3d5fa10162705c) - **config**: do not answer the values of the configuration collection in the document routes
- [`8fbca49`](https://github.com/MongoCamp/mongocamp-server/commit/8fbca4926e043c899ff7ab5b3524d9f069e9fa00) - **auth**: answer the field disabled only for a disabled user
- [`bb3a227`](https://github.com/MongoCamp/mongocamp-server/commit/bb3a227653d2bd74096be3704cf0ca7ea5efdf15) - limit what a single request can use of the memory of the server
- [`e2aa614`](https://github.com/MongoCamp/mongocamp-server/commit/e2aa614c2799d8838c4c5e37a7cf71476c926851) - use fewer connections, queries and files, and end the server cleanly
- [`e4c1519`](https://github.com/MongoCamp/mongocamp-server/commit/e4c1519060601722d3aab8cde5705d0cfc063f64) - limit the work of logins, plugin downloads and lists
- [`3d0abab`](https://github.com/MongoCamp/mongocamp-server/commit/3d0ababbeb2c1e27cf5c00e49476593fff53b6bb) - keep secrets out of events and clean up small findings
- [`4cdca27`](https://github.com/MongoCamp/mongocamp-server/commit/4cdca27f8ab8d4d84ccaf3ae9ef98211bdd38061) - **native**: register the class of the limited token cache
- [`8ac1a2c`](https://github.com/MongoCamp/mongocamp-server/commit/8ac1a2cbb6e6f3a0cf8ae0c0e5ab3ac8ca2573df) - **native**: publish update events with decimal numbers
- [`8dc63ab`](https://github.com/MongoCamp/mongocamp-server/commit/8dc63abc6fed8d39a2e9fa63d8d9bfe9911a2b11) - do not repeat the download of a module that no repository has
- [`f4e1465`](https://github.com/MongoCamp/mongocamp-server/commit/f4e1465010437472a5ca6024dafe002688f6be0e) - logins at the same time do not get past the limit
- [`cfb0733`](https://github.com/MongoCamp/mongocamp-server/commit/cfb0733cc0fcf6ff9abfcb8abf64f3babf44c7e1) - start with foreign plugin folders and own heap options, end without memory
- [`eac4d65`](https://github.com/MongoCamp/mongocamp-server/commit/eac4d659affda79f9ddaec11bd6b63800f8f32e6) - close the findings of the security review
- [`6cfb4e5`](https://github.com/MongoCamp/mongocamp-server/commit/6cfb4e52cd5fc458b7092c20986d740bd663cf04) - close further ways to secret fields and server collections
- [`7017f10`](https://github.com/MongoCamp/mongocamp-server/commit/7017f10dd594fe380e0ca4aed8706f117460e789) - end the process if the server cannot start, tell why a job is not scheduled
- [`e10eaf8`](https://github.com/MongoCamp/mongocamp-server/commit/e10eaf80274b6c646651f4b0ced7ba9da4de3988) - a wrong variable stops the start with an exit code
- [`b52326d`](https://github.com/MongoCamp/mongocamp-server/commit/b52326dd473c16a1cef7bb62f76f8c96ac824c18) - encrypt the events between instances and read no foreign java objects
- [`4b06e94`](https://github.com/MongoCamp/mongocamp-server/commit/4b06e945ff0b849c3cb5bc51d20eb03c74567428) - check plugin sources, bucket rights and pipeline targets, and log less
- [`763ac8a`](https://github.com/MongoCamp/mongocamp-server/commit/763ac8a9f9473084b2f8ef00ceb3a01287d890ea) - answer a single user with the static auth handler
- [`be74928`](https://github.com/MongoCamp/mongocamp-server/commit/be7492831c79d8cb313f27c89685cd303271c8d5) - read settings safely while a plugin registers one
- [`1d58908`](https://github.com/MongoCamp/mongocamp-server/commit/1d58908f3afa56d4b7622d9f478b00aa9bc32cd6) - move files of GridFS in small steps instead of holding them in the memory
- [`5df61ef`](https://github.com/MongoCamp/mongocamp-server/commit/5df61efe85e93276eccfb0afabbcc0b156095d87) - describe lists and fields with several types correctly in the json schema
- [`6beb21a`](https://github.com/MongoCamp/mongocamp-server/commit/6beb21aae29267747bf3f744ed81e4ddf606618c) - write uploads to the disk in steps so that they do not fill the memory of the container
- [`d5ab38c`](https://github.com/MongoCamp/mongocamp-server/commit/d5ab38ca61ac99fc74bd034b491d3b4c310b5ba9) - wait for the password of the admin before the training of the AOT cache
- [`d44e44d`](https://github.com/MongoCamp/mongocamp-server/commit/d44e44de7d0dce83c94060c5ac1939328e182cef) - limit the receive buffer of a connection, uploads ended a container with 512 MB
- [`f3b1758`](https://github.com/MongoCamp/mongocamp-server/commit/f3b17589cf19777ee0f2f7343a07f838e8b826b2) - read uploads in smaller parts, 50 at the same time filled the heap of a container with 512 MB
- [`88b4fa9`](https://github.com/MongoCamp/mongocamp-server/commit/88b4fa96a9d3e979b4d4f54c71d69e0002503efb) - leave more memory for the connections, 100 parallel uploads ended a container with 1 GB
- [`2f48660`](https://github.com/MongoCamp/mongocamp-server/commit/2f48660a1572bc89d99a665697c8ec4a266681f0) - all uploads together share what is not on the disk yet, 100 at the same time ended a container with 1 GB
- [`a2b7e6f`](https://github.com/MongoCamp/mongocamp-server/commit/a2b7e6f17671a387a239058ae67d552531272672) - logins at the same time do not get past the limits of a user, an address or several instances
- [`3bfe6cb`](https://github.com/MongoCamp/mongocamp-server/commit/3bfe6cb794e44426e39d5c7ebb3da87c6f1e1988) - no files stay in S3 after a failed delete or a deleted database
- [`c467d0e`](https://github.com/MongoCamp/mongocamp-server/commit/c467d0e43fefc53b0df51590ce009882d9edb5a7) - give the databases of 1.x the new default CORS headers
- [`10ed76e`](https://github.com/MongoCamp/mongocamp-server/commit/10ed76ee5cb600d75606d6f8884a3e505a675597) - a token that is ended while another request checks or refreshes it does not stay valid
- [`684ce4e`](https://github.com/MongoCamp/mongocamp-server/commit/684ce4ed745413862abb111c430d10fea35ce472) - a job that another instance took over during a standstill is not executed twice
- [`b0c9ba5`](https://github.com/MongoCamp/mongocamp-server/commit/b0c9ba5d7d13d798521e06019303dfc139627dae) - a job is executed again after the connection broke while its trigger was acquired
- [`f86547e`](https://github.com/MongoCamp/mongocamp-server/commit/f86547e3ca0f35c75d7bb35a4ab0b36439feb379) - a trigger is released too if only the answer to its acquisition got lost
- [`9298764`](https://github.com/MongoCamp/mongocamp-server/commit/9298764338334f6f6e3af6cbc7a6549b847bac67) - slow answers of S3 do not stop the running downloads
- [`f43b523`](https://github.com/MongoCamp/mongocamp-server/commit/f43b523c977c493c0945973355536e565e3a609d) - an ended connection gives its place back, small ranges and the queue count for the memory
- [`06913f2`](https://github.com/MongoCamp/mongocamp-server/commit/06913f2297c2272fa1e81a6641e9e19291eda854) - documents keep the order of their fields in responses and updates, property based tests of the converters
- [`2e5a251`](https://github.com/MongoCamp/mongocamp-server/commit/2e5a2514be8170cb9864517f67b392be2262a52f) - exports and updates of many large documents do not fill the memory
- [`82e9539`](https://github.com/MongoCamp/mongocamp-server/commit/82e95394cdbb2d36ff6de4e76af2087d55f10643) - a finished download is not kept in memory for 30 seconds
- [`62178bb`](https://github.com/MongoCamp/mongocamp-server/commit/62178bbe2aeed7a590cd65c88286effb96068142) - a job is executed again after its trigger could not read it from the database
- [`b08f84c`](https://github.com/MongoCamp/mongocamp-server/commit/b08f84c26cab3f38d139ec6176696867ce6e864b) - release the triggers once that a former version left as broken
- [`52fa9f6`](https://github.com/MongoCamp/mongocamp-server/commit/52fa9f60bb65ccc1c7e067bbd8786cda676e5689) - instances find each other with jgroups.tcpping.initial_hosts
- [`ca629df`](https://github.com/MongoCamp/mongocamp-server/commit/ca629dffa634e2c646bd96cde2afd42c0ed8d091) - the metrics plugin starts from the plugins directory
- [`02e0c5c`](https://github.com/MongoCamp/mongocamp-server/commit/02e0c5c95192ff0ddfb860661504099cff599dae) - protect the collections of the server, limit the schema analysis, log refused logins
- [`64968cf`](https://github.com/MongoCamp/mongocamp-server/commit/64968cfd64e77038f7d0b2417099bc9898b69e58) - defaults of the metrics plugin, remove all entries of a setting, no limit for lists in the memory
- [`ca23b2f`](https://github.com/MongoCamp/mongocamp-server/commit/ca23b2f06be23f9ca9b7548da3f8c07ce6eebaaf) - plugins find the configuration of their libraries, a failed start always ends the process
- [`911e94f`](https://github.com/MongoCamp/mongocamp-server/commit/911e94f7344aaada992a3471e8a384aae2dc3772) - a document inside of a value is answered with its fields
- [`d87616a`](https://github.com/MongoCamp/mongocamp-server/commit/d87616a042d20ad2059c2e42d5353063fa34bde8) - a refresh at the limit of tokens does not end the token that it replaces
- [`7454c31`](https://github.com/MongoCamp/mongocamp-server/commit/7454c3104b8b3039a0a0852bbcb86790b7c5c1b6) - stored optional settings and lists of durations are read correctly
- [`f51adb2`](https://github.com/MongoCamp/mongocamp-server/commit/f51adb2f08677a3616bd6ff598ad83826c75431d) - drop a request log entry that is too large instead of retrying its batch forever
- [`a684ada`](https://github.com/MongoCamp/mongocamp-server/commit/a684ada2f912fdbaf23608e317bf5c2950f0af22) - environment variables of optional settings are read like the inner type
- [`8bcc89f`](https://github.com/MongoCamp/mongocamp-server/commit/8bcc89f493812e20a9336a09343c79619e947e6e) - **auth**: a refresh of the oldest token at the limit does not end the token of another client
- [`943e2cd`](https://github.com/MongoCamp/mongocamp-server/commit/943e2cdd306149c7e50aac3566d71bcc030aa881) - **config**: an optional double with a whole number has its value
- [`21ddf1a`](https://github.com/MongoCamp/mongocamp-server/commit/21ddf1acb282d0838998968a6cf09382d9f88bb3) - **requestlogging**: a write that fails while the server ends is tried once more
- [`9f1cf6f`](https://github.com/MongoCamp/mongocamp-server/commit/9f1cf6f7e3c685deab4938e3227c96a9db2b675b) - **auth**: the token that a refresh replaces does not count for the limit of the tokens
- [`05edea5`](https://github.com/MongoCamp/mongocamp-server/commit/05edea5ccf2a8d1cfcc948f44a668b05459ca745) - **paging**: a list with after accepts only 1 and -1 as directions of the sort
- [`ee8810f`](https://github.com/MongoCamp/mongocamp-server/commit/ee8810f631ae1ff2fe4fca88a526a5aa39ab7047) - **config**: wrong values of optional settings and of the settings of the start are refused
- [`7e3659a`](https://github.com/MongoCamp/mongocamp-server/commit/7e3659a9a52dbf208cfb70ff94f825cfbd7a0417) - **test-server**: the tests connect to 127.0.0.1 when the server listens on all addresses
- [`c99e678`](https://github.com/MongoCamp/mongocamp-server/commit/c99e678a629adcd05c42ef181af034728628b806) - the events that already wait are handled before the server ends, the last requests were missing in the request log

### :zap: Performance Improvements
- [`e97568c`](https://github.com/MongoCamp/mongocamp-server/commit/e97568c85505c485cf50948b30f07eda17176733) - **config**: fill the cache of the configurations
- [`f1daa77`](https://github.com/MongoCamp/mongocamp-server/commit/f1daa770d4f1be14e114e6dc01096bc0ae95f75d) - **test**: scan the class path only for new class loaders
- [`ebcf39b`](https://github.com/MongoCamp/mongocamp-server/commit/ebcf39bb948529d5a6f1a160b9674498686cf4a8) - convert documents to Extended JSON without the text in between
- [`e824060`](https://github.com/MongoCamp/mongocamp-server/commit/e8240603bc281103f076183906d700f2f77d069a) - count and read a page at the same time
- [`ff70d52`](https://github.com/MongoCamp/mongocamp-server/commit/ff70d52c6ef4ddce41f8b5739e65dda61fe0680d) - a virtual thread for every request
- [`035141a`](https://github.com/MongoCamp/mongocamp-server/commit/035141aa653b2f36ea1cb56a5e7146201e172a75) - download files of GridFS without loading their information twice

### :recycle: Refactors
- [`e4e5d1b`](https://github.com/MongoCamp/mongocamp-server/commit/e4e5d1bbf608416f25359e9496d8d093e8167e16) - let the file plugin store a file with its information
- [`82c938a`](https://github.com/MongoCamp/mongocamp-server/commit/82c938ab36d1a97d2aaf372762da91acf17f745b) - share the authorization of collection and bucket routes
- [`5b00e54`](https://github.com/MongoCamp/mongocamp-server/commit/5b00e541b391fb48d1778def8628145ec6f259ea) - add EditableAuthHolder for the changes of users and roles
- [`fc6e9d2`](https://github.com/MongoCamp/mongocamp-server/commit/fc6e9d220cfaa3ba2e5cababc583b1215b0762d4) - split the admin routes into users and roles
- [`090ac69`](https://github.com/MongoCamp/mongocamp-server/commit/090ac6953bb6b5005f2686238458b2f400dfe2a4) - split the collection routes by topic
- [`f245ba3`](https://github.com/MongoCamp/mongocamp-server/commit/f245ba3a9333f21dc78493f181b01d67b61077c2) - split the schema service into pipeline, analysis and JSON schema
- [`6355fe2`](https://github.com/MongoCamp/mongocamp-server/commit/6355fe2482a829e14a8dff9b5725f29f9a0b9f72) - split configuration into registry, cache and type converter
- [`312a40f`](https://github.com/MongoCamp/mongocamp-server/commit/312a40f530d23739bb65c92d938223398613030a) - move server lifecycle and CORS preflight out of Server
- [`02c646b`](https://github.com/MongoCamp/mongocamp-server/commit/02c646b9b5506bb08599caa3c5c4c6bfcba962d2) - one helper for the answers of the routes
- [`fd6b11e`](https://github.com/MongoCamp/mongocamp-server/commit/fd6b11ee6e7985b800942bf395dbfd99c6cd8887) - move files of GridFS with the mongodb-driver instead of own code
- [`65b4752`](https://github.com/MongoCamp/mongocamp-server/commit/65b475225a5f6d1079fcf6cc6d4be5f94794273f) - analyse the schema of a collection with the mongodb-driver instead of own code
- [`655572b`](https://github.com/MongoCamp/mongocamp-server/commit/655572bbadbb48fd0713396b3282198010c4fd3a) - no compiler warnings, a new one stops the build
- [`1c07937`](https://github.com/MongoCamp/mongocamp-server/commit/1c079371ee128da51aea5412693e60cd5c67b532) - the error paths of the start and the shutdown can be tested
- [`6449404`](https://github.com/MongoCamp/mongocamp-server/commit/64494047a962169addab79d572d7666fc05e2820) - remove functions without a caller and branches that never run

### :white_check_mark: Tests
- [`0dbec5f`](https://github.com/MongoCamp/mongocamp-server/commit/0dbec5f87e226769f3673ad0a4b95379ca91db58) - run the tests against the native image
- [`712a650`](https://github.com/MongoCamp/mongocamp-server/commit/712a650b73ddd69147aeb3595bf2fca326d41669) - scan the class path only once and wait for the stored metrics
- [`cdd136e`](https://github.com/MongoCamp/mongocamp-server/commit/cdd136ec3c602367b98ba5a5436a815459244243) - export of all columns does not depend on a random sample
- [`63f447f`](https://github.com/MongoCamp/mongocamp-server/commit/63f447f2b1f022d47301c00c49c8af24d2629bcd) - count the failed logins of a test inside of one time window
- [`31d80fa`](https://github.com/MongoCamp/mongocamp-server/commit/31d80fa8c519038aa00588168524549211e8c99a) - do not delete the data of a MongoDB that is not for tests
- [`4fe7dec`](https://github.com/MongoCamp/mongocamp-server/commit/4fe7dec9cdd9565aae153be8b3fe756034402e30) - cover the lucene filters of the issues 69 and 70
- [`2d82162`](https://github.com/MongoCamp/mongocamp-server/commit/2d8216284731c1fa2d0ef45985f5bdaa9ca8322b) - a late error of Pekko or a repository without an answer does not break a run any more
- [`9386ac0`](https://github.com/MongoCamp/mongocamp-server/commit/9386ac00feb1120c68814dd1582f55e75a726357) - let the operating system pick the port of the test server
- [`6b63dbe`](https://github.com/MongoCamp/mongocamp-server/commit/6b63dbe6678421ae7b0dc607f22c54e92faec1d6) - check the update from 1.x and the restore of a backup in the CI
- [`2f4face`](https://github.com/MongoCamp/mongocamp-server/commit/2f4face51931cf388af18b7957fa6c7cd6e36a6f) - cover the limits of the login that mutations did not break
- [`eeafc47`](https://github.com/MongoCamp/mongocamp-server/commit/eeafc479a5279ca8d71f391d5bc03b26b7174968) - let the suites run more than once in a process
- [`e82dc31`](https://github.com/MongoCamp/mongocamp-server/commit/e82dc31dfa94babf147109310082379fb6b12a5a) - cover the gaps in the login and the permissions that mutations showed
- [`3eeac47`](https://github.com/MongoCamp/mongocamp-server/commit/3eeac47ace1b42ec149504b538d165ead8b05e0f) - a token that another instance ended is valid for the revalidation time at most
- [`d9a2c9b`](https://github.com/MongoCamp/mongocamp-server/commit/d9a2c9b307a6768f1f0b3c37a281c35e4c67a1ae) - the plugin test does not need a public repository
- [`aad566c`](https://github.com/MongoCamp/mongocamp-server/commit/aad566c983ea2a1c4ca4d60e9f2083c9edcb37d4) - close the gaps that the mutation test found in the login
- [`41cbe60`](https://github.com/MongoCamp/mongocamp-server/commit/41cbe60f548bb9eb198af5046bd383c7c55349aa) - number of settings, list of collections without the order of the suites
- [`1a6ac9d`](https://github.com/MongoCamp/mongocamp-server/commit/1a6ac9de1f02fc789109011d92a3830133417291) - the queries on the collections of the server use an index
- [`bcb8d9e`](https://github.com/MongoCamp/mongocamp-server/commit/bcb8d9ee67007c5d08a24e0966f0a32a1e983e4e) - suites do not depend on the login limits of the ones before
- [`528cb89`](https://github.com/MongoCamp/mongocamp-server/commit/528cb8991a18bdbd08e51ed35ef03f51e3cb4706) - every test has its own queue of events, script for mutation tests
- [`0ba7cdb`](https://github.com/MongoCamp/mongocamp-server/commit/0ba7cdb82eae2456217defbbd34059d68f9ffe33) - limits, conversions, grants and job locks that no test noticed, settings without the database are readable before the registration
- [`447a96f`](https://github.com/MongoCamp/mongocamp-server/commit/447a96fb450a1893a096d417b617a7e15cb30932) - header of a download, downloads that nobody reads and the memory for uploads
- [`2140af7`](https://github.com/MongoCamp/mongocamp-server/commit/2140af79ba0ffd918a9ee5cb4a6a53708b10b63e) - options of indexes and collections, ends of the values of the settings
- [`ecf7398`](https://github.com/MongoCamp/mongocamp-server/commit/ecf7398e727b871f98c68ce2a44845ae848ed7b0) - the lists of all collections do not depend on the order of the suites
- [`605e5db`](https://github.com/MongoCamp/mongocamp-server/commit/605e5dbc618b788f33be3b2cb688c58bd102af51) - redirects and logins of plugin downloads, login limits without former attempts
- [`636a364`](https://github.com/MongoCamp/mongocamp-server/commit/636a3648323482d87c21b494cbf78d0a71f2edd1) - the test server reads its settings again, whatever suite ran before
- [`389d803`](https://github.com/MongoCamp/mongocamp-server/commit/389d803923198ad9ba947523bc6ee639f9ae989f) - ends of exact numbers, nested JSON and dates
- [`61333b5`](https://github.com/MongoCamp/mongocamp-server/commit/61333b5ccc8313c8fb76e521bf6ce296157f8473) - a container that the tests started needs no check for foreign data
- [`5ea4d67`](https://github.com/MongoCamp/mongocamp-server/commit/5ea4d679496224327fe3e4d60290a8e5e7eca7ab) - no wrong failure if expired tokens are deleted, a listener with its own name
- [`119c76f`](https://github.com/MongoCamp/mongocamp-server/commit/119c76f9a71f6903022e3e54fbd7616738136465) - gaps in the request log and the S3 storage that the mutation tests found
- [`d9596a1`](https://github.com/MongoCamp/mongocamp-server/commit/d9596a1d2b7e4c31d0375782e2b296b58c0efb40) - the tests of the request log can run twice
- [`fee5b71`](https://github.com/MongoCamp/mongocamp-server/commit/fee5b713e8d957ad390719bd9d11cde15fe66f15) - limits of api keys, password hashes, logins, settings and pipelines that the mutation tests found
- [`2fd7958`](https://github.com/MongoCamp/mongocamp-server/commit/2fd795862672436046b862d0408f6a7dca5fa33a) - request memory and file transfers at their limits
- [`ce2d3cb`](https://github.com/MongoCamp/mongocamp-server/commit/ce2d3cbdba7afa00958cd786d35c18af8a9b546c) - limits of the pages
- [`d07725c`](https://github.com/MongoCamp/mongocamp-server/commit/d07725c98ae1451cae8644e867a138e2428a4bc5) - users in the request events
- [`d4472ff`](https://github.com/MongoCamp/mongocamp-server/commit/d4472ffe284a4cee25910b1ba4a72f775a9f1adc) - refused updates of file information
- [`08d75a7`](https://github.com/MongoCamp/mongocamp-server/commit/08d75a7a052574b32a424ac6f2acb9ebcad9aa58) - routes of the API documentation
- [`88f13e7`](https://github.com/MongoCamp/mongocamp-server/commit/88f13e7773431f2b7bd7e0c902b00abf4f1e9623) - names of the collections of the server
- [`e2f2ee3`](https://github.com/MongoCamp/mongocamp-server/commit/e2f2ee3155ec32d4364a8b256299e3ba70bd3520) - gaps in the configuration, plugin module, error and option services
- [`0d18cc6`](https://github.com/MongoCamp/mongocamp-server/commit/0d18cc6f5c7a5b832b706d8ad16cc7545f5ac4ee) - gaps in the index, import and export services
- [`d4f16b9`](https://github.com/MongoCamp/mongocamp-server/commit/d4f16b9c0b21de7c70d052917e0a7fb163aca77b) - remove a check of the collation that could not fail
- [`2ddbdb0`](https://github.com/MongoCamp/mongocamp-server/commit/2ddbdb0a4d4ce4824512313c91f44a53bbbb33d9) - authentication methods, cluster events, jobs, job locks and token cache
- [`4da91ac`](https://github.com/MongoCamp/mongocamp-server/commit/4da91ac1191aae364fa5bc0c145b9fe9a39ce7d2) - **s3**: end of a download, empty folder, empty prefix
- [`4475241`](https://github.com/MongoCamp/mongocamp-server/commit/44752419f6b54f7e49f31d242a8498fef16e0c7a) - format the new tests
- [`9b74b61`](https://github.com/MongoCamp/mongocamp-server/commit/9b74b61e455ec9037cf565f62510c14a137b4ace) - **requestlogging**: refused entries and an unchanged retention
- [`89f36a1`](https://github.com/MongoCamp/mongocamp-server/commit/89f36a152a323f642588122930f34c5a8bc813e1) - blank names, password events and unknown roles of the administration
- [`f80773c`](https://github.com/MongoCamp/mongocamp-server/commit/f80773cb3f6348503b4857e961aa50b6e2cd75f2) - bucket grants, empty buckets and file list parameters
- [`6d2affb`](https://github.com/MongoCamp/mongocamp-server/commit/6d2affbe1b82dcf89131bc201d5d628fcf06ec42) - options of bucket collections cannot be changed
- [`c5beb2c`](https://github.com/MongoCamp/mongocamp-server/commit/c5beb2cbeaa460819114c4cf0827245a6eacebe6) - details of a collection status only on request
- [`01c5652`](https://github.com/MongoCamp/mongocamp-server/commit/01c56521789860ecd428e83f5d5110d00be7c536) - update without a change names no document
- [`aae3093`](https://github.com/MongoCamp/mongocamp-server/commit/aae309377ad0f2734e9d6364db5c2d93f9aca207) - negative limit and csv export without columns
- [`9127543`](https://github.com/MongoCamp/mongocamp-server/commit/91275434235ea9ab7c7682156bc6891b3bede12d) - too long import line is a bad request
- [`4dfdebb`](https://github.com/MongoCamp/mongocamp-server/commit/4dfdebbf3fdee2fd42d6283bd68935e5939f1478) - dropped index is reported as dropped
- [`d36b7ed`](https://github.com/MongoCamp/mongocamp-server/commit/d36b7ed0367ad24aa91aeb769a6c482ee4be8c17) - cluster information
- [`f54043c`](https://github.com/MongoCamp/mongocamp-server/commit/f54043cfa5bd9851e7b1ddafdd8ccf91eb06a657) - batches, memory and size limit of the pages
- [`cd24fe8`](https://github.com/MongoCamp/mongocamp-server/commit/cd24fe801456c0544fde3b71ddd1a7703dce40fc) - wait for the answer of the database
- [`c8ce24c`](https://github.com/MongoCamp/mongocamp-server/commit/c8ce24ccd48e61827535b0c4d76adada559ea8c8) - count with a where clause and pages by number
- [`825fec8`](https://github.com/MongoCamp/mongocamp-server/commit/825fec8d32569e7366eeb380817e4d86cd978264) - timers and reserved bytes of the transfer budget
- [`c20e734`](https://github.com/MongoCamp/mongocamp-server/commit/c20e734346179a9532f47dc4ce2f0dc71b6b269a) - a time without seconds is no date
- [`d5128a0`](https://github.com/MongoCamp/mongocamp-server/commit/d5128a03621a41f20d33c2b57097f5f03e2c2c3e) - values with one field of the driver
- [`4bc7649`](https://github.com/MongoCamp/mongocamp-server/commit/4bc7649c6ec74a4f41b3575572ad2665bf96e0b8) - a form without content
- [`9409280`](https://github.com/MongoCamp/mongocamp-server/commit/94092805835b1a0fb9f9f9624544663bf75e898e) - JSON form of every kind of value
- [`ed690d5`](https://github.com/MongoCamp/mongocamp-server/commit/ed690d565bf840d00a47f77b3d9d295202165271) - forms of the values of a date
- [`a55fba7`](https://github.com/MongoCamp/mongocamp-server/commit/a55fba7f024acee146dca21eac52ec9d9264d74d) - missing parts of the wrappers
- [`097303a`](https://github.com/MongoCamp/mongocamp-server/commit/097303a598d2569ab176d26315c0125d286d9761) - longest token of a cursor
- [`fcfa0d3`](https://github.com/MongoCamp/mongocamp-server/commit/fcfa0d31dfde58f0e1a040e24e436defc047dffd) - stages with dollar sign and the size limit of former documents
- [`6e57a51`](https://github.com/MongoCamp/mongocamp-server/commit/6e57a51507ee8d1bae0c3da295d508b40996d8cc) - gaps in configuration conversion, system statistics, secret fields, exception handler, upload and import
- [`cbc1ec2`](https://github.com/MongoCamp/mongocamp-server/commit/cbc1ec24d91a9aacff98b854b8bfa791c726dcb6) - loading and downloading of plugins, errors that are no exception
- [`0ab25bd`](https://github.com/MongoCamp/mongocamp-server/commit/0ab25bd529d9864507360a5fd14f859b4fe01ca2) - the login races and the timers do not depend on the speed of the computer
- [`043ee49`](https://github.com/MongoCamp/mongocamp-server/commit/043ee4993bae4049e23a3c7186d416972fd6be4a) - the review suite does not read all events for the suites after it
- [`b247e0d`](https://github.com/MongoCamp/mongocamp-server/commit/b247e0d9f03b8191f56ea0ca783f38958daf734c) - **s3**: the interrupted download is larger than what the stream reads in advance
- [`766556b`](https://github.com/MongoCamp/mongocamp-server/commit/766556b6c12d6bd1535fa3d71797453639a2fa49) - **auth**: gaps in the password hash, the static users and the limit of the logins
- [`7ecdec9`](https://github.com/MongoCamp/mongocamp-server/commit/7ecdec99b3ddf37dffe9904f98efa1c739ac3a1d) - **auth**: a refused password check is not remembered, requests at the same time share one calculation
- [`e680d9f`](https://github.com/MongoCamp/mongocamp-server/commit/e680d9f013a4a515474a7e271851bb8bcc4a51ed) - the refusal of a body over 8 MB no longer depends on the speed of the client

### :wrench: Chores
- [`2b5ad45`](https://github.com/MongoCamp/mongocamp-server/commit/2b5ad45ee3d694d3ddc46cd44adddd93071c0a6d) - 20 dependency updates for mongocamp-server
- [`c9a109b`](https://github.com/MongoCamp/mongocamp-server/commit/c9a109b51cacce095045a766ea32a6ec18400ab8) - update mongodb-driver to 4.0.1
- [`6aadf5e`](https://github.com/MongoCamp/mongocamp-server/commit/6aadf5e557eb607cca9816f8d025cc89739cb311) - update npm packages with known vulnerabilities
- [`e895075`](https://github.com/MongoCamp/mongocamp-server/commit/e8950751e5f011f2eebe74749f66849642f2b1ce) - 3 dependency updates for mongocamp-server
- [`4526bba`](https://github.com/MongoCamp/mongocamp-server/commit/4526bbaac6c45dcb2cb2b1d74824d1e730ee68a9) - 1 dependency updates for mongocamp-server
- [`71396ab`](https://github.com/MongoCamp/mongocamp-server/commit/71396ab49d8bc2ff05b85d33d9b1e58d6d447f04) - remove the unused dependency on pekko-actor from the library
- [`87e8334`](https://github.com/MongoCamp/mongocamp-server/commit/87e83349f9050e30eff657be10e81fe159f35d99) - ignore local working files
- [`d5da904`](https://github.com/MongoCamp/mongocamp-server/commit/d5da904e18e3cd7bf670fa8963278576e22e2cf8) - prefix of the files for the protection area of the mutation tests
- [`26cd501`](https://github.com/MongoCamp/mongocamp-server/commit/26cd501cb96399ca740d2287127c5b878b99cc84) - the mutation tests of the services know the suite of the connection settings
- [`50a4781`](https://github.com/MongoCamp/mongocamp-server/commit/50a47819a6569264e82984d60da880436ee347d7) - one mutation run for the complete code, Stryker chooses the tests
- [`483f3e4`](https://github.com/MongoCamp/mongocamp-server/commit/483f3e4e208be79968cdb17d5a22b473ed016576) - 1 dependency updates for mongocamp-server


## [v1.9.2] - 2026-11-15
### :bug: Bug Fixes
- [`b6b7164`](https://github.com/MongoCamp/mongocamp-server/commit/b6b7164290220aa8c4068a016580b27fa8a0a82b) - **auth**: store token hashes in the token database *(commit by [@sfxcode](https://github.com/sfxcode))*


## [v1.9.1] - 2026-11-15
### :bug: Bug Fixes
- [`70eff82`](https://github.com/MongoCamp/mongocamp-server/commit/70eff825e1d5f2410c718696913d63899cef9eec) - **auth**: keep roles and grants out of the token claims *(commit by [@sfxcode](https://github.com/sfxcode))*
- [`24e5fff`](https://github.com/MongoCamp/mongocamp-server/commit/24e5fff9a795f5727c0c3be75e5f28821e43cccf) - **auth**: revoke tokens when a user's password changes or the user is deleted *(commit by [@sfxcode](https://github.com/sfxcode))*


## [v1.9.0] - 2026-11-12
### :sparkles: New Features
- [`cd3ec7a`](https://github.com/MongoCamp/mongocamp-server/commit/cd3ec7a60e409758414728c4ef1856d0a88f291f) - the version of the MongoDB server in GET /system/info *(commit by [@sfxcode](https://github.com/sfxcode))*
- [`6a940cd`](https://github.com/MongoCamp/mongocamp-server/commit/6a940cd6409857d6da9d9bcf58907212a7e4821f) - log the version of MongoDB at the start, warn below 6.0 *(commit by [@sfxcode](https://github.com/sfxcode))*
- [`0162c6a`](https://github.com/MongoCamp/mongocamp-server/commit/0162c6ae26f9589b2c6c2de6d0029a7f0ecd808e) - batch collection info for other databases (GET /mongodb/collections/info?database=) *(commit by [@sfxcode](https://github.com/sfxcode))*
- [`5415d90`](https://github.com/MongoCamp/mongocamp-server/commit/5415d905431b5cdff885e1ac3e9bf26d11ac5df5) - GET /system/stats, the numbers of the database server *(commit by [@sfxcode](https://github.com/sfxcode))*
- [`de8d677`](https://github.com/MongoCamp/mongocamp-server/commit/de8d67766ac20d80649aed0b0eae53936e09433c) - GET /system/capabilities, what the server can do *(commit by [@sfxcode](https://github.com/sfxcode))*
- [`2a0de78`](https://github.com/MongoCamp/mongocamp-server/commit/2a0de7852737c79be02233f2c9473d28a11d43e2) - create collections with options, read and change them *(commit by [@sfxcode](https://github.com/sfxcode))*

### :bug: Bug Fixes
- [`7cd5c91`](https://github.com/MongoCamp/mongocamp-server/commit/7cd5c919ea6fb9bd6125a86bad6989087f5722b8) - bucket status and size honour database-prefixed names *(commit by [@sfxcode](https://github.com/sfxcode))*

### :white_check_mark: Tests
- [`9ba45a8`](https://github.com/MongoCamp/mongocamp-server/commit/9ba45a8faa84388544c824472eb0e00c3843d66d) - timezone convention for date buckets in aggregations *(commit by [@sfxcode](https://github.com/sfxcode))*
- [`dca0bf7`](https://github.com/MongoCamp/mongocamp-server/commit/dca0bf7b800fec7c8dcf8520a03052b65f8291fc) - pin the Lucene filter gaps of mongodb-driver 3.3.7 *(commit by [@sfxcode](https://github.com/sfxcode))*


## [v1.8.2] - 2026-11-10
### :bug: Bug Fixes
- [`76d81c6`](https://github.com/MongoCamp/mongocamp-server/commit/76d81c6dae7c7814303ec3fe07816831651284e4) - find the native executable in the GraalVM 25 artifact list *(commit by [@sfxcode](https://github.com/sfxcode))*
- [`b0eae65`](https://github.com/MongoCamp/mongocamp-server/commit/b0eae65570d1b2cd92caa50ceb4a57854c193d27) - register mongocamp-classes.json as resource from the feature (GraalVM 25) *(commit by [@sfxcode](https://github.com/sfxcode))*

### :white_check_mark: Tests
- [`6dc70c8`](https://github.com/MongoCamp/mongocamp-server/commit/6dc70c88514a285f1d140a884a4e46556e378a9f) - open ranges are converted by mongodb-driver 3.3.7, use a fuzzy filter as the unsupported example *(commit by [@sfxcode](https://github.com/sfxcode))*


## [v1.8.1] - 2026-11-07
### :sparkles: New Features
- [`e2b0839`](https://github.com/MongoCamp/mongocamp-server/commit/e2b0839d4da8dff0c3880f9f923e29c1218afa93) - the fields of a collection with their types (GET .../fields/detail) *(commit by [@sfxcode](https://github.com/sfxcode))*
- [`4c02910`](https://github.com/MongoCamp/mongocamp-server/commit/4c02910f1520b0a718a346d3feabde7da987372a) - the indices of a collection with the order of their keys and all options (GET .../index/details) *(commit by [@sfxcode](https://github.com/sfxcode))*
- [`56ba530`](https://github.com/MongoCamp/mongocamp-server/commit/56ba530b0be7d88a3b41d7a08f71263256dd15b0) - create indices with ordered keys and the options of the newer versions *(commit by [@sfxcode](https://github.com/sfxcode))*
- [`041fd88`](https://github.com/MongoCamp/mongocamp-server/commit/041fd884bbca44729fa2d74c10ec63c07f3f4608) - rename a collection in the database (POST .../collections/{name}/rename) *(commit by [@sfxcode](https://github.com/sfxcode))*
- [`8f7cd80`](https://github.com/MongoCamp/mongocamp-server/commit/8f7cd80590c9636d5a2f3fa5db2ec5f7ac3bcbab) - copy a collection in the database (POST .../collections/{name}/copy) *(commit by [@sfxcode](https://github.com/sfxcode))*
- [`95bdd34`](https://github.com/MongoCamp/mongocamp-server/commit/95bdd34e1499f4e9e5bbb1172e239ce7face68fa) - all MongoDB Extended JSON wrappers in a request body *(commit by [@sfxcode](https://github.com/sfxcode))*
- [`26a4fca`](https://github.com/MongoCamp/mongocamp-server/commit/26a4fca378cc73e5b8657cf7df61d9b2e48d8077) - typed reads (extendedJson=relaxed|canonical) and a text that looks like a date ($string) *(commit by [@sfxcode](https://github.com/sfxcode))*
- [`1c12616`](https://github.com/MongoCamp/mongocamp-server/commit/1c126164ce9a9f5023ac310eae8f13801e852df0) - stream the documents of a collection as a download (GET .../documents/export) *(commit by [@sfxcode](https://github.com/sfxcode))*
- [`1878750`](https://github.com/MongoCamp/mongocamp-server/commit/18787509cbf8d16ca02faac06c66e540698581dd) - import documents from a stream of lines (POST .../documents/import) *(commit by [@sfxcode](https://github.com/sfxcode))*


## [v1.7.1] - 2026-11-06
### :bug: Bug Fixes
- [`7da2c08`](https://github.com/MongoCamp/mongocamp-server/commit/7da2c083db79ec30a0bd9e071a05d11232f78b8b) - register InsertError for the serialization of events in the native image *(commit by [@sfxcode](https://github.com/sfxcode))*


## [v1.7.0] - 2026-11-05
### :sparkles: New Features
- [`a1faf3c`](https://github.com/MongoCamp/mongocamp-server/commit/a1faf3cbb5c1dec5536377088c76d89dd507a3e3) - resolve collection permissions on the server (GET /auth/permissions) *(commit by [@sfxcode](https://github.com/sfxcode))*
- [`b77518c`](https://github.com/MongoCamp/mongocamp-server/commit/b77518c273b6f2e8b3fb8e2860f318957ab2ed3b) - count the documents of a collection (GET .../documents/count) *(commit by [@sfxcode](https://github.com/sfxcode))*
- [`b5b0891`](https://github.com/MongoCamp/mongocamp-server/commit/b5b0891e5cf079201284105386c0567ee3801340) - Lucene filter for updateMany and deleteMany *(commit by [@sfxcode](https://github.com/sfxcode))*
- [`fd12f5a`](https://github.com/MongoCamp/mongocamp-server/commit/fd12f5aaa8a0f28ea59700207ef22a9398362def) - configurable status for a missing grant (AUTH_GRANT_DENIED_STATUS) *(commit by [@sfxcode](https://github.com/sfxcode))*
- [`a1c105a`](https://github.com/MongoCamp/mongocamp-server/commit/a1c105a54396861112126614259c2b5f61c77229) - list documents with the parameters in the request body (POST .../documents/search) *(commit by [@sfxcode](https://github.com/sfxcode))*
- [`e908011`](https://github.com/MongoCamp/mongocamp-server/commit/e9080110d2130296b8e3bc850d3ebd77589a13cc) - Lucene filter for aggregations (POST .../aggregate?filter=) *(commit by [@sfxcode](https://github.com/sfxcode))*
- [`8ea798e`](https://github.com/MongoCamp/mongocamp-server/commit/8ea798e639c1e14c69ec879340f752262f156e00) - insert many documents without stopping at the first error (ordered=false) *(commit by [@sfxcode](https://github.com/sfxcode))*
- [`24b3254`](https://github.com/MongoCamp/mongocamp-server/commit/24b325433f68632d3c4233be08d3785d06d1017c) - the numbers of all collections in one request (GET /mongodb/collections/info) *(commit by [@sfxcode](https://github.com/sfxcode))*

### :bug: Bug Fixes
- [`138c8ed`](https://github.com/MongoCamp/mongocamp-server/commit/138c8ed4d480d929e5d59d4f70558e4f152aaabd) - answer 4xx for requests that the database refuses because of their content *(commit by [@sfxcode](https://github.com/sfxcode))*
- [`8056892`](https://github.com/MongoCamp/mongocamp-server/commit/8056892bfc6807eda3104717ea750a005d45ebeb) - remove database and collection names, ids and values from database error messages *(commit by [@sfxcode](https://github.com/sfxcode))*
- [`5f73b7d`](https://github.com/MongoCamp/mongocamp-server/commit/5f73b7d7e86933c03b02bfd8d4a4d547ab001704) - do not leak the address of the database server through statistics *(commit by [@sfxcode](https://github.com/sfxcode))*

### :recycle: Refactors
- [`97e9ae1`](https://github.com/MongoCamp/mongocamp-server/commit/97e9ae13e14382f513d4833753b8a8610f9608f7) - share the conversion of Lucene filters between the routes *(commit by [@sfxcode](https://github.com/sfxcode))*

### :white_check_mark: Tests
- [`1854b2d`](https://github.com/MongoCamp/mongocamp-server/commit/1854b2db1d2c6b14b61f45ae6db455c104f5d3ca) - do not depend on the error codes of the database for pipelines *(commit by [@sfxcode](https://github.com/sfxcode))*


## [v1.6.4] - 2026-11-05
### :bug: Bug Fixes
- [`c8f5b4f`](https://github.com/MongoCamp/mongocamp-server/commit/c8f5b4f62d2c1607d9035431e35ea18396f977c6) - strip 'on MongoDB server host:port' from database error messages *(PR [#79](https://github.com/MongoCamp/mongocamp-server/pull/79) by [@sfxcode](https://github.com/sfxcode))*


## [v1.6.3] - 2026-11-02
### :sparkles: New Features
- [`4066d79`](https://github.com/MongoCamp/mongocamp-server/commit/4066d79fa7a1cb5228eec64243c90cd21632674c) - refuse an empty filter for update many and delete many unless matchAll=true is set *(commit by [@sfxcode](https://github.com/sfxcode))*
- [`0978ec6`](https://github.com/MongoCamp/mongocamp-server/commit/0978ec6e437d472e05e8f1bd84b29075412e56c2) - unique tokens and a way to shorten the life of a single token *(commit by [@sfxcode](https://github.com/sfxcode))*
- [`b3cb2c3`](https://github.com/MongoCamp/mongocamp-server/commit/b3cb2c3b555b0a73444f964c93a4ab981bcb2364) - read the Extended JSON wrappers $date and $numberLong in writes and filters *(commit by [@sfxcode](https://github.com/sfxcode))*

### :bug: Bug Fixes
- [`4d6cef5`](https://github.com/MongoCamp/mongocamp-server/commit/4d6cef5fd2bc0354f0bb79828d2c02334f0a19ee) - answer 400 for an empty batch and an invalid file id, 409 for a duplicate key *(commit by [@sfxcode](https://github.com/sfxcode))*
- [`157feec`](https://github.com/MongoCamp/mongocamp-server/commit/157feecd536abfec6ff2a8b4fb0e70631296b1e6) - do not reuse the error code of the decode failure handler for empty filters *(commit by [@sfxcode](https://github.com/sfxcode))*
- [`e546f5d`](https://github.com/MongoCamp/mongocamp-server/commit/e546f5d6cd34998c3f6c339b09f3bc571bffe5cc) - decode the lucene filter once and answer 400 with the reason for filters that cannot be converted *(commit by [@sfxcode](https://github.com/sfxcode))*
- [`57ee723`](https://github.com/MongoCamp/mongocamp-server/commit/57ee72356850f6d27bb562235276b74270add8ce) - the token used for /auth/token/refresh stops working after a grace period *(commit by [@sfxcode](https://github.com/sfxcode))*
- [`65e00b0`](https://github.com/MongoCamp/mongocamp-server/commit/65e00b0f14699ecdffe29446b12035750cff510f) - refuse aggregation pipelines with operators that run JavaScript or write to collections *(commit by [@sfxcode](https://github.com/sfxcode))*
- [`8905b9a`](https://github.com/MongoCamp/mongocamp-server/commit/8905b9a3757b6fe0638937cb54fa15d03a0691a4) - check the read grant of the user for every collection that an aggregation stage reads *(commit by [@sfxcode](https://github.com/sfxcode))*
- [`d99eae3`](https://github.com/MongoCamp/mongocamp-server/commit/d99eae3df10d5256ad658cd64502452fee701cbf) - find documents with a number as id by the id in the path *(commit by [@sfxcode](https://github.com/sfxcode))*
- [`c825cc7`](https://github.com/MongoCamp/mongocamp-server/commit/c825cc76d0225621508b7388f589c2b3474e37c0) - describe free-form JSON values as any type in the OpenAPI document *(commit by [@sfxcode](https://github.com/sfxcode))*
- [`87bddaa`](https://github.com/MongoCamp/mongocamp-server/commit/87bddaa3a7552e7d477a0a4e9b1f976952f6a115) - store every full ISO-8601 instant in a JSON body as date *(commit by [@sfxcode](https://github.com/sfxcode))*

### :recycle: Refactors
- [`5d0af27`](https://github.com/MongoCamp/mongocamp-server/commit/5d0af27d89943228686a93d07c3de01c09d93b1c) - add helpers and error codes for 400 and 403 answers *(commit by [@sfxcode](https://github.com/sfxcode))*
- [`2a3d5bc`](https://github.com/MongoCamp/mongocamp-server/commit/2a3d5bca43254964e3ab17a58cc039310a6dc903) - one check for the grant of a user on a collection *(commit by [@sfxcode](https://github.com/sfxcode))*

### :white_check_mark: Tests
- [`bc907c9`](https://github.com/MongoCamp/mongocamp-server/commit/bc907c9f0ba1948028975f4501563bfaaa22771c) - count the two new configuration keys *(commit by [@sfxcode](https://github.com/sfxcode))*
- [`5f66364`](https://github.com/MongoCamp/mongocamp-server/commit/5f66364c641ccea54b43a34fa2515ecc60d5ef7b) - do not depend on the order of the suites for the quartz collection *(commit by [@sfxcode](https://github.com/sfxcode))*

### :wrench: Chores
- [`643da6b`](https://github.com/MongoCamp/mongocamp-server/commit/643da6bde4251ac27bcc1c7aa91b0e8e27bb7896) - run the checks of the pull request *(commit by [@sfxcode](https://github.com/sfxcode))*
- [`a0e4bd3`](https://github.com/MongoCamp/mongocamp-server/commit/a0e4bd37bff6f188a9c5cbf9b5701517ba6f874a) - start the checks of the pull request *(commit by [@sfxcode](https://github.com/sfxcode))*


## [v1.6.2] - 2026-11-01
### :bug: Bug Fixes
- [`d03e20f`](https://github.com/MongoCamp/mongocamp-server/commit/d03e20f847fe48179bbfd252c6e97f5053009842) - register all events for serialization in the native image and do not fail requests when an event cannot be sent *(commit by [@sfxcode](https://github.com/sfxcode))*


## [v1.6.1] - 2026-11-01
### :bug: Bug Fixes
- [`5de4a1b`](https://github.com/MongoCamp/mongocamp-server/commit/5de4a1bd84ec727d731369fe0a3ca2325c04279e) - use the mongocamp organisation for the cached docker image [skip ci] *(commit by [@sfxcode](https://github.com/sfxcode))*
- [`de21869`](https://github.com/MongoCamp/mongocamp-server/commit/de2186992b19bda9f0451e7e1029da6837eea1b1) - remove the api key from the claims of the auth token *(commit by [@sfxcode](https://github.com/sfxcode))*
- [`15042c5`](https://github.com/MongoCamp/mongocamp-server/commit/15042c565c2a0d09e5aa5b2ede666a324974062a) - answer an aggregation with an empty result with an empty list *(commit by [@sfxcode](https://github.com/sfxcode))*
- [`57758f5`](https://github.com/MongoCamp/mongocamp-server/commit/57758f5c2585577d5c14cf2a6ab42ba4741feaae) - return only the fields of the requested collection in the schema analysis *(commit by [@sfxcode](https://github.com/sfxcode))*
- [`588e910`](https://github.com/MongoCamp/mongocamp-server/commit/588e910125271714081aee87844ef9c74da333e8) - do not send the address of the database server in error responses *(commit by [@sfxcode](https://github.com/sfxcode))*
- [`7724fff`](https://github.com/MongoCamp/mongocamp-server/commit/7724fff821946b135f275000f39731ed7f75d1ed) - add the cors headers to the error responses *(commit by [@sfxcode](https://github.com/sfxcode))*
- [`6b01185`](https://github.com/MongoCamp/mongocamp-server/commit/6b011857de7c53483da81ee9dc75a1f59a18c494) - accept ids of any type for documents and filters on _id *(commit by [@sfxcode](https://github.com/sfxcode))*


## [v1.6.0] - 2026-11-01
### :sparkles: New Features
- [`246483b`](https://github.com/MongoCamp/mongocamp-server/commit/246483beccddce005610ab70b453088a0a78a5ea) - Used JGroups as Messaging / Event System *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`0e2a66b`](https://github.com/MongoCamp/mongocamp-server/commit/0e2a66bedc56ee882d4f88babcf5c14affdad561) - More Information about JGroup Cluster as Admin *(commit by [@QuadStingray](https://github.com/QuadStingray))*

### :bug: Bug Fixes
- [`433b842`](https://github.com/MongoCamp/mongocamp-server/commit/433b842e24bfc16080f1d503fa1fc7b8fffcc1f1) - reactive build and publish for native image *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`19b7da5`](https://github.com/MongoCamp/mongocamp-server/commit/19b7da53897fab59f50f3dbc6b7842ad9bcf7a2f) - npe one ClassGraphService *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`7e2d02b`](https://github.com/MongoCamp/mongocamp-server/commit/7e2d02b0bf72c600cd1fa868d844507ae8d84726) - HikariCP needed as dependency now *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`5e25ead`](https://github.com/MongoCamp/mongocamp-server/commit/5e25eadeee85d4f88a182ce738e72ef2b4aab9ac) - resolve the server artifact with the Scala 3 suffix *(commit by [@sfxcode](https://github.com/sfxcode))*
- [`5f00f61`](https://github.com/MongoCamp/mongocamp-server/commit/5f00f61502dd405a6c5b31cc984812a34c479e4a) - build the native images with Scala 3 and sbt 2 *(commit by [@sfxcode](https://github.com/sfxcode))*
- [`79877c4`](https://github.com/MongoCamp/mongocamp-server/commit/79877c470d0098ee5a0f87e144416ca4c343ba97) - show the Scala 3 artifacts in the plugin docs *(commit by [@sfxcode](https://github.com/sfxcode))*
- [`0e6b335`](https://github.com/MongoCamp/mongocamp-server/commit/0e6b3351b486b8d72db94983c3c8a499d100f706) - pass the sbt commands of the Docker build as one semicolon separated argument *(commit by [@sfxcode](https://github.com/sfxcode))*
- [`2b77b43`](https://github.com/MongoCamp/mongocamp-server/commit/2b77b43e3c6ff8bb7f01ee1405ced789143c5b7a) - allow the release of a stable version with sbt-release *(commit by [@sfxcode](https://github.com/sfxcode))*
- [`4d51638`](https://github.com/MongoCamp/mongocamp-server/commit/4d5163804819e70e6d5401d66dee4627d13ecdb3) - add the Sonatype Central Portal credentials to the publish *(commit by [@sfxcode](https://github.com/sfxcode))*

### :recycle: Refactors
- [`3ae660d`](https://github.com/MongoCamp/mongocamp-server/commit/3ae660d6abf207528f71b439eccbae0a47974739) - Changed from RamJobStore to JdbcJobStore *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`383bfad`](https://github.com/MongoCamp/mongocamp-server/commit/383bfad147352e88141619aa905d762c611ab3ba) - Merged System- and InformationApi *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`d2aafe2`](https://github.com/MongoCamp/mongocamp-server/commit/d2aafe2db3dd38cf78fa8bfc10800f7c8682560d) - changes to reactivate native image build *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`e172a18`](https://github.com/MongoCamp/mongocamp-server/commit/e172a182aba4be0fccf62731815ec4fd5539daef) - regenerate with agent *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`cf748a7`](https://github.com/MongoCamp/mongocamp-server/commit/cf748a7a3cd11e392691db84d38e1ac014e8f820) - some needed changes for fix native build with classgraph *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`e61189a`](https://github.com/MongoCamp/mongocamp-server/commit/e61189ac2848ef424ee40cd7a9611f4c554b6855) - some needed changes for fix native build with classgraph *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`0d6cb80`](https://github.com/MongoCamp/mongocamp-server/commit/0d6cb8021b55c5a330d6035ad8165c15d041b96a) - changes for mongocamp "mongodb-driver" % "3.0.0" *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`3319804`](https://github.com/MongoCamp/mongocamp-server/commit/33198045d2784bedb9ca4fb7fbaf94d3dc2cfbcc) - changes on jgroups.xml *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`533ea85`](https://github.com/MongoCamp/mongocamp-server/commit/533ea85daf3377489e94d0f91e9f0211e7189609) - removed debug println *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`9de734a`](https://github.com/MongoCamp/mongocamp-server/commit/9de734ad01b5b944f0966813aab14bfac3bc22f1) - migrate the sources to Scala 3 *(commit by [@sfxcode](https://github.com/sfxcode))*

### :white_check_mark: Tests
- [`54e523b`](https://github.com/MongoCamp/mongocamp-server/commit/54e523bb356fd9734114b4fc87e4bf0b835063b4) - request logging spec is flaky *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`c29a0eb`](https://github.com/MongoCamp/mongocamp-server/commit/c29a0eb02fb104c2bade6560731e25c2ad32f47f) - adapt the generated test client and the test harness to Scala 3 *(commit by [@sfxcode](https://github.com/sfxcode))*

### :wrench: Chores
- [`c8d653d`](https://github.com/MongoCamp/mongocamp-server/commit/c8d653d7e29658d76b8a2ed245c96d68fc6243ff) - 25 dependencies updated *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`d412352`](https://github.com/MongoCamp/mongocamp-server/commit/d4123522458937d5b48ece6c6372d432bafe97d5) - 3 plugins and sbt updated *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`920769e`](https://github.com/MongoCamp/mongocamp-server/commit/920769e80d70af3c777be724be921398b3fb474d) - 7 dependency update for mongocamp *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`9f865fa`](https://github.com/MongoCamp/mongocamp-server/commit/9f865fa38a9836e699e6df6797db2747826d6a4e) - dependency updates for mongocamp *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`31eae83`](https://github.com/MongoCamp/mongocamp-server/commit/31eae83b3eee5e1bb26bb16a130148287233db10) - dependency updates for mongocamp *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`7cc17b9`](https://github.com/MongoCamp/mongocamp-server/commit/7cc17b97ea6377223b0a0f3b6625dee0d8af90c1) - dependency updates for mongocamp *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`9b92e71`](https://github.com/MongoCamp/mongocamp-server/commit/9b92e715af8dc5e010ca652ea0ad08943c233c9c) - mongocamp driver "3.0.3" implicit instead of io.circe.generic.auto *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`1105503`](https://github.com/MongoCamp/mongocamp-server/commit/110550364664967977cc6d4550a47068c99bc1af) - ignore IDE output and the brain folder *(commit by [@sfxcode](https://github.com/sfxcode))*


## [v1.5.10] - 2024-02-13
### :sparkles: New Features
- [`ecdb97d`](https://github.com/MongoCamp/mongocamp-server/commit/ecdb97d9221fed6de18ad615172c5e7685104f33) - Route to shutdown running Server. *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`756264b`](https://github.com/MongoCamp/mongocamp-server/commit/756264bc9d39a3eb9ac13b1a0ca4257443bfa880) - CLI automatically reboot on shutdown by api route *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`99675cb`](https://github.com/MongoCamp/mongocamp-server/commit/99675cbd5da1f2971f0463071186643401698b14) - added micrometer plugin to default build set *(commit by [@QuadStingray](https://github.com/QuadStingray))*

### :wrench: Chores
- [`9b8ec50`](https://github.com/MongoCamp/mongocamp-server/commit/9b8ec50cfec541808fd625b8988b22fda55acb1b) - dependency update *(commit by [@QuadStingray](https://github.com/QuadStingray))*


## [v1.5.9] - 2024-02-12
### :sparkles: New Features
- [`dd609cc`](https://github.com/MongoCamp/mongocamp-server/commit/dd609ccd7487380275e5cca61e4dd6c01c475946) - RequestLogging Plugin as sbt submodul *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`0abfb9d`](https://github.com/MongoCamp/mongocamp-server/commit/0abfb9dc650a717eeb02dad854bc2eea489c7500) - Possibility to use MongoCampServer Version in PluginModule Definition `"$$MC_VERSION$$"` *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`138ea9a`](https://github.com/MongoCamp/mongocamp-server/commit/138ea9a3461f9f3ec4800fa8bf93d73564eb0c8a) - Possibility to use MongoCampServer Version in PluginModule Definition `"$$MC_VERSION$$"` QuadStingray Yesterday 23:18 *(commit by [@QuadStingray](https://github.com/QuadStingray))*

### :wrench: Chores
- [`c9225d9`](https://github.com/MongoCamp/mongocamp-server/commit/c9225d9e80aa3785e2516c61284ce53f7d5a6ed1) - 14 dependency updates *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`92af6ed`](https://github.com/MongoCamp/mongocamp-server/commit/92af6eddacdd2b282d98fbbb3889365ec3394c34) - 2 plugins updates *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`dd572e3`](https://github.com/MongoCamp/mongocamp-server/commit/dd572e380aeb43f18a12ccaf732260e8d0bf1e05) - update to java21 *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`940bb81`](https://github.com/MongoCamp/mongocamp-server/commit/940bb81f24ff94ae8b0390467c50d15c8e4341a6) - dependency update `debian:12.1-slim` => `debian:12.4-slim` *(commit by [@QuadStingray](https://github.com/QuadStingray))*


## [v1.5.8] - 2023-11-20
### :sparkles: New Features
- [`6bba071`](https://github.com/MongoCamp/mongocamp-server/commit/6bba0719a3950b31dafa34d1f1bee0a3d20e4e51) - allow registering of pre (and after) loaded routes outside of tapir *(commit by [@QuadStingray](https://github.com/QuadStingray))*

### :bug: Bug Fixes
- [`68c7641`](https://github.com/MongoCamp/mongocamp-server/commit/68c7641c4e2f6c34d85afb1a375cdecbbb6799a5) - duration handling for configurations not working *(commit by [@QuadStingray](https://github.com/QuadStingray))*

### :recycle: Refactors
- [`92228f1`](https://github.com/MongoCamp/mongocamp-server/commit/92228f12f36d089f3394ca503862fa579528dad7) - change Admin-, Index- and InformationRoutes to Plugins *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`ba5cb53`](https://github.com/MongoCamp/mongocamp-server/commit/ba5cb53d65ab073422fd2653cef381d9658e1ed3) - **logging**: with highlighting of output *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`20a3210`](https://github.com/MongoCamp/mongocamp-server/commit/20a3210dd5a30edfffbcfb87566f1b13affeba82) - **logging**: with highlighting of output *(commit by [@QuadStingray](https://github.com/QuadStingray))*

### :white_check_mark: Tests
- [`bc96613`](https://github.com/MongoCamp/mongocamp-server/commit/bc96613da3da8f9f08121fb80d9af4ba3ff715ba) - Fix tests for changing some hardcoded routes to plugins *(commit by [@QuadStingray](https://github.com/QuadStingray))*

### :wrench: Chores
- [`2b3e43e`](https://github.com/MongoCamp/mongocamp-server/commit/2b3e43e084adac168796fac14167be410254a93a) - 2 dependency updates for mongocamp-test-server *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`6ee2dff`](https://github.com/MongoCamp/mongocamp-server/commit/6ee2dff56c3e9abe29435bd55d034185ccdab708) - 5 dependency updates for mongocamp-server *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`f0dd53b`](https://github.com/MongoCamp/mongocamp-server/commit/f0dd53b52aaea9319f3bba9f94d317cd3c0c2242) - 3 dependency updates for mongocamp-library *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`51d81cb`](https://github.com/MongoCamp/mongocamp-server/commit/51d81cb025c74ef2ce42f44a505a2f312009f858) - dependency updates and changes for tapir 1.9.0 *(commit by [@QuadStingray](https://github.com/QuadStingray))*


## [v1.5.7] - 2023-10-23
### :bug: Bug Fixes
- [`4fc82cd`](https://github.com/MongoCamp/mongocamp-server/commit/4fc82cdad7479cebc69b09e8c3ce4a2bfd477276) - change deployment for docs *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`661553a`](https://github.com/MongoCamp/mongocamp-server/commit/661553ab9e91f013d0eda596d84ab08000720591) - test-server dependency not published *(commit by [@QuadStingray](https://github.com/QuadStingray))*


## [v1.5.6] - 2023-10-21
### :bug: Bug Fixes
- [`5efb246`](https://github.com/MongoCamp/mongocamp-server/commit/5efb246b1c8a93d1c13019124cc2d188aee1ab73) - startup on native image *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`489f2af`](https://github.com/MongoCamp/mongocamp-server/commit/489f2af2f697e5cc54790c9f156a2d973992cd84) - reflection service needs to many time for scan *(commit by [@QuadStingray](https://github.com/QuadStingray))*

### :wrench: Chores
- [`aebe10f`](https://github.com/MongoCamp/mongocamp-server/commit/aebe10fdaf6641eeef681d20b3f6c4e16682755c) - dependency updates *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`7f2effe`](https://github.com/MongoCamp/mongocamp-server/commit/7f2effe387d898f1c4bf38adf65af5687a622cf0) - changed to stable version of mongodb-driver *(commit by [@QuadStingray](https://github.com/QuadStingray))*


## [v1.5.5] - 2023-10-16
### :bug: Bug Fixes
- [`61fe23f`](https://github.com/MongoCamp/mongocamp-server/commit/61fe23f08cfae04ba9500344a51ebdb61353e2e1) - **docker**: jars not precached *(commit by [@QuadStingray](https://github.com/QuadStingray))*


## [v1.5.4] - 2023-10-14
### :sparkles: New Features
- [`6528932`](https://github.com/MongoCamp/mongocamp-server/commit/652893262cd913e9b910281513a3ab14e407a999) - error codes for mongocamp-cli
- [`123673d`](https://github.com/MongoCamp/mongocamp-server/commit/123673d13e8a2beeda9021dcf5a55c59190fb1b1) - Build Process for Docker
- [`dbd042a`](https://github.com/MongoCamp/mongocamp-server/commit/dbd042a538e737b192f60b6f9b5abfd6a51e7be8) - replace akka with pekko
- [`31607cb`](https://github.com/MongoCamp/mongocamp-server/commit/31607cbf81e1fe8e56cd263ad66a80fae6678919) - replace akka with pekko

### :bug: Bug Fixes
- [`995e216`](https://github.com/MongoCamp/mongocamp-server/commit/995e216930d9f15761add996fc809328b01b0bed) - searching for build failure in graalvm
- [`2c90184`](https://github.com/MongoCamp/mongocamp-server/commit/2c901845b43ec3b097f943350da8a20ffd6fd18c) - searching for build failure in graalvm
- [`e324098`](https://github.com/MongoCamp/mongocamp-server/commit/e324098d7fe6c2acc63ffcb44fa417bcda0753bf) - searching for build failure in graalvm
- [`3616723`](https://github.com/MongoCamp/mongocamp-server/commit/36167236370bbaec1bd1c3590d8e40034607f8ca) - missing import
- [`c70933f`](https://github.com/MongoCamp/mongocamp-server/commit/c70933f68c0c77a758fefef207744a9227c5d265) - missing import
- [`cd14b09`](https://github.com/MongoCamp/mongocamp-server/commit/cd14b0973fb10125138ec9889a8326acb60439d7) - missing import
- [`3ed52e6`](https://github.com/MongoCamp/mongocamp-server/commit/3ed52e606107c3a8c447c753a460748d912b0bec) - fix mongodb test server startup
- [`4bb1e57`](https://github.com/MongoCamp/mongocamp-server/commit/4bb1e57b72a49e13f4d359206876311c1e660550) - fix mongodb test server startup
- [`ad712a4`](https://github.com/MongoCamp/mongocamp-server/commit/ad712a4b4a2c31bd4437dc6d2844c30a6f8a8b3b) - fix Dockerfile
- [`a445b04`](https://github.com/MongoCamp/mongocamp-server/commit/a445b04ca89bce70532f96882a7fd77520df486a) - ReflectionService class initialization failed
- [`795511f`](https://github.com/MongoCamp/mongocamp-server/commit/795511f1ef34ddda43c3bd5530041c3ba380ba64) - ReflectionService class search fixed
- [`b4fb724`](https://github.com/MongoCamp/mongocamp-server/commit/b4fb7244aff3bdcd22cb11cdba008bcc367c35e4) - containername *(commit by [@QuadStingray](https://github.com/QuadStingray))*

### :recycle: Refactors
- [`21ae938`](https://github.com/MongoCamp/mongocamp-server/commit/21ae93805c9bf4fc9d291c82343c8b94fbe1b159) - changed build settings

### :white_check_mark: Tests
- [`6a022bf`](https://github.com/MongoCamp/mongocamp-server/commit/6a022bf430c93ee5d2c9be4a441dd123239b5b80) - added mongodb 7 to tests
- [`df87a6d`](https://github.com/MongoCamp/mongocamp-server/commit/df87a6d4aba612bca20b1430e63cccd7568c95db) - build container for test
- [`d52f146`](https://github.com/MongoCamp/mongocamp-server/commit/d52f14645ebbdf6ce3ac088a2d97caca527a3fcb) - test

### :wrench: Chores
- [`1161c49`](https://github.com/MongoCamp/mongocamp-server/commit/1161c498eefaf037d3c80798bca5585b55fc48bd) - dependency updates on many dependencies
- [`ae4369c`](https://github.com/MongoCamp/mongocamp-server/commit/ae4369c6f145e1700a63743006148d20a50b1ed6) - update tapir to 1.8.0

## [1.5.2]() (2023-07-22)

## [1.5.1]() (2023-07-22)


### Code Refactoring

* Split to multi project to prepare build native image with own cli ([fbf89a8](https://github.com/MongoCamp/mongocamp-server/commit/fbf89a82634e4e0d7c61c9433c83c51b5befe4fb))

### Features

* building native image ([9030678](https://github.com/MongoCamp/mongocamp-server/commit/9030678abf4049f03ebb9608c5c8686be43b64eb))* cli for generating native images and start server ([3c41140](https://github.com/MongoCamp/mongocamp-server/commit/3c41140d31aa3c01d4329a2dce382dbb0e81deb3))

### Maintenance

* Found 11 dependency updates ([fbec087](https://github.com/MongoCamp/mongocamp-server/commit/fbec087cde522fffe5eb87374509783943a41dba))
## [1.4.4]() (2023-06-07)


### Maintenance

* **dependencies:** 8 dependency updates for mongocamp-server ([6271721](https://github.com/MongoCamp/mongocamp-server/commit/6271721ec0675b75f5798ef13c73e9cc34d50dbf))
## [1.4.3]() (2023-05-15)


### Maintenance

* **dependencies:** Fix empty aggregation response with 3 dependency updates for mongocamp-server ([ea129e0](https://github.com/MongoCamp/mongocamp-server/commit/ea129e070c016377db3de5f94f3ab7c5b7a77fc6))
## [1.4.2]() (2023-05-05)


### Bug Fixes

* **converter:** Fix Issue with Not Map Sublist in Body ([ca59285](https://github.com/MongoCamp/mongocamp-server/commit/ca59285ee43cda8da27c9f0fda3eba2dd55cbe52)), closes [#45](https://github.com/MongoCamp/mongocamp-server/issues/45)* extracted metrics to own plugin [mongocamp-micrometer-plugin](https://github.com/MongoCamp/mongocamp-micrometer-plugin) ([531f4af](https://github.com/MongoCamp/mongocamp-server/commit/531f4af4134442cfc566e0115d59dba372657ecc))* test file name ([b77c178](https://github.com/MongoCamp/mongocamp-server/commit/b77c178faac7181cb2ac4ced12a5a7a3cd0e9c57))* **Tests:** fix configuration size ([6e788a9](https://github.com/MongoCamp/mongocamp-server/commit/6e788a9da2bb19146580efc45fcdfec49dfef9b3))

### Features

* added remove configuration for deleting ([5d244df](https://github.com/MongoCamp/mongocamp-server/commit/5d244dfd50fa6afbd08a6db812ae8c528852c0b5))* Changed RequestId to String ([e2a6137](https://github.com/MongoCamp/mongocamp-server/commit/e2a6137a8528df9d82ac07c4faf8fbfade79a6c6))* extracted metrics to own plugin [mongocamp-requestlogging-plugin](https://github.com/MongoCamp/mongocamp-requestlogging-plugin) ([8bd8318](https://github.com/MongoCamp/mongocamp-server/commit/8bd8318e5c97faaa61461c7c1d166cfd8901227c))* extracted to [test package](https://github.com/MongoCamp/mongocamp-test-server) for usage in plugins ([c715864](https://github.com/MongoCamp/mongocamp-server/commit/c71586401079f9923800983ae376e93e7d0136a6))* RequestId added to Request for using and output as header ([41989fd](https://github.com/MongoCamp/mongocamp-server/commit/41989fd95e4c132b288b224ecee66950ea4359ac))

### Maintenance

* **dependencies:** 4 dependency updates for mongocamp-server ([9c3a861](https://github.com/MongoCamp/mongocamp-server/commit/9c3a861f13316dcba955d452d897e8a7cd5aab01))* **dependencies:** update to mongo-driver 2.6.2 ([29ea28d](https://github.com/MongoCamp/mongocamp-server/commit/29ea28df21c41ddf44c0b2162ff0b9ab8ca18633))* **dependencies:** update to tapir 1.3.0 ([c6d4ac5](https://github.com/MongoCamp/mongocamp-server/commit/c6d4ac537301063f2d41457d5a5363cb9cf6eab6))* **dependencies:** update vitepress and npm deps ([f0eaeb6](https://github.com/MongoCamp/mongocamp-server/commit/f0eaeb6388258f7a9f94f275d5215f6e23dc2437))
## [1.4.1]() (2023-04-13)


### Bug Fixes

* date converter for update requests ([1d3754b](https://github.com/MongoCamp/mongocamp-server/commit/1d3754be61200cf68fff05cf4e54c68825561f68))* **jobs:** activate JobPlugin needs to clear jobs if one job is added from other plugins ([4fcd545](https://github.com/MongoCamp/mongocamp-server/commit/4fcd545af9665039e4da34b4deb1cd3919d6f74c))

### Code Refactoring

* disabled and removed github packages release ([ee6f2c4](https://github.com/MongoCamp/mongocamp-server/commit/ee6f2c444af01577bc07c1882160298b17c43487))* extracted metrics to own plugin [mongocamp-micrometer-plugin](https://github.com/MongoCamp/mongocamp-micrometer-plugin) ([a6a2eea](https://github.com/MongoCamp/mongocamp-server/commit/a6a2eead0616b69bb59c6c2d3a71db21fecd57c1))* extracted metrics to own plugin [mongocamp-micrometer-plugin](https://github.com/MongoCamp/mongocamp-micrometer-plugin) ([c20d227](https://github.com/MongoCamp/mongocamp-server/commit/c20d2276a3efee3c20692c84134dbbd43e62dc9c))
## [1.4.0]() (2023-04-04)


### ⚠ BREAKING CHANGES

* **document:** Filter Query, Sort and Paging Parameter has changed from Json String to Lucene Style

### Features

* **document:** Use Lucene Query for Get List of Documents ([45d6dce](https://github.com/MongoCamp/mongocamp-server/commit/45d6dce0c6bb73d912f26d4d8493f5393b8509bb))

### Maintenance

* **dependencies:** dependency updates ([8bdaea9](https://github.com/MongoCamp/mongocamp-server/commit/8bdaea9f5402955ca61582941942da5e80f4fd99))
## [1.3.4]() (2023-03-21)


### Bug Fixes

* gitpod scala ([c35e2ca](https://github.com/MongoCamp/mongocamp-server/commit/c35e2ca0a76795c894c065cd1d206c7aa6489bda))

### Code Refactoring

* **config:** Constants for Option and List Types ([37eb24b](https://github.com/MongoCamp/mongocamp-server/commit/37eb24b402e04be91cadd2b2bbee7d13eefc582d))* **metrics:** Micrometer MongoDb Package ([8a1bc92](https://github.com/MongoCamp/mongocamp-server/commit/8a1bc9216de9a9a9bd10e6b3aedca6e1f9f967a4))* **metrics:** Micrometer MongoDb Package ([c69a6e7](https://github.com/MongoCamp/mongocamp-server/commit/c69a6e707639913027f1510465de79bab7d1df9a))* **metrics:** renaming config keys for Logging Plugin ([a145938](https://github.com/MongoCamp/mongocamp-server/commit/a145938e0f0b244d5b8ece39da6facc0a1a320be))* Split ApplicationStatusRoutes to ConfigurationRoutes and  MetricsRoutes ([dc472d4](https://github.com/MongoCamp/mongocamp-server/commit/dc472d41053d911bf0f520da6fbafe764c4a9ecf))

### Features

* **metrics:** Extracted metrics to own packages ([ee7d37b](https://github.com/MongoCamp/mongocamp-server/commit/ee7d37b39471f6a8b0eb6113a6fc74ae5f0f7a65))* **metrics:** MicroMeter Plugin for MongoDb Metrics ([e651845](https://github.com/MongoCamp/mongocamp-server/commit/e651845904e0c0fb60ef6c2a6b3477e7aadea8d5))* More details in Metrics Store for mongodb ([85b0971](https://github.com/MongoCamp/mongocamp-server/commit/85b0971608c6cab2cf0957591d732fffb40e32a7))

### Maintenance

* **dependencies:** Found 13 dependency updates for mongocamp-server ([776ff9f](https://github.com/MongoCamp/mongocamp-server/commit/776ff9f8e6540e93f9ececd3a551b15c5e2354d6))* DependencyUpdates ([2806e02](https://github.com/MongoCamp/mongocamp-server/commit/2806e0266dadcc03d1c77238311222e85c53ee3f))* Found 17 dependency updates for mongocamp-server ([cabe85e](https://github.com/MongoCamp/mongocamp-server/commit/cabe85e0906cb68e9905eec582d576ea2e8f3c1e))* Found 17 dependency updates for mongocamp-server ([65d7c11](https://github.com/MongoCamp/mongocamp-server/commit/65d7c11f8e3d12e598399e534ed857f4ae9b1008))
## [1.3.3]() (2023-01-30)


### Bug Fixes

* create parent dirs when plugin directory not exists ([76d1387](https://github.com/MongoCamp/mongocamp-server/commit/76d13872148cbf5ce9551f2b9de0958bb938ee33))* fix splitter for checking auth is needed ([87d6b3e](https://github.com/MongoCamp/mongocamp-server/commit/87d6b3e484f05b1b489cc188e6c4a9e930e85ad4))* fix splitter for checking auth is needed ([02d562d](https://github.com/MongoCamp/mongocamp-server/commit/02d562d0a065f8e422d113c57129bd39f84bc179))* Removed import for not longer existing Classes ([1fdb799](https://github.com/MongoCamp/mongocamp-server/commit/1fdb799b30485d4f01533338c0ec713ae874c619))* use `addRepository` instead of withDependency ([2fd129d](https://github.com/MongoCamp/mongocamp-server/commit/2fd129d00702910df97f178de59f66991bed83b5))

### Features

* Coursier as Handler for Plugins and more ([8c74398](https://github.com/MongoCamp/mongocamp-server/commit/8c743984ecc57d125696133e5e01179b8a27200e))* plugin service change to coursier ([6690e38](https://github.com/MongoCamp/mongocamp-server/commit/6690e38158df68c5be314766ed527bcfe80dd680))* Startup fault tolerant by excluding invalid configured maven modules ([bb4cf63](https://github.com/MongoCamp/mongocamp-server/commit/bb4cf63cb212561041a09b2fc5b6c83b55d89d74))

### Maintenance

* **dependencies:** update sttp.client and and tapir ([1d004bc](https://github.com/MongoCamp/mongocamp-server/commit/1d004bc55c59bf204563765eca3d9640c5e1d7f9))
## [1.3.2]() (2023-01-20)


### Bug Fixes

* MongoMetrics Plugins were loaded to late ([1827f51](https://github.com/MongoCamp/mongocamp-server/commit/1827f5160d536d3959b3f2bdb46f39395500dd56))

### Features

* Configurations for micrometer mongodb plugin ([801f52b](https://github.com/MongoCamp/mongocamp-server/commit/801f52b15fb1ce0635807762908cc2c9d17354bf))* Events on Configuration Settings and Changes ([b54a6b9](https://github.com/MongoCamp/mongocamp-server/commit/b54a6b94d6a040df07c63f3b36f6fc1de658d492))* Micrometer as Plugin ([5bf84fb](https://github.com/MongoCamp/mongocamp-server/commit/5bf84fb26b7563db0abbe9407efd10059f49d628))* MongoDb Micrometer Registry ([d14363c](https://github.com/MongoCamp/mongocamp-server/commit/d14363c6cca131df46fca4fa477e1c29cc9f3d55))

### Maintenance

* **dependencies:** Found 9 dependency updates for mongocamp-server ([fae90d4](https://github.com/MongoCamp/mongocamp-server/commit/fae90d4677f5a720a3113c69535ac6d8f014626e))
## [1.3.1]() (2023-01-08)


### Maintenance

* dependency updates plugins ([c595300](https://github.com/MongoCamp/mongocamp-server/commit/c595300baf79a89afbae2805d3e7932eddd5a360))* Many dependencies updated (tapir, sttp-client, mongodb-driver) ([c128d6f](https://github.com/MongoCamp/mongocamp-server/commit/c128d6fe593add7cfe11ec9d4496b324cab7955e))
## [1.3.0]() (2022-10-18)


### Bug Fixes

* Auth Route for update ApiKey only for own user ([568558a](https://github.com/MongoCamp/mongocamp-server/commit/568558a5d83b6a2c693b665ebb790393cb52776f))* check if plugin dir is writeable ([bcf9f12](https://github.com/MongoCamp/mongocamp-server/commit/bcf9f127ad459d75089d5b9575190d03483755e5))

### Code Refactoring

* **config:** refactoring configuration handling ([2c85ef3](https://github.com/MongoCamp/mongocamp-server/commit/2c85ef3adedea7bfab2fa5c3ee8538b63188493e))* Moved ConfigurationManager to ConfigurationService ([3da3d3a](https://github.com/MongoCamp/mongocamp-server/commit/3da3d3a569534c692d5e041a7ae3d548746e1164))* Renamed JsonResult to JsonValue ([a3a6d63](https://github.com/MongoCamp/mongocamp-server/commit/a3a6d638a7fd1cd1e3d13c63b1b9e595d1d50590))* Use same key for Database or Environment loaded Keys ([c3aa688](https://github.com/MongoCamp/mongocamp-server/commit/c3aa68813f22e225326c5bda47d85a4d22851eef))

### Features

* added routes for MongoCampConfiguration ([3fb6ba6](https://github.com/MongoCamp/mongocamp-server/commit/3fb6ba6a9191fd96e51a2797c3abfb7a8cfbc94f))* Caching for Configuration ([108b314](https://github.com/MongoCamp/mongocamp-server/commit/108b314c2c60d1974baef82d1f7efd7cde4dd60f))* Cleanup for Token DB for not working TTL Indices ([ec1c1be](https://github.com/MongoCamp/mongocamp-server/commit/ec1c1bedc5ac969b2bffc8958f43f0cc8eac47f2))* download plugins by url on server startup ([019f7ca](https://github.com/MongoCamp/mongocamp-server/commit/019f7cac9e54e842ca77d7ac4c3be8a3857f986e))* **events:** Added old values to Document Events ([4851bbc](https://github.com/MongoCamp/mongocamp-server/commit/4851bbc24ff3abe366f17eef2a3bed99e69feed7)), closes [#36](https://github.com/MongoCamp/mongocamp-server/issues/36)

### Maintenance

* **dependencies:** Removed unnecessary dependency override for slf4j ([eff6fba](https://github.com/MongoCamp/mongocamp-server/commit/eff6fba68fb9c3ab8dff3950f82cb610e9284607))* **dependencies:** Update 19 dependencies and SBT ([36bb0b9](https://github.com/MongoCamp/mongocamp-server/commit/36bb0b9a520cf20c08739d05595e1ad0f875c5c8))
## [1.2.1]() (2022-07-24)


### Bug Fixes

* changes for events in jobs ([f4e568f](https://github.com/MongoCamp/mongocamp-server/commit/f4e568f7358174d6ec282db9eb8e75bca9a5b758))

### Features

* Events for Jobs Plugin ([5e26d49](https://github.com/MongoCamp/mongocamp-server/commit/5e26d49ca040f04c2821784aa955efdeb15a73eb))* **gitpod:** First Try to code at gitpod ([7e2f9ea](https://github.com/MongoCamp/mongocamp-server/commit/7e2f9ea0de35d52e732b494aabf53d5704ce8ed5))* **jobs:** Moved JobPlugin to  `plugin` ([3a8afb8](https://github.com/MongoCamp/mongocamp-server/commit/3a8afb868708ced8c89d720756e2b1eda64c94cc))
## [1.2.0]() (2022-07-21)


### Bug Fixes

* missing return type ([27e5685](https://github.com/MongoCamp/mongocamp-server/commit/27e568510d75ccc31466054aebef7602023ffe40))

### Features

* Added Quartz scheduling methods ([423b16f](https://github.com/MongoCamp/mongocamp-server/commit/423b16fb557213073856db15691973966f627c97)), closes [#31](https://github.com/MongoCamp/mongocamp-server/issues/31)* Added some more reflection methods ([8e7240c](https://github.com/MongoCamp/mongocamp-server/commit/8e7240c54f0c83b58894bfbddb9ffcac1fa793cb)), closes [#31](https://github.com/MongoCamp/mongocamp-server/issues/31)* Routes for Jobs ([340c7a8](https://github.com/MongoCamp/mongocamp-server/commit/340c7a828368bdd2ceb32d547dfad50f81d61969)), closes [#31](https://github.com/MongoCamp/mongocamp-server/issues/31)* Routes for Jobs ([daa167b](https://github.com/MongoCamp/mongocamp-server/commit/daa167b0d6f66b10fb8b8ef7d5fa0d0134390ee5)), closes [#31](https://github.com/MongoCamp/mongocamp-server/issues/31)
## [1.1.1]() (2022-07-15)


### Bug Fixes

* Exception by Change in BsonConverter ([d85fd22](https://github.com/MongoCamp/mongocamp-server/commit/d85fd22d74c2d43bf2ccfef9098c3d9249e7b990)), closes [#30](https://github.com/MongoCamp/mongocamp-server/issues/30)
## [1.1.0]() (2022-07-13)


### Bug Fixes

* Activate Server Plugin on startup ([b234b52](https://github.com/MongoCamp/mongocamp-server/commit/b234b5252aa53afe766f4ccc45c80ba8051f1a68))* cleanup ([48ce013](https://github.com/MongoCamp/mongocamp-server/commit/48ce013fa6df734ed744c20dfc9dd4d1495a01ab))* recursive BsonConverter.asMap for List of Documents ([526bd98](https://github.com/MongoCamp/mongocamp-server/commit/526bd982980211544b0a45fe3b0798583733c4dd)), closes [#28](https://github.com/MongoCamp/mongocamp-server/issues/28)

### Code Refactoring

* Moved RoutesPlugin and FilePlugin to package plugin ([a8cbfff](https://github.com/MongoCamp/mongocamp-server/commit/a8cbfff6e0f86937f6c0eebfa6ebcb78de2a6cad))

### Features

* Sever LifeCycle Hooks ([5274679](https://github.com/MongoCamp/mongocamp-server/commit/527467968459ed807bebebae10b7750dd9cf42fa))

### Maintenance

* 7 Dependency Updates ([a73b98d](https://github.com/MongoCamp/mongocamp-server/commit/a73b98dcc93e9b2502e118f301d2f8178c7259e1))* update version of `micrometer-core` ([fdf6727](https://github.com/MongoCamp/mongocamp-server/commit/fdf6727d343b7972189def40ac1bafded05e1443))
## [1.0.1]() (2022-06-16)


### Bug Fixes

* Add id to FileInformation and rename method on buckets for valid openapi specification ([fe39f0e](https://github.com/MongoCamp/mongocamp-server/commit/fe39f0e5188ae0f154c6d9aaa8df7e20eec29258))* ChangeLog Generation Error ([0aefaa6](https://github.com/MongoCamp/mongocamp-server/commit/0aefaa6b75b3b51afa7be6960337e061e548de9a))* collection status from other database collection ([3a61031](https://github.com/MongoCamp/mongocamp-server/commit/3a61031dfe5543054d1a9ba1223dd7500b29ff9f))* convert bson ids in one method ([8529163](https://github.com/MongoCamp/mongocamp-server/commit/8529163cc80b64cedba7adc344a752186740ef46))* Date in Request Logging ([84a1b9a](https://github.com/MongoCamp/mongocamp-server/commit/84a1b9a26d6ed276c7d58ddeb964e6ad9a46cf0d)), closes [Issue#19](https://github.com/Issue/issues/19)* Delete wrong Collection from GridFsFileAdapter ([4c57400](https://github.com/MongoCamp/mongocamp-server/commit/4c5740058b68e20e886290a33f053f88d241a658))* Disabled logger for MongoCampException ([fa6fa79](https://github.com/MongoCamp/mongocamp-server/commit/fa6fa79c8de46018690935ff8e41e40c41e7ec2f))* **file:** Fix Delete for GridFsFileAdapter ([011a272](https://github.com/MongoCamp/mongocamp-server/commit/011a2728b387ee08c42b80fad73385447fdf1831))* filter routes with _id field needs to be converted ([fe2b8f5](https://github.com/MongoCamp/mongocamp-server/commit/fe2b8f525dac208d88201599fc4697a4d151e500))* fixed empty role name or userId to add ([eff57e7](https://github.com/MongoCamp/mongocamp-server/commit/eff57e7b42ae0998e9f7f4bc80e23ab53c1fb3d9))* For events without duration use summary instead of timer ([4ef8bff](https://github.com/MongoCamp/mongocamp-server/commit/4ef8bff6d57bc9a96d3fb04876b8670d1402a1c7))* Type and some other small errors at schema generation ([dce548f](https://github.com/MongoCamp/mongocamp-server/commit/dce548f024fb355a59d837b513b408657139015e))* update many routs needs conversion to OperationMap ([0adb6ab](https://github.com/MongoCamp/mongocamp-server/commit/0adb6aba9c5edcf11c67ffcbc8a923619718f689))* Wrong Return Value for cache control ([bf7ca58](https://github.com/MongoCamp/mongocamp-server/commit/bf7ca58c42baf03a7a6210d8c5c66d028b94c666))

### Code Refactoring

* add document routes for mor RESTlike route naming ([1831ac5](https://github.com/MongoCamp/mongocamp-server/commit/1831ac51e392a2145d0e4aa50b59087bd70dcf02))* add document routes for mor RESTlike route naming ([3c30a41](https://github.com/MongoCamp/mongocamp-server/commit/3c30a41b2cce1f427b65981d627aef65765e9680))* Extract CollectionBaseRoute from BaseRoute ([ef8b870](https://github.com/MongoCamp/mongocamp-server/commit/ef8b8709bed1e64c4dfdd260b1e8e7b5d459442c))* Extract Collections to own API Routes ([3300414](https://github.com/MongoCamp/mongocamp-server/commit/3300414c02916eb943242e2a9579a1404ff57a70))* Extract Routes for Database Routes ([446daa1](https://github.com/MongoCamp/mongocamp-server/commit/446daa127ecac2f9a326c8263ebf5b81ee0472a5))* fix test for BucketSuite ([2452c5c](https://github.com/MongoCamp/mongocamp-server/commit/2452c5c6d307e44383bb1be51c6725aee9da0375))* fix test for BucketSuite ([896c9d4](https://github.com/MongoCamp/mongocamp-server/commit/896c9d46127f9ac889d62799328b891cbcc07e81))* Fixed Typos and `rename` functions ([466ccff](https://github.com/MongoCamp/mongocamp-server/commit/466ccff4056e16a22a771a2bafcb19e5e3f51e32))* min port for mongodb and http server ([7cb0c4a](https://github.com/MongoCamp/mongocamp-server/commit/7cb0c4ae9ccba618b5e583ea91effeccdf883fd4))* Move from QuadStingray/mongocamp to  mongocamp/mongocamp-server ([8c1dfb9](https://github.com/MongoCamp/mongocamp-server/commit/8c1dfb9c0b0172f0867948c65c42c4caae6a4fa2))* Moved Configuration for BucketSuffixes to BucketInformation.scala ([70e4e6e](https://github.com/MongoCamp/mongocamp-server/commit/70e4e6e9c53d2cd6b16b39937f3d1d2d54cc130c))* Removed "READ" Routes and spitted to DocumentRoutes and CollectionRoutes ([fecde9e](https://github.com/MongoCamp/mongocamp-server/commit/fecde9e5bf4203a8fc3de2ea779f36c48dd2d90c))* Removed ExecutionContext.global ([1bb961d](https://github.com/MongoCamp/mongocamp-server/commit/1bb961d2a39665d596f357b83ae4fc4c49540052))* Rename Api Documents to Document ([c438152](https://github.com/MongoCamp/mongocamp-server/commit/c4381521a68b1b12cc1c4df29a9634ce167044a2))* Rename method to convertFields ([bfb7b42](https://github.com/MongoCamp/mongocamp-server/commit/bfb7b42daf6ea791eb4ed9bf2fdddfecf27349b0))* rename userRole to role ([63678c3](https://github.com/MongoCamp/mongocamp-server/commit/63678c3ae571ba86b89872ecfbf07b8719ed4165))* rename vals to endpoints ([cacfbec](https://github.com/MongoCamp/mongocamp-server/commit/cacfbeca590c348242cbf48a03388a186188846b))* rename vals to endpoints ([bae1baf](https://github.com/MongoCamp/mongocamp-server/commit/bae1baf2e0d62080f7ce45c426c06ad421d905c1))* Replaced `com.sfxcode.nosql.mongo` with `dev.mongocamp.driver.mongodb` ([86e97ca](https://github.com/MongoCamp/mongocamp-server/commit/86e97caf84c47add477a92d18235d84c1c2770a3))* Singular name for package ([d7f2fbe](https://github.com/MongoCamp/mongocamp-server/commit/d7f2fbe8958e7f4fc112b49d42d0b795b809bfaa))* **test:** simplify test request execution ([910a0be](https://github.com/MongoCamp/mongocamp-server/commit/910a0bed7a2d8a0b69bf8f030584b0484aa25733))* typo in plugin list name ([c2bca46](https://github.com/MongoCamp/mongocamp-server/commit/c2bca46b7d46969579d65b1b674567a42f3262a9))

### Features

* `AuthInputAllMethods` and `AuthInputBearerWithBasic` added ([dadf7bb](https://github.com/MongoCamp/mongocamp-server/commit/dadf7bb7816ba6befcb5bab34cf2ca1902aa1705))* Added Filter to get Route all documents ([6e40be2](https://github.com/MongoCamp/mongocamp-server/commit/6e40be23d90c2aa08e88cc2ebeea8bcbaf9ab8b9))* Analyze Collection ([cca0fa5](https://github.com/MongoCamp/mongocamp-server/commit/cca0fa53bdf567dc914275d826ef18ac0dd20e6a))* **auth:** Added Route to check isAuthenticated ([0c51f3b](https://github.com/MongoCamp/mongocamp-server/commit/0c51f3bd5b9fdea0f6ace4fc428bc957eca15126))* **auth:** Route to check Authenticated ([f99427c](https://github.com/MongoCamp/mongocamp-server/commit/f99427c2d126fa9d5fbac03dc8eee5229ecc4efa)), closes [Issue#20](https://github.com/Issue/issues/20)* Bucket Api to List, Get and Delete Buckets ([f1b055c](https://github.com/MongoCamp/mongocamp-server/commit/f1b055ccdad36949c4eeda742f1e1d3fb08dd5cf))* cache tokens to database ([3a87e08](https://github.com/MongoCamp/mongocamp-server/commit/3a87e084b1b1cbfb1f70d0cb46153bd3f257b9b9))* changed some defaults for container ([12ca66d](https://github.com/MongoCamp/mongocamp-server/commit/12ca66da6752e6de350e42d85cd52198599c8c84))* Collections by Database ([c25fe73](https://github.com/MongoCamp/mongocamp-server/commit/c25fe731454a9740d4793f9d9b5d97cd8343cde9))* **Cors:** Access Control Expose Headers ([835975d](https://github.com/MongoCamp/mongocamp-server/commit/835975d036ed68dea1ae8a991ff9bccf6c73d43c))* Delete File by Adapter Holder ([b851a74](https://github.com/MongoCamp/mongocamp-server/commit/b851a745f29201730db80c943a6553912be2bf9c))* Dynamic Plugin Loading at StartUp ([2f65e6e](https://github.com/MongoCamp/mongocamp-server/commit/2f65e6e097c5e839d266fdd2e8851f4892452888)), closes [Issue#21](https://github.com/Issue/issues/21) [Issue#9](https://github.com/Issue/issues/9)* **Endpoint:** Collection Fields ([f953cac](https://github.com/MongoCamp/mongocamp-server/commit/f953cace4a89cd40792220849e8f0c67b3372d7e))* **Endpoint:** Collection Fields ([012b24b](https://github.com/MongoCamp/mongocamp-server/commit/012b24b17f7ef104ec63aba3e2929fbd90071fbe))* **file:** FileInformation instead of Map[String, Any] as response ([d0c758a](https://github.com/MongoCamp/mongocamp-server/commit/d0c758a3a6364dd2345493d55d847c27416bdacb))* **file:** Implement File Download ([75cdd01](https://github.com/MongoCamp/mongocamp-server/commit/75cdd014488835794c9be107f94224f4aa6ba063))* **file:** Implement File Upload ([a7ef597](https://github.com/MongoCamp/mongocamp-server/commit/a7ef597b380752c647df970f30d0b9cd5e3f0e5c))* **file:** Implement Routes for Files ([a31b2b1](https://github.com/MongoCamp/mongocamp-server/commit/a31b2b1f80a046c669b123f65d33e39c71eae99e))* **file:** Use other FilePlugin ([c08ac98](https://github.com/MongoCamp/mongocamp-server/commit/c08ac98e591638ff0fe5f47116cc5a31d2da00a0)), closes [Issue#13](https://github.com/Issue/issues/13)* Generate JsonSchema for Collection ([60c9a1d](https://github.com/MongoCamp/mongocamp-server/commit/60c9a1dd285659f75e543f714d66f66cb33be0d4))* Grants for Buckets and Collections ([9fb9eca](https://github.com/MongoCamp/mongocamp-server/commit/9fb9eca217c941f2c4b06762609a78eb0d7d3a75))* Ignore plugins ([7f35304](https://github.com/MongoCamp/mongocamp-server/commit/7f35304a6a6043ecff66a465b6f6566d08afa9b1))* IndexOptions now optional in requests ([f77ecfa](https://github.com/MongoCamp/mongocamp-server/commit/f77ecfaed6f9ca409d20579ed806c025e2e95924))* Load Configurations at global place ([9a91164](https://github.com/MongoCamp/mongocamp-server/commit/9a9116464f344d1f0ce82055a08cabf8dffd30b9))* Load Routes and File Adapter by Reflection ([573f4d7](https://github.com/MongoCamp/mongocamp-server/commit/573f4d7fbbf5497d6c643a395d60e30286e0d0f3))* Metrics Monitoring ([af3f2ba](https://github.com/MongoCamp/mongocamp-server/commit/af3f2ba89adf88836af99040283934c709655853))* Migration to Tapir 0.20.1 ([83405bb](https://github.com/MongoCamp/mongocamp-server/commit/83405bbff6fcfff9ea3e5f11072caf2e1a15e429))* migration to Tapir 1.0.0-RC3 ([79537e8](https://github.com/MongoCamp/mongocamp-server/commit/79537e888f85b6c865efbee997a0065efd2950d7))* more auth methods ([4675ef1](https://github.com/MongoCamp/mongocamp-server/commit/4675ef180c6818a451c7f3f1960b4041180b112a))* Publish Events for many Events to EventStream ([48c9961](https://github.com/MongoCamp/mongocamp-server/commit/48c99610b98e6ded5ed67cee466db6c10aac7737))* Reload UserInfos for Refresh or Profile Route ([be05407](https://github.com/MongoCamp/mongocamp-server/commit/be0540746bdce9c012245bae12ba887b78acab24))* Update FileInformation Request ([385626c](https://github.com/MongoCamp/mongocamp-server/commit/385626c322033a3b11d01762e79b30f3b62b4c19))* update to Tapir 1.0.0 ([bc94f6a](https://github.com/MongoCamp/mongocamp-server/commit/bc94f6a9c09d6875687294dbbd6eddc928270f19))* Use EventListener and EventStream for RequestLogging ([bc7743e](https://github.com/MongoCamp/mongocamp-server/commit/bc7743e5429852a0b390ff8521f15e6e95a814c7))

### Maintenance

* 5 dependency updates ([1ba3d79](https://github.com/MongoCamp/mongocamp-server/commit/1ba3d79ccc8ac30b89e1cb7c4c2962e2063a83f3))* DependencyUpdate "de.flapdoodle.embed" % "de.flapdoodle.embed.mongo" % "3.4.3" % Test ([664353e](https://github.com/MongoCamp/mongocamp-server/commit/664353e288c9109482bfe41103e30b8743166c42))* DependencyUpdates joda-time, jwt-scala ([22859ea](https://github.com/MongoCamp/mongocamp-server/commit/22859ea541807b612ec567157384fb33237be321))* DependencyUpdates sfxcode, sttClient, embed.mongo ([d03719c](https://github.com/MongoCamp/mongocamp-server/commit/d03719cb9546677f8f1edd9276de0be3923210ad))* DependencyUpdates sfxcode, sttClient, embed.mongo ([00a7c8d](https://github.com/MongoCamp/mongocamp-server/commit/00a7c8db67a6104a994f993433b4cc2846531f5b))* DependencyUpdates sttClient ([af7eed9](https://github.com/MongoCamp/mongocamp-server/commit/af7eed9db1f18b5a943897cab131bc6373cc3ae2))* DependencyUpdates Tapir, Circe and scaffeine ([503b493](https://github.com/MongoCamp/mongocamp-server/commit/503b49380e0d9ab2db2b29ebf0e87749d9d21add))

### Reverts

* CollectionSuite reverted ([68f0e3e](https://github.com/MongoCamp/mongocamp-server/commit/68f0e3e38295e5a81fd7317fad41335db236373e))* DatabaseSuite reverted ([21fece2](https://github.com/MongoCamp/mongocamp-server/commit/21fece2bf33aca61bd1895fdd97b0a0a5ecc4d3a))
## [0.3.4]() (2022-02-26)


### Bug Fixes

* Build Pipelines ([7d9062e](https://github.com/MongoCamp/mongocamp-server/commit/7d9062ee3e3290a950084ceb8be9a0054f3b9ddb))* Build Pipelines ([dee52a4](https://github.com/MongoCamp/mongocamp-server/commit/dee52a4154856089d9dc7b99bea72ae4c6fa73cb))* Build Pipelines ([4944b8e](https://github.com/MongoCamp/mongocamp-server/commit/4944b8ee8b9a809f8d74663bbf53fee8eed1c1d6))* Build Pipelines ([684b446](https://github.com/MongoCamp/mongocamp-server/commit/684b4462858621a1546101cf5d963bbd6fc61e26))* Build Pipelines ([0266cfe](https://github.com/MongoCamp/mongocamp-server/commit/0266cfe8dc6dab0d03de0253d24a755d02ef881a))* **header:** Added Header Interceptor for more Headers ([605acc6](https://github.com/MongoCamp/mongocamp-server/commit/605acc6fd41b79aaf82d26024aa26f6d3d6877f4))* Http-Methode PATCH for Updates ([60e4be6](https://github.com/MongoCamp/mongocamp-server/commit/60e4be65186ef64d09848fb1fb9f3612936e8009))* updateUser Fields in mongodb ([0c5d9dc](https://github.com/MongoCamp/mongocamp-server/commit/0c5d9dc1f5d42dcb7d7a6370d118bd175a03706c))

### Code Refactoring

* **auth:** UserName to UserId renamed ([c62d0cc](https://github.com/MongoCamp/mongocamp-server/commit/c62d0cc166cb80fd3b9d9432a93a579acaed18dc))* **Mongo:** FindAll Route ([16f8184](https://github.com/MongoCamp/mongocamp-server/commit/16f8184b5970d8fd4e98ff514f816afd80ab8aa6))* Rename AuthToken to ApiKey ([ccb26b4](https://github.com/MongoCamp/mongocamp-server/commit/ccb26b41a1726b98ae435301389c640dc94fccd0))* Rename MongoRest to MongoCamp ([5601e19](https://github.com/MongoCamp/mongocamp-server/commit/5601e196a43576919be17aa573bec9ec9aa7196f))* Switch to default Port 8080 ([e716073](https://github.com/MongoCamp/mongocamp-server/commit/e716073da955fa657480b873e9c85902cfb5fcb4))

### Features

* **auth:** Crud-Functions for User ([898a5db](https://github.com/MongoCamp/mongocamp-server/commit/898a5db9991ee20ff9dee304bbda6bf5bcc77b8e))* **auth:** Implementing Login Methods ([dc04f41](https://github.com/MongoCamp/mongocamp-server/commit/dc04f415b2fae99440029c95c45198a6b33ebb18))* **auth:** Implementing Login Methods ([2b4172d](https://github.com/MongoCamp/mongocamp-server/commit/2b4172de1eb3617a7e5c403fd369edaab735ac2e))* **auth:** Implementing StaticAuthHolder ([45525c0](https://github.com/MongoCamp/mongocamp-server/commit/45525c00bb3ba4adf4dc87585b24ab75482118dc))* Build Docker Container ([fd681af](https://github.com/MongoCamp/mongocamp-server/commit/fd681af293f08b686d08d1c07445b3801f42993f))* **chore:** Git ([019d055](https://github.com/MongoCamp/mongocamp-server/commit/019d055c92be95f12c64a6407c69208cb535892b))* Crud-Functions for UserRole ([628709a](https://github.com/MongoCamp/mongocamp-server/commit/628709a9fdc563643c3557314740413a14b9c112))* **Documentation:** Start ([ea268b3](https://github.com/MongoCamp/mongocamp-server/commit/ea268b30ff2fe10997703b93ff1d53908d098fd5))* **Documentation:** Start ([8bb0085](https://github.com/MongoCamp/mongocamp-server/commit/8bb00857f1fbdaccde7d95f56d1f47de0e7579c0))* **Documentation:** Start ([89e5bd3](https://github.com/MongoCamp/mongocamp-server/commit/89e5bd334c446467b9a111aaf896ee14e32fb0a0))* Initial Project Setup ([2da91bf](https://github.com/MongoCamp/mongocamp-server/commit/2da91bf348c241ac31459055b9460898100318a7))* MongoAuthHolder with Sample Data on StartUp ([dd86c87](https://github.com/MongoCamp/mongocamp-server/commit/dd86c87aeb9e12fe61b47b08fcc2b731c7cb0a3c))* **Mongo:** FindAll Route ([3dc3a64](https://github.com/MongoCamp/mongocamp-server/commit/3dc3a64b38384278e2c6f51778ea9ec4e2dd1184))* **Mongo:** FindAll Route ([bdc5ef0](https://github.com/MongoCamp/mongocamp-server/commit/bdc5ef01acdf97fb47676fb53bfc161269ed2b84))* Pagination for Find and Aggregation Routes ([1df577a](https://github.com/MongoCamp/mongocamp-server/commit/1df577a0c77055d11d4d9ef9dd9f3f39c2980508))* Pagination for Find and Aggregation Routes ([d8b82f4](https://github.com/MongoCamp/mongocamp-server/commit/d8b82f49ae9a6c71ae8fe4b6542a563cd3725315))* Pagination for List of Users and UserRoles ([815daa9](https://github.com/MongoCamp/mongocamp-server/commit/815daa9e872c93905bb4d4bf1383ca46e876b9f0))* RequestLogging ([cec1895](https://github.com/MongoCamp/mongocamp-server/commit/cec189546bb97ddd303ea0a5c85ddcc088fb99a3))* Securing Routes ([4c761dc](https://github.com/MongoCamp/mongocamp-server/commit/4c761dcade34d7db964f2d7d97caab0daad01438))* Workflow fix ([81d467e](https://github.com/MongoCamp/mongocamp-server/commit/81d467ef5a4bde61fd2690c5f1d8f20bc5deea29))* Workflow fix ([6897ec7](https://github.com/MongoCamp/mongocamp-server/commit/6897ec7b12a3f607bbf6fb2de877580ad4c421e2))

### Maintenance

* **Config:** Change Docs Serve Port to 5555 ([4f8501b](https://github.com/MongoCamp/mongocamp-server/commit/4f8501b6d9f1472d7fb1847a5da6ff7f071b1245))* **Git:** Fix defected git files ([6193fb1](https://github.com/MongoCamp/mongocamp-server/commit/6193fb1809139b56db02ac1ee978a4d5735d59e5))

[v1.5.4]: https://github.com/MongoCamp/mongocamp-server/compare/v1.5.2...v1.5.4
[v1.5.5]: https://github.com/MongoCamp/mongocamp-server/compare/v1.5.4...v1.5.5
[v1.5.6]: https://github.com/MongoCamp/mongocamp-server/compare/v1.5.5...v1.5.6
[v1.5.7]: https://github.com/MongoCamp/mongocamp-server/compare/v1.5.6...v1.5.7
[v1.5.8]: https://github.com/MongoCamp/mongocamp-server/compare/v1.5.7...v1.5.8
[v1.5.9]: https://github.com/MongoCamp/mongocamp-server/compare/v1.5.8...v1.5.9
[v1.5.10]: https://github.com/MongoCamp/mongocamp-server/compare/v1.5.9...v1.5.10
[v1.6.0]: https://github.com/MongoCamp/mongocamp-server/compare/v1.5.10...v1.6.0
[v1.6.1]: https://github.com/MongoCamp/mongocamp-server/compare/v1.6.0...v1.6.1
[v1.6.2]: https://github.com/MongoCamp/mongocamp-server/compare/v1.6.1...v1.6.2
[v1.6.3]: https://github.com/MongoCamp/mongocamp-server/compare/v1.6.2...v1.6.3
[v1.6.4]: https://github.com/MongoCamp/mongocamp-server/compare/v1.6.3...v1.6.4
[v1.7.0]: https://github.com/MongoCamp/mongocamp-server/compare/v1.6.4...v1.7.0
[v1.7.1]: https://github.com/MongoCamp/mongocamp-server/compare/v1.7.0...v1.7.1
[v1.8.1]: https://github.com/MongoCamp/mongocamp-server/compare/v1.7.1...v1.8.1
[v1.8.2]: https://github.com/MongoCamp/mongocamp-server/compare/v1.8.1...v1.8.2
[v1.9.0]: https://github.com/MongoCamp/mongocamp-server/compare/v1.8.2...v1.9.0
[v1.9.1]: https://github.com/MongoCamp/mongocamp-server/compare/v1.9.0...v1.9.1
[v1.9.2]: https://github.com/MongoCamp/mongocamp-server/compare/v1.9.1...v1.9.2
[v2.0.0]: https://github.com/MongoCamp/mongocamp-server/compare/v1.9.2...v2.0.0
