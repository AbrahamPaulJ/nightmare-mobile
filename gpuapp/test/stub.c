// Stands in for both programs on an emulator, which has no OpenCL: is every line shown and kept, is the model fetched only after right answers, is a crash told?
// What it plays is read from a property of the device: "" all right, "wrong", "small", "build", "noint8", "crash", "slow".
#include <dlfcn.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/system_properties.h>
#include <unistd.h>
static int is(const char* a, const char* b) { return !strcmp(a, b); }
static int copy(const char* from, const char* to) {
  char b[65536];
  size_t n;
  FILE *i = fopen(from, "rb"), *o = fopen(to, "wb");
  if (!i || !o) return 1;
  while ((n = fread(b, 1, sizeof b, i)) > 0) fwrite(b, 1, n, o);
  return fclose(o);
}
int main(int c, char** v) {
  setvbuf(stdout, 0, _IOLBF, 0);
  char play[PROP_VALUE_MAX] = "";
  __system_property_get("debug.gpucheck", play);
  const char* what = c > 1 ? v[1] : "";
  if (what[0] == '/') return printf("STUB of the 8-bit program\n"), copy(v[1], v[2]);
  int other = 0;
  const char *png = 0, *words = 0, *model = 0;
  printf("STUB, not a measurement:");
  for (int i = 1; i < c; ++i) {
    printf(" %s", v[i]);
    other |= is(v[i], "i8conv=0");
    if (!strncmp(v[i], "png=", 4)) png = v[i] + 4;
    if (!strncmp(v[i], "words=", 6)) words = v[i] + 6;
    if (!strncmp(v[i], "model=", 6)) model = v[i] + 6;
  }
  printf("\n");
  // The emulator's own graphics driver lies where a phone's does: can a program started by the app load it?
  const char* driver = dlopen("libEGL_emulation.so", RTLD_NOW) ? "loaded" : dlerror();
  printf("STUB driver: %s\n", driver);
  if (is(what, "check")) {
    sleep(1);
    if (is(play, "build")) return printf("STOPPED initialization: Failed to build program executable - Build program failure\nerror: a reason in many words\n"), 2;
    printf("one pass: 900 ms (median of 3: 900 900 900)\nlongest layer job: 20.0 ms, attention: 2.00 ms for a million scores\n");
    printf("the GPU's answer is %s\nDONE\n", is(play, "wrong") || (is(play, "noint8") && !other) ? "WRONG" : "RIGHT");
  } else if (is(what, "scales")) {
    printf("the small numbers over 1024 tokens are %s: 0 rows of a size the model uses came out wrong\nDONE\n", is(play, "small") ? "WRONG" : "RIGHT");
  } else if (is(what, "picture")) {
    if (!model || access(model, R_OK) || !words || access(words, R_OK)) return printf("STOPPED weights: not there\n"), 2;
    for (int i = 1; i <= 10; ++i) {
      printf("swap: part 0, 928 MB\nswap: part 1, 928 MB\n");
      usleep(is(play, "slow") ? 2000000 : 300000);
      if (i == 4 && is(play, "crash")) abort();
      printf(i == 1 || i == 10 ? "step %d of 10, against the prepared numbers: 45.1 dB\n" : "step %d of 10\n", i);
    }
    if (!png || copy(words, png)) return printf("STOPPED the picture: cannot write\n"), 6;  // the test's words are a picture
    printf("picture: 512 x 512, made of the numbers in 3.3 s; the whole 67.2 s\nDONE\n");
  }
  return 0;
}
