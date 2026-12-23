import { readFileSync } from 'node:fs'
import { afterAll, beforeAll, describe, expect, it } from 'vitest'
import { run } from '../jxl/codec'
import createModule from '../jxl/mimmi_jxl.js'
import { packJpeg, unpackJpeg, useCodec } from './packing'
import { addMedia } from './media'
import type { Diary } from './diary'

const dir = new URL('../../../spec/vectors/packed/', import.meta.url)
const read = (name: string) => new Uint8Array(readFileSync(new URL(name, dir)))
const vectors = JSON.parse(readFileSync(new URL('packed.json', dir), 'utf8')) as {
  files: { name: string; bytes: number; packed: { codec: string; bytes: number; sha256: string } }[]
  reject: string[]
}
const bytes = async (b: Blob) => new Uint8Array(await b.arrayBuffer())

beforeAll(async () => {
  const m = await createModule({ wasmBinary: new Uint8Array(readFileSync(new URL('../jxl/mimmi_jxl.wasm', import.meta.url))) })
  useCodec(async (op, data, max) => run(m, op, data, max))
})
afterAll(() => useCodec(null))

describe('packed photos', () => {
  for (const v of vectors.files) {
    it(`unpacks the ${v.name} vector to the same bytes, and packs it again`, async () => {
      const jpeg = read(`${v.name}.jpg`)
      const out = await unpackJpeg(v.packed, new Blob([read(`${v.name}.jxl`)]), 'image/jpeg')
      expect(out.type).toBe('image/jpeg')
      expect(Buffer.compare(await bytes(out), jpeg)).toBe(0)

      const again = (await packJpeg(new Blob([jpeg])))!
      expect(again.packed.sha256).toBe(v.packed.sha256)
      expect(again.packed.bytes).toBe(again.data.size)
      expect(again.data.size).toBeLessThan(jpeg.length * 0.95)
      expect(Buffer.compare(await bytes(await unpackJpeg(again.packed, again.data, 'image/jpeg')), jpeg)).toBe(0)
    })
  }

  it('refuses a damaged file, one without an exact original, a wrong hash and an unknown codec', async () => {
    const good = vectors.files[0]
    for (const name of vectors.reject) await expect(unpackJpeg(good.packed, new Blob([read(name)]), 'image/jpeg')).rejects.toThrow()
    const file = new Blob([read(`${good.name}.jxl`)])
    await expect(unpackJpeg({ ...good.packed, sha256: '0'.repeat(64) }, file, 'image/jpeg')).rejects.toThrow()
    await expect(unpackJpeg({ ...good.packed, codec: 'later' }, file, 'image/jpeg')).rejects.toThrow()
  })

  it('leaves files alone that are not JPEG, are cut off, or do not get smaller', async () => {
    const jpeg = read('exif.jpg')
    expect(await packJpeg(new Blob([new Uint8Array(5000)]))).toBeNull()
    expect(await packJpeg(new Blob([jpeg.slice(0, 200)]))).toBeNull()
    expect(await packJpeg(new Blob([]))).toBeNull()
    const noise = Array.from({ length: 9 }, () => crypto.getRandomValues(new Uint8Array(60_000)))
    expect(await packJpeg(new Blob([jpeg, ...noise]))).toBeNull()
  })

  it('stores a photo packed but describes and shows the original', async () => {
    const stored: { data: Blob; view: Blob }[] = []
    const diary = { enqueueBlob: async (data: Blob, _k: unknown, view: Blob) => `blob-${stored.push({ data, view })}` } as unknown as Diary
    const jpeg = new Blob([read('exif.jpg')], { type: 'image/jpeg' })
    const a = await addMedia(diary, jpeg, 'IMG_1.jpg', 'image/jpeg')
    expect([a.mime, a.name, a.bytes]).toEqual(['image/jpeg', 'IMG_1.jpg', jpeg.size])
    expect(a.packed!.bytes).toBe(stored[0].data.size)
    expect(stored[0].view).toBe(jpeg)
    const video = await addMedia(diary, jpeg, 'clip.mp4', 'video/mp4')
    expect('packed' in video).toBe(false)
  })
})
