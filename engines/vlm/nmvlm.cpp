// nmvlm: picture to prompt with a vision language model (GitHub #120), our JNI bridge over llama.cpp's mtmd.
//
// Built by .github/workflows/vlm-engine.yml with llama.cpp linked in STATICALLY, so the engine is this one
// .so plus the Hexagon skels (libggml-htp-v*.so, DSP-side, found through ADSP_LIBRARY_PATH). The app downloads
// it (vlm/VlmEngine.kt) and loads it with System.load inside its own process (":vlm", vlm/VlmService.kt):
//   - ADSP_LIBRARY_PATH is read ONCE per process by fastrpc, and the in-process Neodragon runner (nmqnn.cpp)
//     sets it to its own skel dir; a separate process gives each its own.
//   - ending that process frees the model at once, before a DiT render needs the memory.
//
// One model at a time, one call at a time (the service serialises them). Everything here is ours; llama.cpp
// is MIT (NOTICE).

#include <jni.h>
#include <android/log.h>

#include <algorithm>
#include <atomic>
#include <cstdlib>
#include <cstring>
#include <mutex>
#include <string>
#include <vector>

#include "kept_prefix.h"
#include "llama.h"
#include "ggml-backend.h"
#include "mtmd.h"
#include "mtmd-helper.h"

#define TAG "nmvlm"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, TAG, __VA_ARGS__)

namespace {

std::string g_error;
std::mutex g_mu;

void setError(const std::string& e) {
  g_error = e;
  LOGW("%s", e.c_str());
}

// llama.cpp and ggml log through here, to logcat, so a failed load explains itself (`adb logcat -s nmvlm`).
void logCb(enum ggml_log_level level, const char* text, void*) {
  if (level == GGML_LOG_LEVEL_DEBUG) return;
  int prio = level == GGML_LOG_LEVEL_ERROR ? ANDROID_LOG_ERROR
           : level == GGML_LOG_LEVEL_WARN  ? ANDROID_LOG_WARN
                                           : ANDROID_LOG_INFO;
  __android_log_print(prio, TAG, "%s", text);
}

struct Vlm {
  llama_model* model = nullptr;
  llama_context* ctx = nullptr;
  mtmd_context* mtmd = nullptr;
  const llama_vocab* vocab = nullptr;
  std::string tmpl;  // the model's own chat template, or empty for chatml
  int nCtx = 0;
  // ⭐ Engine 4 (TG-009): a model that thinks by default (Qwen3.5, and Qwen3's hybrid models such as FLUX.2 Klein 9B's
  // Qwen3-8B encoder) gets its non-thinking start, an empty think block after the assistant turn opens. Qwen3-VL
  // Instruct (the shipped model and the DiT encoders' 4B and 8B) does not think, and its prompt is left as it was.
  bool closeThink = false;
  // ⭐ Engine 5: the Chat's model reads only what is new in its prompt (kept_prefix.h).
  bool keeps = false;
  TurnMarks marks;
  KeptPrefix prefix;
  // ⭐ Engine 5: what the last answer cost, for the Chat's log (nativeStats). Counts and times only, never a word of the text.
  std::string stats = "{}";
};

// ⭐ Whether [v]'s model thinks unless told not to: Qwen3.5's architecture, or a chat template that reads
// `enable_thinking` (Qwen3's hybrids; Qwen3-VL Instruct's template has no such switch).
bool thinksByDefault(const Vlm& v) {
  char arch[64] = {0};
  if (llama_model_meta_val_str(v.model, "general.architecture", arch, sizeof(arch)) > 0 &&
      std::strncmp(arch, "qwen35", 6) == 0) {
    return true;
  }
  return v.tmpl.find("enable_thinking") != std::string::npos;
}

std::string jstr(JNIEnv* env, jstring s) {
  if (!s) return {};
  const char* c = env->GetStringUTFChars(s, nullptr);
  std::string out(c ? c : "");
  if (c) env->ReleaseStringUTFChars(s, c);
  return out;
}

// ⚠ The model writes UTF-8 a token at a time, and one character can span two tokens. A piece cut mid-character
// must wait for the rest before Java sees it, or NewStringUTF gets an invalid sequence.
size_t completeUtf8(const std::string& s) {
  size_t n = s.size(), i = n;
  int back = 0;
  while (i > 0 && back < 4) {
    unsigned char c = static_cast<unsigned char>(s[i - 1]);
    if ((c & 0xC0) != 0x80) {  // a lead byte or ASCII
      int need = (c & 0x80) == 0 ? 1 : (c & 0xE0) == 0xC0 ? 2 : (c & 0xF0) == 0xE0 ? 3 : (c & 0xF8) == 0xF0 ? 4 : 1;
      return (n - (i - 1) >= static_cast<size_t>(need)) ? n : i - 1;
    }
    --i;
    ++back;
  }
  return n;
}

// Java strings take modified UTF-8; a 4-byte character (an emoji) must go in as a surrogate pair, so the bytes
// are handed over as a byte array and decoded on the Java side.
jbyteArray bytes(JNIEnv* env, const std::string& s) {
  jbyteArray a = env->NewByteArray(static_cast<jsize>(s.size()));
  if (a) env->SetByteArrayRegion(a, 0, static_cast<jsize>(s.size()), reinterpret_cast<const jbyte*>(s.data()));
  return a;
}

std::string applyTemplate(const Vlm& v, const std::string& system, const std::string& user) {
  std::vector<llama_chat_message> msgs;
  if (!system.empty()) msgs.push_back({"system", system.c_str()});
  msgs.push_back({"user", user.c_str()});
  const char* tmpl = v.tmpl.empty() ? "chatml" : v.tmpl.c_str();
  std::vector<char> buf(2 * (system.size() + user.size()) + 512);
  int32_t n = llama_chat_apply_template(tmpl, msgs.data(), msgs.size(), true, buf.data(), (int32_t)buf.size());
  if (n < 0 && !v.tmpl.empty()) {  // a template llama.cpp cannot read: Qwen's own format is chatml
    n = llama_chat_apply_template("chatml", msgs.data(), msgs.size(), true, buf.data(), (int32_t)buf.size());
  }
  if (n < 0) return {};
  if (n > (int32_t)buf.size()) {
    buf.resize(n);
    n = llama_chat_apply_template(tmpl, msgs.data(), msgs.size(), true, buf.data(), (int32_t)buf.size());
  }
  if (n < 0) return {};
  std::string out(buf.data(), n);
  // Qwen's non-thinking form: the assistant turn opens with an empty think block, so the answer comes at once.
  if (v.closeThink) out += "<think>\n\n</think>\n\n";
  return out;
}

}  // namespace

extern "C" {

// The skel dir first, then the vendor dirs so the platform's own stubs still resolve (nmqnn.cpp's rule).
// ⚠ Must run BEFORE the first backend call: fastrpc reads the variable when it is first loaded.
JNIEXPORT jboolean JNICALL
Java_com_abrah_nightmare_vlm_VlmNative_nativeInit(JNIEnv* env, jclass, jstring skelDir, jstring devices) {
  std::lock_guard<std::mutex> lock(g_mu);
  std::string dir = jstr(env, skelDir);
  // ⭐ The NPU sessions ggml-hexagon opens: "HTP0:0,HTP0:1" splits the layers over two sessions on one NPU (each has
  // its own ~3.5 GB address window, so a 4 GB model needs no remapping per graph); "none" opens none and the model
  // runs on the CPU (a chip below v73, which has no skel, or no Snapdragon at all).
  std::string devs = jstr(env, devices);
  if (!devs.empty()) setenv("GGML_HEXAGON_DEVICES", devs.c_str(), 1);
  LOGI("GGML_HEXAGON_DEVICES=%s", devs.c_str());
  // ⭐ Engine 6: the CPU sleeps while the NPU works. llama.cpp polls for 50 ms by default, which kept one core busy for the whole answer
  // (50 of 50 ms a token) and wrote about 3 percent faster (Qwen3.5-4B, S25 Ultra, 2026-12-31). The environment has the last word.
  setenv("GGML_HEXAGON_OPPOLL", "0", 0);
  // ⚠⚠ Not llama.cpp's default (3, 8-bit whole numbers on the matrix unit): the next word's scores were 0.034 (KL) from the exact weights'
  // with it, 0.002 with 2 (F16) and 0.001 with engine 5 (79 places in chats with tools, S25 Ultra, 2026-12-31).
  setenv("GGML_HEXAGON_MM_SELECT", "2", 0);
  setenv("GGML_HEXAGON_FA_SELECT", "2", 0);
  std::string adsp = dir + ";/vendor/lib/rfsa/adsp;/vendor/dsp/cdsp;/system/lib/rfsa/adsp";
  setenv("ADSP_LIBRARY_PATH", adsp.c_str(), 1);
  LOGI("ADSP_LIBRARY_PATH=%s", adsp.c_str());
  llama_log_set(logCb, nullptr);
  mtmd_helper_log_set(logCb, nullptr);
  llama_backend_init();
  ggml_backend_load_all_from_path(dir.c_str());  // a no-op for a static build; kept for a dynamic one
  for (size_t i = 0; i < ggml_backend_dev_count(); ++i) {
    ggml_backend_dev_t d = ggml_backend_dev_get(i);
    LOGI("device %zu: %s (%s)", i, ggml_backend_dev_name(d), ggml_backend_dev_description(d));
  }
  return JNI_TRUE;
}

JNIEXPORT jstring JNICALL
Java_com_abrah_nightmare_vlm_VlmNative_nativeLastError(JNIEnv* env, jclass) {
  return env->NewStringUTF(g_error.c_str());
}

// Load the language model and its vision projector (none when `mmprojPath` is empty: a text-only model, engine 4). `npuLayers`: layers offloaded to the NPU (99 = all, 0 = the
// CPU alone). Returns a handle, or 0 with nativeLastError set.
JNIEXPORT jlong JNICALL
Java_com_abrah_nightmare_vlm_VlmNative_nativeLoad(JNIEnv* env, jclass, jstring modelPath, jstring mmprojPath,
                                                  jint nCtx, jint nThreads, jint npuLayers, jboolean visionOnNpu,
                                                  jint imageTokens) {
  std::lock_guard<std::mutex> lock(g_mu);
  g_error.clear();
  auto* v = new Vlm();
  std::string mp = jstr(env, modelPath), pp = jstr(env, mmprojPath);

  llama_model_params mparams = llama_model_default_params();
  mparams.n_gpu_layers = npuLayers;
  v->model = llama_model_load_from_file(mp.c_str(), mparams);
  if (!v->model) {
    setError("could not load the model " + mp);
    delete v;
    return 0;
  }
  v->vocab = llama_model_get_vocab(v->model);
  if (const char* t = llama_model_chat_template(v->model, nullptr)) v->tmpl = t;

  llama_context_params cparams = llama_context_default_params();
  cparams.n_ctx = static_cast<uint32_t>(nCtx);
  cparams.n_batch = 2048;
  // ⭐ Every read here wants the last token's words alone (kept_prefix.h, mtmd's logits_last). Left at 0, room is reserved for the words of a whole
  // block: 512 tokens x 248,320 words x 4 bytes, 485 MiB for the Chat's model (measured on a CPU: a working buffer of 77 MiB, not 526).
  // ⚠ A second output in one decode, a second sequence, or `embeddings` on ends the process here: llama.cpp asserts (output_reserve), it returns no error.
  cparams.n_outputs_max = 1;
  cparams.n_threads = nThreads;
  cparams.n_threads_batch = nThreads;
  cparams.type_k = GGML_TYPE_Q8_0;
  cparams.type_v = GGML_TYPE_Q8_0;
  cparams.flash_attn_type = LLAMA_FLASH_ATTN_TYPE_AUTO;
  v->ctx = llama_init_from_model(v->model, cparams);
  if (!v->ctx) {
    setError("could not create a context of " + std::to_string(nCtx) + " tokens");
    llama_model_free(v->model);
    delete v;
    return 0;
  }
  v->nCtx = nCtx;
  v->closeThink = thinksByDefault(*v);

  // ⭐ Engine 4 (TG-009): no projector path = a text-only model (an image model's text encoder, which ships none).
  // Enhance needs no picture, so the model loads alone and nativeDescribe refuses a picture.
  if (pp.empty()) {
    // ⚠ Asked for by the app (VlmService.kt), for the Chat alone: Enhance can load a Qwen3.5 of its own, and the same seed must
    // go on giving it the same text. An app that does not ask gets engine 4's reading.
    const char* keep = getenv("NM_VLM_KEEP_PREFIX");
    v->keeps = keep && std::strcmp(keep, "1") == 0 &&
               (llama_model_is_hybrid(v->model) || llama_model_is_recurrent(v->model)) && v->marks.find(v->vocab);
    LOGI("loaded %s, text only, ctx %d, npu layers %d, non-thinking start %s, keeps its prefix %s", mp.c_str(), nCtx, npuLayers,
         v->closeThink ? "yes" : "no", v->keeps ? "yes" : "no");
    return reinterpret_cast<jlong>(v);
  }

  mtmd_context_params pparams = mtmd_context_params_default();
  pparams.use_gpu = visionOnNpu == JNI_TRUE;
  pparams.n_threads = nThreads;
  pparams.print_timings = true;
  pparams.warmup = false;
  // The picture's token budget, both ends: every picture is resized to about this many tokens. Without it the
  // projector reserves working memory for the model's own maximum (1472x1472 for Qwen3-VL, ~0.7 GB on the NPU),
  // and Qwen-VL grounds boxes well only from 1024 tokens up.
  if (imageTokens > 0) {
    pparams.image_min_tokens = imageTokens;
    pparams.image_max_tokens = imageTokens;
  }
  v->mtmd = mtmd_init_from_file(pp.c_str(), v->model, pparams);
  if (!v->mtmd || !mtmd_support_vision(v->mtmd)) {
    setError("could not load the vision projector " + pp);
    if (v->mtmd) mtmd_free(v->mtmd);
    llama_free(v->ctx);
    llama_model_free(v->model);
    delete v;
    return 0;
  }
  LOGI("loaded %s + %s, ctx %d, npu layers %d, vision on %s, picture tokens %d", mp.c_str(), pp.c_str(), nCtx,
       npuLayers, pparams.use_gpu ? "npu" : "cpu", imageTokens);
  return reinterpret_cast<jlong>(v);
}

// Describe one picture. `rgb` is w*h*3 bytes. The answer streams through `sink.onText(byte[])`, which returns
// false to stop. Returns the whole answer as UTF-8 bytes, or null with nativeLastError set.
JNIEXPORT jbyteArray JNICALL
Java_com_abrah_nightmare_vlm_VlmNative_nativeDescribe(JNIEnv* env, jclass, jlong handle, jbyteArray rgb, jint w,
                                                      jint h, jstring system, jstring user, jint maxTokens,
                                                      jfloat temp, jint topK, jfloat topP, jint seed, jobject sink) {
  std::lock_guard<std::mutex> lock(g_mu);
  g_error.clear();
  auto* v = reinterpret_cast<Vlm*>(handle);
  if (!v) {
    setError("no model loaded");
    return nullptr;
  }
  jmethodID onText = nullptr;
  if (sink) onText = env->GetMethodID(env->GetObjectClass(sink), "onText", "([B)Z");

  // A text-only turn (a prompt rewrite) passes w or h <= 0: no picture, no marker, the same model and sampler.
  const bool picture = w > 0 && h > 0;
  if (picture && !v->mtmd) {
    setError("this model was loaded without a vision projector and reads no pictures");
    return nullptr;
  }
  std::vector<unsigned char> px(picture ? static_cast<size_t>(w) * h * 3 : 0);
  if (picture) env->GetByteArrayRegion(rgb, 0, static_cast<jsize>(px.size()), reinterpret_cast<jbyte*>(px.data()));
  mtmd_bitmap* bmp = picture ? mtmd_bitmap_init(static_cast<uint32_t>(w), static_cast<uint32_t>(h), px.data()) : nullptr;

  // The picture goes where the marker is: first in the user's turn, then the instruction.
  std::string userText = picture ? std::string(mtmd_default_marker()) + "\n" + jstr(env, user) : jstr(env, user);
  std::string prompt = applyTemplate(*v, jstr(env, system), userText);
  if (prompt.empty()) {
    if (bmp) mtmd_bitmap_free(bmp);
    setError("the chat template failed");
    return nullptr;
  }

  if (!v->keeps) llama_memory_clear(llama_get_memory(v->ctx), true);
  llama_pos nPast = 0;
  v->stats = "{}";
  const int64_t begun = llama_time_us();
  size_t nPrompt = 0, nKept = 0;
  if (v->mtmd) {
    mtmd_input_chunks* chunks = mtmd_input_chunks_init();
    mtmd_input_text text{prompt.c_str(), prompt.size(), true, true};
    const mtmd_bitmap* bmps[] = {bmp};
    int32_t rc = mtmd_tokenize(v->mtmd, chunks, &text, bmps, picture ? 1 : 0);
    if (bmp) mtmd_bitmap_free(bmp);
    if (rc != 0) {
      mtmd_input_chunks_free(chunks);
      setError("tokenize failed (" + std::to_string(rc) + ")");
      return nullptr;
    }
    rc = mtmd_helper_eval_chunks(v->mtmd, v->ctx, chunks, 0, 0, 2048, true, &nPast);
    size_t nIn = mtmd_helper_get_n_tokens(chunks);
    mtmd_input_chunks_free(chunks);
    nPrompt = nIn;
    if (rc != 0) {
      setError("reading the picture failed (" + std::to_string(rc) + ")");
      return nullptr;
    }
    LOGI("prompt + picture: %zu tokens, n_past %d", nIn, nPast);
  } else {
    // ⭐ Engine 4, a text-only model (no mtmd): llama.cpp's own tokenizer, the prompt decoded in batches of 2048
    // (the context's n_batch), the logits of its last token kept for the first sample.
    std::vector<llama_token> toks(prompt.size() + 16);
    int32_t n = llama_tokenize(v->vocab, prompt.c_str(), static_cast<int32_t>(prompt.size()), toks.data(),
                               static_cast<int32_t>(toks.size()), true, true);
    if (n < 0) {
      toks.resize(static_cast<size_t>(-n));
      n = llama_tokenize(v->vocab, prompt.c_str(), static_cast<int32_t>(prompt.size()), toks.data(),
                         static_cast<int32_t>(toks.size()), true, true);
    }
    if (n <= 0) {
      setError("tokenize failed (" + std::to_string(n) + ")");
      return nullptr;
    }
    if (n >= v->nCtx) {
      setError("the prompt is " + std::to_string(n) + " tokens, more than the context's " + std::to_string(v->nCtx));
      return nullptr;
    }
    size_t kept = 0;
    if (v->keeps) {
      toks.resize(static_cast<size_t>(n));
      std::string why;
      if (!v->prefix.read(v->ctx, toks, v->marks, 2048, &kept, &why)) {
        setError(why);
        return nullptr;
      }
    }
    for (int32_t i = v->keeps ? n : 0; i < n; i += 2048) {
      llama_batch batch = llama_batch_get_one(toks.data() + i, std::min<int32_t>(2048, n - i));
      if (llama_decode(v->ctx, batch) != 0) {
        setError("reading the prompt failed at token " + std::to_string(i));
        return nullptr;
      }
    }
    nPast = n;
    nPrompt = static_cast<size_t>(n);
    nKept = kept;
    LOGI("prompt: %d tokens, text only, %zu kept, %d read (%s), %zu saves of %zu MB", n, kept, n - static_cast<int32_t>(kept),
         v->keeps ? v->prefix.how : "whole", v->prefix.saves.size(), v->prefix.bytes() >> 20);
  }

  // ⚠ The reading is over only when the backend is: without this its end would count as writing.
  llama_synchronize(v->ctx);
  const int64_t readBy = llama_time_us();
  int64_t firstAt = 0;
  int nWritten = 0;
  llama_sampler* smpl = llama_sampler_chain_init(llama_sampler_chain_default_params());
  // ⚠ top-k first: penalties scan the candidates, and the whole vocabulary is slow (llama.h's own note).
  llama_sampler_chain_add(smpl, llama_sampler_init_top_k(topK));
  llama_sampler_chain_add(smpl, llama_sampler_init_penalties(llama_vocab_n_tokens(v->vocab), 64, 1.05f, 0.0f, 0.0f));
  llama_sampler_chain_add(smpl, llama_sampler_init_top_p(topP, 1));
  llama_sampler_chain_add(smpl, llama_sampler_init_temp(temp));
  llama_sampler_chain_add(smpl, llama_sampler_init_dist(static_cast<uint32_t>(seed)));

  std::string out, pending;
  char piece[256];
  bool stopped = false;
  for (int i = 0; i < maxTokens && nPast < v->nCtx; ++i) {
    llama_token tok = llama_sampler_sample(smpl, v->ctx, -1);
    if (firstAt == 0) firstAt = llama_time_us();
    if (llama_vocab_is_eog(v->vocab, tok)) break;
    ++nWritten;
    int32_t n = llama_token_to_piece(v->vocab, tok, piece, sizeof(piece), 0, false);
    if (n > 0) {
      pending.append(piece, n);
      size_t ok = completeUtf8(pending);
      if (ok > 0) {
        std::string done = pending.substr(0, ok);
        pending.erase(0, ok);
        out += done;
        if (onText) {
          jbyteArray b = bytes(env, done);
          jboolean go = env->CallBooleanMethod(sink, onText, b);
          env->DeleteLocalRef(b);
          if (env->ExceptionCheck() || go == JNI_FALSE) {
            stopped = true;
            break;
          }
        }
      }
    }
    llama_batch batch = llama_batch_get_one(&tok, 1);
    if (llama_decode(v->ctx, batch) != 0) {
      setError("decode failed after " + std::to_string(i) + " tokens");
      if (v->keeps) v->prefix.forget(v->ctx);
      break;
    }
    if (v->keeps) v->prefix.tokens.push_back(tok);
    ++nPast;
  }
  out += pending;
  llama_sampler_free(smpl);
  {
    char desc[128] = {0};
    llama_model_desc(v->model, desc, sizeof(desc));
    std::string d;  // as JSON: the model's own words, without what would end the string
    for (const char* c = desc; *c; ++c) if (static_cast<unsigned char>(*c) >= 32 && *c != '"' && *c != '\\') d += *c;
    const int64_t end = llama_time_us();
    v->stats = "{\"engine\":7,\"model\":\"" + d + "\",\"ctx\":" + std::to_string(v->nCtx) +
               ",\"keeps\":" + (v->keeps ? "true" : "false") +
               ",\"prompt\":" + std::to_string(nPrompt) + ",\"kept\":" + std::to_string(nKept) +
               ",\"read_ms\":" + std::to_string((readBy - begun) / 1000) +
               ",\"first_ms\":" + std::to_string(((firstAt ? firstAt : readBy) - begun) / 1000) +
               ",\"written\":" + std::to_string(nWritten) + ",\"write_ms\":" + std::to_string((end - readBy) / 1000) +
               ",\"saves\":" + std::to_string(v->prefix.saves.size()) +
               ",\"saves_bytes\":" + std::to_string(v->prefix.bytes()) + "}";
    LOGI("stats %s", v->stats.c_str());
  }
  LOGI("answer: %zu bytes%s", out.size(), stopped ? " (stopped)" : "");
  if (!g_error.empty() && out.empty()) return nullptr;
  return bytes(env, out);
}

// ⭐ Engine 5: what the last answer of [handle] cost, as one line of JSON (`{}` before the first, or after a failed reading).
JNIEXPORT jstring JNICALL
Java_com_abrah_nightmare_vlm_VlmNative_nativeStats(JNIEnv* env, jclass, jlong handle) {
  std::lock_guard<std::mutex> lock(g_mu);
  auto* v = reinterpret_cast<Vlm*>(handle);
  return env->NewStringUTF(v ? v->stats.c_str() : "{}");
}

JNIEXPORT void JNICALL
Java_com_abrah_nightmare_vlm_VlmNative_nativeFree(JNIEnv*, jclass, jlong handle) {
  std::lock_guard<std::mutex> lock(g_mu);
  auto* v = reinterpret_cast<Vlm*>(handle);
  if (!v) return;
  if (v->mtmd) mtmd_free(v->mtmd);
  if (v->ctx) llama_free(v->ctx);
  if (v->model) llama_model_free(v->model);
  delete v;
}

}  // extern "C"
