// dit/350's GpuExtern::step against a stand-in for the GPU program (this program itself, FAKE=<how it behaves>): the numbers that go over and come back,
// Cancel, a program that fails, and when it is ended.
#include <sys/syscall.h>

#include <atomic>
#include <chrono>
#include <cstdarg>
#include <map>
#include <thread>

#include "core/util.h"
#include "ggml.h"
#include "core/tensor.hpp"
#include "pipeline/gpu_extern.hpp"

// A process that hangs in a driver does not go when it is killed: while this is set, nobody here sees a child go.
static std::atomic<bool> none_goes{false};
extern "C" pid_t waitpid(pid_t pid, int* status, int options) {
    for (int i = 0; none_goes; i++) {
        if (options & WNOHANG) return 0;
        if (i == 200) break;  // 20 s: who waits without an end is late enough by then
        usleep(100000);
    }
    return (pid_t)syscall(SYS_wait4, pid, status, options, nullptr);
}

static std::vector<float> numbers(const std::string& path) {
    std::vector<float> v;
    if (FILE* f = fopen(path.c_str(), "rb")) {
        for (float x; fread(&x, 4, 1, f) == 1;) v.push_back(x);
        fclose(f);
    }
    return v;
}

// "dit FOLDER": every number of x times the time, plus the last number of the text. A step of "slow" and "deaf" has no end of its own.
static int fake(const std::string& h) {
    if (h == "refuse") return 1;
    if (h == "never") sleep(600);
    if (!getenv("LD_LIBRARY_PATH") || strcmp(getenv("LD_LIBRARY_PATH"), "/nowhere")) return 4;
    puts(getenv("FAKE_MARK") ? getenv("FAKE_MARK") : "ready 7-9");
    fflush(stdout);
    char line[2048], dir[1900];
    while (fgets(line, sizeof line, stdin)) {
        if (!strcmp(line, "stop\n")) continue;  // it came after the answer
        if (sscanf(line, "dit %1899s", dir) != 1) return 5;
        const std::string d = dir;
        if (h == "crash") abort();
        if (h == "hang" || h == "deaf") sleep(600);
        if (h == "slow") {
            if (!fgets(line, sizeof line, stdin) || strcmp(line, "stop\n")) return 6;
            puts("stopped");
            fflush(stdout);
            continue;
        }
        if (h == "error") {
            puts("error memory: only 812 MB left");
            return 2;
        }
        int w = 0, hh = 0, c = 0;
        FILE* f = fopen((d + "/x.shape").c_str(), "r");
        if (!f || fscanf(f, "%d %d %d", &w, &hh, &c) != 3) return 7;
        fclose(f);
        auto x = numbers(d + "/x.f32"), t = numbers(d + "/t.f32"), words = numbers(d + "/text.f32");
        if ((int)x.size() != w * hh * c || t.size() != 1 || words.empty()) return 8;
        std::string list;
        if (FILE* l = fopen((d + "/loras.txt").c_str(), "rb")) {
            for (int c; (c = fgetc(l)) != EOF;) list += (char)c;
            fclose(l);
        }
        if (!list.empty() && list != "0.800000012 /a b/one.safetensors\n-1 /two.safetensors\n") return 9;
        for (float& v : x) v = v * t[0] + words.back() + (list.empty() ? 0 : 1000);
        f = fopen((d + "/out.f32").c_str(), "wb");
        fwrite(x.data(), 4, x.size() - (h == "short"), f);
        fclose(f);
        puts("done 5");
        fflush(stdout);
    }
    return 0;
}

int main(int argc, char** argv) {
    if (argc == 3 && (!strcmp(argv[1], "model=a b") || !strcmp(argv[1], "model=another")) && !strcmp(argv[2], "type=int8")) return fake(getenv("FAKE"));
    char dir[] = "/tmp/t350XXXXXX";
    const std::string work = mkdtemp(dir);
    char self[4096] = {0};
    if (readlink("/proc/self/exe", self, sizeof self - 1) < 0) return 2;
    setenv("NM_GPU_ARGS", "model=a b|type=int8", 1);
    setenv("NM_GPU_WORK", work.c_str(), 1);
    setenv("NM_GPU_LD", "/nowhere", 1);
    setenv("NM_GPU_TIMEOUT", "2", 1);
    int bad = 0;
    auto check = [&](bool ok, const char* what) { printf("%s %s\n", ok ? "ok  " : "FAIL", what); bad += !ok; };
    sd::Tensor<float> x({6, 4, 3, 1}), words({8, 2});
    for (int64_t i = 0; i < x.numel(); i++) x.data()[i] = (float)i - 30.f;
    for (int64_t i = 0; i < words.numel(); i++) words.data()[i] = (float)i;
    auto right = [&](const sd::Tensor<float>& o, float t) {
        bool ok = o.shape() == x.shape();
        for (int64_t i = 0; ok && i < x.numel(); i++) ok = o.data()[i] == x.data()[i] * t + 15.f;
        return ok;
    };
    auto& p     = GpuExtern::state().p;
    auto there  = [&](pid_t pid) { return pid > 0 && kill(pid, 0) == 0; };
    auto never  = [] { return false; };
    auto now    = [] { return std::chrono::steady_clock::now(); };
    auto passed = [&](std::chrono::steady_clock::time_point t) { return std::chrono::duration<double>(now() - t).count(); };

    check(!GpuExtern::enabled(), "not set up: off");
    setenv("NM_GPU_STEPS", self, 1);
    setenv("FAKE", "good", 1);
    pid_t pid = 0;
    {
        GpuExtern::Picture picture(never);
        check(right(GpuExtern::step(x, 1.f, words, "7-9"), 1.f), "a step: the numbers over and back");
        pid = p.pid;
        check(right(GpuExtern::step(x, 0.5f, words, "7-9"), 0.5f) && p.pid == pid, "the next one, by the same program");
        check(there(pid), "it is there while the picture is made");
    }
    check(!there(pid), "and gone after it");
    check(numbers(work + "/x.f32").empty() && numbers(work + "/text.f32").empty() && numbers(work + "/out.f32").empty(), "with the numbers of the prompt and the picture");
    check(!getenv("NM_MOSS_WORK") && !getenv("NM_MOSS_LINKER"), "the other programs' settings are as they were");
    setenv("NM_GPU_KEEP", "1", 1);
    struct Lora { std::string path; float multiplier; };
    using Specs = std::vector<Lora>;
    for (int with : {1, 0}) {  // dit/352, with one program for both
        GpuExtern::use_loras(with ? Specs{{"/a b/one.safetensors", 0.8f}, {"/off.safetensors", 0.f}, {"/two.safetensors", -1.f}} : Specs{});
        if (FILE* f = with ? nullptr : fopen((work + "/loras.txt").c_str(), "wb")) {  // an engine that died in a picture left its list
            fputs("1 /before.safetensors\n", f);
            fclose(f);
        }
        GpuExtern::Picture picture(never);
        for (float t : {1.f, 0.5f}) {
            auto o = GpuExtern::step(x, t, words, "7-9");
            for (int64_t i = 0; with && i < o.numel(); i++) o.data()[i] -= 1000.f;
            check(right(o, t), with ? "LoRAs go over with every step: files and strengths, one that is off does not" : "a request without them: none of the one before");
        }
        if (with) continue;
        pid = p.pid;
    }
    check(numbers(work + "/loras.txt").empty() && access((work + "/loras.txt").c_str(), F_OK) != 0, "and their list is gone");
    check(there(pid), "to be kept: still there after the picture");
    {
        GpuExtern::Picture picture(never);
        setenv("NM_GPU_ARGS", "model=another|type=int8", 1);
        check(right(GpuExtern::step(x, 1.f, words, "7-9"), 1.f) && !there(pid) && p.pid != pid, "another model: the kept program goes, one of its own makes the step");
        setenv("NM_GPU_ARGS", "model=a b|type=int8", 1);
        GpuExtern::step(x, 1.f, words, "7-9");
        pid = p.pid;
    }
    unsetenv("NM_GPU_KEEP");
    { GpuExtern::Picture picture(never); }
    check(!there(pid), "no longer to be kept: gone");

    // Cancel, pressed 0.3 s into a step
    auto cancel = [&](const char* how, bool lives, double most, const char* what) {
        setenv("FAKE", how, 1);
        std::atomic<bool> pressed{false};
        GpuExtern::Picture picture([&] { return pressed.load(); });
        std::thread finger([&] { usleep(300000); pressed = true; });
        const auto t = now();
        auto out     = GpuExtern::step(x, 1.f, words, "7-9");
        const double took = passed(t);
        finger.join();
        printf("       | %.1f s\n", took);
        check(out.empty() && took > 0.25 && took < most && MossExtern::alive(p) == lives, what);
    };
    setenv("NM_GPU_TIMEOUT", "4", 1);
    cancel("slow", true, 2, "cancelled in a step: no numbers, and the program stays for the next picture");
    cancel("deaf", false, 6, "cancelled, and the program does not hear it: ended");
    cancel("never", false, 2, "cancelled while the program is still loading: ended");
    setenv("NM_GPU_TIMEOUT", "2", 1);
    setenv("NM_GPU_KEEP", "1", 1);
    {
        setenv("FAKE", "good", 1);
        bool pressed = false;
        GpuExtern::Picture picture([&] { return pressed; });
        GpuExtern::step(x, 1.f, words, "7-9");
        pid = p.pid;
        MossExtern::write_all(p.to, "stop\n");
        check(right(GpuExtern::step(x, 0.25f, words, "7-9"), 0.25f) && p.pid == pid, "a \"stop\" that came after the answer: the next step is right");
    }
    unsetenv("NM_GPU_KEEP");
    for (const char* how : {"refuse", "never", "crash", "hang", "error", "short"}) {
        setenv("FAKE", how, 1);
        GpuExtern::Picture picture(never);
        if (MossExtern::alive(p)) MossExtern::stop(p);
        const auto t = now();
        const bool none = GpuExtern::step(x, 1.f, words, "7-9").empty();
        check(none && passed(t) < 4 && !MossExtern::alive(p), (std::string("the program's fault \"") + how + "\": no numbers, and it is ended").c_str());
        setenv("FAKE", "good", 1);
        check(right(GpuExtern::step(x, 1.f, words, "7-9"), 1.f), "    and the next try is right");
    }
    {
        GpuExtern::Picture picture(never);
        if (MossExtern::alive(p)) MossExtern::stop(p);
        setenv("FAKE", "hang", 1);
        none_goes = true;
        auto t    = now();
        bool none = GpuExtern::step(x, 1.f, words, "7-9").empty();
        check(none && passed(t) < 6, "killed, and it does not go: the engine does not wait for it");
        setenv("FAKE", "good", 1);
        t    = now();
        none = GpuExtern::step(x, 1.f, words, "7-9").empty();
        check(none && passed(t) < 1 && p.pid <= 0, "no second one is started beside it");
        none_goes = false;
        usleep(200000);
        check(right(GpuExtern::step(x, 1.f, words, "7-9"), 1.f), "once it is gone, the next step is right");
    }
    for (const char* says : {"ready 7-8", "ready"}) {
        setenv("FAKE_MARK", says, 1);
        GpuExtern::Picture picture(never);
        if (MossExtern::alive(p)) MossExtern::stop(p);
        check(GpuExtern::step(x, 1.f, words, "7-9").empty() && !MossExtern::alive(p), "the program has another model's weights, or names none: no numbers, and it is ended");
    }
    unsetenv("FAKE_MARK");
    setenv("NM_GPU_KEEP", "1", 1);
    {
        GpuExtern::Picture picture(never);
        check(right(GpuExtern::step(x, 1.f, words, "7-9"), 1.f) && GpuExtern::step(x, 1.f, words, "7-8").empty(), "kept, and asked for another stub: no numbers");
        check(GpuExtern::step(x, 1.f, words, "?").empty(), "a stub that names no weights: no numbers");
    }
    unsetenv("NM_GPU_KEEP");
    const std::string root = "model.diffusion_model.";
    using Names = std::map<std::string, int>;
    check(GpuExtern::stub(Names{{root + "a", 1}}).empty() && GpuExtern::stub(Names{{root + "a", 1}, {root + "nm_stub.7-9", 1}}) == "7-9" && GpuExtern::stub(Names{{root + "net.nm_stub.5-1", 1}}) == "5-1" &&
              GpuExtern::stub(Names{{root + "nm_stub", 1}}) == "?" && GpuExtern::stub(Names{{root + "nm_stub.", 1}}) == "?", "a stub is known by its entry, and the entry names the weights");
    setenv("NM_GPU_WORK", (work + "/missing").c_str(), 1);
    { GpuExtern::Picture picture(never); check(GpuExtern::step(x, 1.f, words, "7-9").empty(), "a folder that cannot be written: no numbers"); }
    unsetenv("NM_GPU_WORK");
    check(GpuExtern::step(x, 1.f, words, "7-9").empty(), "no folder named: no numbers");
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
