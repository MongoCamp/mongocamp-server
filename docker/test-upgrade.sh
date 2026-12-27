#!/usr/bin/env bash
# Fills a database with the last release of 1.x, starts the new image on it and checks that everything still works.
# Then the same with a dump of the updated database that is restored into an empty MongoDB, with the locks of a dead instance in it.
# usage: test-upgrade.sh <old image> <new image> [image of MongoDB]
set -euo pipefail

OLD_IMAGE="$1"
NEW_IMAGE="$2"
MONGO_IMAGE="${3:-mongocamp/mongodb:8.0}"
NAME="mongocamp-upgrade-$$"
DB=upgrade
WORK="$(mktemp -d)"
JSON='Content-Type: application/json'

cleanup() {
  local status=$?
  if [ "$status" != 0 ]; then
    for c in old new restored; do echo "== log of $c"; docker logs --tail 40 "$NAME-$c" 2>&1 || true; done
  fi
  docker rm -f "$NAME-old" "$NAME-new" "$NAME-restored" "$NAME-db" "$NAME-db2" > /dev/null 2>&1 || true
  docker network rm "$NAME" > /dev/null 2>&1 || true
  rm -rf "$WORK"
  exit "$status"
}
trap cleanup EXIT

fail() { echo "FAIL $*"; exit 1; }
same() { [ "$2" = "$3" ] || fail "$1: expected '$2', got '$3'"; echo "ok   $1"; }
# wait_for <seconds> <command...>
wait_for() {
  local seconds="$1"; shift
  for _ in $(seq "$seconds"); do if "$@" > /dev/null 2>&1; then return 0; fi; sleep 1; done
  fail "no success in $seconds seconds: $*"
}
mongo() { docker exec "$1" mongosh --quiet "$DB" --eval "$2"; }

start_db() {
  docker run -d --name "$1" --network "$NAME" "$MONGO_IMAGE" > /dev/null
  wait_for 60 docker exec "$1" mongosh --quiet --eval 'db.runCommand({ping: 1})'
}
# start_server <name> <image> <db>, sets URL
start_server() {
  docker run -d --name "$1" --network "$NAME" -p 127.0.0.1::8080 -e SERVER_PORT=8080 \
    -e CONNECTION_HOST="$3" -e CONNECTION_PORT=27017 -e CONNECTION_DATABASE="$DB" "$2" > /dev/null
  URL="http://$(docker port "$1" 8080/tcp | head -1)"
  wait_for 90 curl -fs "$URL/version"
}
login() { curl -fs -H "$JSON" -d "{\"userId\":\"$1\",\"password\":\"$2\"}" "$URL/auth/login" | jq -er .authToken; }
fire_time() { mongo "$1" 'print(Number(db.mc_jobs_TRIGGERS.findOne({JOB_NAME: "upgrade-job"})?.PREV_FIRE_TIME ?? 0))'; }
job_fired_after() { [ "$(fire_time "$1")" -gt "$2" ]; }

fill() {
  wait_for 60 bash -c "docker logs $NAME-old 2>&1 | grep -q '^\* Password: '"
  ADMIN_PASSWORD="$(docker logs "$NAME-old" 2>&1 | sed -n 's/^\* Password: //p')"
  local auth; auth="Authorization: Bearer $(login admin "$ADMIN_PASSWORD")"
  curl -fs -o /dev/null -X PUT -H "$auth" -H "$JSON" "$URL/admin/roles" \
    -d '{"name":"upgrade-role","isAdmin":false,"collectionGrants":[{"name":"upgrade-files","read":true,"write":true,"administrate":false,"grantType":"Bucket"}]}'
  curl -fs -o /dev/null -X PUT -H "$auth" -H "$JSON" "$URL/admin/users" \
    -d '{"userId":"upgrade-user","password":"upgrade-password","roles":["upgrade-role"]}'
  API_KEY="$(curl -fs -X PATCH -H "$auth" "$URL/admin/users/upgrade-user/apikey" | jq -er .value)"
  curl -fs -o /dev/null -X PUT -H "$auth" -H "$JSON" "$URL/system/jobs" \
    -d '{"name":"upgrade-job","group":"upgrade","className":"dev.mongocamp.server.jobs.CleanUpTokenJob","description":"","cronExpression":"0/5 * * ? * * *","priority":1}'
  head -c 600000 /dev/urandom > "$WORK/file.bin"
  FILE_ID="$(curl -fs -X PUT -H "$auth" -F "file=@$WORK/file.bin" -F 'metaData={"origin":"1.x"}' "$URL/mongodb/buckets/upgrade-files/files?fileName=file.bin" | jq -er '.insertedIds[0]')"
  curl -fs -o /dev/null -X PATCH -H "$auth" -H "$JSON" -d '{"value":"3600"}' "$URL/system/configurations/FILE_CACHE_AGE"
  wait_for 30 job_fired_after "$NAME-db" 1
}

# check <db>
check() {
  local auth files="$URL/mongodb/buckets/upgrade-files/files/$FILE_ID/file"
  auth="Authorization: Bearer $(login admin "$ADMIN_PASSWORD")" || fail "login of the admin"
  login upgrade-user upgrade-password > /dev/null || fail "login of the user"
  # the first login replaced the hash of the password
  login upgrade-user upgrade-password > /dev/null || fail "second login of the user"
  echo "ok   logins"
  curl -fs -H "X-AUTH-APIKEY: $API_KEY" -o "$WORK/download.bin" "$files" || fail "download with the API key"
  cmp "$WORK/file.bin" "$WORK/download.bin" || fail "the file has another content"
  echo "ok   API key, grant of the role and content of the file"
  same "a role without the grant" 403 "$(curl -s -o /dev/null -w '%{http_code}' -H "X-AUTH-APIKEY: $API_KEY" "$URL/system/jobs")"
  same "own configuration" 3600 "$(curl -fs -H "$auth" "$URL/system/configurations/FILE_CACHE_AGE" | jq -r .value)"
  same "new default" true "$(curl -fs -H "$auth" "$URL/system/configurations/CORS_HEADERS_ALLOWED" | jq '.value | index("Range") != null')"
  same "job is listed" 1 "$(curl -fs -H "$auth" "$URL/system/jobs" | jq '[.[] | select(.name == "upgrade-job")] | length')"
  wait_for 90 job_fired_after "$1" "$(date +%s)000"
  echo "ok   job runs"
}

docker network create "$NAME" > /dev/null
start_db "$NAME-db"

echo "== fill with $OLD_IMAGE"
start_server "$NAME-old" "$OLD_IMAGE" "$NAME-db"
fill
docker stop -t 30 "$NAME-old" > /dev/null
# 1.x left a trigger like this after a short interruption of the database, the update releases it
BROKEN="$(mongo "$NAME-db" 'print(db.mc_jobs_TRIGGERS.updateOne({JOB_NAME: "upgrade-job"}, {$set: {TRIGGER_STATE: "ERROR"}}).modifiedCount)')"
[ "$BROKEN" = 1 ] || fail "the trigger could not be marked as broken"

echo "== update to $NEW_IMAGE"
start_server "$NAME-new" "$NEW_IMAGE" "$NAME-db"
check "$NAME-db"
# a backup while an instance works: it dies, and its locks of the jobs are in the dump
docker kill "$NAME-new" > /dev/null
LOCKS="$(mongo "$NAME-db" 'print(db.mc_jobs_LOCKS.updateMany({_id: {$type: "string"}}, {$set: {owner: "gone", expiresAt: new Date(Date.now() + 30000)}}).matchedCount)')"
[ "$LOCKS" -gt 0 ] || fail "no lock of the jobs found"
docker exec "$NAME-db" mongodump --quiet --db "$DB" --archive --gzip > "$WORK/dump.gz"

echo "== restore into an empty MongoDB"
start_db "$NAME-db2"
docker exec -i "$NAME-db2" mongorestore --quiet --archive --gzip < "$WORK/dump.gz"
start_server "$NAME-restored" "$NEW_IMAGE" "$NAME-db2"
check "$NAME-db2"
echo "all checks passed"
