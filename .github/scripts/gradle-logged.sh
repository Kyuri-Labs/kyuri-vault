#!/bin/sh
# Runs ./gradlew with the given arguments, copies its output to the log file and keeps Gradle's
# exit status (POSIX sh has no pipefail, so the status goes through a temporary file).
#
# Usage: gradle-logged.sh <log-file> <gradle arguments...>
set -u

log=$1
shift
rc_file=$(mktemp)
{ ./gradlew "$@" 2>&1; echo $? > "$rc_file"; } | tee -a "$log"
rc=$(cat "$rc_file")
rm -f "$rc_file"
exit "${rc:-1}"
