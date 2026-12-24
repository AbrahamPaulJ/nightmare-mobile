#!/usr/bin/env bash
# Run ./gradlew with the given arguments for app-tests.yml, its output in $RUNNER_TEMP/gradle.log as well as the log.
#
# ⚠ A first run on a new branch downloads every dependency, and Maven Central has answered that with HTTP 429 (Too
# Many Requests): run 51501907362, 2026-12-24, failed before any test on one Robolectric jar. Such a run, and only
# one failed by a download, is run once more after a minute; a compile error or a failing test is never retried, even
# beside a failed download: a second try could turn a flaky test green.
set -uo pipefail
log="$RUNNER_TEMP/gradle.log"
for attempt in 1 2; do
    bash ./gradlew --console=plain --continue "$@" 2>&1 | tee "$log"
    code=${PIPESTATUS[0]}
    [ "$code" = 0 ] && exit 0
    if [ $attempt = 1 ] && ! grep -qE 'There were failing tests|Compilation error' "$log" &&
        grep -qE 'Received status code (429|5[0-9][0-9])|Could not (GET|HEAD|download) |Read timed out|Connection reset' "$log"; then
        echo "::warning::A dependency download failed (see above); running Gradle once more in 60 s"
        sleep 60
        continue
    fi
    exit "$code"
done
