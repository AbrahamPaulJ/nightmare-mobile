#!/usr/bin/env bash
# Run ./gradlew with the given arguments for app-tests.yml, its output in $RUNNER_TEMP/gradle.log as well as the log.
#
# ⚠ Maven Central now and then refuses a cold runner's downloads. It answered one with HTTP 429 (Too Many Requests) and
# the build failed before any test (run 51501907362); another time Robolectric's own download of an Android jar, made
# INSIDE the tests, failed, and 58 tests with it (run 51527975978, both 2026-12-24). Such a run is run once more after a
# minute. ⚠ Only when the download is the one thing wrong: never after a compile error, nor when any test failed for
# another reason, or a second try could turn a flaky test green.
set -uo pipefail
log="$RUNNER_TEMP/gradle.log"

only_a_download_failed() {
    grep -q 'Compilation error' "$log" && return 1
    local failed unfetched
    failed=$(grep -cE '^[^>]+ > .+ FAILED[[:space:]]*$' "$log")
    unfetched=$(grep -cE '^ +java\.lang\.AssertionError at MavenArtifactFetcher' "$log")
    if [ "$failed" -gt 0 ]; then [ "$failed" = "$unfetched" ]; return; fi
    grep -q 'There were failing tests' "$log" && return 1
    grep -qE 'Received status code (429|5[0-9][0-9])|Could not (GET|HEAD|download) |Read timed out|Connection reset' "$log"
}

for attempt in 1 2; do
    bash ./gradlew --console=plain --continue "$@" 2>&1 | tee "$log"
    code=${PIPESTATUS[0]}
    [ "$code" = 0 ] && exit 0
    if [ $attempt = 1 ] && only_a_download_failed; then
        echo "::warning::A dependency download failed (see above); running Gradle once more in 60 s"
        sleep 60
        continue
    fi
    exit "$code"
done
