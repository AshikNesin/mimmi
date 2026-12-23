// The unlocked diary: every record decrypted in memory, kept in step with the server (DESIGN.md §6, Web).
import { decryptBlob, encryptBlob } from '../crypto/blob'
import { fromB64 } from '../crypto/bytes'
import { decryptRecord, encryptRecord, type Keys } from '../crypto/record'
import { HttpError, OfflineError, type DiaryApi } from './api'
import type { Cache, CachedRecord } from './cache'
import { blobIds, CONFLICT_TAG, newId, starterTemplates, type AnyRecord, type Attachment, type Entry, type Journal, type Template } from './model'
import { unpackJpeg } from './packing'

export type SyncError = 'offline' | 'unauthorized' | 'server'

export interface Status {
  running: boolean
  lastSyncAt: number | null
  /** Records and files written here that the server does not have yet. */
  pending: number
  error: SyncError | null
  /** Records that failed authentication (tampered, or from another key). Skipped, not shown. */
  undecryptable: number
  loaded: boolean
}

export interface Upload {
  id: string
  sent: number
  total: number
}

const CURSOR = 'cursor'
const LAST_SYNC = 'last_sync_at'
const DRAFT = 'draft'

function draftKey(slot: string): string {
  return slot === 'new' ? DRAFT : `${DRAFT}:${slot}`
}

export class Diary {
  readonly entries = new Map<string, Entry>()
  readonly journals = new Map<string, Journal>()
  readonly templates = new Map<string, Template>()
  /** Records of a type this version does not know: kept untouched. */
  readonly others = new Map<string, AnyRecord>()

  private recs = new Map<string, CachedRecord>()
  private bad = new Set<string>()
  private outboxIds = new Set<string>()
  private listeners = new Set<() => void>()
  private running: Promise<boolean> | null = null
  private again = false
  private urls = new Map<string, Promise<string | null>>()
  readonly uploads = new Map<string, Upload>()

  version = 0
  status: Status = { running: false, lastSyncAt: null, pending: 0, error: null, undecryptable: 0, loaded: false }

  constructor(
    readonly api: DiaryApi,
    readonly cache: Cache,
    readonly keys: Keys,
    private readonly now: () => number = Date.now,
  ) {}

  // ---------- change notification (useSyncExternalStore) ----------

  subscribe = (fn: () => void) => {
    this.listeners.add(fn)
    return () => this.listeners.delete(fn)
  }

  getVersion = () => this.version

  private emit() {
    this.version++
    for (const fn of this.listeners) fn()
  }

  private setStatus(s: Partial<Status>) {
    this.status = { ...this.status, ...s }
    this.emit()
  }

  private pendingCount() {
    let n = this.outboxIds.size
    for (const r of this.recs.values()) if (r.dirty) n++
    return n
  }

  // ---------- load ----------

  /** Decrypts what the cache holds, then syncs. */
  async load(): Promise<void> {
    const cached = await this.cache.allRecords()
    for (const r of cached) {
      this.recs.set(r.id, r)
      if (r.deleted || !r.data) continue
      await this.decryptAndApply(r.id, r.data)
    }
    for (const o of await this.cache.outbox()) this.outboxIds.add(o.id)
    const last = await this.cache.getState<number>(LAST_SYNC)
    this.setStatus({ lastSyncAt: last ?? null, loaded: true, pending: this.pendingCount(), undecryptable: this.bad.size })
    await this.sync()
  }

  private async decryptAndApply(id: string, data: Uint8Array): Promise<boolean> {
    let json: AnyRecord
    try {
      json = JSON.parse(await decryptRecord(this.keys, id, data))
    } catch {
      this.bad.add(id)
      return false
    }
    if (!json || typeof json !== 'object' || json.id !== id) {
      this.bad.add(id)
      return false
    }
    this.bad.delete(id)
    this.applyLocal(json)
    return true
  }

  private applyLocal(r: AnyRecord) {
    this.forget(r.id)
    if (r.type === 'entry') this.entries.set(r.id, normalizeEntry(r as Entry))
    else if (r.type === 'journal') this.journals.set(r.id, r as Journal)
    else if (r.type === 'template') this.templates.set(r.id, r as Template)
    else this.others.set(r.id, r)
  }

  private forget(id: string) {
    this.entries.delete(id)
    this.journals.delete(id)
    this.templates.delete(id)
    this.others.delete(id)
  }

  // ---------- sync ----------

  /** One sync at a time; a request while one runs schedules exactly one more. */
  sync(): Promise<boolean> {
    if (this.running) {
      this.again = true
      return this.running
    }
    this.running = (async () => {
      let ok = false
      do {
        this.again = false
        ok = await this.runOnce()
      } while (this.again)
      this.running = null
      return ok
    })()
    return this.running
  }

  private async runOnce(): Promise<boolean> {
    this.setStatus({ running: true })
    let error: SyncError | null = null
    try {
      await this.pushRecords()
      await this.pull()
      await this.pushBlobs()
    } catch (e) {
      error = classify(e)
      if (!error) throw e
    }
    const at = error ? this.status.lastSyncAt : this.now()
    if (!error) await this.cache.setState(LAST_SYNC, at)
    this.setStatus({ running: false, error, lastSyncAt: at, pending: this.pendingCount(), undecryptable: this.bad.size })
    return error === null
  }

  private async pushRecords() {
    const seen = new Set<string>()
    for (let pass = 0; pass < 3; pass++) {
      const batch = [...this.recs.values()].filter((r) => r.dirty && !seen.has(r.id))
      if (!batch.length) return
      for (const r of batch) {
        seen.add(r.id)
        await this.pushOne(r, 3)
      }
    }
  }

  private async pushOne(r: CachedRecord, attempts: number): Promise<void> {
    if (attempts === 0) return
    const res = r.deleted ? await this.api.deleteRecord(r.id, r.rev) : await this.api.putRecord(r.id, r.rev, r.data!, r.blobIds ?? [])
    if (res.ok) {
      await this.storeRec({ ...r, rev: res.rev, dirty: false })
      return
    }
    // 409: someone else wrote this record first (S6).
    let server: AnyRecord | null = null
    if (res.data) {
      try {
        server = JSON.parse(await decryptRecord(this.keys, r.id, res.data))
      } catch {
        server = null
      }
    }
    if (r.deleted) {
      if (res.deleted || !server) {
        await this.storeRec({ ...r, rev: res.rev, dirty: false })
      } else if (server.type === 'entry') {
        // Deleted here, edited elsewhere: keep the edit.
        this.applyLocal(server)
        await this.storeRec({ id: r.id, rev: res.rev, data: res.data, dirty: false, deleted: false })
        this.emit()
      } else {
        await this.pushOne({ ...r, rev: res.rev }, attempts - 1)
      }
      return
    }
    const local = this.entries.get(r.id)
    if (!res.deleted && server?.type === 'entry' && local && differs(local, server as Entry)) {
      const s = normalizeEntry(server as Entry)
      const copy: Entry = { ...s, id: newId(), tags: [...new Set([...s.tags, CONFLICT_TAG])] }
      await this.save(copy, false)
    }
    await this.pushOne({ ...r, rev: res.rev }, attempts - 1)
  }

  private async pull() {
    let cursor = (await this.cache.getState<number>(CURSOR)) ?? 0
    let changed = false
    for (;;) {
      const page = await this.api.changes(cursor)
      const writes: CachedRecord[] = []
      for (const ch of page.changes) {
        const local = this.recs.get(ch.id)
        if (local?.dirty) continue // our write is newer; the next push resolves it
        if (ch.deleted || !ch.data) {
          const old = this.entries.get(ch.id)
          this.forget(ch.id)
          this.bad.delete(ch.id)
          if (old) for (const b of blobIds(old)) this.urls.delete(b)
          writes.push({ id: ch.id, rev: ch.rev, data: null, dirty: false, deleted: true })
        } else {
          await this.decryptAndApply(ch.id, ch.data)
          writes.push({ id: ch.id, rev: ch.rev, data: ch.data, dirty: false, deleted: false })
        }
        changed = true
      }
      for (const w of writes) this.recs.set(w.id, w)
      await this.cache.putRecords(writes)
      cursor = page.cursor
      await this.cache.setState(CURSOR, cursor)
      if (!page.more) break
    }
    if (changed) this.emit()
  }

  private async pushBlobs() {
    for (const item of await this.cache.outbox()) {
      const size = await this.api.headBlob(item.id)
      if (size !== item.data.size) {
        this.uploads.set(item.id, { id: item.id, sent: 0, total: item.data.size })
        this.emit()
        try {
          await this.api.putBlob(item.id, item.data, (sent) => {
            this.uploads.set(item.id, { id: item.id, sent, total: item.data.size })
            this.emit()
          })
        } finally {
          this.uploads.delete(item.id)
        }
      }
      await this.cache.deleteOutbox(item.id)
      this.outboxIds.delete(item.id)
      this.setStatus({ pending: this.pendingCount() })
    }
  }

  private async storeRec(r: CachedRecord) {
    this.recs.set(r.id, r)
    await this.cache.putRecords([r])
  }

  // ---------- writes ----------

  /** Saves locally (encrypted) and returns; the push happens behind it. */
  async save(record: Entry | Journal | Template | AnyRecord, push = true): Promise<void> {
    const data = await encryptRecord(this.keys, record.id, JSON.stringify(record))
    const prev = this.recs.get(record.id)
    const ids = record.type === 'entry' ? blobIds(record as Entry) : []
    await this.storeRec({ id: record.id, rev: prev?.rev ?? 0, data, dirty: true, deleted: false, blobIds: ids })
    this.applyLocal(record)
    this.setStatus({ pending: this.pendingCount() })
    if (push) void this.sync()
  }

  async remove(id: string, push = true): Promise<void> {
    const prev = this.recs.get(id)
    const old = this.entries.get(id)
    this.forget(id)
    if (!prev || (prev.rev === 0 && prev.dirty)) {
      // Never reached the server: nothing to tell it.
      this.recs.delete(id)
      await this.cache.deleteRecord(id)
    } else {
      await this.storeRec({ id, rev: prev.rev, data: null, dirty: true, deleted: true })
    }
    if (old) for (const b of blobIds(old)) await this.dropOutbox(b)
    this.setStatus({ pending: this.pendingCount() })
    if (push) void this.sync()
  }

  /** First device on a fresh server: one journal and the starter templates (J2, W7). */
  async seed(): Promise<void> {
    if (this.journals.size === 0) await this.save({ v: 1, type: 'journal', id: newId(), name: 'Journal', color: 'blue', order: 0 } satisfies Journal, false)
    if (this.templates.size === 0) for (const t of starterTemplates()) await this.save(t, false)
    await this.sync()
  }

  // ---------- media ----------

  /** Encrypts a file into the outbox (kept in IndexedDB until uploaded) and returns its blob id. `view` is what to show for it. */
  async enqueueBlob(plain: Blob, key: Uint8Array<ArrayBuffer>, view = plain, id = newId()): Promise<string> {
    const enc = await encryptBlob(key, id, plain)
    await this.cache.putOutbox({ id, data: enc })
    this.outboxIds.add(id)
    this.urls.set(id, Promise.resolve(URL.createObjectURL(view)))
    this.setStatus({ pending: this.pendingCount() })
    return id
  }

  /** Encrypts and uploads now (the importer): nothing is kept in the browser. */
  async uploadBlob(plain: Blob, key: Uint8Array<ArrayBuffer>, id = newId()): Promise<string> {
    const enc = await encryptBlob(key, id, plain)
    if ((await this.api.headBlob(id)) !== enc.size) await this.api.putBlob(id, enc)
    return id
  }

  async dropOutbox(id: string) {
    if (!this.outboxIds.has(id)) return
    await this.cache.deleteOutbox(id)
    this.outboxIds.delete(id)
  }

  /** Object URL of a decrypted thumbnail, cached encrypted in IndexedDB. Null when not available yet. */
  thumbUrl(a: Attachment): Promise<string | null> {
    const id = a.thumb
    if (!id || !a.thumb_key) return Promise.resolve(null)
    const hit = this.urls.get(id)
    if (hit) return hit
    const p = (async () => {
      try {
        let enc = await this.cache.getBlob(id)
        if (!enc) {
          enc = await this.api.getBlob(id)
          await this.cache.putBlob(id, enc)
        }
        return URL.createObjectURL(await decryptBlob(fromB64(a.thumb_key!), id, enc, 'image/jpeg'))
      } catch {
        this.urls.delete(id) // try again later (not uploaded yet, or offline)
        return null
      }
    })()
    this.urls.set(id, p)
    return p
  }

  /** Downloads, decrypts and, when it is stored packed, unpacks the original file or its display copy. */
  async readFile(a: Attachment, display = false, onProgress?: (got: number, total: number) => void): Promise<Blob> {
    const id = display ? a.display! : a.blob
    const type = display ? 'image/jpeg' : a.mime
    const packed = display ? a.display_packed : a.packed
    const plain = await decryptBlob(fromB64(display ? a.display_key! : a.key), id, await this.api.getBlob(id, onProgress), type)
    return packed ? unpackJpeg(packed, plain, type) : plain
  }

  /** Object URL of the viewable file: the JPEG display copy for HEIC, otherwise the original. */
  mediaUrl(a: Attachment, onProgress?: (got: number, total: number) => void, original = false): Promise<string | null> {
    const id = !original && a.display && a.display_key ? a.display : a.blob
    const hit = this.urls.get(id)
    if (hit) return hit
    const p = this.readFile(a, id !== a.blob, onProgress).then((f) => URL.createObjectURL(f))
    this.urls.set(id, p)
    p.catch(() => this.urls.delete(id))
    return p
  }

  // ---------- draft (E7) ----------

  // One draft for a new entry and one for each saved entry being edited, so neither can replace the other.
  private draftGen = new Map<string, number>()

  private bump(key: string): number {
    const gen = (this.draftGen.get(key) ?? 0) + 1
    this.draftGen.set(key, gen)
    return gen
  }

  async saveDraft(d: unknown, slot = 'new') {
    const key = draftKey(slot)
    const gen = this.bump(key)
    const data = await encryptRecord(this.keys, DRAFT, JSON.stringify(d))
    // A newer draft, or a clear, came in while this one was being encrypted: it must not land after them.
    if (gen === this.draftGen.get(key)) await this.cache.setState(key, data)
  }

  async loadDraft<T>(slot = 'new'): Promise<T | null> {
    const data = await this.cache.getState<Uint8Array>(draftKey(slot))
    if (!data) return null
    try {
      return JSON.parse(await decryptRecord(this.keys, DRAFT, data)) as T
    } catch {
      return null
    }
  }

  async clearDraft(slot = 'new') {
    const key = draftKey(slot)
    this.bump(key)
    await this.cache.deleteState(key)
  }

  // ---------- queries ----------

  sortedJournals(): Journal[] {
    return [...this.journals.values()].sort((a, b) => a.order - b.order || a.name.localeCompare(b.name))
  }

  sortedTemplates(): Template[] {
    return [...this.templates.values()].sort((a, b) => a.order - b.order || a.name.localeCompare(b.name))
  }

  /** Entries newest first, for one journal or all. An entry whose journal is unknown shows in the first. */
  list(journal: string | null, tag?: string | null): Entry[] {
    const first = this.sortedJournals()[0]?.id
    const out: Entry[] = []
    for (const e of this.entries.values()) {
      const j = this.journals.has(e.journal) ? e.journal : first
      if (journal && j !== journal) continue
      if (tag && !e.tags.includes(tag)) continue
      out.push(e)
    }
    return out.sort((a, b) => Date.parse(b.created_at) - Date.parse(a.created_at))
  }

  journalOf(e: Entry): Journal | undefined {
    return this.journals.get(e.journal) ?? this.sortedJournals()[0]
  }

  tagCounts(journal: string | null): [string, number][] {
    const m = new Map<string, number>()
    for (const e of this.list(journal)) for (const t of e.tags) m.set(t, (m.get(t) ?? 0) + 1)
    return [...m.entries()].sort((a, b) => b[1] - a[1] || a[0].localeCompare(b[0]))
  }

  recentPlaces(): string[] {
    const seen = new Set<string>()
    for (const e of this.list(null)) if (e.place && !seen.has(e.place)) seen.add(e.place)
    return [...seen].slice(0, 8)
  }

  /** J4: the selected journal, or from "All entries" the journal of the newest entry. */
  defaultJournal(selected: string | null): string {
    if (selected && this.journals.has(selected)) return selected
    const newest = this.list(null)[0]
    return (newest && this.journals.has(newest.journal) ? newest.journal : this.sortedJournals()[0]?.id) ?? ''
  }
}

function classify(e: unknown): SyncError | null {
  if (e instanceof OfflineError) return 'offline'
  if (e instanceof HttpError) return e.status === 401 ? 'unauthorized' : 'server'
  if (e instanceof TypeError) return 'offline'
  return null
}

function differs(a: Entry, b: Entry): boolean {
  const keys = ['text', 'tags', 'place', 'attachments', 'journal', 'created_at'] as const
  return keys.some((k) => JSON.stringify(a[k] ?? null) !== JSON.stringify(b[k] ?? null))
}

/** Fills fields an older or foreign writer may have left out, so the UI can rely on them. */
export function normalizeEntry(e: Entry): Entry {
  return {
    ...e,
    text: typeof e.text === 'string' ? e.text : '',
    tags: Array.isArray(e.tags) ? e.tags : [],
    place: e.place ?? null,
    attachments: Array.isArray(e.attachments) ? e.attachments : [],
    tz: e.tz || 'UTC',
  }
}
