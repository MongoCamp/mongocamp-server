#!/usr/bin/env bash
# Tests of start.sh with a fake java. usage: docker run --rm -v "$PWD/docker:/docker:ro" --entrypoint bash eclipse-temurin:25-jre /docker/test-start.sh
set -uo pipefail
START="$(cd "$(dirname "$0")" && pwd)/start.sh"
WORK="$(mktemp -d)"; trap 'rm -rf "$WORK"' EXIT
FAILED=0
# writes one line per start, the n-th start ends with the n-th code of FAKE_CODES. With FAKE_WAIT it runs until TERM
cat > "$WORK/java" <<'F'
#!/usr/bin/env bash
echo "$*" >> "$OUT/args"
n=$(wc -l < "$OUT/args")
if [ -n "${FAKE_WAIT:-}" ]; then
  trap 'sleep 0.5; echo stopped >> "$OUT/stopped"; exit 143' TERM
  while :; do sleep 0.1; done
fi
codes=(${FAKE_CODES:-0}); exit "${codes[$((n - 1))]:-0}"
F
chmod +x "$WORK/java"

# case NAME LIMIT_FILE_CONTENT [ENV]...: runs start.sh, sets ARGS, LOG and CODE
run() {
  local limit="$1"; shift
  rm -rf "$WORK/out" "$WORK/cgroup"; mkdir -p "$WORK/out" "$WORK/cgroup/memory"
  case "$limit" in
    v1:*) echo "${limit#v1:}" > "$WORK/cgroup/memory/memory.limit_in_bytes" ;;
    none) ;;
    *) echo "$limit" > "$WORK/cgroup/memory.max" ;;
  esac
  LOG="$(env OUT="$WORK/out" JAVA_BIN="$WORK/java" CGROUP_DIR="$WORK/cgroup" "$@" bash "$START" 2>&1)"; CODE=$?
  ARGS="$(cat "$WORK/out/args" 2>/dev/null)"
}
check() { if eval "$2"; then echo "ok   $1"; else echo "FAIL $1"; echo "     args: $ARGS"; echo "     log: $LOG"; echo "     code: $CODE"; FAILED=1; fi; }
mb() { echo $(($1 * 1024 * 1024)); }

run "$(mb 2048)";                                  check "2 GB: the limit without the need"         '[[ "$ARGS" == *"-Xmx1434m "* ]]'
run "$(mb 8192)";                                  check "8 GB: the limit without the need"        '[[ "$ARGS" == *"-Xmx6349m "* ]]'
run "$(mb 8192)" SERVER_HEAP_MAX_MB=1536;          check "an upper limit below it"           '[[ "$ARGS" == *"-Xmx1536m "* ]]'
run "$(mb 768)";                                   check "768 MB: the limit without the need"      '[[ "$ARGS" == *"-Xmx410m "* ]]'
run "$(mb 512)";                                   check "512 MB: the limit without the need"      '[[ "$ARGS" == *"-Xmx205m "* ]]'
run max;                                           check "no limit: 512 MB"                        '[[ "$ARGS" == *"-Xmx512m "* ]]'
run max SERVER_HEAP_MAX_MB=900;                    check "no limit: the own value"                '[[ "$ARGS" == *"-Xmx900m "* ]]'
run none;                                          check "no cgroup: 512 MB"                       '[[ "$ARGS" == *"-Xmx512m "* ]]'
run "v1:$(mb 768)";                                check "cgroup v1"                               '[[ "$ARGS" == *"-Xmx410m "* ]]'
run v1:9223372036854771712;                        check "cgroup v1 without a limit"               '[[ "$ARGS" == *"-Xmx512m "* ]]'
run "$(mb 4096)" SERVER_HEAP_MAX_MB=1536;          check "another upper limit"                     '[[ "$ARGS" == *"-Xmx1536m "* ]]'
run "$(mb 2048)" SERVER_OPTS="-Xmx1g -Da=b";       check "own -Xmx"                                '[[ "$ARGS" != *-Xmx1434m* && "$ARGS" == *"-Xmx1g -Da=b -cp"* ]]'
run "$(mb 2048)" SERVER_OPTS="-XX:MaxRAMPercentage=60"; check "own MaxRAMPercentage"               '[[ "$ARGS" != *-Xmx* ]]'
run "$(mb 768)" SERVER_OPTS="-Xms1g";              check "-Xms above the selected heap"            '[[ "$ARGS" == *"-Xmx1g "*"-Xms1g"* ]]'
run "$(mb 2048)" SERVER_OPTS="-Xms128m";           check "-Xms below the selected heap"            '[[ "$ARGS" == *"-Xmx1434m "* ]]'
run "$(mb 1024)" SERVER_OPTS="-XX:InitialHeapSize=1g"; check "own InitialHeapSize"                 '[[ "$ARGS" == *"-Xmx1g "* ]]'
run "$(mb 2048)" SERVER_OPTS="-XX:SoftMaxHeapSize=300m"; check "SoftMaxHeapSize is no upper limit" '[[ "$ARGS" == *"-Xmx1434m "* ]]'
run "$(mb 2048)" SERVER_HEAP_MAX_MB=2g;            check "an invalid upper limit"                  '[[ "$ARGS" == *"-Xmx1434m "* && "$LOG" == *SERVER_HEAP_MAX_MB* ]]'
run "$(mb 1024)";                                  check "1 GB: the limit without the need"        '[[ "$ARGS" == *"-Xmx615m "* ]]'
run "$(mb 1024)";                                  check "large reads with a large heap"           '[[ "$ARGS" == *"-Dpekko.io.tcp.direct-buffer-size=128KiB "* ]]'
run "$(mb 768)";                                   check "small reads with a small heap"           '[[ "$ARGS" != *direct-buffer-size* ]]'
run "$(mb 2048)" SERVER_HEAP_MAX_MB=300;           check "small reads with a small upper limit"    '[[ "$ARGS" != *direct-buffer-size* ]]'
run max;                                           check "small reads without a limit"             '[[ "$ARGS" != *direct-buffer-size* ]]'
run "$(mb 2048)" SERVER_OPTS="-Xmx300m";           check "small reads with an own heap"            '[[ "$ARGS" != *direct-buffer-size* ]]'
run "$(mb 2048)" SERVER_OPTS="-Dpekko.io.tcp.direct-buffer-size=64KiB"; check "own size of the reads" '[[ "$ARGS" != *128KiB* && "$ARGS" == *64KiB* ]]'
run "$(mb 384)";                                   check "a too small limit is reported"           '[[ "$LOG" == *"512 MB or more"* && "$ARGS" == *"-Xmx128m "* ]]'
run "$(mb 1024)";                                  check "no report for 1 GB"                      '[[ "$LOG" != *"too small"* ]]'
run "$(mb 2048)";                                  check "the server ends without memory"          '[[ "$ARGS" == *"-XX:+ExitOnOutOfMemoryError "* ]]'
run "$(mb 2048)" SERVER_OPTS="-XX:-ExitOnOutOfMemoryError"; check "own ExitOnOutOfMemoryError"    '[[ "$ARGS" != *+ExitOnOutOfMemoryError* ]]'
run "$(mb 2048)" JAVA_TOOL_OPTIONS="-Xmx700m";     check "own heap in JAVA_TOOL_OPTIONS"           '[[ "$ARGS" != *-Xmx* ]]'
run "$(mb 2048)" SERVER_OPTS="-XX:+UseSerialGC";   check "own GC"                                  '[[ "$ARGS" != *UseG1GC* && "$ARGS" == *UseSerialGC* ]]'
run "$(mb 2048)" SERVER_OPTS="-XX:-UseCompactObjectHeaders"; check "own object headers"            '[[ "$ARGS" != *+UseCompactObjectHeaders* ]]'
mkdir -p "$WORK/home/jars"; touch "$WORK/home/jars/002-b.jar" "$WORK/home/jars/001-a.jar" "$WORK/home/server.aot"
H="SERVER_HOME=$WORK/home"
run "$(mb 2048)" "$H";                             check "jars in a fixed order"                   '[[ "$ARGS" == *"-cp $WORK/home/jars/001-a.jar:$WORK/home/jars/002-b.jar dev."* ]]'
run "$(mb 2048)" "$H";                             check "the AOT cache is used"                   '[[ "$ARGS" == *"-XX:AOTCache=$WORK/home/server.aot "* ]]'
run "$(mb 2048)" "$H" SERVER_OPTS="-XX:-UseCompactObjectHeaders"; check "no AOT cache with other object headers" '[[ "$ARGS" != *AOTCache* ]]'
run "$(mb 2048)" "$H" SERVER_OPTS="-XX:AOTMode=off"; check "own AOT options"                       '[[ "$ARGS" != *AOTCache* ]]'
run "$(mb 2048)";                                  check "no AOT cache in the image"               '[[ "$ARGS" != *AOTCache* ]]'
run "$(mb 2048)" SERVER_OPTS="-Da=/etc/*";         check "no globbing in SERVER_OPTS"              '[[ "$ARGS" == *"-Da=/etc/* "* ]]'
run "$(mb 2048)" SERVER_OPTS="-Dpassword=secret1"; check "SERVER_OPTS is not logged"               '[[ "$LOG" != *secret1* && "$ARGS" == *secret1* ]]'
run "$(mb 2048)" MODE=native;                      check "MODE is only reported"                   '[[ "$LOG" == *"MODE has no effect"* && "$CODE" == 0 ]]'
run "$(mb 2048)" FAKE_CODES="75 75 0";             check "75 starts the server again"              '[[ "$(wc -l < "$WORK/out/args")" -eq 3 && "$CODE" == 0 ]]'
run "$(mb 2048)" FAKE_CODES="1";                   check "a crash ends with its code"              '[[ "$(wc -l < "$WORK/out/args")" -eq 1 && "$CODE" == 1 ]]'
run "$(mb 2048)" FAKE_CODES="137";                 check "a killed server is not started again"    '[[ "$(wc -l < "$WORK/out/args")" -eq 1 && "$CODE" == 137 ]]'

# TERM: start.sh waits until the server has stopped and does not start it again
rm -rf "$WORK/out"; mkdir -p "$WORK/out"
env OUT="$WORK/out" JAVA_BIN="$WORK/java" CGROUP_DIR="$WORK/none" FAKE_WAIT=1 bash "$START" > "$WORK/log" 2>&1 & P=$!
sleep 1; kill -TERM "$P"; wait "$P"; CODE=$?; ARGS="$(cat "$WORK/out/args")"; LOG="$(cat "$WORK/log")"
check "TERM reaches the server and is waited for" '[[ -f "$WORK/out/stopped" && "$CODE" == 143 && "$(wc -l < "$WORK/out/args")" -eq 1 ]]'

# TERM while the server always asks for a restart
rm -rf "$WORK/out"; mkdir -p "$WORK/out"
env OUT="$WORK/out" JAVA_BIN="$WORK/java" CGROUP_DIR="$WORK/none" FAKE_CODES="$(printf '75 %.0s' {1..5000})" bash "$START" > "$WORK/log" 2>&1 & P=$!
sleep 1; kill -TERM "$P"; for _ in {1..30}; do kill -0 "$P" 2>/dev/null || break; sleep 0.1; done
ARGS=""; LOG="$(tail -2 "$WORK/log")"; CODE=""
check "TERM ends a loop of restarts" '! kill -0 "$P" 2>/dev/null'
kill -9 "$P" 2>/dev/null

[ "$FAILED" -eq 0 ] && echo "all tests passed"; exit "$FAILED"
