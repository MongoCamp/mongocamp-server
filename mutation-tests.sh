#!/usr/bin/env bash
# Finds gaps in the tests: Stryker4s changes the code in many small ways, every change that no test notices is reported as "Survived".
#
#   ./mutation-tests.sh                          the server with the library, then every plugin
#   ./mutation-tests.sh server                   one module: server (with the library), plugin-micrometer, plugin-requestlogging, plugin-s3
#   ./mutation-tests.sh server 'auth/Login*'     only some files of a module
#
# It is for a run by hand, not for the CI. It needs Docker and takes hours: every change runs in a new process with its own database, otherwise one that damages
# the data changes the result of the following ones. Stryker only starts the suites that reach the change. It works on a copy, the working directory is not
# touched. MUTATION_CONCURRENCY is the number of the processes, too many of them lead to timeouts, and Stryker counts a timeout as detected.
set -euo pipefail
cd "$(dirname "$0")"

STRYKER_VERSION="1.1.2"
MODULES="server plugin-micrometer plugin-requestlogging plugin-s3"
SOURCES="src/main/scala/dev/mongocamp/server"
FILES="${2:-**/*}"

if [ $# -eq 0 ]; then
  FAILED=""
  # one after the other, a failed module does not stop the others
  for NAME in $MODULES; do "./$(basename "$0")" "$NAME" || FAILED="$FAILED $NAME"; done
  [ -z "$FAILED" ] || { echo "failed:$FAILED" >&2; exit 1; }
  exit 0
fi

MODULE="$1"
case " $MODULES " in
  *" $MODULE "*) ;;
  *)
    echo "usage: $0 [module] [files], modules: $MODULES" >&2
    exit 1
    ;;
esac
PROJECT="mongocamp-$MODULE"
COPY="${MUTATION_DIRECTORY:-${TMPDIR:-/tmp}/mongocamp-mutation}/$MODULE"
mkdir -p "$COPY"
rsync -a --delete --exclude=node_modules --exclude=.git --exclude=/design --exclude=target ./ "$COPY/"

MUTATE="\"$SOURCES/$FILES.scala\""
if [ "$MODULE" = "server" ]; then
  # Stryker changes one project, and the suites of the server also test the library: in the copy both are one project
  cp -R "$COPY/mongocamp-library/src/main/scala" "$COPY/mongocamp-library/src/main/java" "$COPY/mongocamp-server/src/main/"
  cp -R "$COPY/mongocamp-test-server/src/main/scala" "$COPY/mongocamp-server/src/test/"
  rm -r "$COPY/mongocamp-library/src/main/scala" "$COPY/mongocamp-library/src/main/java" "$COPY/mongocamp-test-server/src/main/scala"
fi
echo "addSbtPlugin(\"io.stryker-mutator\" % \"sbt-stryker4s\" % \"$STRYKER_VERSION\")" > "$COPY/project/stryker.sbt"
# Stryker removes changes that do not compile, but it takes every warning for such an error and then gives up
echo 'ThisBuild / scalacOptions += "-nowarn"' > "$COPY/stryker-warnings.sbt"

cat > "$COPY/$PROJECT/stryker4s.conf" <<CONFIG
stryker4s {
  mutate = [ $MUTATE ]
  excluded-mutations = [ "StringLiteral" ]
  reporters = [ "console", "json", "html" ]
  concurrency = ${MUTATION_CONCURRENCY:-5}
  timeout = 60000
  max-test-runner-reuse = 1
}
CONFIG

# sbt runs in the root of the copy and reads the configuration there
cp "$COPY/$PROJECT/stryker4s.conf" "$COPY/stryker4s.conf"

echo "$MODULE: copy and report in $COPY/$PROJECT/target/stryker4s-report"
cd "$COPY"
MONGOCAMP_TEST_DELETE_DATA=true sbt --server --batch -Dsbt.server.autostart=false "project $PROJECT; stryker"
