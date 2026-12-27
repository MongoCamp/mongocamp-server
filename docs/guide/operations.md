# Operations

## Reverse proxy with TLS

The server does not speak TLS. Run it behind a reverse proxy that does, and do not publish its port to others, for example with `"127.0.0.1:8080:8080"` in the compose file.

An example for nginx on the same host:

```nginx
# in the http block
limit_req_zone $binary_remote_addr zone=login:10m rate=30r/m;

server {
    listen 443 ssl;
    server_name mongocamp.example.com;

    ssl_certificate     /etc/nginx/tls/fullchain.pem;
    ssl_certificate_key /etc/nginx/tls/privkey.pem;

    # slow clients
    client_header_timeout 10s;
    client_body_timeout   60s;
    send_timeout          60s;

    # FILE_UPLOAD_MAX_BYTES, the default is 4 GiB
    client_max_body_size 4g;

    proxy_http_version 1.1;
    proxy_set_header Host              $host;
    proxy_set_header X-Forwarded-For   $proxy_add_x_forwarded_for;
    proxy_set_header X-Forwarded-Proto $scheme;
    # imports and copies of big collections answer late
    proxy_read_timeout 1h;

    location = /auth/login {
        limit_req zone=login burst=10 nodelay;
        limit_req_status 429;
        proxy_pass http://127.0.0.1:8080;
    }

    location / {
        proxy_pass http://127.0.0.1:8080;
    }
}
```

nginx receives the whole body of a request before it sends it to the server. It needs the disk space for the uploads that run at the same time.

The access log of the proxy contains the full URL, with the filters of queries and the tokens of signed file links. Protect it like the data.

### Client address

Behind a proxy all clients have the address of the proxy, and they share the limits for failed logins. With the example above set `RATE_LIMIT_TRUSTED_PROXY_COUNT=1`. Count every proxy that adds an address to `X-Forwarded-For`: a CDN in front of nginx makes it `2`. A number that is too high lets clients choose their address. If the addresses of your proxies are fixed, `RATE_LIMIT_TRUSTED_PROXIES` is an alternative.

### Limit logins at the proxy

Checking a password is expensive on purpose (scrypt). The server calculates only a few at the same time, the others wait. If too many wait, or one waits for more than 10 seconds, it answers `503`, for every user. The limits for failed logins do not stop many parallel requests with correct passwords, so limit `/auth/login` at the proxy. Basic auth checks passwords too: limit the other paths as well or switch it off with `AUTH_BASIC=false`.

## Hardening

- Change the password of `admin`, or set a long `AUTH_ADMIN_PASSWORD` before the first start.
- Switch off the ways to log in that you do not use: `AUTH_BASIC`, `AUTH_TOKEN` (API keys), `AUTH_BEARER`.
- Keep `RATE_LIMIT_LOGIN`, `RATE_LIMIT_ADDRESS` and `RATE_LIMIT_USER` set. With several instances set `RATE_LIMIT_STORE=mongo`.
- Set `CORS_ORIGINS_ALLOWED` to the addresses of your web applications. An empty list allows all origins.
- Set `DOCS_OPENAPI=false` if clients do not need the OpenAPI document, and keep `DOCS_SWAGGER=false`.
- Raise `AUTH_PASSWORD_MIN_LENGTH` (default 8) if your rules need it.
- Do not publish the port of MongoDB and give the server an own MongoDB user instead of `root`.
- Load plugins only from sources that you trust, and keep `PLUGINS_ALLOW_HTTP` off.

The settings are described in [Environment Config](/config/environment) and [DB or Environment](/config/environment-db).

## Request log

With the [Request Logging plugin](/plugins/mongocamp/requestlogging) the server stores for every request among other things the user, the client address, the method, the URI, the status and the duration. The values of query parameters (except those of the paging) and the tokens of signed file links are replaced by `***`. The path with the names of collections and the ids of documents is stored.

These are personal data. The entries are deleted after `REQUESTLOGGING_RETENTION` (default 30 days). `REQUESTLOGGING_ENABLED=false` switches the log off. Both need a restart.

## Upgrade

1. Read the release notes and, coming from 1.x, [Migration to 2.0](/guide/migration-2.0).
2. Make a [backup](/guide/backup).
3. Set the new version, for example `MONGOCAMP_VERSION` of the compose file, and start the new containers:

   ```shell
   docker compose pull
   docker compose up -d
   ```

4. Check `/ready` and log in.

The way back is the [restore](/guide/backup#restore) of the backup with the former version of the server. Data that was written after the backup is lost.
