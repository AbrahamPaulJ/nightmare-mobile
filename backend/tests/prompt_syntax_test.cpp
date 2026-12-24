// Host test: the brackets and weights of an SD prompt (PromptSyntax.hpp, native review 1).
//
//   bash backend/tests/run.sh
//
// Review 1: at a closing bracket the text after the last colon went to std::stof, which reads a
// leading number and says nothing about the rest, and for which "nan" and "inf" are numbers.
// "(camera: 50mm lens)" was "camera" at weight 50 with "50mm lens" gone, and "(mood: nancy)" was a
// NaN weight, which makes the whole conditioning NaN. A weight is now a sign, digits and dots, all of
// it one finite number. A prompt with no such number at a closing bracket keeps its parse.
#include <cmath>
#include <cstdio>
#include <initializer_list>
#include <string>
#include <vector>

#include "../src/PromptSyntax.hpp"

namespace {

int failures = 0;

void expect(bool ok, const char *what) {
  if (!ok) {
    std::printf("FAIL %s\n", what);
    ++failures;
  }
}

struct Want {
  const char *text;
  float weight;
};

// The prompt's pieces are exactly these texts at exactly these weights. A weight is written the way
// the parse makes it (the brackets' weights multiplied, outermost first), so == is the right test.
void same(const char *prompt, std::initializer_list<Want> want) {
  const std::vector<prompt_syntax::Piece> got = prompt_syntax::parse(prompt);
  bool ok = got.size() == want.size();
  size_t i = 0;
  for (const Want &w : want) {
    if (!ok) break;
    ok = got[i].text == w.text && got[i].weight == w.weight &&
         got[i].char_src.size() == got[i].text.size();
    ++i;
  }
  if (ok) return;
  std::printf("FAIL %s\n  read as:", prompt);
  for (const auto &p : got) std::printf(" [%s] %g", p.text.c_str(), (double)p.weight);
  if (got.empty()) std::printf(" nothing");
  std::printf("\n");
  ++failures;
}

bool reads(const char *tail, float value) {
  float w = -99.0f;
  return prompt_syntax::readWeight(tail, &w) && w == value;
}

bool refuses(const char *tail) {
  float w = -99.0f;
  return !prompt_syntax::readWeight(tail, &w);
}

}  // namespace

int main() {
  // Ordinary prompts: no number after the last colon of a closing bracket. These are the parses of
  // the code before the change, and they stay.
  same("", {});
  same("a cat, sitting on grass", {{"a cat", 1.0f}, {",", 1.0f}, {"sitting on grass", 1.0f}});
  same("portrait of an old sailor, weathered face, rim light, 35mm",
       {{"portrait of an old sailor", 1.0f}, {",", 1.0f}, {"weathered face", 1.0f}, {",", 1.0f},
        {"rim light", 1.0f}, {",", 1.0f}, {"35mm", 1.0f}});
  same("(masterpiece), ((best quality)), [blurry], photo",
       {{"masterpiece", 1.1f}, {",", 1.0f}, {"best quality", 1.1f * 1.1f}, {",", 1.0f},
        {"blurry", 0.9f}, {",", 1.0f}, {"photo", 1.0f}});
  same("1girl, (blue eyes), [[[ugly]]]",
       {{"1girl", 1.0f}, {",", 1.0f}, {"blue eyes", 1.1f}, {",", 1.0f}, {"ugly", 0.9f * 0.9f * 0.9f}});
  same("a (b [c] d) e", {{"a", 1.0f}, {"b", 1.1f}, {"c", 1.1f * 0.9f}, {"d", 1.1f}, {"e", 1.0f}});
  same(" spaced   out  ,  words ", {{"spaced out", 1.0f}, {",", 1.0f}, {"words", 1.0f}});
  same("line one\nline two", {{"line one line two", 1.0f}});
  // A colon with words after it is text, in a bracket or out of one.
  same("(re:zero), emilia", {{"re:zero", 1.1f}, {",", 1.0f}, {"emilia", 1.0f}});
  same("(rating: general), (artist: wlop)",
       {{"rating: general", 1.1f}, {",", 1.0f}, {"artist: wlop", 1.1f}});
  same("(word:abc) end", {{"word:abc", 1.1f}, {"end", 1.0f}});
  same("(subject: a man, background: a city)",
       {{"subject: a man", 1.1f}, {",", 1.1f}, {"background: a city", 1.1f}});
  same("a photo of a cat: fluffy, cute", {{"a photo of a cat: fluffy", 1.0f}, {",", 1.0f}, {"cute", 1.0f}});
  same("(hat:)", {{"hat:", 1.1f}});
  same("(:)", {{":", 1.1f}});
  // Outside a bracket a colon and a number are text too.
  same("ratio 16:9, wide shot", {{"ratio 16:9", 1.0f}, {",", 1.0f}, {"wide shot", 1.0f}});
  same("hat:1.3", {{"hat:1.3", 1.0f}});
  same("hat:1.3) cat", {{"hat:1.3", 1.0f}, {"cat", 1.0f}});
  same("[hat:1.3]", {{"hat:1.3", 0.9f}});
  // A backslash makes a bracket or a comma plain text.
  same("ganyu \\(genshin impact\\), 1girl", {{"ganyu (genshin impact)", 1.0f}, {",", 1.0f}, {"1girl", 1.0f}});
  same("salt\\, pepper", {{"salt, pepper", 1.0f}});
  same("\\(hat:1.3\\)", {{"(hat:1.3)", 1.0f}});
  // Brackets that do not pair up.
  same("unclosed (group, still", {{"unclosed", 1.0f}, {"group", 1.1f}, {",", 1.1f}, {"still", 1.1f}});
  same("extra) close]", {{"extra", 1.0f}, {"close", 1.0f}});
  same("()", {});
  same("(,)", {{",", 1.1f}});
  // Only ASCII digits are a number (this one is the full-width 1).
  same("(hat:\xEF\xBC\x91)", {{"hat:\xEF\xBC\x91", 1.1f}});

  // A real weight, in the forms A1111 reads. The bracket's own 1.1 is multiplied in.
  same("(hat:1.3)", {{"hat", 1.1f * 1.3f}});
  same("(hat: 1.3)", {{"hat", 1.1f * 1.3f}});
  same("(hat:.5)", {{"hat", 1.1f * 0.5f}});
  same("( hat : 1.3 )", {{"hat", 1.1f * 1.3f}});
  same("(hat:\t1.3\n)", {{"hat", 1.1f * 1.3f}});
  same("(hat:1.)", {{"hat", 1.1f * 1.0f}});
  same("(hat:+1.2)", {{"hat", 1.1f * 1.2f}});
  same("(hat:-1)", {{"hat", 1.1f * -1.0f}});
  same("(hat:0)", {{"hat", 1.1f * 0.0f}});
  same("(masterpiece:1.2), best quality", {{"masterpiece", 1.1f * 1.2f}, {",", 1.0f}, {"best quality", 1.0f}});
  same("x (y :  0.8 ) z", {{"x", 1.0f}, {"y", 1.1f * 0.8f}, {"z", 1.0f}});
  same("a (red scarf:1.3) and a [hat], (long hair:0.7)",
       {{"a", 1.0f}, {"red scarf", 1.1f * 1.3f}, {"and a", 1.0f}, {"hat", 0.9f}, {",", 1.0f},
        {"long hair", 1.1f * 0.7f}});
  // The last colon is the one that counts, as in A1111: a ratio at the end of a bracket is a weight.
  same("(a:b:1.5)", {{"a:b", 1.1f * 1.5f}});
  same("(aspect ratio: 16:9)", {{"aspect ratio: 16", 1.1f * 9.0f}});
  same("(:1.2)", {});

  // Review 1: text that only begins like a number is text, and so is all of the bracket.
  same("(camera: 50mm lens)", {{"camera: 50mm lens", 1.1f}});
  same("(lens: 85mm), portrait", {{"lens: 85mm", 1.1f}, {",", 1.0f}, {"portrait", 1.0f}});
  same("(count: 3 cats)", {{"count: 3 cats", 1.1f}});
  same("(zoom: 1.5x)", {{"zoom: 1.5x", 1.1f}});
  same("(version:1.3.4)", {{"version:1.3.4", 1.1f}});
  same("(size: 1 . 3)", {{"size: 1 . 3", 1.1f}});
  // "nan" and "inf" begin words, and std::stof reads them as numbers.
  same("(mood: nancy)", {{"mood: nancy", 1.1f}});
  same("(artist: nanami)", {{"artist: nanami", 1.1f}});
  same("(light: infrared)", {{"light: infrared", 1.1f}});
  same("(to: infinity)", {{"to: infinity", 1.1f}});
  same("(hat:nan)", {{"hat:nan", 1.1f}});
  same("(hat:-inf)", {{"hat:-inf", 1.1f}});
  // Forms std::stof reads and A1111 does not.
  same("(scale: 1e2)", {{"scale: 1e2", 1.1f}});
  same("(colour: 0x10)", {{"colour: 0x10", 1.1f}});
  // Past a float's range.
  same("(hat:1e999)", {{"hat:1e999", 1.1f}});
  same("(hat:99999999999999999999999999999999999999999999)",
       {{"hat:99999999999999999999999999999999999999999999", 1.1f}});

  // The piece keeps its place in the prompt: the app greys what does not fit by these offsets.
  {
    const auto p = prompt_syntax::parse("a, (camera: 50mm lens)");
    expect(p.size() == 3 && p[2].text == "camera: 50mm lens" && p[2].source_start == 4 &&
               p[2].char_src.size() == 17 && p[2].char_src.front() == 4 && p[2].char_src.back() == 20,
           "the kept text maps to bytes 4 to 20 of the prompt");
    const auto q = prompt_syntax::parse("a, ( hat : 1.3 )");
    expect(q.size() == 3 && q[2].text == "hat" && q[2].source_start == 5 && q[2].char_src.back() == 7,
           "a weighted word maps to its own bytes");
  }

  // The number itself.
  expect(reads("1.3", 1.3f) && reads(".5", 0.5f) && reads("1.", 1.0f) && reads("2", 2.0f), "plain numbers");
  expect(reads("+1.2", 1.2f) && reads("-1", -1.0f) && reads("-.5", -0.5f) && reads("0", 0.0f), "signed numbers");
  expect(reads("1.30", 1.3f) && reads("007", 7.0f), "extra zeros");
  expect(refuses("") && refuses("+") && refuses("-") && refuses(".") && refuses("..") && refuses("+."),
         "no digit is no number");
  expect(refuses("50mm lens") && refuses("50mm") && refuses("1.5x") && refuses("3 cats") && refuses("1 3"),
         "a number with more after it");
  expect(refuses("1.3.4") && refuses("1..2") && refuses("+-1") && refuses("1-") && refuses("1,5"),
         "not one number");
  expect(refuses("nan") && refuses("nancy") && refuses("NaN") && refuses("inf") && refuses("-inf") &&
             refuses("infinity") && refuses("Infinity") && refuses("infrared"),
         "nan and inf are words");
  expect(refuses("1e2") && refuses("1E2") && refuses("0x10") && refuses("0x1p3") && refuses("1e999"),
         "no exponent and no hex");
  expect(refuses("99999999999999999999999999999999999999999999") &&
             refuses("-99999999999999999999999999999999999999999999"),
         "past a float's range");
  expect(refuses(" 1.3") && refuses("1.3 ") && refuses("\v1.3"), "the caller trims");
  {
    float w = 7.0f;
    const bool a = prompt_syntax::readWeight("nan", &w);
    expect(!a && w == 7.0f, "a refused number leaves the weight alone");
  }

  // However nan and infinity are spelled, no piece gets one for a weight.
  {
    const char *prompts[] = {"(a:nan)", "(a:inf)", "(a:-inf)", "(a:infinity)", "(a: nan)", "(a:nan(1))",
                             "(a:NAN)", "(a:INF)", "(a:1e999)", "(a:-1e999)", "((a:nan):inf)",
                             "[a:nan]", "(a:inf, b:nan)", "(a:0x1p999)", "(a:+nan)", "(a:.inf)"};
    bool finite = true;
    for (const char *p : prompts)
      for (const auto &piece : prompt_syntax::parse(p)) finite = finite && std::isfinite(piece.weight);
    expect(finite, "nan and infinity are never a weight");
  }

  if (failures) {
    std::printf("prompt_syntax_test: %d failure(s)\n", failures);
    return 1;
  }
  std::printf("prompt_syntax_test: ok\n");
  return 0;
}
