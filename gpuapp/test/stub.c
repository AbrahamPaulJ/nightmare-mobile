// Stands in for the real program on an emulator, which has no OpenCL: is every line shown, kept, and is a crash told?
#include <dlfcn.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
int main(int c, char** v) {
  setvbuf(stdout, 0, _IOLBF, 0);
  int big = 0, check = c > 1 && !strcmp(v[1], "check"), small = c > 1 && !strcmp(v[1], "scales");
  printf("STUB, not a measurement:");
  for (int i = 1; i < c; ++i) { printf(" %s", v[i]); big |= !strcmp(v[i], "tokens=4096"); }
  printf("\n");
  // The emulator's own graphics driver lies where a phone's does: can a program started by the app load it?
  const char* driver = dlopen("libEGL_emulation.so", RTLD_NOW) ? "loaded" : dlerror();
  printf("STUB driver: %s\n", driver);
  sleep(1);
  printf("load: 2.0 s (weights 1.0, kernels 1.0), 10 GPU jobs\n");
  sleep(2);
  if (big) abort();
  printf("one pass: 900 ms (median of 3: 900 900 900)\nlongest layer job: 20.0 ms, attention: 2.00 ms for a million scores\n");
  if (check) printf("the GPU's answer is RIGHT\n");
  if (small) printf("the small numbers over 1024 tokens are RIGHT: 0 rows of a size the model uses came out wrong\n");
  printf("DONE\n");
  return 0;
}
