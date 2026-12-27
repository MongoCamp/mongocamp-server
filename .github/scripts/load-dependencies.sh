#!/bin/bash
# Loads what the tests need, up to four times: Maven Central answers too many requests with 429, Docker Hub sometimes with 502
# usage: load-dependencies.sh [image of the S3 tests too: s3]
retry() {
  for pause in 30 60 120 0; do
    "$@" && return 0
    [ "$pause" = 0 ] && return 1
    echo "failed: $*, next try in $pause seconds"
    sleep "$pause"
  done
}

retry sbt update || exit 1
if [ "${1:-}" = s3 ]; then
  retry docker pull --quiet "$(grep -rhoE 'adobe/s3mock:[0-9.]+' mongocamp-plugin-s3/src/test --include='*.scala' | head -1)" || exit 1
fi
