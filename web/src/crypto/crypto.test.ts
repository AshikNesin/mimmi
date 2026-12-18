import { readFileSync } from 'node:fs'
import { describe, expect, it } from 'vitest'
import { decryptBlob, encryptBlob, cipherSize } from './blob'
import { fromB64, fromHex, toHex } from './bytes'
import { decryptRecord, deriveKeys, encryptRecord, makeKeycheck, verifyKeycheck } from './record'
import { encodeRecoveryKey, parseRecoveryKey } from './recovery'

const dir = new URL('../../../spec/vectors/', import.meta.url)
const json = (name: string) => JSON.parse(readFileSync(new URL(name, dir), 'utf8'))
const pattern = (n: number) => Uint8Array.from({ length: n }, (_, i) => i % 251)
const sha = async (b: Uint8Array<ArrayBuffer>) => toHex(new Uint8Array(await crypto.subtle.digest('SHA-256', b)))

describe('recovery key vectors', () => {
  const v = json('recovery.json')
  it('encodes and parses every case', async () => {
    for (const c of v.cases) {
      expect(await encodeRecoveryKey(fromHex(c.master_key_hex))).toBe(c.recovery_key)
      for (const form of [c.recovery_key, c.recovery_key.toLowerCase().replace(/-/g, ' '), c.recovery_key.replace(/0/g, 'O').replace(/1/g, 'l')]) {
        const p = await parseRecoveryKey(form)
        expect(p.kind).toBe('ok')
        if (p.kind === 'ok') expect(toHex(p.masterKey)).toBe(c.master_key_hex)
      }
    }
  })
  it('reports typos and rejects junk', async () => {
    for (const t of v.typo) expect((await parseRecoveryKey(t)).kind).toBe('typo')
    for (const t of v.invalid) expect((await parseRecoveryKey(t)).kind).toBe('invalid')
  })
})

describe('record vectors', () => {
  const v = json('records.json')
  it('decrypts and reproduces Android records', async () => {
    const keys = await deriveKeys(fromHex(v.master_key_hex), true)
    expect(toHex(new Uint8Array(await crypto.subtle.exportKey('raw', keys.record)))).toBe(v.record_key_hex)
    expect(toHex(new Uint8Array(await crypto.subtle.exportKey('raw', keys.check)))).toBe(v.keycheck_key_hex)
    expect(await verifyKeycheck(keys, fromB64(v.keycheck_b64))).toBe(true)
    for (const c of v.cases) {
      const ct = fromB64(c.ciphertext_b64)
      expect(await decryptRecord(keys, c.id, ct)).toBe(c.plaintext)
      expect(toHex(await encryptRecord(keys, c.id, c.plaintext, fromHex(c.nonce_hex)))).toBe(toHex(ct))
      await expect(decryptRecord(keys, c.id.replace(/.$/, 'f'), ct)).rejects.toThrow()
    }
    await expect(decryptRecord(keys, v.tampered.id, fromB64(v.tampered.ciphertext_b64))).rejects.toThrow()
  })
  it('key check fails with another key', async () => {
    const a = await deriveKeys(new Uint8Array(32))
    const b = await deriveKeys(new Uint8Array(32).fill(1))
    expect(await verifyKeycheck(b, await makeKeycheck(a))).toBe(false)
  })
})

describe('blob vectors', () => {
  const v = json('blobs.json')
  const key = fromB64(v.key_b64)
  it('decrypts Tink files of every size', async () => {
    for (const c of v.cases) {
      const ct = new Blob([readFileSync(new URL(c.file, dir))])
      expect(ct.size).toBe(cipherSize(c.size))
      const plain = new Uint8Array(await (await decryptBlob(key, c.blob_id, ct)).arrayBuffer())
      expect(plain.length).toBe(c.size)
      expect(await sha(plain)).toBe(c.plaintext_sha256)
    }
  })
  it('fails on a flipped byte, truncation or the wrong id', async () => {
    const c = v.cases.find((x: { size: number }) => x.size > 1048520)
    const bytes = new Uint8Array(readFileSync(new URL(c.file, dir)))
    const flipped = bytes.slice()
    flipped[100] ^= 1
    await expect(decryptBlob(key, c.blob_id, new Blob([flipped]))).rejects.toThrow()
    await expect(decryptBlob(key, c.blob_id, new Blob([bytes.slice(0, 1048576)]))).rejects.toThrow()
    await expect(decryptBlob(key, c.blob_id, new Blob([bytes.slice(0, bytes.length - 1)]))).rejects.toThrow()
    await expect(decryptBlob(key, 'other', new Blob([bytes]))).rejects.toThrow()
  })
  it('round trips its own files at segment boundaries', async () => {
    for (const n of [0, 1, 1048519, 1048520, 1048521, 1048520 + 1048560, 1048520 + 1048560 + 1]) {
      const plain = pattern(n)
      const ct = await encryptBlob(key, 'x', new Blob([plain]))
      expect(ct.size).toBe(cipherSize(n))
      const back = new Uint8Array(await (await decryptBlob(key, 'x', ct)).arrayBuffer())
      expect(await sha(back)).toBe(await sha(plain))
    }
  })
})
