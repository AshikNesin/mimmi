// Records and the key check (spec/README.md): 0x01 ‖ nonce(12) ‖ AES-256-GCM(key, nonce, plaintext, aad).
import { concat, DecryptionError, dec, enc, randomBytes } from './bytes'

const VERSION = 1
const KEYCHECK = 'mimmi-keycheck'

export interface Keys {
  record: CryptoKey
  check: CryptoKey
}

/** HKDF-SHA256 with an empty salt, imported as a non-extractable AES-GCM key. */
async function derive(mk: Uint8Array<ArrayBuffer>, info: string, extractable: boolean): Promise<CryptoKey> {
  const ikm = await crypto.subtle.importKey('raw', mk, 'HKDF', false, ['deriveKey', 'deriveBits'])
  return crypto.subtle.deriveKey(
    { name: 'HKDF', hash: 'SHA-256', salt: new Uint8Array(0), info: enc.encode(info) },
    ikm,
    { name: 'AES-GCM', length: 256 },
    extractable,
    ['encrypt', 'decrypt'],
  )
}

export async function deriveKeys(mk: Uint8Array<ArrayBuffer>, extractable = false): Promise<Keys> {
  return { record: await derive(mk, 'mimmi/v1/record', extractable), check: await derive(mk, 'mimmi/v1/keycheck', extractable) }
}

async function seal(key: CryptoKey, plaintext: Uint8Array<ArrayBuffer>, aad: Uint8Array<ArrayBuffer>, nonce = randomBytes(12)) {
  const ct = new Uint8Array(await crypto.subtle.encrypt({ name: 'AES-GCM', iv: nonce, additionalData: aad, tagLength: 128 }, key, plaintext))
  return concat(Uint8Array.of(VERSION), nonce, ct)
}

async function open(key: CryptoKey, data: Uint8Array, aad: Uint8Array<ArrayBuffer>): Promise<Uint8Array<ArrayBuffer>> {
  if (data.length < 29 || data[0] !== VERSION) throw new DecryptionError('unknown record format')
  try {
    return new Uint8Array(
      await crypto.subtle.decrypt({ name: 'AES-GCM', iv: data.slice(1, 13), additionalData: aad, tagLength: 128 }, key, data.slice(13)),
    )
  } catch {
    throw new DecryptionError()
  }
}

const recordAad = (id: string) => enc.encode('record' + id)

export async function encryptRecord(keys: Keys, id: string, json: string, nonce?: Uint8Array<ArrayBuffer>) {
  return seal(keys.record, enc.encode(json), recordAad(id), nonce)
}

export async function decryptRecord(keys: Keys, id: string, data: Uint8Array): Promise<string> {
  const pt = await open(keys.record, data, recordAad(id))
  try {
    return dec.decode(pt)
  } catch {
    throw new DecryptionError('not UTF-8')
  }
}

export async function makeKeycheck(keys: Keys) {
  return seal(keys.check, enc.encode(KEYCHECK), enc.encode('keycheck'))
}

export async function verifyKeycheck(keys: Keys, data: Uint8Array): Promise<boolean> {
  try {
    return dec.decode(await open(keys.check, data, enc.encode('keycheck'))) === KEYCHECK
  } catch {
    return false
  }
}
