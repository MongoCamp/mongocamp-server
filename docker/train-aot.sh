#!/usr/bin/env bash
# Writes the AOT cache of the image: starts the server with a temporary database, sends typical requests and saves the loaded classes and the
# profiles of the methods. The server then starts in about 3 instead of 5 seconds. Runs while the image is built (Dockerfile, stage aot).
set -euo pipefail

SERVER_HOME="${SERVER_HOME:-/opt/mongocamp}"
WORK="$(mktemp -d)"
LOG="$WORK/server.log"
API="http://127.0.0.1:8080"
# the cache only fits to the layout of the object headers that start.sh selects, the GC can be another one
JVM=(-Xmx1g -XX:+UseG1GC -XX:+UseCompactObjectHeaders)
JARS=("$SERVER_HOME"/jars/*.jar)
CLASS_PATH="$(IFS=:; echo "${JARS[*]}")"

fail() { echo "train-aot: $*" >&2; tail -30 "$LOG" >&2 || true; exit 1; }

mkdir "$WORK/db"
mongod --dbpath "$WORK/db" --port 27099 --bind_ip 127.0.0.1 > "$WORK/mongod.log" 2>&1 & MONGO=$!
trap 'kill "$MONGO" 2>/dev/null || true' EXIT
for _ in {1..60}; do (: < /dev/tcp/127.0.0.1/27099) 2>/dev/null && break; sleep 0.5; done

CONNECTION_HOST=127.0.0.1 CONNECTION_PORT=27099 CONNECTION_DATABASE=train PLUGINS_DIRECTORY="$WORK/plugins" \
  java "${JVM[@]}" -XX:AOTMode=record "-XX:AOTConfiguration=$WORK/server.aotconf" -cp "$CLASS_PATH" dev.mongocamp.server.Server > "$LOG" 2>&1 & SERVER=$!
for _ in {1..120}; do curl -fs "$API/version" > /dev/null 2>&1 && break; kill -0 "$SERVER" 2>/dev/null || fail "the server ended"; sleep 0.5; done

# the server can answer before it has created the user admin
for _ in {1..60}; do grep -q '^\* Password: ' "$LOG" && break; kill -0 "$SERVER" 2>/dev/null || fail "the server ended"; sleep 0.5; done
PASSWORD="$(sed -n 's/^\* Password: //p' "$LOG")"
[ -n "$PASSWORD" ] || fail "no password in the log"
TOKEN="$(curl -fsS -H 'Content-Type: application/json' -d "{\"userId\":\"admin\",\"password\":\"$PASSWORD\"}" "$API/auth/login" | sed -n 's/.*"authToken":"\([^"]*\)".*/\1/p')"
[ -n "$TOKEN" ] || fail "no login"
# every request has to succeed, otherwise the profile is the one of an error
request() { curl -fsS -o /dev/null -H "Authorization: Bearer $TOKEN" "$@" || fail "request failed: ${*: -1}"; }

C="$API/mongodb/collections/train"
DOCUMENT='{"name":"Anna Example","age":31,"score":1.5,"when":{"$date":"2024-05-01T10:00:00Z"},"tags":["a","b"],"address":{"city":"Town","zip":"12345"}}'
request -H 'Content-Type: application/json' -X PUT -d "$DOCUMENT" "$C/documents?n=[1-2000]"
request "$C/documents?filter=name:Anna*&sort=age&rowsPerPage=50&page=[1-1000]"
request "$API/mongodb/collections?n=[1-300]"
request "$API/auth/profile?n=[1-300]"
request "$API/admin/roles?n=[1-300]"
request "$C/documents/count?filter=age:31&n=[1-200]"
request -H 'Content-Type: application/json' -d '{"pipeline":[{"stage":"group","value":{"_id":"$name","n":{"$sum":1}}}],"allowDiskUse":false}' "$C/aggregate?n=[1-200]"
request "$C/documents/export?format=ndjson&n=[1-10]"
request "$C/schema"
head -c 2000000 /dev/urandom > "$WORK/file.bin"
request -X PUT -F "file=@$WORK/file.bin" -F 'metaData={}' "$API/mongodb/buckets/train/files?fileName=[1-50].bin"
FILE_ID="$(curl -fsS -H "Authorization: Bearer $TOKEN" "$API/mongodb/buckets/train/files" | grep -oE '[0-9a-f]{24}' | head -1)"
request "$API/mongodb/buckets/train/files/$FILE_ID/file?n=[1-200]"

# the configuration is written when the server ends
kill -TERM "$SERVER"; wait "$SERVER" || true
[ -s "$WORK/server.aotconf" ] || fail "no AOT configuration"
java "${JVM[@]}" -XX:AOTMode=create "-XX:AOTConfiguration=$WORK/server.aotconf" "-XX:AOTCache=$SERVER_HOME/server.aot" -cp "$CLASS_PATH"
[ -s "$SERVER_HOME/server.aot" ] || fail "no AOT cache"
ls -lh "$SERVER_HOME/server.aot"
rm -rf "$WORK"
