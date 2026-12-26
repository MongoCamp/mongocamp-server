#!/usr/bin/env bash
# Entrypoint of the docker image: selects the options of the JVM for the memory limit of the container, starts the server and starts it
# again when it asks for a restart (exit code 75, DELETE /system). Options in SERVER_OPTS always win over the ones selected here.
set -uo pipefail

JAVA_BIN="${JAVA_BIN:-java}"
CGROUP_DIR="${CGROUP_DIR:-/sys/fs/cgroup}"
SERVER_HOME="${SERVER_HOME:-/opt/mongocamp}"
SERVER_OPTS="${SERVER_OPTS:-}"
RESTART_EXIT_CODE=75

# in a fixed order, the AOT cache only fits to the class path it was written with
JARS=("$SERVER_HOME"/jars/*.jar)
CLASS_PATH="$(IFS=:; echo "${JARS[*]}")"
# no globbing from here on: SERVER_OPTS is split at spaces only
set -f

log() { echo "[start.sh] $*"; }

# prints the memory limit of the container in MB, nothing without a limit
container_limit_mb() {
  local raw="" file
  for file in "$CGROUP_DIR/memory.max" "$CGROUP_DIR/memory/memory.limit_in_bytes"; do
    if [ -r "$file" ]; then
      raw="$(cat "$file")"
      break
    fi
  done
  case "$raw" in
    "" | *[!0-9]*) return 0 ;;
  esac
  # cgroup v1 reports about 2^63 without a limit
  [ "${#raw}" -ge 16 ] || echo $((raw / 1024 / 1024))
}

# glibc keeps freed memory for every thread, two arenas are enough
export MALLOC_ARENA_MAX="${MALLOC_ARENA_MAX:-2}"

# the JVM reads these variables by itself, but the options of the command line would win over them
USER_OPTS=" $SERVER_OPTS ${JAVA_TOOL_OPTIONS:-} ${JDK_JAVA_OPTIONS:-} "
OPTS=()

# digits with k, m, g or without a unit (bytes) in MB
to_mb() {
  case "$1" in
    *[gG]) echo $((${1%?} * 1024)) ;;
    *[mM]) echo "${1%?}" ;;
    *[kK]) echo $((${1%?} / 1024)) ;;
    *) echo $(($1 / 1024 / 1024)) ;;
  esac
}

LIMIT_MB="$(container_limit_mb)"
# The heap is the limit without the memory the server needs besides it, 512 MB without a limit. Measured with 20 parallel transfers of files: classes and AOT cache
# 140 MB, compiled code 45 MB, garbage collector 40 MB, buffers and threads 20 MB. The share of the limit is for the parts that grow with the load: 100 parallel
# uploads need about 100 MB for the buffers of their connections and more for data that is not on the disk yet.
MIN_HEAP_MB=128
LARGE_READS_HEAP_MB=600
if [ -n "$LIMIT_MB" ]; then
  LIMIT_HEAP_MB=$((LIMIT_MB - 205 - LIMIT_MB / 5))
  if [ "$LIMIT_HEAP_MB" -lt "$MIN_HEAP_MB" ]; then
    log "the memory limit of $LIMIT_MB MB is too small, the server needs 512 MB or more"
    LIMIT_HEAP_MB="$MIN_HEAP_MB"
  fi
fi

if ! [[ "$USER_OPTS" =~ [[:space:]](-Xmx|-XX:MaxHeapSize|-XX:MaxRAMPercentage|-XX:MaxRAMFraction) ]]; then
  HEAP_MB=512
  [ -z "$LIMIT_MB" ] || HEAP_MB="$LIMIT_HEAP_MB"
  MAX_MB="${SERVER_HEAP_MAX_MB:-}"
  if [[ "$MAX_MB" == *[!0-9]* || "$MAX_MB" == 0* ]]; then
    log "SERVER_HEAP_MAX_MB has to be a number of MB, it is ignored"
  elif [ -n "$MAX_MB" ] && { [ -z "$LIMIT_MB" ] || [ "$MAX_MB" -lt "$HEAP_MB" ]; }; then
    HEAP_MB="$MAX_MB"
  fi
  # the JVM does not start with an initial heap above the upper limit
  if [[ "$USER_OPTS" =~ [[:space:]](-Xms|-XX:InitialHeapSize=|-XX:MinHeapSize=)([0-9]+[kKmMgG]?)[[:space:]] ]]; then
    INITIAL="${BASH_REMATCH[2]}"
    INITIAL_MB="$(to_mb "$INITIAL")"
    [ "${INITIAL_MB:-0}" -le "$HEAP_MB" ] || HEAP="$INITIAL"
  fi
  OPTS+=("-Xmx${HEAP:-${HEAP_MB}m}")
  # Larger reads are faster for uploads of files. They need up to 2 MB of the heap for every upload, so a small heap keeps the 32 KB of application.conf
  if [ "$HEAP_MB" -ge "$LARGE_READS_HEAP_MB" ] && [[ "$USER_OPTS" != *pekko.io.tcp.direct-buffer-size* ]]; then
    OPTS+=("-Dpekko.io.tcp.direct-buffer-size=128KiB")
  fi
  # an upload that waits for its turn fills the buffer of its connection, which counts for the limit of the container: 100 of them ended one with 512 MB
  if [ "$HEAP_MB" -lt "$LARGE_READS_HEAP_MB" ] && [[ "$USER_OPTS" != *so-receive-buffer-size* ]]; then
    OPTS+=("-Dpekko.http.server.socket-options.so-receive-buffer-size=128k")
  fi
fi

# without a choice the JVM takes the serial GC in small containers
if ! [[ "$USER_OPTS" =~ -XX:\+Use[A-Za-z0-9]*GC[[:space:]] ]]; then
  OPTS+=("-XX:+UseG1GC")
fi
if [[ "$USER_OPTS" != *UseCompactObjectHeaders* ]]; then
  OPTS+=("-XX:+UseCompactObjectHeaders")
  # classes and profiles of the build (docker/train-aot.sh) for a faster start, only valid with these object headers
  if [ -r "$SERVER_HOME/server.aot" ] && [[ "$USER_OPTS" != *-XX:AOT* ]]; then
    OPTS+=("-XX:AOTCache=$SERVER_HOME/server.aot")
    # the cache at its own address: moved to a random one, the JVM copies all of it into the memory of the container (about 70 MB)
    [[ "$USER_OPTS" == *ArchiveRelocationMode* ]] || OPTS+=("-XX:+UnlockDiagnosticVMOptions" "-XX:ArchiveRelocationMode=0")
  fi
fi
# gives freed memory outside of the heap back to the system
[[ "$USER_OPTS" == *TrimNativeHeapInterval* ]] || OPTS+=("-XX:TrimNativeHeapInterval=5000")

# every thread keeps its largest network buffer otherwise, about 100 MB with parallel transfers of files
[[ "$USER_OPTS" == *jdk.nio.maxCachedBufferSize* ]] || OPTS+=("-Djdk.nio.maxCachedBufferSize=262144")

# a server without memory can hang in parts, the restart policy of the container starts it again
[[ "$USER_OPTS" == *ExitOnOutOfMemoryError* ]] || OPTS+=("-XX:+ExitOnOutOfMemoryError")

[ -z "${MODE:-}" ] || log "MODE has no effect anymore, the server always runs on the JVM"
log "options: ${OPTS[*]}"

CHILD=""
STOPPING=""
stop() {
  STOPPING=1
  [ -z "$CHILD" ] || kill -TERM "$CHILD" 2>/dev/null
}
trap stop TERM INT

while [ -z "$STOPPING" ]; do
  # shellcheck disable=SC2086
  "$JAVA_BIN" "${OPTS[@]}" $SERVER_OPTS -cp "$CLASS_PATH" dev.mongocamp.server.Server &
  CHILD=$!
  # the signal came between the check of the loop and the start
  [ -z "$STOPPING" ] || kill -TERM "$CHILD" 2>/dev/null
  # a signal ends wait before the server has finished the running requests
  while :; do
    wait "$CHILD"
    CODE=$?
    kill -0 "$CHILD" 2>/dev/null || break
  done
  CHILD=""
  [ "$CODE" -eq "$RESTART_EXIT_CODE" ] || exit "$CODE"
  [ -n "$STOPPING" ] || log "restart"
done
exit 0
