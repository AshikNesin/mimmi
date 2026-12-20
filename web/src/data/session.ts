// Sign-in and keys in the browser (DESIGN.md §4.5). The master key is used once to derive two
// non-extractable keys and then dropped; "Remember this browser" stores only those key handles.
import { randomBytes } from '../crypto/bytes'
import { deriveKeys, makeKeycheck, verifyKeycheck, type Keys } from '../crypto/record'
import { encodeRecoveryKey, parseRecoveryKey } from '../crypto/recovery'
import { HttpApi, HttpError, OfflineError } from './api'
import { IdbCache, type Cache } from './cache'
import { Diary } from './diary'

const TOKEN = 'token'
const KEYS = 'keys'

export type TokenResult = { kind: 'fresh' } | { kind: 'existing'; keycheck: Uint8Array } | { kind: 'error'; message: string; offline?: boolean }

export class Session {
  private constructor(readonly cache: Cache) {}

  static async open(): Promise<Session> {
    return new Session(await IdbCache.open())
  }

  token(): Promise<string | undefined> {
    return this.cache.getState<string>(TOKEN)
  }

  rememberedKeys(): Promise<Keys | undefined> {
    return this.cache.getState<Keys>(KEYS)
  }

  /** Checks the token against the server and says whether a diary exists there. */
  async tryToken(token: string): Promise<TokenResult> {
    const api = new HttpApi(token.trim())
    try {
      const keycheck = await api.vault()
      await this.cache.setState(TOKEN, token.trim())
      return keycheck ? { kind: 'existing', keycheck } : { kind: 'fresh' }
    } catch (e) {
      if (e instanceof HttpError && e.status === 401) return { kind: 'error', message: 'The server didn’t accept that token.' }
      if (e instanceof OfflineError) return { kind: 'error', message: 'Can’t reach the server. Is Tailscale on?', offline: true }
      return { kind: 'error', message: 'That address answered, but it isn’t a Mimmi server.' }
    }
  }

  /** A fresh server: makes the master key. The caller shows the recovery key before [create]. */
  async newKey(): Promise<{ masterKey: Uint8Array<ArrayBuffer>; recoveryKey: string }> {
    const masterKey = randomBytes(32)
    return { masterKey, recoveryKey: await encodeRecoveryKey(masterKey) }
  }

  async create(masterKey: Uint8Array<ArrayBuffer>, remember: boolean): Promise<Diary> {
    const token = (await this.token())!
    const keys = await deriveKeys(masterKey)
    masterKey.fill(0)
    const api = new HttpApi(token)
    await api.putVault(await makeKeycheck(keys))
    if (remember) await this.cache.setState(KEYS, keys)
    const d = new Diary(api, this.cache, keys)
    await d.seed()
    return d
  }

  async unlock(recoveryKey: string, keycheck: Uint8Array, remember: boolean): Promise<Diary | 'typo' | 'invalid' | 'wrong'> {
    const p = await parseRecoveryKey(recoveryKey)
    if (p.kind !== 'ok') return p.kind
    const keys = await deriveKeys(p.masterKey)
    p.masterKey.fill(0)
    if (!(await verifyKeycheck(keys, keycheck))) return 'wrong'
    if (remember) await this.cache.setState(KEYS, keys)
    else await this.cache.deleteState(KEYS)
    return this.diary(keys)
  }

  async diary(keys: Keys): Promise<Diary> {
    return new Diary(new HttpApi((await this.token())!), this.cache, keys)
  }

  async setRemember(keys: Keys | null) {
    if (keys) await this.cache.setState(KEYS, keys)
    else await this.cache.deleteState(KEYS)
  }

  /** "Forget this browser": the token, the key handles and every cached record and file. */
  async forget() {
    await this.cache.clear()
  }
}
