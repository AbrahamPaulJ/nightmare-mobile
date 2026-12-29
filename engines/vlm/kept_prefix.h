// Engine 5: what a chat's question shares with the one before it is not read again.
//
// A chat sends its whole conversation with every question, and the phone read all of it each time. Here the tokens
// that stand in the context are remembered, and only the part of the next prompt that differs is decoded.
//
// ⭐ Qwen3.5 is a hybrid model: most of its layers hold a running state, not a list of tokens, and that state cannot
// be taken back to an earlier token. So the state is saved at the places a next prompt can branch off from (the start
// of a turn), as llama.cpp's own server does, and put back from there. One save is about 50 MB for the 4B.
//
// No JNI in here: engines/vlm/test_kept_prefix.cpp runs it on a PC.
#pragma once

#include <algorithm>
#include <cstdint>
#include <new>
#include <string>
#include <vector>

#include "llama.h"

// The token sequences that open a turn, resolved once per model.
struct TurnMarks {
  llama_token turn = LLAMA_TOKEN_NULL;  // <|im_start|>
  std::vector<llama_token> user;        // <|im_start|>user
  std::vector<llama_token> tool;        // <|im_start|>user\n<tool_response>: a tool's answer, not a question

  // False: not a model that writes its turns this way.
  bool find(const llama_vocab* vocab) {
    auto tokens = [vocab](const std::string& text) {
      std::vector<llama_token> t(text.size() + 4);
      int32_t n = llama_tokenize(vocab, text.c_str(), static_cast<int32_t>(text.size()), t.data(),
                                 static_cast<int32_t>(t.size()), false, true);
      t.resize(n > 0 ? static_cast<size_t>(n) : 0);
      return t;
    };
    const auto open = tokens("<|im_start|>");
    if (open.size() != 1 || tokens("<tool_response>").size() != 1) return false;
    turn = open[0];
    user = tokens("<|im_start|>user");
    tool = tokens("<|im_start|>user\n<tool_response>");
    return !user.empty() && user[0] == turn && tool.size() > user.size();
  }

  static bool at(const std::vector<llama_token>& text, size_t i, const std::vector<llama_token>& mark) {
    return i + mark.size() <= text.size() && std::equal(mark.begin(), mark.end(), text.begin() + static_cast<std::ptrdiff_t>(i));
  }

  bool question(const std::vector<llama_token>& text, size_t i) const { return at(text, i, user) && !at(text, i, tool); }
};

struct KeptPrefix {
  struct Save {
    size_t n = 0;  // tokens that stood in the context
    std::vector<uint8_t> state;
  };

  std::vector<llama_token> tokens;  // what the context holds, in order
  std::vector<Save> saves;          // ascending n, at most as many as `places` gives (4)
  const char* how = "";             // how the last prompt was begun, for the log

  void forget(llama_context* ctx) {
    llama_memory_clear(llama_get_memory(ctx), true);
    tokens.clear();
    saves.clear();
  }

  // Brings the context to the longest prefix of `next` it can stand at, always leaving one token to decode (its
  // logits start the answer). Returns how many tokens are already read.
  size_t reuse(llama_context* ctx, const std::vector<llama_token>& next) {
    size_t same = 0;
    while (same < tokens.size() && same < next.size() && tokens[same] == next[same]) ++same;
    // The next prompt goes on exactly where the context stands.
    if (same > 0 && same == tokens.size() && same < next.size()) {
      how = "goes on";
      return same;
    }
    while (!saves.empty() && (saves.back().n > same || saves.back().n >= next.size())) saves.pop_back();
    how = "whole";
    if (!saves.empty()) {
      const Save& s = saves.back();
      const size_t n = s.n;
      // ⚠ The state first, then the tokens after it: the running state cannot be cut, only replaced.
      if (llama_state_seq_set_data_ext(ctx, s.state.data(), s.state.size(), 0, LLAMA_STATE_SEQ_FLAGS_PARTIAL_ONLY) == s.state.size() &&
          llama_memory_seq_rm(llama_get_memory(ctx), 0, static_cast<llama_pos>(n), -1)) {
        tokens.resize(n);
        how = "from a save";
        return n;
      }
      how = "whole, a save could not be put back";
    }
    forget(ctx);
    return 0;
  }

  // Where to save while reading `next`, at most four places: the first turn after the instruction, the newest
  // question, and the last two turns (the newest message or tool answer, and the answer that opens after it).
  // ⭐ The newest question: the app writes every answer before it anew (without its think block), so the prompt after
  // the NEXT question always branches off just behind this one. Without that save it was read whole again, more
  // with every question.
  static std::vector<size_t> places(const std::vector<llama_token>& next, const TurnMarks& marks) {
    std::vector<size_t> turns;
    size_t question = 0;
    for (size_t i = 1; i < next.size(); ++i) {
      if (next[i] != marks.turn) continue;
      turns.push_back(i);
      if (marks.question(next, i)) question = i;
    }
    std::vector<size_t> at;
    if (turns.empty()) return at;
    at.push_back(turns.front());
    if (question > 0) at.push_back(question);
    for (size_t i = turns.size() > 2 ? turns.size() - 2 : 0; i < turns.size(); ++i) at.push_back(turns[i]);
    std::sort(at.begin(), at.end());
    at.erase(std::unique(at.begin(), at.end()), at.end());
    return at;
  }

  // ⚠ Never at the cost of the answer: short of memory, a save is skipped.
  void save(llama_context* ctx) {
    const size_t n = tokens.size();
    if (!saves.empty() && saves.back().n >= n) return;
    try {
      Save s;
      s.n = n;
      s.state.resize(llama_state_seq_get_size_ext(ctx, 0, LLAMA_STATE_SEQ_FLAGS_PARTIAL_ONLY));
      if (s.state.empty() || llama_state_seq_get_data_ext(ctx, s.state.data(), s.state.size(), 0,
                                                          LLAMA_STATE_SEQ_FLAGS_PARTIAL_ONLY) != s.state.size()) {
        return;
      }
      saves.push_back(std::move(s));
    } catch (const std::bad_alloc&) {
    }
  }

  size_t bytes() const {
    size_t n = 0;
    for (const Save& s : saves) n += s.state.size();
    return n;
  }

  // Reads `next` into the context. `kept`: how many of its tokens stood there already. False: `error` says where.
  bool read(llama_context* ctx, const std::vector<llama_token>& next, const TurnMarks& marks, int32_t nBatch,
            size_t* kept, std::string* error) {
    *kept = reuse(ctx, next);
    const std::vector<size_t> at = places(next, marks);
    auto wanted = [&at](size_t n) { return std::find(at.begin(), at.end(), n) != at.end(); };
    // ⚠ The old ones go before a new one is made, or the peak is one save more than the four.
    saves.erase(std::remove_if(saves.begin(), saves.end(), [&](const Save& s) { return !wanted(s.n); }), saves.end());
    size_t i = *kept;
    while (i < next.size()) {
      size_t end = std::min(next.size(), i + static_cast<size_t>(nBatch));
      for (size_t p : at) {
        if (p > i && p < end) {
          end = p;
          break;
        }
      }
      if (llama_decode(ctx, llama_batch_get_one(const_cast<llama_token*>(next.data()) + i,
                                                static_cast<int32_t>(end - i))) != 0) {
        *error = "reading the prompt failed at token " + std::to_string(i);
        forget(ctx);
        return false;
      }
      tokens.insert(tokens.end(), next.begin() + static_cast<std::ptrdiff_t>(i), next.begin() + static_cast<std::ptrdiff_t>(end));
      i = end;
      if (wanted(i)) save(ctx);
    }
    return true;
  }
};
