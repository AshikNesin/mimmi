// The Android side of mimmi_jxl.h: groot.mobile.data.media.JxlNative. Works on files, so a photo never sits in the Java heap.
#include <jni.h>
#include <stdio.h>
#include <stdlib.h>

#include "mimmi_jxl.h"

#define IO_ERROR (-1)

static uint8_t* read_file(const char* path, size_t* size) {
  FILE* f = fopen(path, "rb");
  if (!f) return NULL;
  uint8_t* data = NULL;
  long n;
  if (fseek(f, 0, SEEK_END) == 0 && (n = ftell(f)) > 0 && fseek(f, 0, SEEK_SET) == 0 && (data = malloc((size_t)n))) {
    *size = (size_t)n;
    if (fread(data, 1, *size, f) != *size) {
      free(data);
      data = NULL;
    }
  }
  fclose(f);
  return data;
}

static int write_file(const char* path, const uint8_t* data, size_t size) {
  FILE* f = fopen(path, "wb");
  if (!f) return 0;
  int ok = fwrite(data, 1, size, f) == size;
  return fclose(f) == 0 && ok;
}

static jint run(JNIEnv* env, jstring from, jstring to, int pack, jlong max_pixels, jlong memory_limit) {
  const char* in = (*env)->GetStringUTFChars(env, from, NULL);
  const char* out = in ? (*env)->GetStringUTFChars(env, to, NULL) : NULL;
  jint r = IO_ERROR;
  size_t size = 0, made = 0;
  uint8_t *result = NULL, *data = out ? read_file(in, &size) : NULL;
  if (data) {
    r = pack ? mimmi_jxl_pack(data, size, (uint64_t)max_pixels, (size_t)memory_limit, &result, &made)
             : mimmi_jxl_unpack(data, size, (size_t)memory_limit, &result, &made);
    free(data);
    if (r == MIMMI_JXL_OK && !write_file(out, result, made)) r = IO_ERROR;
    mimmi_jxl_free(result);
  }
  if (out) (*env)->ReleaseStringUTFChars(env, to, out);
  if (in) (*env)->ReleaseStringUTFChars(env, from, in);
  return r;
}

JNIEXPORT jint JNICALL Java_groot_mobile_data_media_JxlNative_pack(JNIEnv* env, jobject self, jstring from, jstring to, jlong max_pixels, jlong memory_limit) {
  (void)self;
  return run(env, from, to, 1, max_pixels, memory_limit);
}

JNIEXPORT jint JNICALL Java_groot_mobile_data_media_JxlNative_unpack(JNIEnv* env, jobject self, jstring from, jstring to, jlong memory_limit) {
  (void)self;
  return run(env, from, to, 0, 0, memory_limit);
}
