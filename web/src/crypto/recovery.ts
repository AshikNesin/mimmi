// Recovery key: Crockford base32 of the master key plus a 20-bit checksum (spec/README.md, "Recovery key").

const ALPHABET = '0123456789ABCDEFGHJKMNPQRSTVWXYZ'
const PREFIX = 'MIMI'

export type Parsed = { kind: 'ok'; masterKey: Uint8Array<ArrayBuffer> } | { kind: 'typo' } | { kind: 'invalid' }

function base32(bytes: Uint8Array, chars: number): string {
  let s = ''
  for (let c = 0; c < chars; c++) {
    let v = 0
    for (let k = 0; k < 5; k++) {
      const bit = c * 5 + k
      const byte = bit >> 3
      const on = byte < bytes.length ? (bytes[byte] >> (7 - (bit % 8))) & 1 : 0
      v = (v << 1) | on
    }
    s += ALPHABET[v]
  }
  return s
}

async function check(mk: Uint8Array<ArrayBuffer>): Promise<string> {
  const h = new Uint8Array(await crypto.subtle.digest('SHA-256', mk))
  return base32(h.subarray(0, 3), 4)
}

export async function encodeRecoveryKey(mk: Uint8Array<ArrayBuffer>): Promise<string> {
  if (mk.length !== 32) throw new Error('master key must be 32 bytes')
  const all = PREFIX + base32(mk, 52) + (await check(mk))
  return all.match(/.{4}/g)!.join('-')
}

export async function parseRecoveryKey(input: string): Promise<Parsed> {
  let s = input.toUpperCase().replace(/[\s-]/g, '')
  if (s.startsWith(PREFIX) && s.length === PREFIX.length + 56) s = s.slice(PREFIX.length)
  s = s.replace(/O/g, '0').replace(/[IL]/g, '1')
  if (s.length !== 56 || [...s].some((c) => !ALPHABET.includes(c))) return { kind: 'invalid' }
  const bits: number[] = []
  for (const c of s.slice(0, 52)) {
    const v = ALPHABET.indexOf(c)
    for (let k = 4; k >= 0; k--) bits.push((v >> k) & 1)
  }
  if (bits.slice(256).some((b) => b)) return { kind: 'invalid' }
  const mk = new Uint8Array(32)
  for (let i = 0; i < 32; i++) for (let b = 0; b < 8; b++) mk[i] = (mk[i] << 1) | bits[i * 8 + b]
  return (await check(mk)) === s.slice(52) ? { kind: 'ok', masterKey: mk } : { kind: 'typo' }
}
