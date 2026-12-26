#!/usr/bin/env bash
# run.sh <engine tree with dit/288>: another file under the same path is another key; the same file, read twice, is the same key; and the engine asks for it.
T=$(mktemp -d); trap 'rm -rf "${T:?}"' EXIT
cat > $T/t.cpp <<'C'
#include "conditioning/nm_cond_cache.hpp"
#include <cstdio>
#include <fcntl.h>
static std::string file;
static void write_it(const char* text, long sec, long nsec) {
    FILE* f = fopen(file.c_str(), "wb"); fputs(text, f); fclose(f);
    timespec t[2] = {{sec, nsec}, {sec, nsec}}; utimensat(AT_FDCWD, file.c_str(), t, 0);
}
static std::string key() { return nm::cond_key(1, "a cat", -1, 512, 512, false, {{"L" + file + nm::cond_file_stamp(file), 0.8f, false, ""}}); }
static int bad = 0;
static void check(bool ok, const char* what) { printf("%s %s\n", ok ? "ok  " : "FAIL", what); bad += !ok; }
int main(int, char** v) {
    file = std::string(v[1]) + "/a.safetensors";
    write_it("one", 1000, 5); const std::string a = key();
    check(key() == a, "the same file: the same key");
    write_it("two", 2000, 5); check(key() != a, "another file of the same size, later: another key");
    write_it("two", 1000, 6); check(key() != a, "...within the same second: another key");
    write_it("three", 1000, 5); check(key() != a, "another size, the same time: another key");
    write_it("one", 1000, 5); check(key() == a, "the first one back: its key again");
    remove(file.c_str()); check(nm::cond_file_stamp(file).empty(), "a file that is gone: no stamp, no crash");
    return bad;
}
C
g++ -std=c++17 -O1 -I"$1/src" $T/t.cpp -o $T/t && $T/t $T || exit 1
[ "$(grep -c 'cond_file_stamp(' "$1/src/pipeline/image.cpp")" = 1 ] || { echo "FAIL the engine does not ask for it"; exit 1; }
