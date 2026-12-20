// patch 004: a slip of the decoder costs its beat, not the song. Built twice, with and without the patch:
//   g++ -std=c++17 -I<yue2.cpp>/src tests/notation-repair.cpp -o t && ./t clean   the scores of random clean songs, to compare
//   ./t slips                                                                    the slips (the patched build only)
#include <algorithm>
#include <array>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <functional>
#include <random>
#include "notation.h"

typedef std::vector<NotEvent> Song;

static NotTables tables() {
    NotTables t;
    t.key_abc["C:maj"] = "C"; t.key_abc["A:min"] = "Am";
    t.chord_abc["C:maj"] = "C"; t.chord_abc["G:maj"] = "G"; t.chord_abc["N"] = "";
    return t;
}

// bars of a tempo that drifts, with notes, chords and (meters > 1) a change of meter now and then
static Song song(int bars, unsigned seed, bool meters, double * end) {
    std::mt19937 r(seed);
    Song s; double time = 0.2 + (r() % 100) / 200.0, beat = 0.35 + (r() % 100) / 250.0; int num = 4, step = 0;
    for (int b = 0; b < bars; b++) {
        bool change = b == 0 || (meters && r() % 9 == 0);
        if (change) num = b == 0 || r() % 2 ? 4 : 3;
        int count = meters && r() % 17 == 0 ? std::max(1, num - 1) : num;  // a short bar: a score today, and the same one after
        for (int i = 0; i < count; i++) {
            NotEvent e; e.subbeat = e.global_subbeat = step; step += 4; e.time = time; e.eighth = i * 2;
            if (i == 0 && change) { e.has_meter = true; e.meter_num = num; e.meter_den = 4; }
            if (b == 0 && i == 0) { e.key = "C:maj"; e.structure = "verse"; }
            if (i == 0) e.chord = r() % 2 ? "C:maj" : "G:maj";
            for (int track = 0; track < 2; track++) if (r() % 3) e.melody.push_back({ 55 + (int) (r() % 20), track, 4, time + beat * (0.5 + (r() % 4) * 0.5) });
            s.push_back(e);
            time += beat * (1 + ((int) (r() % 21) - 10) / 400.0);
        }
    }
    *end = time;
    return s;
}

static int bad = 0;
static void slip(const char * what, bool want, const char * has, const std::function<void(Song &)> & edit, int bars = 40, double * length = nullptr) {
    double end; Song s = song(bars, 7, false, &end); edit(s);
    std::string abc, err; NotTables t = tables();
    const bool got = notation_abc(s, length ? *length : end, t, false, &abc, &err);
    const bool ok = got == want && (got ? !abc.empty() : strstr(err.c_str(), has) != nullptr);
    bad += !ok;
    printf("%-46s %s %s\n", what, got ? "a score" : err.c_str(), ok ? "ok" : "WRONG");
}

int main(int argc, char ** argv) {
    if (argc > 1 && !strcmp(argv[1], "clean")) {
        for (unsigned n = 0; n < 1500; n++) {
            double end; Song s = song(8 + n % 90, n, true, &end);
            std::string abc, err; NotTables t = tables();
            const bool ok = notation_abc(s, end, t, n % 5 == 0, &abc, &err);
            printf("%u %d %s\n%s\n", n, ok, err.c_str(), abc.c_str());
        }
        return 0;
    }
    auto at = [](int bar, int beat) { return (size_t) (bar * 4 + beat); };
    const char * stop = "could not be followed";
    slip("nothing wrong", true, "", [](Song &) {});
    slip("a beat missing", true, "", [&](Song & s) { s.erase(s.begin() + at(12, 2)); });
    slip("two beats missing", true, "", [&](Song & s) { s.erase(s.begin() + at(12, 1), s.begin() + at(12, 3)); });
    slip("a beat drawn twice", true, "", [&](Song & s) { s[at(12, 2)].eighth = 2; });
    slip("a downbeat missing", true, "", [&](Song & s) { s.erase(s.begin() + at(12, 0)); });
    slip("a downbeat numbered 3", true, "", [&](Song & s) { s[at(12, 0)].eighth = 4; });
    slip("a downbeat drawn twice", true, "", [&](Song & s) { s[at(12, 1)].eighth = 0; });
    slip("slips in neighbouring bars", true, "", [&](Song & s) { s[at(13, 2)].eighth = 2; s.erase(s.begin() + at(12, 2)); });
    slip("a beat off the grid", true, "", [&](Song & s) { s[at(12, 2)].eighth = 5; });
    slip("a beat outside the meter", true, "", [&](Song & s) { s[at(12, 2)].eighth = 14; });
    slip("a beat no later than the one before", true, "", [&](Song & s) { s[at(12, 2)].time = s[at(12, 1)].time; });
    slip("the last beat wrong", true, "", [&](Song & s) { s.back().eighth = 0; s[s.size() - 2].eighth = 0; });
    slip("a note far too short", true, "", [&](Song & s) { s[at(12, 2)].melody = { { 60, 0, 1, s[at(12, 2)].time + 0.01 } }; });
    slip("a chord far too short", true, "", [&](Song & s) { NotEvent e; e.time = s[at(12, 1)].time - 0.01; e.chord = "G:maj"; s[at(12, 1)].chord = "C:maj"; s.insert(s.begin() + at(12, 1), e); });
    slip("a slip in every third bar: a guess", false, stop, [&](Song & s) { for (int b = 39; b >= 0; b -= 3) s[at(b, 2)].eighth = 2; });
    slip("no downbeat at all", false, stop, [&](Song & s) { for (auto & e : s) if (e.eighth == 0) e.eighth = 2; });
    // where nothing is lost, the score is the one without the slip
    auto same = [&](const char * what, const std::function<void(Song &)> & edit) {
        double end; Song a = song(40, 7, false, &end); a[at(12, 2)].melody.clear(); a[at(12, 0)].melody.clear(); a[at(12, 0)].chord.clear();
        Song b = a; edit(b);
        std::string x, y, err; NotTables t = tables();
        const bool ok = notation_abc(a, end, t, false, &x, &err) && notation_abc(b, end, t, false, &y, &err) && x == y;
        bad += !ok; printf("%-46s %s\n", what, ok ? "the same score ok" : "another score WRONG");
    };
    same("same: a beat missing", [&](Song & s) { s.erase(s.begin() + at(12, 2)); });
    same("same: a downbeat missing", [&](Song & s) { s.erase(s.begin() + at(12, 0)); });
    same("same: a beat drawn twice", [&](Song & s) { s[at(12, 2)].eighth = 2; });
    same("same: a downbeat numbered 3", [&](Song & s) { s[at(12, 0)].eighth = 4; });
    same("same: slips in neighbouring bars", [&](Song & s) { s[at(13, 2)].eighth = 2; s.erase(s.begin() + at(12, 2)); });
    // any mess of slips: a score or a reason, never a crash or an endless loop
    int scores = 0, reasons = 0;
    for (unsigned n = 0; n < 3000; n++) {
        std::mt19937 r(n); double end; Song s = song(6 + n % 60, n, true, &end);
        for (unsigned k = 0; k < 1 + n % 9; k++) {
            size_t i = r() % s.size();
            switch (r() % 4) { case 0: s.erase(s.begin() + i); break; case 1: s[i].eighth = (int) (r() % 9); break; case 2: s[i].time = s[i ? i - 1 : 0].time; break; default: s[i].eighth = -1; }
        }
        std::string abc, err; NotTables t = tables();
        if (notation_abc(s, end, t, false, &abc, &err)) { scores++; bad += abc.empty(); } else { reasons++; bad += err.empty(); }
    }
    printf("3000 songs with 1 to 9 random slips: %d scores, %d stopped with a reason\n", scores, reasons);
    bad += scores < 1500;
    printf(bad ? "%d WRONG\n" : "all ok\n", bad);
    return bad != 0;
}
