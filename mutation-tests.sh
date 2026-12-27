#!/usr/bin/env bash
# Finds gaps in the tests: Stryker4s changes the code in many small ways, every change that no test notices is reported as "Survived".
#
#   ./mutation-tests.sh protection            one area, see AREAS below
#   ./mutation-tests.sh service IndexInfo     only the files of the area whose name begins like this
#
# It is for a run by hand after work on an area, not for the CI. It needs Docker and takes a while: every change runs in a new process with its own database,
# otherwise one that damages the data changes the result of the following ones. It works on a copy, the working directory is not touched.
set -euo pipefail
cd "$(dirname "$0")"

STRYKER_VERSION="1.1.2"
AREAS="auth protection converter jobs interceptor file service"
PROTECTION="service/{AggregationPipelineGuard,SecretFieldService,CollectionNameService,FileLinkService,FilterOperatorGuard,GrantDenied,ProtectiveSettings}.scala"
AREA="${1:-}"
PREFIX="${2:-}"
SOURCES="src/main/scala/dev/mongocamp/server"

# the files, and the suites that test them: all others would only take time
case "$AREA" in
  auth)
    FILES="auth/$PREFIX*.scala model/auth/User$PREFIX*.scala"
    SUITES="Login* MongoLoginCounter* Token* User* SecretHash* StaticAuthHolder* PasswordHashing* AuthSuite AdminSuite CollectionGrant* GrantDenied* SharedUserDatabase* Security* ReviewFindings* SecondReview*"
    ;;
  protection)
    FILES="$PROTECTION"
    [ -z "$PREFIX" ] || FILES="service/$PREFIX*.scala"
    SUITES="Aggregat* SecretFields* PluginRepository* CollectionName* CollectionGrant* CollectionRename* OtherDatabase* FileLink* GrantDenied* Security* ConfigurationValue* ConfigSuite FormerDefaults* RequestLimit* ReviewFindings* SecondReview* InvalidPathValue*"
    ;;
  converter)
    FILES="converter/$PREFIX*.scala"
    SUITES="ExtendedJson* JsonRoundTrip* Lucene* Document* CursorPaging* AggregateFilter* RequestLimit* FilterPlan* SchemaParameter* FieldDetails* ReviewFindings* SecondReview*"
    ;;
  jobs)
    FILES="jobs/$PREFIX*.scala"
    SUITES="CronExpressions* Job*"
    ;;
  interceptor)
    FILES="interceptor/$PREFIX*.scala"
    SUITES="RequestLogging* UploadWriteBack* CorsSuite UnknownRoute* InvalidPathValue* RequestLimit* GridFsUpload* FileTransfer* FileSuite SecurityHardening* MongoCampException*"
    ;;
  file)
    FILES="file/$PREFIX*.scala route/file/$PREFIX*.scala"
    SUITES="File* TransferBudget* GridFsUpload* BucketSuite UploadWriteBack*"
    ;;
  service)
    FILES="service/$PREFIX*.scala !$PROTECTION !service/ExistingResourceService.scala"
    SUITES="Collection* Document* Config* ConnectionSetting* Index* Schema* Capabilities* SystemCapabilities* SystemStats* SystemInfo* MongoDbInfo* Information* Plugin* HttpServerSettings* ParallelReads* MissingResource* DatabaseError* ResourceUsage* RequestThread* RequestLimit* Security* ReviewFindings* Aggregat* Coursier* HttpClient* FormerDefaults* ClassIndex*"
    ;;
  *)
    echo "usage: $0 <area> [prefix of the files], areas: $AREAS" >&2
    exit 1
    ;;
esac

COPY="${MUTATION_DIRECTORY:-${TMPDIR:-/tmp}/mongocamp-mutation}/$AREA"
mkdir -p "$COPY"
rsync -a --delete --exclude=node_modules --exclude=.git --exclude=/design --exclude=target ./ "$COPY/"
# Stryker changes one project, and the suites of the server also test the library: in the copy both are one project
cp -R "$COPY/mongocamp-library/src/main/scala" "$COPY/mongocamp-library/src/main/java" "$COPY/mongocamp-server/src/main/"
cp -R "$COPY/mongocamp-test-server/src/main/scala" "$COPY/mongocamp-server/src/test/"
rm -r "$COPY/mongocamp-library/src/main/scala" "$COPY/mongocamp-library/src/main/java" "$COPY/mongocamp-test-server/src/main/scala"
# Stryker makes nonEmpty and filterNot of these, the types of the driver and of Java do not have them and the whole run would end. ExistingResourceService is left out
# for the same reason
sed -i.bak 's/!bulk\.getWriteErrors\.isEmpty/bulk.getWriteErrors.size() > 0/' "$COPY/mongocamp-server/$SOURCES/service/DocumentImportService.scala"
sed -i.bak 's/if (document\.isEmpty)/if (document.size() == 0)/' "$COPY/mongocamp-server/$SOURCES/service/IndexCreateService.scala"
echo "addSbtPlugin(\"io.stryker-mutator\" % \"sbt-stryker4s\" % \"$STRYKER_VERSION\")" > "$COPY/project/stryker.sbt"

# a list of the configuration, without the expansion of * by the shell
set -f
MUTATE=""
for FILE in $FILES; do
  case "$FILE" in
    !*) MUTATE="$MUTATE\"!$SOURCES/${FILE#!}\", " ;;
    *) MUTATE="$MUTATE\"$SOURCES/$FILE\", " ;;
  esac
done
FILTER=""
for SUITE in $SUITES; do FILTER="$FILTER\"*.${SUITE%Suite}Suite\", "; done
set +f

cat > "$COPY/mongocamp-server/stryker4s.conf" <<CONFIG
stryker4s {
  mutate = [ ${MUTATE%, } ]
  test-filter = [ ${FILTER%, } ]
  excluded-mutations = [ "StringLiteral" ]
  reporters = [ "console", "json", "html" ]
  concurrency = ${MUTATION_CONCURRENCY:-5}
  timeout = 60000
  max-test-runner-reuse = 1
}
CONFIG

# sbt runs in the root of the copy and reads the configuration there
cp "$COPY/mongocamp-server/stryker4s.conf" "$COPY/stryker4s.conf"

echo "area $AREA, copy and report in $COPY/mongocamp-server/target/stryker4s-report"
cd "$COPY"
MONGOCAMP_TEST_DELETE_DATA=true sbt --server --batch -Dsbt.server.autostart=false 'project mongocamp-server; stryker'
