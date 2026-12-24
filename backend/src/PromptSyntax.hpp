#ifndef PROMPTSYNTAX_HPP
#define PROMPTSYNTAX_HPP

#include <cmath>
#include <cstddef>
#include <cstdlib>
#include <stack>
#include <string>
#include <vector>

// The weighting syntax of an SD 1.5, SDXL or NPU Anima prompt: "(text)" counts
// 1.1, "[text]" 0.9, "(text:1.3)" counts 1.3 in place of the 1.1, brackets
// inside brackets multiply, and a backslash makes a bracket, comma or colon
// plain text. Pure (no tokenizer, no embeddings, no logging), so the host
// tests can check it: backend/tests/prompt_syntax_test.cpp. PromptProcessor
// turns the pieces into tokens. ⚠ The app's token counter carries the same
// parse (PromptSyntax in PromptTokens.kt): a change here is a change there.
namespace prompt_syntax {

// One run of text and the weight its brackets give it, in prompt order. A
// comma is a piece of its own.
struct Piece {
  std::string text;
  float weight = 1.0f;
  // Byte offset of `text` in the original prompt, and of each of its bytes
  // (PromptToken carries both on, and says what they are for).
  size_t source_start = 0;
  std::vector<size_t> char_src;
};

// The number before a closing bracket: `tail` is the text after the bracket's
// last colon, trimmed. A weight is a sign, digits and dots, all of it one
// finite number: "1.3", ".5", "-1", the forms A1111 reads. Anything else is
// text. ⚠ This was std::stof(tail), which reads a leading number and says
// nothing about the rest, and for which "nan" and "inf" are numbers:
// "(camera: 50mm lens)" was "camera" at weight 50 with "50mm lens" gone, and
// "(mood: nancy)" a NaN weight, which made the whole conditioning NaN.
inline bool readWeight(const std::string &tail, float *weight) {
  const size_t first =
      (!tail.empty() && (tail[0] == '+' || tail[0] == '-')) ? 1 : 0;
  if (first == tail.size() ||
      tail.find_first_not_of("0123456789.", first) != std::string::npos) {
    return false;
  }
  char *end = nullptr;
  const float value = std::strtof(tail.c_str(), &end);
  // "1.3.4" stops early, "." reads nothing, forty digits are infinity.
  if (end != tail.c_str() + tail.size() || !std::isfinite(value)) return false;
  *weight = value;
  return true;
}

namespace detail {

inline std::string trim(const std::string &str) {
  size_t start = str.find_first_not_of(" \t\r\n");
  if (start == std::string::npos) return "";
  size_t end = str.find_last_not_of(" \t\r\n");
  return str.substr(start, end - start + 1);
}

struct Node {
  std::string text;
  float weight;
  std::vector<Node> children;
  bool is_group;
  size_t source_start;  // byte offset of text in the original prompt
  std::vector<size_t> char_src;  // per-byte original offsets (see Piece)

  Node() : weight(1.0f), is_group(false), source_start(0) {}
};

inline Node parseTree(const std::string &prompt) {
  Node root;
  root.is_group = true;
  root.weight = 1.0f;
  std::stack<Node *> node_stack;
  node_stack.push(&root);

  std::string current_text;
  // current_src[k] is the original-prompt byte offset of current_text[k], so
  // the cleaned text stays mappable back to the user's untouched prompt.
  std::vector<size_t> current_src;
  size_t i = 0;

  auto is_ws = [](char ch) {
    return ch == ' ' || ch == '\t' || ch == '\r' || ch == '\n';
  };

  // Emit a leaf node for current_text[b, e), carrying the matching slice of
  // current_src. Callers pass the trimmed bounds so the node's text and its
  // source map stay aligned.
  auto emit_text = [&](size_t b, size_t e, float weight) {
    while (b < e && is_ws(current_text[b])) b++;
    while (e > b && is_ws(current_text[e - 1])) e--;
    if (b >= e) return;
    Node text_node;
    text_node.text = current_text.substr(b, e - b);
    text_node.weight = weight;
    text_node.is_group = false;
    text_node.source_start = current_src[b];
    text_node.char_src.assign(current_src.begin() + b,
                              current_src.begin() + e);
    node_stack.top()->children.push_back(text_node);
  };

  auto flush_text = [&](float weight) {
    if (!current_text.empty()) emit_text(0, current_text.size(), weight);
    current_text.clear();
    current_src.clear();
  };

  while (i < prompt.length()) {
    char c = prompt[i];

    if (c == '\\' && i + 1 < prompt.length()) {
      char next = prompt[i + 1];
      if (next == '(' || next == ')' || next == '[' || next == ']' ||
          next == '\\' || next == ',' || next == ':') {
        current_text += next;
        current_src.push_back(i);  // map the escaped char to the backslash
        i += 2;
        continue;
      }
    }

    if (c == ' ' || c == '\t' || c == '\r' || c == '\n') {
      if (!current_text.empty() && i + 1 < prompt.length()) {
        char next = prompt[i + 1];
        if (next != '(' && next != ')' && next != '[' && next != ']' &&
            next != ',' && next != ' ' && next != '\t') {
          current_text += ' ';
          current_src.push_back(i);
        }
      }
      i++;
      continue;
    }

    if (c == '(') {
      flush_text(1.0f);

      Node *parent = node_stack.top();
      parent->children.push_back(Node());
      Node *new_node = &parent->children.back();
      new_node->is_group = true;
      new_node->weight = 1.1f;
      node_stack.push(new_node);
      i++;

    } else if (c == ')') {
      if (!current_text.empty()) {
        size_t colon_pos = current_text.rfind(':');
        bool has_weight = false;

        if (colon_pos != std::string::npos && node_stack.size() > 1 &&
            node_stack.top()->is_group) {
          float weight = 1.0f;
          if (readWeight(trim(current_text.substr(colon_pos + 1)), &weight)) {
            // The number is the weight of the whole bracket, as in A1111: it
            // takes the place of the bracket's own 1.1, so it also reaches the
            // text before the bracket's last comma and the brackets inside it.
            // ⚠ It used to go on the last run of text only, on top of the 1.1:
            // "(hat:1.3)" was 1.43, "(red hair, blue eyes:1.4)" left "red hair"
            // at 1.1, and "((a) (b):1.3)", the form the app's weight buttons
            // write, lost its number (there is no text after the last bracket).
            emit_text(0, colon_pos, 1.0f);
            node_stack.top()->weight = weight;
            has_weight = true;
            current_text.clear();
            current_src.clear();
          }
        }

        if (!has_weight) {
          flush_text(1.0f);
        }
      }

      if (node_stack.size() > 1) {
        node_stack.pop();
      }
      i++;

    } else if (c == '[') {
      flush_text(1.0f);

      Node *parent = node_stack.top();
      parent->children.push_back(Node());
      Node *new_node = &parent->children.back();
      new_node->is_group = true;
      new_node->weight = 0.9f;
      node_stack.push(new_node);
      i++;

    } else if (c == ']') {
      flush_text(1.0f);

      if (node_stack.size() > 1) {
        node_stack.pop();
      }
      i++;

    } else if (c == ',') {
      flush_text(1.0f);
      Node comma_node;
      comma_node.text = ",";
      comma_node.weight = 1.0f;
      comma_node.is_group = false;
      comma_node.source_start = i;
      comma_node.char_src.push_back(i);
      node_stack.top()->children.push_back(comma_node);
      i++;

    } else {
      current_text += c;
      current_src.push_back(i);
      i++;
    }
  }

  flush_text(1.0f);

  return root;
}

// A piece's weight is the product of its brackets' weights, outermost first,
// and its own.
inline void flatten(const Node &node, float parent_weight,
                    std::vector<Piece> &pieces) {
  float current_weight = parent_weight * node.weight;

  if (node.is_group) {
    for (const auto &child : node.children) {
      flatten(child, current_weight, pieces);
    }
  } else if (!node.text.empty()) {
    pieces.push_back(
        {node.text, current_weight, node.source_start, node.char_src});
  }
}

}  // namespace detail

inline std::vector<Piece> parse(const std::string &prompt) {
  std::vector<Piece> pieces;
  detail::flatten(detail::parseTree(prompt), 1.0f, pieces);
  return pieces;
}

}  // namespace prompt_syntax

#endif  // PROMPTSYNTAX_HPP
