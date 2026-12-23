// dit/232's try_decode against a stand-in for wanvae (this program itself, FAKE=<how it behaves>): when the NPU's pictures are used, when the CPU's.
#include <cstdarg>

#include "core/util.h"
#include "ggml.h"
#include "core/tensor.hpp"
#include "model/vae/wan_npu_vae.hpp"

static uint8_t pixel(float z, int f) { return (uint8_t)(std::min(1.f, std::max(0.f, 0.5f + 0.1f * z + 0.01f * f)) * 255.f + 0.5f); }

// "decode W H T IN OUT": picture f shows channel c of its latent frame, enlarged 16 times.
static int fake(const char* how) {
    const std::string h = how;
    if (h == "refuse") return 1;
    // the DSP finds its library by these; with only ADSP_LIBRARY_PATH set the chip could not be opened (S25, 2026-12-24)
    for (const char* v : {"DSP_LIBRARY_PATH", "ADSP_LIBRARY_PATH", "LD_LIBRARY_PATH"})
        if (!getenv(v) || strncmp(getenv(v), "/nowhere", 8)) return 4;
    printf("ready 32\n");
    fflush(stdout);
    char line[2048], in[900], out[900];
    int W, H, T;
    while (fgets(line, sizeof line, stdin)) {
        if (sscanf(line, "decode %d %d %d %899s %899s", &W, &H, &T, in, out) != 5) break;
        if (h == "crash") abort();
        if (h == "hang") sleep(600);
        if (h == "nan") {
            printf("error a value that is not a number\n");
            fflush(stdout);
            continue;
        }
        std::vector<float> z((size_t)48 * T * H * W);
        FILE* f = fopen(in, "rb");
        if (!f || fread(z.data(), 4, z.size(), f) != z.size()) return 3;
        fclose(f);
        f = fopen(out, "wb");
        const int F = 4 * T - 3 - (h == "short");
        for (int i = 0; i < F; i++)
            for (int c = 0; c < 3; c++)
                for (int y = 0; y < H * 16; y++)
                    for (int x = 0; x < W * 16; x++) {
                        const int t = (i + 3) / 4, cc = h == "swapped" ? 2 - c : c, tt = h == "states" && t ? t - 1 : t;
                        fputc(h == "zeros" ? 0 : pixel(z[(((size_t)cc * T + tt) * H + y / 16) * W + x / 16], i), f);
                    }
        fclose(f);
        printf("frame 0\ndone 5 in 2 tiles\n");
        fflush(stdout);
    }
    return 0;
}

int main(int argc, char** argv) {
    if (argc == 4 && getenv("FAKE")) return fake(getenv("FAKE"));
    char dir[] = "/tmp/t232XXXXXX";
    const std::string work = mkdtemp(dir), ctx = work + "/ctx.bin";
    char self[4096] = {0};
    if (readlink("/proc/self/exe", self, sizeof self - 1) < 0) return 2;
    setenv("NM_WAN_EXTERN", "/bin/false", 1);
    setenv("NM_WAN_WORK", work.c_str(), 1);
    setenv("NM_WAN_VAERUN", self, 1);
    setenv("NM_WAN_QNN_DIR", "/nowhere", 1);
    setenv("NM_MOSS_TIMEOUT", "2", 1);
    setenv("DSP_LIBRARY_PATH", "/elsewhere", 1);
    const int W = 5, H = 3, T = 4, F = 4 * T - 3;
    sd::Tensor<float> z({W, H, T, 48, 1});
    for (int64_t i = 0; i < z.numel(); i++) z.data()[i] = (float)((i * 7919) % 97) / 16.f - 3.f;
    int cpus = 0, bad = 0, n = 0;
    auto cpu = [&](const sd::Tensor<float>& x) {
        cpus++;
        const int64_t t = x.shape()[2], f = 4 * t - 3;
        sd::Tensor<float> o({W * 16, H * 16, f, 3, 1});
        for (int64_t c = 0; c < 3; c++)
            for (int64_t i = 0; i < f; i++)
                for (int y = 0; y < H * 16; y++)
                    for (int xx = 0; xx < W * 16; xx++) o.data()[((c * f + i) * H * 16 + y) * W * 16 + xx] = pixel(x.data()[((c * t + (i + 3) / 4) * H + y / 16) * W + xx / 16], (int)i) / 255.f;
        return o;
    };
    // how: the stand-in; fresh: a context this phone has not decided on; want: the NPU's pictures are used; checks: CPU decodes asked for
    auto look = [&](const char* how, bool fresh, bool want, int checks, const char* what) {
        if (fresh) {
            FILE* f = fopen(ctx.c_str(), "wb");
            for (int i = 0; i <= n; i++) fputc(1, f);
            fclose(f);
            n++;
        }
        setenv("NM_WAN_VAE_CTX", ctx.c_str(), 1);
        setenv("FAKE", how, 1);
        cpus = 0;
        sd::Tensor<float> out;
        const bool got = WanNpuVae::try_decode(z, out, cpu);
        bool ok        = got == want && cpus == checks && (got || out.empty());
        if (got) {
            cpus = 0;
            ok   = ok && out.shape() == std::vector<int64_t>({W * 16, H * 16, F, 3, 1}) && WanNpuVae::worst_db(out, cpu(z)) > 90;
        }
        printf("%s %s\n", ok ? "ok  " : "FAIL", what);
        bad += !ok;
    };
    // wanrun must be gone before the decoder starts
    setenv("NM_MOSS_WORK", work.c_str(), 1);
    auto& w = WanExtern::state().p;
    if (!MossExtern::spawn(w, "wanrun", {"/bin/sleep", "600"}, {})) return 2;
    const pid_t pid = w.pid;
    look("good", true, true, 1, "a new context whose pictures are right: used, and checked against the CPU");
    const bool gone = kill(pid, 0) != 0 && !MossExtern::alive(w);
    printf("%s wanrun was stopped first\n", gone ? "ok  " : "FAIL");
    bad += !gone;
    look("good", false, true, 0, "the next clip: used, no second check");
    look("zeros", true, false, 1, "black pictures: the CPU");
    look("good", false, false, 0, "and that phone stays on the CPU");
    look("swapped", true, false, 1, "red and blue swapped: the CPU");
    look("states", true, false, 1, "the second latent frame shows the first: the CPU");
    for (const char* how : {"refuse", "crash", "hang", "nan", "short"}) {
        look(how, true, false, 0, (std::string("the decoder's fault \"") + how + "\": the CPU, without an error").c_str());
        look("good", false, false, 0, "    and no second try in this session");
        WanNpuVae::off() = false;
        look("good", false, true, 1, "    a new session tries again");
    }
    unsetenv("NM_WAN_VAERUN");
    look("good", true, false, 0, "not set up: the CPU");
    printf(bad ? "%d failed\n" : "all passed\n", bad);
    return bad != 0;
}

int64_t ggml_time_ms(void) { return std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now().time_since_epoch()).count(); }
void log_printf(sd_log_level_t, const char*, int, const char* format, ...) {
    va_list a;
    va_start(a, format);
    printf("       | ");
    vprintf(format, a);
    printf("\n");
    va_end(a);
}
