#!/usr/bin/env bash
# run.sh <engine tree, without local-dream's own patch> <local-dream's stable-diffusion.cpp.patch> <libraries of ggml...>
# Whether the "HMX-repacked" line is printed only when it is true: the test must fail on local-dream's patch as it is and pass with dit/278 in it.
t=$(cd "$1" && pwd); P=$(realpath "$2"); shift 2; H=$(cd "$(dirname "$0")" && pwd); W=$(mktemp -d); trap 'rm -rf "$W"' EXIT
mkdir -p "$W/ld/dit" "$W/old" "$W/new"; cp "$P" "$W/ld/dit/stable-diffusion.cpp.patch"; cp -r "$t/src" "$W/old/"; cp -r "$t/src" "$W/new/"
LIBS=("$@")
one() { local w=$1; patch -s -p1 -d "$W/$w" < "$W/ld/dit/stable-diffusion.cpp.patch" || return 3
  g++ -std=c++17 -O0 -w -DGGML_MAX_NAME=160 -I"$W/$w" -I"$W/$w/src" -I"$t/include" -I"$t/ggml/include" -I"$t/ggml/src" -I"$t/thirdparty" "$H/t.cpp" "$W/$w/src/core/util.cpp" "$W/$w/src/core/ggml_extend.cpp" \
    "${LIBS[@]}" -no-pie -Wl,--unresolved-symbols=ignore-all -o "$W/$w/t" 2> "$W/log" || { grep -m5 error "$W/log"; return 3; }
  "$W/$w/t"; }
echo "-- without 278"; one old; a=$?
patch -s -F0 -p1 -d "$W/ld" < "$H/../../278-conv-tiles-warning.patch" || exit 3
echo "-- with 278"; one new; b=$?
echo "exit $a without it, $b with it"; [ $a = 1 ] && [ $b = 0 ]
