// JPEGs stored as JPEG XL that unpacks to exactly the same file (spec/README.md, "Packed photos"). The same rules
// as Packing.kt on Android.
import type { Op } from '../jxl/codec'
import type { Reply, Request } from '../jxl/worker'
import type { Packed } from './model'

export const JXL_JPEG = 'jxl-jpeg'
const MAX_PIXELS = 24_000_000
const MAX_BYTES = 64 * 1024 ** 2
const MAX_RATIO = 0.95
/** The worker holds on to the most memory it ever needed, so it goes away when there is nothing to do. */
const IDLE_MS = 20_000

/** Null when it cannot be done exactly. May take the buffer with it (transfer). */
export type Codec = (op: Op, data: ArrayBuffer, maxPixels: number) => Promise<ArrayBuffer | null>

let worker: Worker | null = null
let idle: ReturnType<typeof setTimeout> | undefined
let nextId = 0
const waiting = new Map<number, (r: ArrayBuffer | null) => void>()

function stop() {
  worker?.terminate()
  worker = null
  for (const done of waiting.values()) done(null)
  waiting.clear()
}

const workerCodec: Codec = (op, data, maxPixels) =>
  new Promise((resolve) => {
    clearTimeout(idle)
    if (!worker) {
      worker = new Worker(new URL('../jxl/worker.ts', import.meta.url), { type: 'module' })
      worker.onmessage = (e: MessageEvent<Reply>) => {
        waiting.get(e.data.id)?.(e.data.data)
        waiting.delete(e.data.id)
        if (!waiting.size) idle = setTimeout(stop, IDLE_MS)
      }
      // Out of memory, or the browser cannot run it.
      worker.onerror = stop
    }
    const id = nextId++
    waiting.set(id, resolve)
    worker.postMessage({ id, op, data, maxPixels } satisfies Request, [data])
  })

let codec: Codec | null = typeof Worker === 'undefined' ? null : workerCodec

/** For tests, which have no workers. */
export function useCodec(c: Codec | null) {
  codec = c
}

async function sha256(data: ArrayBuffer): Promise<string> {
  return [...new Uint8Array(await crypto.subtle.digest('SHA-256', data))].map((b) => b.toString(16).padStart(2, '0')).join('')
}

/** The packed form to store instead of `file`, or null to store the file as it is. Never throws. */
export async function packJpeg(file: Blob): Promise<{ packed: Packed; data: Blob } | null> {
  if (!codec || file.size > MAX_BYTES) return null
  try {
    const head = new Uint8Array(await file.slice(0, 3).arrayBuffer())
    if (head[0] !== 0xff || head[1] !== 0xd8 || head[2] !== 0xff) return null
    const original = await file.arrayBuffer()
    const sha = await sha256(original)
    const out = await codec('pack', original, MAX_PIXELS)
    if (!out || out.byteLength > file.size * MAX_RATIO) return null
    return { packed: { codec: JXL_JPEG, bytes: out.byteLength, sha256: sha }, data: new Blob([out]) }
  } catch {
    return null
  }
}

/** The original file, or an error: never anything but the exact original. */
export async function unpackJpeg(packed: Packed, data: Blob, type: string): Promise<Blob> {
  if (packed.codec !== JXL_JPEG || !codec) throw new Error('unknown packing')
  const out = await codec('unpack', await data.arrayBuffer(), MAX_PIXELS)
  if (!out || (await sha256(out)) !== packed.sha256) throw new Error('damaged file')
  return new Blob([out], { type })
}
