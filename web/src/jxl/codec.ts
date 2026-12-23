// Calls into the WebAssembly build of native/jxl. Runs in the worker, and directly in tests.
import type { JxlModule } from './mimmi_jxl'

export type Op = 'pack' | 'unpack'

/** Null when it cannot be done exactly: for `pack` keep the original, for `unpack` the file is damaged. */
export function run(m: JxlModule, op: Op, input: ArrayBuffer, maxPixels: number): ArrayBuffer | null {
  const size = input.byteLength
  const from = m._malloc(size)
  const result = m._malloc(8)
  if (!from || !result) {
    m._free(from)
    m._free(result)
    return null
  }
  // The heap views are read again after each call: growing the memory replaces them.
  m.HEAPU8.set(new Uint8Array(input), from)
  const code = op === 'pack' ? m._mimmi_jxl_pack(from, size, BigInt(maxPixels), 0, result, result + 4) : m._mimmi_jxl_unpack(from, size, 0, result, result + 4)
  const at = m.HEAPU32[result >> 2]
  const length = m.HEAPU32[(result >> 2) + 1]
  const out = code === 0 ? m.HEAPU8.slice(at, at + length).buffer : null
  m._mimmi_jxl_free(at)
  m._free(from)
  m._free(result)
  return out
}
