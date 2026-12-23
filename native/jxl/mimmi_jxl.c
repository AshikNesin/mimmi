#include "mimmi_jxl.h"

#include <jxl/decode.h>
#include <jxl/encode.h>
#include <jxl/memory_manager.h>
#include <stdatomic.h>
#include <stdlib.h>
#include <string.h>

// ---------- bounded memory ----------

typedef struct {
  atomic_size_t used;
  size_t limit;
} budget;

// Room to remember each block's size while keeping what malloc promises about alignment.
#define HEAD 16

static void* budget_alloc(void* opaque, size_t size) {
  budget* b = opaque;
  if (size > SIZE_MAX - HEAD) return NULL;
  size_t before = atomic_fetch_add(&b->used, size);
  uint8_t* p = (b->limit && (before > b->limit || size > b->limit - before)) ? NULL : malloc(size + HEAD);
  if (!p) {
    atomic_fetch_sub(&b->used, size);
    return NULL;
  }
  memcpy(p, &size, sizeof size);
  return p + HEAD;
}

static void budget_free(void* opaque, void* address) {
  if (!address) return;
  budget* b = opaque;
  uint8_t* p = (uint8_t*)address - HEAD;
  size_t size;
  memcpy(&size, p, sizeof size);
  atomic_fetch_sub(&b->used, size);
  free(p);
}

// ---------- growing output ----------

typedef struct {
  uint8_t* data;
  size_t size, room;
} buffer;

static int grow(buffer* b, size_t room) {
  uint8_t* p = realloc(b->data, room);
  if (!p) return 0;
  b->data = p;
  b->room = room;
  return 1;
}

// ---------- JPEG size ----------

// Width times height from the frame header, or 0. Walks the segments up to the first SOF.
static uint64_t jpeg_pixels(const uint8_t* d, size_t n) {
  if (n < 4 || d[0] != 0xFF || d[1] != 0xD8) return 0;
  size_t i = 2;
  while (i + 4 <= n) {
    if (d[i] != 0xFF) return 0;
    uint8_t m = d[i + 1];
    if (m == 0xFF) { i++; continue; } // fill byte
    if (m == 0x01 || (m >= 0xD0 && m <= 0xD8)) { i += 2; continue; }
    if (m == 0xD9 || m == 0xDA) return 0;
    size_t len = ((size_t)d[i + 2] << 8) | d[i + 3];
    if (len < 2) return 0;
    if (m >= 0xC0 && m <= 0xCF && m != 0xC4 && m != 0xC8 && m != 0xCC) {
      if (len < 8 || i + 9 > n) return 0;
      return (uint64_t)((d[i + 5] << 8) | d[i + 6]) * (uint64_t)((d[i + 7] << 8) | d[i + 8]);
    }
    i += 2 + len;
  }
  return 0;
}

// ---------- pack and unpack ----------

static int encode(const uint8_t* jpeg, size_t size, const JxlMemoryManager* mm, buffer* out) {
  JxlEncoder* enc = JxlEncoderCreate(mm);
  if (!enc) return 0;
  int ok = 0;
  JxlEncoderFrameSettings* fs = JxlEncoderFrameSettingsCreate(enc, NULL);
  if (!fs || JxlEncoderUseContainer(enc, JXL_TRUE) != JXL_ENC_SUCCESS ||
      JxlEncoderStoreJPEGMetadata(enc, JXL_TRUE) != JXL_ENC_SUCCESS ||
      JxlEncoderFrameSettingsSetOption(fs, JXL_ENC_FRAME_SETTING_EFFORT, MIMMI_JXL_EFFORT) != JXL_ENC_SUCCESS ||
      JxlEncoderAddJPEGFrame(fs, jpeg, size) != JXL_ENC_SUCCESS)
    goto done;
  JxlEncoderCloseInput(enc);
  if (!grow(out, size / 8 * 7 + 4096)) goto done;
  for (;;) {
    uint8_t* next = out->data + out->size;
    size_t left = out->room - out->size;
    JxlEncoderStatus s = JxlEncoderProcessOutput(enc, &next, &left);
    out->size = (size_t)(next - out->data);
    if (s == JXL_ENC_SUCCESS) { ok = 1; break; }
    if (s != JXL_ENC_NEED_MORE_OUTPUT || !grow(out, out->room + out->room / 2)) break;
  }
done:
  JxlEncoderDestroy(enc);
  return ok;
}

static int decode(const uint8_t* jxl, size_t size, const JxlMemoryManager* mm, buffer* out) {
  JxlDecoder* dec = JxlDecoderCreate(mm);
  if (!dec) return 0;
  int ok = 0, exact = 0;
  if (JxlDecoderSubscribeEvents(dec, JXL_DEC_JPEG_RECONSTRUCTION | JXL_DEC_FULL_IMAGE) != JXL_DEC_SUCCESS ||
      JxlDecoderSetInput(dec, jxl, size) != JXL_DEC_SUCCESS)
    goto done;
  JxlDecoderCloseInput(dec);
  for (;;) {
    JxlDecoderStatus s = JxlDecoderProcessInput(dec);
    if (s == JXL_DEC_JPEG_RECONSTRUCTION) {
      exact = 1;
      if (!grow(out, size / 4 * 5 + 4096) || JxlDecoderSetJPEGBuffer(dec, out->data, out->room) != JXL_DEC_SUCCESS) break;
    } else if (s == JXL_DEC_JPEG_NEED_MORE_OUTPUT) {
      out->size = out->room - JxlDecoderReleaseJPEGBuffer(dec);
      if (!grow(out, out->room + out->room / 2) ||
          JxlDecoderSetJPEGBuffer(dec, out->data + out->size, out->room - out->size) != JXL_DEC_SUCCESS)
        break;
    } else if (s == JXL_DEC_FULL_IMAGE) {
      out->size = out->room - JxlDecoderReleaseJPEGBuffer(dec);
      ok = exact;
      break;
    } else {
      // Anything else, a request for a pixel buffer included, means there is no exact JPEG in here.
      break;
    }
  }
done:
  JxlDecoderDestroy(dec);
  return ok;
}

int mimmi_jxl_pack(const uint8_t* jpeg, size_t size, uint64_t max_pixels, size_t memory_limit, uint8_t** out, size_t* out_size) {
  *out = NULL;
  *out_size = 0;
  uint64_t pixels = jpeg_pixels(jpeg, size);
  if (!pixels) return MIMMI_JXL_NOT_JPEG;
  if (pixels > max_pixels) return MIMMI_JXL_TOO_LARGE;
  budget b = {.limit = memory_limit};
  JxlMemoryManager mm = {&b, budget_alloc, budget_free};
  buffer packed = {0}, back = {0};
  int r = MIMMI_JXL_OK;
  if (!encode(jpeg, size, &mm, &packed)) r = MIMMI_JXL_UNSUPPORTED;
  else if (!decode(packed.data, packed.size, &mm, &back) || back.size != size || memcmp(back.data, jpeg, size) != 0) r = MIMMI_JXL_MISMATCH;
  free(back.data);
  if (r != MIMMI_JXL_OK) {
    free(packed.data);
    return r;
  }
  *out = packed.data;
  *out_size = packed.size;
  return r;
}

int mimmi_jxl_unpack(const uint8_t* jxl, size_t size, size_t memory_limit, uint8_t** out, size_t* out_size) {
  *out = NULL;
  *out_size = 0;
  budget b = {.limit = memory_limit};
  JxlMemoryManager mm = {&b, budget_alloc, budget_free};
  buffer jpeg = {0};
  if (!decode(jxl, size, &mm, &jpeg)) {
    free(jpeg.data);
    return MIMMI_JXL_CORRUPT;
  }
  *out = jpeg.data;
  *out_size = jpeg.size;
  return MIMMI_JXL_OK;
}

void mimmi_jxl_free(uint8_t* p) { free(p); }
