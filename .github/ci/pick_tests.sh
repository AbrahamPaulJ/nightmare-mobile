#!/usr/bin/env bash
# Which Gradle tasks and --tests filters this app-tests run passes (.github/workflows/app-tests.yml).
#
#   bash .github/ci/pick_tests.sh <variant> <out-file>
#
# The filters come from the workflow_dispatch input TESTS (spaces or commas between them) or else from the
# branch's .ci/tests.txt (one Gradle --tests filter per line, # for comments). Neither: the whole suite, the way
# the project runs it before a release (verifyRoborazzi<variant>, which runs test<variant>UnitTest with the
# goldens verified and then testResultsFullscreen in its own JVM).
#
# Writes one Gradle argument per line to <out-file>, and mode=full|filtered plus filters=<count> to GITHUB_OUTPUT.
set -euo pipefail
set -f  # filters like *FooTest are patterns for Gradle, never file globs
variant="$1"
out="$2"

filters=()
if [ -n "${TESTS:-}" ]; then
    for f in $(printf '%s' "$TESTS" | tr ',' ' '); do filters+=("$f"); done
    from="the run's input"
elif [ -f .ci/tests.txt ]; then
    while IFS= read -r line || [ -n "$line" ]; do
        line="$(printf '%s' "$line" | tr -d '\r' | sed 's/#.*//; s/^[[:space:]]*//; s/[[:space:]]*$//')"
        [ -n "$line" ] && filters+=("$line")
    done < .ci/tests.txt
    from=".ci/tests.txt"
fi

: > "$out"
if [ ${#filters[@]} -eq 0 ]; then
    echo "verifyRoborazzi$variant" >> "$out"
    echo "mode=full" >> "$GITHUB_OUTPUT"
    echo "filters=0" >> "$GITHUB_OUTPUT"
    echo "The whole suite: verifyRoborazzi$variant"
    exit 0
fi

# ResultsFullscreenTest is excluded from the main test task and runs in its own task (app/build.gradle.kts), so a
# filter naming it goes to that task, and the task is skipped when no filter names it.
own=0
rest=()
for f in "${filters[@]}"; do
    case "$f" in
        *ResultsFullscreen*) own=1 ;;
        *) rest+=("$f") ;;
    esac
done
if [ ${#rest[@]} -gt 0 ]; then
    echo "verifyRoborazzi$variant" >> "$out"
    for f in "${rest[@]}"; do printf -- '--tests\n%s\n' "$f" >> "$out"; done
    [ $own = 1 ] || printf -- '-x\ntestResultsFullscreen\n' >> "$out"
else
    # Only ResultsFullscreenTest: its own task, without the main one it finalizes.
    echo "testResultsFullscreen" >> "$out"
fi
echo "mode=filtered" >> "$GITHUB_OUTPUT"
echo "filters=${#filters[@]}" >> "$GITHUB_OUTPUT"
echo "Filters from $from:"
printf '  %s\n' "${filters[@]}"
