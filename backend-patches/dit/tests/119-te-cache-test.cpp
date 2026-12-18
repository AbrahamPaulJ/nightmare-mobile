// dit/119 unit test: the text encoder's output reused for a repeated prompt (src/conditioning/nm_cond_cache.hpp).
//
// Build and run (WSL), from an engine tree with dit/119 applied:
//   g++ -std=c++17 -O1 -I<sdcpp>/src backend-patches/dit/tests/119-te-cache-test.cpp -o /tmp/te_cache && /tmp/te_cache
// With NM_TE_CACHE=0 in the environment the cache is off and the "repeat skips the encoder" checks FAIL: that is the
// control proving the test sees the cache.
#include <cstdio>
#include <string>
#include <vector>

#include "conditioning/nm_cond_cache.hpp"

static int g_fail = 0;
#define CHECK(cond, what)                                   \
    do {                                                    \
        if (!(cond)) {                                      \
            std::printf("FAIL %s (line %d)\n", what, __LINE__); \
            g_fail++;                                       \
        } else {                                            \
            std::printf("ok   %s\n", what);                 \
        }                                                   \
    } while (0)

using Cond = std::vector<float>;

struct FakeEncoder {
    int calls = 0;
    Cond operator()(const std::string& key) {
        calls++;
        Cond c(1024, 0.0f);  // 4 KiB, a stand-in for [tokens x hidden]
        for (size_t i = 0; i < key.size() && i < c.size(); i++) c[i] = static_cast<float>(key[i]);
        return c;
    }
};

static size_t bytes_of(const Cond& c) { return c.size() * sizeof(float); }

struct Render {
    int version = 42;
    std::string text = "a lovely cat holding a sign that says 'Nightmare',";
    int clip_skip = -1, w = 1024, h = 1024;
    bool zero_out = false;
    std::vector<nm::CondKeyLora> loras;
    std::string key() const { return nm::cond_key(version, text, clip_skip, w, h, zero_out, loras); }
};

static Cond encode(nm::CondCache<Cond>& cache, const nm::CondCacheConfig& cfg, FakeEncoder& enc, const Render& r,
                   bool cacheable = true, nm::CondCache<Cond>::Result* res = nullptr) {
    const std::string k = r.key();
    return cache.get_or_compute(cfg, k, cacheable, [&]() { return enc(k); }, bytes_of, res);
}

int main() {
    const nm::CondCacheConfig cfg = nm::CondCacheConfig::from_env();
    std::printf("NM_TE_CACHE %s, cap %zu MiB\n", cfg.enabled ? "on" : "OFF", cfg.max_bytes >> 20);

    // 1. The brief's case: the same prompt rendered twice runs the encoder once, and the reused output is identical.
    {
        nm::CondCache<Cond> cache;
        FakeEncoder enc;
        Render r;
        Cond a = encode(cache, cfg, enc, r);
        nm::CondCache<Cond>::Result res;
        Cond b = encode(cache, cfg, enc, r, true, &res);
        CHECK(enc.calls == 1, "repeat render skips the encoder");
        CHECK(res == nm::CondCache<Cond>::Result::HIT, "repeat render reports a hit");
        CHECK(a == b, "reused output equals the encoded one");
        b[0] = -1.0f;  // a caller editing its copy must not reach the cache
        Cond c = encode(cache, cfg, enc, r);
        CHECK(c == a, "the cache hands out copies");
    }

    // 2. Every field of the key, changed alone, re-encodes.
    {
        const Render base;
        std::vector<std::pair<const char*, Render>> variants;
        Render v;
        v = base; v.text += " "; variants.push_back({"prompt +1 space", v});
        v = base; v.version = 43; variants.push_back({"model version", v});
        v = base; v.clip_skip = 2; variants.push_back({"clip skip", v});
        v = base; v.w = 768; variants.push_back({"width", v});
        v = base; v.h = 768; variants.push_back({"height", v});
        v = base; v.zero_out = true; variants.push_back({"zero_out_masked (empty negative on SDXL)", v});
        v = base; v.loras = {{"R/a/te.safetensors#3/100", 1.0f, false, ""}}; variants.push_back({"an encoder LoRA added", v});
        Render withLora = base; withLora.loras = {{"R/a/te.safetensors#3/100", 1.0f, false, ""}};
        v = withLora; v.loras[0].multiplier = 0.8f; variants.push_back({"encoder LoRA strength", v});
        v = withLora; v.loras[0].multiplier = 1.0000001f; variants.push_back({"encoder LoRA strength, 1 ulp", v});
        v = withLora; v.loras[0].file = "R/a/te.safetensors#3/101"; variants.push_back({"encoder LoRA file rewritten (revision)", v});
        v = withLora; v.loras[0].high_noise = true; variants.push_back({"encoder LoRA expert", v});
        v = withLora; v.loras[0].filter = "text_encoders.llm."; variants.push_back({"encoder LoRA tensor filter", v});
        for (auto& [what, r] : variants) {
            nm::CondCache<Cond> cache;
            FakeEncoder enc;
            // A LoRA field's variant starts from the render that already has the LoRA.
            const bool loraField = std::string(what).rfind("encoder LoRA ", 0) == 0;
            encode(cache, cfg, enc, loraField ? withLora : base);
            encode(cache, cfg, enc, r);
            CHECK(enc.calls == 2, (std::string("changed ") + what + " re-encodes").c_str());
        }
    }

    // 3. Field boundaries are part of the key: "ab"+"c" is not "a"+"bc".
    {
        std::string k1 = "x|", k2 = "x|";
        nm::cond_key_add(k1, "ab"); nm::cond_key_add(k1, "c");
        nm::cond_key_add(k2, "a"); nm::cond_key_add(k2, "bc");
        CHECK(k1 != k2, "length-prefixed fields cannot run together");
        Render a, b;
        a.text = "cat|1:x"; b.text = "cat";
        CHECK(a.key() != b.key(), "a prompt holding the separator cannot fake a field");
    }

    // 4. Not cacheable (an edit's pictures in the encoder, an extension): encodes every time and stores nothing.
    {
        nm::CondCache<Cond> cache;
        FakeEncoder enc;
        Render r;
        encode(cache, cfg, enc, r, false);
        encode(cache, cfg, enc, r, false);
        CHECK(enc.calls == 2 && cache.entries() == 0, "a non-cacheable render always encodes");
    }

    // 5. Memory is bounded: the byte cap and the entry cap evict least recently used first; a too-big entry is never kept.
    if (cfg.enabled) {
        nm::CondCacheConfig small = cfg;
        small.max_bytes   = 3 * (4096 + 200);  // three entries
        small.max_entries = 8;
        nm::CondCache<Cond> cache;
        FakeEncoder enc;
        Render r1, r2, r3, r4;
        r1.text = "one"; r2.text = "two"; r3.text = "three"; r4.text = "four";
        encode(cache, small, enc, r1);
        encode(cache, small, enc, r2);
        encode(cache, small, enc, r3);
        encode(cache, small, enc, r1);  // r1 most recent now: r2 is the oldest
        encode(cache, small, enc, r4);  // evicts r2
        CHECK(cache.entries() == 3 && cache.bytes() <= small.max_bytes, "byte cap holds");
        const int before = enc.calls;
        encode(cache, small, enc, r1);
        CHECK(enc.calls == before, "recently used entry kept");
        encode(cache, small, enc, r2);
        CHECK(enc.calls == before + 1, "least recently used entry evicted");

        nm::CondCacheConfig tiny = cfg;
        tiny.max_bytes = 1000;  // smaller than one condition
        nm::CondCache<Cond> c2;
        FakeEncoder e2;
        encode(c2, tiny, e2, r1);
        encode(c2, tiny, e2, r1);
        CHECK(e2.calls == 2 && c2.entries() == 0 && c2.bytes() == 0, "an entry over the cap is not kept");

        nm::CondCacheConfig few = cfg;
        few.max_entries = 2;
        nm::CondCache<Cond> c3;
        FakeEncoder e3;
        encode(c3, few, e3, r1);
        encode(c3, few, e3, r2);
        encode(c3, few, e3, r3);
        CHECK(c3.entries() == 2, "entry cap holds");
    }

    // 6. Turning it off (NM_TE_CACHE=0 at the next render) drops what it held.
    {
        nm::CondCache<Cond> cache;
        FakeEncoder enc;
        Render r;
        encode(cache, cfg, enc, r);
        nm::CondCacheConfig off = cfg;
        off.enabled = false;
        encode(cache, off, enc, r);
        CHECK(cache.entries() == 0 && cache.bytes() == 0, "switching off frees the entries");
    }

    std::printf(g_fail ? "%d FAILED\n" : "all passed\n", g_fail);
    return g_fail ? 1 : 0;
}
