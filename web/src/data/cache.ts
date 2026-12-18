// Local cache (DESIGN.md §3.3): ciphertext only. Plaintext never touches disk in the web app.

export interface CachedRecord {
  id: string
  rev: number
  /** Ciphertext as the server has it, or as it will be sent. Null for a tombstone. */
  data: Uint8Array | null
  /** Written here and not yet accepted by the server. */
  dirty: boolean
  deleted: boolean
  blobIds?: string[]
}

export interface OutboxBlob {
  id: string
  data: Blob
}

export interface Cache {
  allRecords(): Promise<CachedRecord[]>
  putRecords(r: CachedRecord[]): Promise<void>
  deleteRecord(id: string): Promise<void>
  getBlob(id: string): Promise<Blob | undefined>
  putBlob(id: string, data: Blob): Promise<void>
  outbox(): Promise<OutboxBlob[]>
  putOutbox(b: OutboxBlob): Promise<void>
  deleteOutbox(id: string): Promise<void>
  getState<T>(key: string): Promise<T | undefined>
  setState(key: string, value: unknown): Promise<void>
  deleteState(key: string): Promise<void>
  clear(): Promise<void>
}

export class MemoryCache implements Cache {
  records = new Map<string, CachedRecord>()
  blobs = new Map<string, Blob>()
  out = new Map<string, OutboxBlob>()
  state = new Map<string, unknown>()
  async allRecords() {
    return [...this.records.values()]
  }
  async putRecords(r: CachedRecord[]) {
    for (const x of r) this.records.set(x.id, { ...x })
  }
  async deleteRecord(id: string) {
    this.records.delete(id)
  }
  async getBlob(id: string) {
    return this.blobs.get(id)
  }
  async putBlob(id: string, data: Blob) {
    this.blobs.set(id, data)
  }
  async outbox() {
    return [...this.out.values()]
  }
  async putOutbox(b: OutboxBlob) {
    this.out.set(b.id, b)
  }
  async deleteOutbox(id: string) {
    this.out.delete(id)
  }
  async getState<T>(key: string) {
    return this.state.get(key) as T | undefined
  }
  async setState(key: string, value: unknown) {
    this.state.set(key, value)
  }
  async deleteState(key: string) {
    this.state.delete(key)
  }
  async clear() {
    this.records.clear()
    this.blobs.clear()
    this.out.clear()
    this.state.clear()
  }
}

const STORES = ['records', 'blobs', 'outbox', 'state'] as const

function promisify<T>(r: IDBRequest<T>): Promise<T> {
  return new Promise((resolve, reject) => {
    r.onsuccess = () => resolve(r.result)
    r.onerror = () => reject(r.error)
  })
}

export class IdbCache implements Cache {
  private constructor(private readonly db: IDBDatabase) {}

  static async open(name = 'mimmi'): Promise<IdbCache> {
    const req = indexedDB.open(name, 1)
    req.onupgradeneeded = () => {
      const db = req.result
      db.createObjectStore('records', { keyPath: 'id' })
      db.createObjectStore('blobs')
      db.createObjectStore('outbox', { keyPath: 'id' })
      db.createObjectStore('state')
    }
    return new IdbCache(await promisify(req))
  }

  private tx(store: (typeof STORES)[number] | (typeof STORES)[number][], mode: IDBTransactionMode = 'readonly') {
    return this.db.transaction(store, mode)
  }

  private done(t: IDBTransaction): Promise<void> {
    return new Promise((resolve, reject) => {
      t.oncomplete = () => resolve()
      t.onerror = () => reject(t.error)
      t.onabort = () => reject(t.error)
    })
  }

  async allRecords() {
    return promisify(this.tx('records').objectStore('records').getAll()) as Promise<CachedRecord[]>
  }

  async putRecords(r: CachedRecord[]) {
    if (!r.length) return
    const t = this.tx('records', 'readwrite')
    const s = t.objectStore('records')
    for (const x of r) s.put(x)
    await this.done(t)
  }

  async deleteRecord(id: string) {
    const t = this.tx('records', 'readwrite')
    t.objectStore('records').delete(id)
    await this.done(t)
  }

  async getBlob(id: string) {
    return promisify(this.tx('blobs').objectStore('blobs').get(id)) as Promise<Blob | undefined>
  }

  async putBlob(id: string, data: Blob) {
    const t = this.tx('blobs', 'readwrite')
    t.objectStore('blobs').put(data, id)
    await this.done(t)
  }

  async outbox() {
    return promisify(this.tx('outbox').objectStore('outbox').getAll()) as Promise<OutboxBlob[]>
  }

  async putOutbox(b: OutboxBlob) {
    const t = this.tx('outbox', 'readwrite')
    t.objectStore('outbox').put(b)
    await this.done(t)
  }

  async deleteOutbox(id: string) {
    const t = this.tx('outbox', 'readwrite')
    t.objectStore('outbox').delete(id)
    await this.done(t)
  }

  async getState<T>(key: string) {
    return promisify(this.tx('state').objectStore('state').get(key)) as Promise<T | undefined>
  }

  async setState(key: string, value: unknown) {
    const t = this.tx('state', 'readwrite')
    t.objectStore('state').put(value, key)
    await this.done(t)
  }

  async deleteState(key: string) {
    const t = this.tx('state', 'readwrite')
    t.objectStore('state').delete(key)
    await this.done(t)
  }

  async clear() {
    const t = this.tx([...STORES], 'readwrite')
    for (const s of STORES) t.objectStore(s).clear()
    await this.done(t)
  }
}
