// PC check of kept_prefix.h against a real model.
//   [NGL=99] [THREADS=6] test_kept_prefix <model.gguf> <prompt file> [<prompt file> ...]     (the prompts of one chat, in order)
// Every prompt is read three ways: whole in blocks of 2048 (engine 4), whole through KeptPrefix, and kept from the one
// before. Then twice more kept: each answer stopped after 5 tokens, and the last save damaged before each prompt.
// Last, a prompt that goes on exactly where the context stands, and one whose instruction has changed, each against the same tokens read whole.
//
// CUTS=1: only the question whether keeping loses anything. A prompt read in other pieces is calculated a little
// differently, so a kept prompt is held against the same tokens decoded from nothing in the very pieces it was made of
// (no save, nothing put back). Exit 1: those two are not the same to the last bit.
//
// The exit code is the verdict. 1: less was kept than the start of the question before, a damaged save was used,
// anything was kept of a changed instruction, a
// prompt did not go on where it could, or an answer parted from the whole reading where the best token was more than
// CLEAR ahead. A closer call may flip: one token at a time and many at once are not calculated alike.
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <fstream>
#include <iterator>

#include "ggml-backend.h"
#include "kept_prefix.h"

using Tokens = std::vector<llama_token>;

static const float CLEAR = 1.0f;

struct Result {
  Tokens said;
  std::vector<float> gaps, logits;  // the first logits; at each token, how far the best is ahead of the second
  double s = 0, w = 0;              // seconds to read the prompt and to write the answer
  size_t kept = 0, bytes = 0, saves = 0;
  std::string how;
};

static void answer(llama_context* ctx, const llama_vocab* vocab, KeptPrefix* k, int most, Result* r) {
  const auto t0 = std::chrono::steady_clock::now();
  const int nv = llama_vocab_n_tokens(vocab);
  for (int i = 0; i < most; ++i) {
    const float* l = llama_get_logits_ith(ctx, -1);
    int a = 0;
    for (int j = 1; j < nv; ++j) if (l[j] > l[a]) a = j;
    float second = -1e30f;
    for (int j = 0; j < nv; ++j) if (j != a) second = std::max(second, l[j]);
    llama_token t = a;
    r->gaps.push_back(l[a] - second);  // also where the answer ends
    if (llama_vocab_is_eog(vocab, t)) break;
    r->said.push_back(t);
    if (llama_decode(ctx, llama_batch_get_one(&t, 1)) != 0) break;
    k->tokens.push_back(t);
  }
  r->w = std::chrono::duration<double>(std::chrono::steady_clock::now() - t0).count();
}

int main(int argc, char** argv) {
  if (argc < 3) return 2;
  setvbuf(stdout, nullptr, _IOLBF, 0);
  const auto began = std::chrono::steady_clock::now();
  llama_log_set([](ggml_log_level l, const char* t, void*) { if (l == GGML_LOG_LEVEL_WARN || l == GGML_LOG_LEVEL_ERROR) fputs(t, stderr); }, nullptr);
  ggml_backend_load_all();
  llama_model_params mp = llama_model_default_params();
  if (const char* n = std::getenv("NGL")) mp.n_gpu_layers = std::atoi(n);  // a graphics card, where there is one
  else mp.n_gpu_layers = 0;
  llama_model* model = llama_model_load_from_file(argv[1], mp);
  if (!model) return 2;
  const llama_vocab* vocab = llama_model_get_vocab(model);
  llama_context_params cp = llama_context_default_params();
  cp.n_ctx = 16384;
  cp.n_batch = 2048;
  cp.n_outputs_max = 1;  // as nmvlm.cpp
  const char* threads = std::getenv("THREADS");
  cp.n_threads = cp.n_threads_batch = threads ? std::atoi(threads) : 6;
  cp.type_k = cp.type_v = GGML_TYPE_Q8_0;
  llama_context* ctx = llama_init_from_model(model, cp);
  if (!ctx) return 2;
  printf("loaded in %.1f s\n", std::chrono::duration<double>(std::chrono::steady_clock::now() - began).count());
  TurnMarks marks;
  if (!marks.find(vocab)) { fprintf(stderr, "no turn marks\n"); return 2; }
  printf("hybrid %d, user mark %zu tokens, tool mark %zu tokens\n", llama_model_is_hybrid(model), marks.user.size(), marks.tool.size());

  std::vector<Tokens> prompts;
  std::vector<size_t> question;  // where the newest question of each prompt begins
  for (int a = 2; a < argc; ++a) {
    std::ifstream f(argv[a], std::ios::binary);
    std::string text((std::istreambuf_iterator<char>(f)), {});
    Tokens t(text.size() + 16);
    int n = llama_tokenize(vocab, text.c_str(), (int)text.size(), t.data(), (int)t.size(), true, true);
    if (n <= 0) return 2;
    t.resize(n);
    size_t q = 0;
    for (size_t i = 1; i < t.size(); ++i) if (marks.question(t, i)) q = i;
    prompts.push_back(t);
    question.push_back(q);
  }

  enum Way { BLOCKS, WHOLE, KEPT, STOPPED, DAMAGED };
  auto pass = [&](Way way) {
    std::vector<Result> out;
    KeptPrefix k;
    k.forget(ctx);
    for (const Tokens& p : prompts) {
      if (way == BLOCKS || way == WHOLE) k.forget(ctx);
      if (way == DAMAGED) for (auto& s : k.saves) s.state.resize(s.state.size() - 1);
      Result r;
      std::string why;
      auto t0 = std::chrono::steady_clock::now();
      if (way == BLOCKS) {
        for (size_t i = 0; i < p.size(); i += 2048) {
          if (llama_decode(ctx, llama_batch_get_one(const_cast<llama_token*>(p.data()) + i, (int32_t)std::min<size_t>(2048, p.size() - i))) != 0) exit(2);
        }
      } else if (!k.read(ctx, p, marks, 2048, &r.kept, &why)) {
        fprintf(stderr, "%s\n", why.c_str());
        exit(2);
      }
      const float* l = llama_get_logits_ith(ctx, -1);
      r.logits.assign(l, l + llama_vocab_n_tokens(vocab));
      r.s = std::chrono::duration<double>(std::chrono::steady_clock::now() - t0).count();
      r.how = way == BLOCKS ? "blocks" : k.how;
      r.saves = k.saves.size();
      r.bytes = k.bytes();
      answer(ctx, vocab, &k, way == STOPPED ? 5 : 48, &r);
      out.push_back(std::move(r));
    }
    return out;
  };

  if (std::getenv("CUTS")) {
    struct Kept { Result r; Tokens text; std::vector<size_t> ends; };
    std::vector<Kept> kept;
    KeptPrefix k;
    k.forget(ctx);
    std::vector<size_t> ends;  // where each decoding that made the context ended
    for (const Tokens& p : prompts) {
      Kept g;
      std::string why;
      if (!k.read(ctx, p, marks, 2048, &g.r.kept, &why)) return 2;
      while (!ends.empty() && ends.back() > g.r.kept) ends.pop_back();
      if ((ends.empty() ? 0 : ends.back()) != g.r.kept) return 2;
      const auto at = KeptPrefix::places(p, marks);
      for (size_t i = g.r.kept; i < p.size();) {  // as KeptPrefix::read cuts
        size_t end = std::min(p.size(), i + 2048);
        for (size_t c : at) if (c > i && c < end) { end = c; break; }
        ends.push_back(i = end);
      }
      g.ends = ends;
      g.text = k.tokens;
      g.r.how = k.how;
      const float* l = llama_get_logits_ith(ctx, -1);
      g.r.logits.assign(l, l + llama_vocab_n_tokens(vocab));
      answer(ctx, vocab, &k, 48, &g.r);
      while (ends.back() < k.tokens.size()) ends.push_back(ends.back() + 1);
      kept.push_back(std::move(g));
    }
    const auto blocks = pass(BLOCKS), whole = pass(WHOLE), again = pass(WHOLE);
    int lost = 0;
    for (size_t i = 0; i < prompts.size(); ++i) {
      const Kept& g = kept[i];
      Result same;
      KeptPrefix none;
      none.forget(ctx);
      size_t from = 0;
      for (size_t end : g.ends) {
        if (llama_decode(ctx, llama_batch_get_one(const_cast<llama_token*>(g.text.data()) + from, (int32_t)(end - from))) != 0) return 2;
        from = end;
      }
      if (from != prompts[i].size()) return 2;
      const float* l = llama_get_logits_ith(ctx, -1);
      same.logits.assign(l, l + llama_vocab_n_tokens(vocab));
      answer(ctx, vocab, &none, 48, &same);
      auto line = [&](const char* what, const Result& a, const Result& b) {
        float far = 0;
        for (size_t j = 0; j < a.logits.size(); ++j) far = std::max(far, std::fabs(a.logits[j] - b.logits[j]));
        size_t t = 0;
        while (t < a.said.size() && t < b.said.size() && a.said[t] == b.said[t]) ++t;
        const bool equal = a.said == b.said;
        printf("  %-34s first logits at most %.4f apart; %zu tokens %s", what, far, t, equal ? "the same" : "then DIFFER");
        if (!equal && t < a.gaps.size()) printf(" (%.3f ahead)", a.gaps[t]);
        printf("\n");
        return far == 0 && equal;
      };
      printf("%zu: %zu tokens, %zu kept (%s), made of %zu pieces\n", i + 1, prompts[i].size(), g.r.kept, g.r.how.c_str(), g.ends.size());
      if (!line("kept / the same pieces, not kept:", same, g.r)) ++lost;
      line("whole / whole again:", whole[i], again[i]);
      line("whole / whole, other pieces:", blocks[i], whole[i]);
      line("whole / kept:", whole[i], g.r);
      line("blocks / kept:", blocks[i], g.r);
    }
    printf("%s: %d of %zu lost something by keeping\n", lost ? "FAILED" : "PASSED", lost, prompts.size());
    llama_free(ctx);
    llama_model_free(model);
    return lost ? 1 : 0;
  }

  const char* names[] = {"blocks", "whole", "kept", "stopped", "damaged"};
  int bad = 0, differ = 0, saved = 0;
  auto fail = [&](const char* why) {
    ++bad;
    printf("  BAD: %s", why);
  };
  // `most`: how many tokens `got` was allowed to say.
  auto compare = [&](const Result& base, const Result& got, size_t most) {
    float far = 0;
    for (size_t j = 0; j < base.logits.size(); ++j) far = std::max(far, std::fabs(base.logits[j] - got.logits[j]));
    const size_t full = std::min(base.said.size(), most);
    size_t at = 0;
    while (at < full && at < got.said.size() && base.said[at] == got.said[at]) ++at;
    const bool same = at == full && got.said.size() == full;
    printf("first logits at most %.3f apart; %zu tokens %s", far, at, same ? "the same" : "then DIFFER");
    if (same) return;
    ++differ;
    const float gap = at < base.gaps.size() ? base.gaps[at] : 1e9f;
    printf(" (the best token was %.3f ahead there)", gap);
    if (gap > CLEAR) fail("not a close call");
  };

  const auto base = pass(BLOCKS);
  // What was written, as token numbers: two builds of the engine are compared by it.
  for (size_t i = 0; i < base.size(); ++i) {
    printf("said %zu:", i + 1);
    for (llama_token t : base[i].said) printf(" %d", t);
    printf("\n");
  }
  for (Way way : {WHOLE, KEPT, STOPPED, DAMAGED}) {
    const auto got = pass(way);
    for (size_t i = 0; i < prompts.size(); ++i) {
      const Result& g = got[i];
      printf("%-7s %zu: %zu tokens, %zu kept (%s), %zu saves %zu MB; %.2f s, in blocks %.2f s; wrote %zu tokens in %.2f s, in blocks %zu in %.2f s; ", names[way], i + 1,
             prompts[i].size(), g.kept, g.how.c_str(), g.saves, g.bytes >> 20, g.s, base[i].s, g.said.size(), g.w, base[i].said.size(), base[i].w);
      compare(base[i], g, way == STOPPED ? 5 : 48);
      if ((way == KEPT || way == STOPPED) && i > 0 && g.kept < question[i - 1]) fail("less kept than the question before");
      if (way == DAMAGED && g.how == "from a save") fail("a damaged save was used");
      if (g.saves > 4) fail("too many saves");
      if (way == KEPT && g.how == "from a save") ++saved;
      printf("\n");
      fflush(stdout);
    }
  }

  // The chat's own prompts seldom hold the model's words of this run, so here the next prompt is made of them.
  {
    const std::string tail = "<|im_end|>\n<|im_start|>user\n<tool_response>\nDone: the steps are 30 now.\n</tool_response><|im_end|>\n"
                             "<|im_start|>assistant\n<think>\n\n</think>\n\n";
    Tokens more(tail.size() + 16);
    more.resize(std::max(0, llama_tokenize(vocab, tail.c_str(), (int)tail.size(), more.data(), (int)more.size(), false, true)));
    KeptPrefix k;
    k.forget(ctx);
    std::string why;
    Result first, on, whole;
    if (more.empty() || !k.read(ctx, prompts[0], marks, 2048, &first.kept, &why)) return 2;
    answer(ctx, vocab, &k, 48, &first);
    const size_t stood = k.tokens.size();
    Tokens next = k.tokens;
    next.insert(next.end(), more.begin(), more.end());
    auto take = [&](Result* r) {
      if (!k.read(ctx, next, marks, 2048, &r->kept, &why)) exit(2);
      r->how = k.how;
      const float* l = llama_get_logits_ith(ctx, -1);
      r->logits.assign(l, l + llama_vocab_n_tokens(vocab));
      answer(ctx, vocab, &k, 48, r);
    };
    take(&on);
    k.forget(ctx);
    take(&whole);
    printf("goes on: %zu tokens, %zu kept (%s); ", next.size(), on.kept, on.how.c_str());
    compare(whole, on, 48);
    if (on.how != "goes on" || on.kept != stood) fail("it did not go on where the context stood");
    printf("\n");

    // Another instruction: its fourth token is another, and nothing after it may be taken from the chat before.
    Tokens other = prompts[0];
    if (other.size() < 100) return 2;
    std::swap(other[3], other[90]);
    if (other[3] == prompts[0][3]) return 2;
    Result fresh, after;
    auto readOther = [&](Result* r) {
      if (!k.read(ctx, other, marks, 2048, &r->kept, &why)) exit(2);
      r->how = k.how;
      const float* l = llama_get_logits_ith(ctx, -1);
      r->logits.assign(l, l + llama_vocab_n_tokens(vocab));
      answer(ctx, vocab, &k, 48, r);
    };
    readOther(&after);
    k.forget(ctx);
    readOther(&fresh);
    printf("changed start: %zu tokens, %zu kept (%s); ", other.size(), after.kept, after.how.c_str());
    compare(fresh, after, 48);
    if (after.kept != 0) fail("something was kept of another instruction");
    printf("\n");
  }
  if (prompts.size() > 2 && saved == 0) {
    fail("no prompt was begun from a save");
    printf("\n");
  }
  printf("%s: %d bad, %d answers differ\n", bad ? "FAILED" : "PASSED", bad, differ);
  llama_free(ctx);
  llama_model_free(model);
  return bad ? 1 : 0;
}
