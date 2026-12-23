// Adding media in the browser (DESIGN.md §7, Web): thumbnail from a canvas or a video frame, a JPEG display
// copy when the browser can decode a HEIC photo, then everything encrypted into the outbox.
import { newBlobKey } from '../crypto/blob'
import { toB64 } from '../crypto/bytes'
import type { Diary } from './diary'
import type { Attachment, Kind } from './model'
import { packJpeg } from './packing'

const THUMB = 512
const DISPLAY = 2048

export function kindOf(file: File): Kind | null {
  const t = file.type || guessType(file.name)
  if (t.startsWith('image/')) return 'photo'
  if (t.startsWith('video/')) return 'video'
  if (t.startsWith('audio/')) return 'voice'
  return null
}

export function guessType(name: string): string {
  const ext = name.toLowerCase().split('.').pop() ?? ''
  const map: Record<string, string> = {
    jpg: 'image/jpeg', jpeg: 'image/jpeg', png: 'image/png', gif: 'image/gif', webp: 'image/webp', heic: 'image/heic', heif: 'image/heif',
    mp4: 'video/mp4', mov: 'video/quicktime', m4v: 'video/mp4', webm: 'video/webm',
    m4a: 'audio/mp4', aac: 'audio/aac', mp3: 'audio/mpeg', wav: 'audio/wav', ogg: 'audio/ogg', caf: 'audio/x-caf', opus: 'audio/ogg',
  }
  return map[ext] ?? 'application/octet-stream'
}

function scaled(w: number, h: number, max: number): [number, number] {
  const s = Math.min(1, max / Math.max(w, h))
  return [Math.max(1, Math.round(w * s)), Math.max(1, Math.round(h * s))]
}

function jpeg(source: CanvasImageSource, w: number, h: number, max: number, quality = 0.82): Promise<Blob | null> {
  const [tw, th] = scaled(w, h, max)
  const c = document.createElement('canvas')
  c.width = tw
  c.height = th
  const g = c.getContext('2d')
  if (!g) return Promise.resolve(null)
  g.fillStyle = '#fff'
  g.fillRect(0, 0, tw, th)
  g.drawImage(source, 0, 0, tw, th)
  return new Promise((r) => c.toBlob((b) => r(b), 'image/jpeg', quality))
}

interface Prepared {
  thumb: Blob | null
  display: Blob | null
  width: number
  height: number
  durationMs: number
}

const NONE: Prepared = { thumb: null, display: null, width: 0, height: 0, durationMs: 0 }

async function preparePhoto(file: Blob, type: string): Promise<Prepared> {
  if (typeof document === 'undefined' || typeof createImageBitmap === 'undefined') return NONE
  try {
    const bmp = await createImageBitmap(file, { imageOrientation: 'from-image' })
    const heic = /heic|heif/.test(type)
    const out = {
      thumb: await jpeg(bmp, bmp.width, bmp.height, THUMB),
      display: heic ? await jpeg(bmp, bmp.width, bmp.height, DISPLAY, 0.8) : null,
      width: bmp.width,
      height: bmp.height,
      durationMs: 0,
    }
    bmp.close()
    return out
  } catch {
    // The browser cannot decode it (HEIC outside Safari): no thumbnail, still attached.
    return { thumb: null, display: null, width: 0, height: 0, durationMs: 0 }
  }
}

function mediaElement(file: Blob, video: boolean): Promise<HTMLVideoElement | HTMLAudioElement | null> {
  return new Promise((resolve) => {
    const el = document.createElement(video ? 'video' : 'audio')
    el.preload = 'metadata'
    el.muted = true
    const url = URL.createObjectURL(file)
    const done = (ok: boolean) => {
      el.onloadedmetadata = el.onerror = null
      resolve(ok ? el : null)
      if (!ok) URL.revokeObjectURL(url)
    }
    el.onloadedmetadata = () => done(true)
    el.onerror = () => done(false)
    el.src = url
    setTimeout(() => done(false), 15000)
  })
}

async function prepareVideo(file: Blob): Promise<Prepared> {
  if (typeof document === 'undefined') return NONE
  const v = (await mediaElement(file, true)) as HTMLVideoElement | null
  if (!v) return { thumb: null, display: null, width: 0, height: 0, durationMs: 0 }
  const durationMs = Number.isFinite(v.duration) ? Math.round(v.duration * 1000) : 0
  let thumb: Blob | null = null
  try {
    await new Promise<void>((resolve, reject) => {
      v.onseeked = () => resolve()
      v.onerror = () => reject()
      v.currentTime = Math.min(1, (v.duration || 0) / 2)
      setTimeout(resolve, 5000)
    })
    if (v.videoWidth) thumb = await jpeg(v, v.videoWidth, v.videoHeight, THUMB)
  } catch {
    thumb = null
  }
  URL.revokeObjectURL(v.src)
  return { thumb, display: null, width: v.videoWidth, height: v.videoHeight, durationMs }
}

async function prepareVoice(file: Blob): Promise<Prepared> {
  if (typeof document === 'undefined') return NONE
  const a = await mediaElement(file, false)
  const durationMs = a && Number.isFinite(a.duration) ? Math.round(a.duration * 1000) : 0
  if (a) URL.revokeObjectURL(a.src)
  return { thumb: null, display: null, width: 0, height: 0, durationMs }
}

export const MAX_BLOB = 2 * 1024 ** 3

/**
 * Prepares, encrypts and stores one file; returns the attachment to put on the entry. By default files wait in
 * the outbox; the importer passes `direct` to upload each one at once instead.
 */
export async function addMedia(diary: Diary, file: Blob, name: string, type?: string, direct = false): Promise<Attachment> {
  // `view` is what to show from this browser's memory: always the file itself, never its packed form.
  const store = (b: Blob, k: Uint8Array<ArrayBuffer>, view = b) => (direct ? diary.uploadBlob(b, k) : diary.enqueueBlob(b, k, view))
  const mime = type || (file instanceof File && file.type) || guessType(name)
  const kind: Kind = mime.startsWith('video/') ? 'video' : mime.startsWith('audio/') ? 'voice' : 'photo'
  if (file.size > MAX_BLOB) throw new Error('too_large')
  const p = kind === 'photo' ? await preparePhoto(file, mime) : kind === 'video' ? await prepareVideo(file) : await prepareVoice(file)
  const key = newBlobKey()
  const small = kind === 'photo' ? await packJpeg(file) : null
  const blob = await store(small?.data ?? file, key, file)
  let thumb: string | null = null
  let thumbKey: Uint8Array<ArrayBuffer> | null = null
  if (p.thumb) {
    thumbKey = newBlobKey()
    thumb = await store(p.thumb, thumbKey)
  }
  let display: string | null = null
  let displayKey: Uint8Array<ArrayBuffer> | null = null
  const smallDisplay = p.display ? await packJpeg(p.display) : null
  if (p.display) {
    displayKey = newBlobKey()
    display = await store(smallDisplay?.data ?? p.display, displayKey, p.display)
  }
  return {
    blob,
    thumb,
    display,
    kind,
    mime,
    name,
    bytes: file.size,
    duration_ms: p.durationMs,
    width: p.width,
    height: p.height,
    key: toB64(key),
    thumb_key: thumbKey ? toB64(thumbKey) : null,
    display_key: displayKey ? toB64(displayKey) : null,
    ...(small && { packed: small.packed }),
    ...(smallDisplay && { display_packed: smallDisplay.packed }),
  }
}
