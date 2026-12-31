// Stands in for the real program on an emulator, which has no OpenCL: is every line shown and kept, and is a crash told with the last program's name?
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
int main(int c, char** v) {
  setvbuf(stdout, 0, _IOLBF, 0);
  int gpu = c > 1 && !strcmp(v[1], "gpu"), big = c > 3 && !strcmp(v[3], "1024");
  printf("STUB, not a measurement: %s %s\n", c > 1 ? v[1] : "", c > 3 ? v[3] : "");
  sleep(2);
  if (gpu) printf("GPU programs ready: 30.0 s\n");
  if (gpu && big) {
    FILE* f = fopen("program.txt", "w"); fprintf(f, "41, kernel_of_the_stub\n"); fclose(f);
    abort();
  }
  printf("one pass of 2 blocks at %s: 900 ms\n", c > 3 ? v[3] : "");
  if (gpu) printf("the GPU's answer is RIGHT\n");
  printf("DONE\n");
  return 0;
}
