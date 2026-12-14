#!/bin/sh
# CI: runs ./gradlew with the arguments. If the run fails because of a download
# (Maven Central and the Gradle plugin portal can answer 429 to the shared
# addresses of the runners), the script waits and runs Gradle one more time with
# --refresh-dependencies. Gradle keeps a failed download as a missing module in
# its cache, thus the second run must refresh. Each other failure stops at once.
#
#   scripts/ci/gradle.sh <arguments of gradlew>
set -u
log=$(mktemp)
trap 'rm -f "$log" "$log.status"' EXIT
# POSIX sh has no pipefail: the exit status of gradlew goes to a file.
{
  ./gradlew "$@" 2>&1
  echo $? > "$log.status"
} | tee "$log"
[ "$(cat "$log.status")" = 0 ] && exit 0
if grep -q -E 'Could not (resolve|GET|HEAD)|was not found in any of the following sources|did not resolve|Received status code 429|Read timed out|Connect timed out' "$log"; then
  echo "gradle.sh: a download failed. A second run with --refresh-dependencies starts in 30 seconds." >&2
  # The answers of the repositories to this runner, for the diagnosis of a failure.
  for url in \
    https://repo.maven.apache.org/maven2/org/jetbrains/kotlin/kotlin-stdlib/2.3.0/kotlin-stdlib-2.3.0.pom \
    https://plugins.gradle.org/m2/org/gradle/kotlin/kotlin-dsl/org.gradle.kotlin.kotlin-dsl.gradle.plugin/6.7.13/org.gradle.kotlin.kotlin-dsl.gradle.plugin-6.7.13.pom \
    https://dl.google.com/dl/android/maven2/androidx/credentials/credentials/1.6.0/credentials-1.6.0.pom; do
    echo "gradle.sh: $(curl -sS -o /dev/null -w '%{http_code}' --max-time 20 "$url" 2>&1) $url" >&2
  done
  sleep 30
  # --stacktrace shows the cause of a second failure, for example the HTTP status.
  ./gradlew --refresh-dependencies --stacktrace "$@"
  exit $?
fi
exit 1
