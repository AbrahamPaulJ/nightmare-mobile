// dit/159's detector on real pictures. Usage: t PICTURE.f32 W H ... (planes of 0..1 floats, three a picture); prints the static cells.
// The fixtures are made from PNGs (static ones: two Krea renders and GitHub #202's picture), so they are not in the repo.
#include "decode_check.hpp"
#include <cstdio>
#include <cstdlib>
#include <vector>
int main(int c, char** v) {
    for (int i = 1; i + 2 < c; i += 3) {
        const int64_t W = atoi(v[i + 1]), H = atoi(v[i + 2]);
        std::vector<float> f((size_t)(W * H * 3));
        FILE* in = fopen(v[i], "rb");
        if (!in || fread(f.data(), 4, f.size(), in) != f.size()) { printf("%s unreadable\n", v[i]); return 2; }
        fclose(in);
        const size_t n = nm_static_cells(f.data(), W, H, 3);
        printf("%s %zu %s\n", v[i], n, n >= NM_STATIC_CELLS ? "STATIC" : "ok");
    }
}
