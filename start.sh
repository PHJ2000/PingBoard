#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
umask 077
jar=pingboard.jar
if [[ ! -f "$jar" ]]; then
  ./gradlew bootJar --no-daemon
  jar=build/libs/pingboard.jar
fi
if [[ -z "${PINGBOARD_OPERATOR_PASSWORD:-}" ]]; then
  read -r -s -p '운영자 비밀번호를 정하세요 (12자 이상, UTF-8 72바이트 이내) ' PINGBOARD_OPERATOR_PASSWORD
  printf '\n'
  export PINGBOARD_OPERATOR_PASSWORD
fi
echo "PingBoard  http://localhost:${PORT:-8080}  /  ${PINGBOARD_OPERATOR_USERNAME:-operator}"
exec java -jar "$jar"
