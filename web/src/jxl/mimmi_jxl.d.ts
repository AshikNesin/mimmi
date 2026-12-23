// Types for the Emscripten output of native/jxl/build.sh.
export interface JxlModule {
  HEAPU8: Uint8Array<ArrayBuffer>
  HEAPU32: Uint32Array<ArrayBuffer>
  _malloc(size: number): number
  _free(p: number): void
  _mimmi_jxl_pack(jpeg: number, size: number, maxPixels: bigint, memoryLimit: number, out: number, outSize: number): number
  _mimmi_jxl_unpack(jxl: number, size: number, memoryLimit: number, out: number, outSize: number): number
  _mimmi_jxl_free(p: number): void
}
export default function createModule(options?: { wasmBinary?: Uint8Array }): Promise<JxlModule>
