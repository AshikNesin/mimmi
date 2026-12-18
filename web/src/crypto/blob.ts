// Media files in Tink's AES-GCM-HKDF streaming format, 1 MB segments (spec/README.md, "Blobs").
// Implemented on WebCrypto; checked against Tink-made files in spec/vectors.
import { concat, DecryptionError, enc, randomBytes } from './bytes'

const SEGMENT = 1 << 20
const HEADER = 40 // 1 length byte + 32 salt + 7 nonce prefix
const TAG = 16
const FIRST_PLAIN = SEGMENT - HEADER - TAG // 1 048 520
const PLAIN = SEGMENT - TAG // 1 048 560

async function segmentKey(key: Uint8Array<ArrayBuffer>, salt: Uint8Array<ArrayBuffer>, blobId: string, usage: KeyUsage) {
  const ikm = await crypto.subtle.importKey('raw', key, 'HKDF', false, ['deriveKey'])
  return crypto.subtle.deriveKey(
    { name: 'HKDF', hash: 'SHA-256', salt, info: enc.encode('blob' + blobId) },
    ikm,
    { name: 'AES-GCM', length: 256 },
    false,
    [usage],
  )
}

function nonce(prefix: Uint8Array, i: number, last: boolean): Uint8Array<ArrayBuffer> {
  const n = new Uint8Array(12)
  n.set(prefix, 0)
  new DataView(n.buffer).setUint32(7, i, false)
  n[11] = last ? 1 : 0
  return n
}

export function newBlobKey(): Uint8Array<ArrayBuffer> {
  return randomBytes(32)
}

/** Ciphertext size for a plaintext of [n] bytes. */
export function cipherSize(n: number): number {
  const segments = n <= FIRST_PLAIN ? 1 : 1 + Math.ceil((n - FIRST_PLAIN) / PLAIN)
  return HEADER + n + segments * TAG
}

/** Encrypts a Blob or File slice by slice. The result is a Blob the browser may keep on disk. */
export async function encryptBlob(key: Uint8Array<ArrayBuffer>, blobId: string, plain: Blob, onProgress?: (done: number) => void): Promise<Blob> {
  const salt = randomBytes(32)
  const prefix = randomBytes(7)
  const k = await segmentKey(key, salt, blobId, 'encrypt')
  const parts: BlobPart[] = [concat(Uint8Array.of(HEADER), salt, prefix)]
  let offset = 0
  let i = 0
  do {
    const size = i === 0 ? FIRST_PLAIN : PLAIN
    const end = Math.min(plain.size, offset + size)
    const last = end >= plain.size
    const chunk = new Uint8Array(await plain.slice(offset, end).arrayBuffer())
    parts.push(new Uint8Array(await crypto.subtle.encrypt({ name: 'AES-GCM', iv: nonce(prefix, i, last), tagLength: 128 }, k, chunk)))
    offset = end
    i++
    onProgress?.(offset)
    if (last) break
  } while (true)
  return new Blob(parts)
}

/** Decrypts a whole file; any failed tag, truncation or reordering throws DecryptionError. */
export async function decryptBlob(key: Uint8Array<ArrayBuffer>, blobId: string, cipher: Blob, type = '', onProgress?: (done: number) => void): Promise<Blob> {
  if (cipher.size < HEADER + TAG) throw new DecryptionError('blob too short')
  const header = new Uint8Array(await cipher.slice(0, HEADER).arrayBuffer())
  if (header[0] !== HEADER) throw new DecryptionError('bad blob header')
  const k = await segmentKey(key, header.slice(1, 33), blobId, 'decrypt')
  const prefix = header.slice(33, 40)
  const parts: BlobPart[] = []
  let offset = HEADER
  let i = 0
  while (offset < cipher.size) {
    const size = i === 0 ? SEGMENT - HEADER : SEGMENT
    const end = Math.min(cipher.size, offset + size)
    const last = end >= cipher.size
    const seg = new Uint8Array(await cipher.slice(offset, end).arrayBuffer())
    if (seg.length < TAG) throw new DecryptionError('truncated blob')
    try {
      parts.push(new Uint8Array(await crypto.subtle.decrypt({ name: 'AES-GCM', iv: nonce(prefix, i, last), tagLength: 128 }, k, seg)))
    } catch {
      throw new DecryptionError('blob failed authentication')
    }
    offset = end
    i++
    onProgress?.(offset)
  }
  return new Blob(parts, { type })
}
