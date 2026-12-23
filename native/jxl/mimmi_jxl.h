// Lossless JPEG packing for Mimmi: JPEG to JPEG XL and back to the same bytes (spec/README.md, "Packed photos").
#pragma once
#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

enum {
  MIMMI_JXL_OK = 0,
  MIMMI_JXL_NOT_JPEG = 1,    // not a JPEG, or no readable size
  MIMMI_JXL_TOO_LARGE = 2,   // more pixels than max_pixels
  MIMMI_JXL_UNSUPPORTED = 3, // libjxl cannot represent this JPEG exactly, or ran out of its memory allowance
  MIMMI_JXL_MISMATCH = 4,    // unpacking did not give the same bytes back
  MIMMI_JXL_CORRUPT = 5,     // unpack: not a file made by pack
};

// Packs a JPEG, unpacks the result again and compares every byte. Only an exact match returns OK.
// memory_limit bounds libjxl's own allocations in bytes (0 for no bound). Free *out with mimmi_jxl_free.
int mimmi_jxl_pack(const uint8_t* jpeg, size_t size, uint64_t max_pixels, size_t memory_limit, uint8_t** out, size_t* out_size);

// Gives back the JPEG. Fails with CORRUPT rather than ever producing a different, re-encoded JPEG.
int mimmi_jxl_unpack(const uint8_t* jxl, size_t size, size_t memory_limit, uint8_t** out, size_t* out_size);

void mimmi_jxl_free(uint8_t* p);

#ifdef __cplusplus
}
#endif
