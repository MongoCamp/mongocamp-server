#!/bin/bash
# asks the server for /health, the image has no curl
host="${SERVER_INTERFACE:-127.0.0.1}"
[ "$host" = "0.0.0.0" ] && host=127.0.0.1
exec 3<> "/dev/tcp/$host/${SERVER_PORT:-8080}" || exit 1
printf 'GET /health HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n' >&3
read -r -t 5 _ status _ <&3
[ "$status" = 200 ]
