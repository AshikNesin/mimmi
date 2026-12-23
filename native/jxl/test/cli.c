// Runs the codec on files: cli pack|unpack <in> <out> [memory limit in MB]. Prints status, sizes and seconds.
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

#include "../mimmi_jxl.h"

int main(int argc, char** argv) {
  if (argc < 4) return 64;
  FILE* f = fopen(argv[2], "rb");
  if (!f) return 66;
  fseek(f, 0, SEEK_END);
  size_t n = (size_t)ftell(f), on = 0;
  rewind(f);
  uint8_t *in = malloc(n ? n : 1), *out = NULL;
  if (fread(in, 1, n, f) != n) return 66;
  fclose(f);
  size_t limit = argc > 4 ? strtoull(argv[4], NULL, 10) << 20 : 0;
  struct timespec a, b;
  clock_gettime(CLOCK_MONOTONIC, &a);
  int r = !strcmp(argv[1], "pack") ? mimmi_jxl_pack(in, n, 24000000, limit, &out, &on) : mimmi_jxl_unpack(in, n, limit, &out, &on);
  clock_gettime(CLOCK_MONOTONIC, &b);
  printf("status=%d in=%zu out=%zu s=%.2f\n", r, n, on, (double)(b.tv_sec - a.tv_sec) + (double)(b.tv_nsec - a.tv_nsec) / 1e9);
  if (r == 0) {
    f = fopen(argv[3], "wb");
    fwrite(out, 1, on, f);
    fclose(f);
  }
  mimmi_jxl_free(out);
  free(in);
  return r;
}
