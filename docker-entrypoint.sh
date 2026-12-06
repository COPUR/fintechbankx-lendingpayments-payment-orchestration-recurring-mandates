#!/bin/sh
set -eu

CHILD_PID=""

handle_sigterm() {
  if [ -n "${CHILD_PID}" ]; then
    kill -TERM "${CHILD_PID}" 2>/dev/null || true
    wait "${CHILD_PID}" 2>/dev/null || true
  fi
  exit 0
}

trap handle_sigterm SIGTERM SIGINT

java ${JAVA_OPTS:-"-XX:MaxRAMPercentage=75.0"} -jar /app/app.jar &
CHILD_PID="$!"
wait "${CHILD_PID}"
