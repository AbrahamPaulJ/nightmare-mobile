#!/usr/bin/env bash
# Which Gradle tasks and --tests filters this app-tests run passes (.github/workflows/app-tests.yml).
#
#   bash .github/ci/pick_tests.sh <variant> <out-file> goldens|no-goldens <k>/<n>
#
# The filters come from the workflow_dispatch input TESTS (spaces or commas between them) or else from the
# branch's .ci/tests.txt (one Gradle --tests filter per line, # for comments). Neither: the whole suite, the way
# the project runs it before a release (verifyRoborazzi<variant>, which runs test<variant>UnitTest with the
# goldens verified and then testResultsFullscreen in its own JVM). With no-goldens the same tests run through
# test<variant>UnitTest, where Roborazzi compares nothing: for Linux, whose text rendering differs from the
# Windows PC the goldens were recorded on.
#
# <k>/<n>: this job is shard k of n. The whole suite is split by .github/ci/shard.py (it compiles the tests first
# to list their classes); a filtered run is not split: shard 1 runs every filter and the others run nothing.
#
# Writes one Gradle argument per line to <out-file>, and mode=full|filtered|skip plus filters=<count> to GITHUB_OUTPUT.
set -euo pipefail
set -f  # filters like *FooTest are patterns for Gradle, never file globs
variant="$1"
out="$2"
case "$3" in
    goldens) task="verifyRoborazzi$variant" ;;
    no-goldens) task="test${variant}UnitTest" ;;
    *) echo "goldens or no-goldens, not $3" >&2; exit 2 ;;
esac
k="${4%/*}"
n="${4#*/}"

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
    echo "$task" >> "$out"
    echo "mode=full" >> "$GITHUB_OUTPUT"
    if [ "$n" -gt 1 ]; then
        bash .github/ci/gradle.sh "compile${variant}UnitTestKotlin"
        vdir="$(printf '%s' "${variant:0:1}" | tr '[:upper:]' '[:lower:]')${variant:1}"
        # ⚠ Where AGP 9's built-in Kotlin writes. The folder before it (tmp/kotlin-classes) stays in an old checkout with stale
        # classes, so there is no falling back to it: shard.py stops when this one is missing or empty.
        classes="app/build/intermediates/built_in_kotlinc/${vdir}UnitTest/compile${variant}UnitTestKotlin/classes"
        mine="$(python .github/ci/shard.py "$classes" app/src/test/lanes.txt "$k" "$n")"
        while IFS= read -r c; do printf -- '--tests\n%s\n' "$c" >> "$out"; done <<< "$mine"
        # ResultsFullscreenTest's own task runs in the first shard only. ⚠ verifyRoborazzi hands its --tests to every
        # test task, that one too, so its class must be among the filters (run 51507372725: "No tests found").
        if [ "$k" = 1 ]; then printf -- '--tests\n*ResultsFullscreenTest\n' >> "$out"; else printf -- '-x\ntestResultsFullscreen\n' >> "$out"; fi
        echo "filters=$(grep -c . <<< "$mine")" >> "$GITHUB_OUTPUT"
        echo "The whole suite, shard $k of $n: $task with $(grep -c . <<< "$mine") class filters"
    else
        echo "filters=0" >> "$GITHUB_OUTPUT"
        echo "The whole suite: $task"
    fi
    exit 0
fi
if [ "$k" != 1 ]; then
    echo "mode=skip" >> "$GITHUB_OUTPUT"
    echo "filters=${#filters[@]}" >> "$GITHUB_OUTPUT"
    echo "A filtered run is not split: shard 1 runs all ${#filters[@]} filters, this shard runs nothing."
    exit 0
fi

# ResultsFullscreenTest is excluded from the main test task and runs in its own task (app/build.gradle.kts): that task
# is skipped unless a filter names it. ⚠ verifyRoborazzi hands its --tests to every test task, that one too, so a
# filter naming it stays in the list.
own=0
rest=()
for f in "${filters[@]}"; do
    case "$f" in
        *ResultsFullscreen*) own=1 ;;
        *) rest+=("$f") ;;
    esac
done
if [ ${#rest[@]} -gt 0 ]; then
    echo "$task" >> "$out"
    for f in "${filters[@]}"; do printf -- '--tests\n%s\n' "$f" >> "$out"; done
    [ $own = 1 ] || printf -- '-x\ntestResultsFullscreen\n' >> "$out"
else
    # Only ResultsFullscreenTest: its own task, without the main one it finalizes.
    echo "testResultsFullscreen" >> "$out"
fi
echo "mode=filtered" >> "$GITHUB_OUTPUT"
echo "filters=${#filters[@]}" >> "$GITHUB_OUTPUT"
echo "Filters from $from:"
printf '  %s\n' "${filters[@]}"
