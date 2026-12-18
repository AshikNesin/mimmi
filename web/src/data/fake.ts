// An in-memory server with the same revision rules as server/store.go, for tests.
import { HttpError, OfflineError, type Change, type DiaryApi, type WriteResult } from './api'

interface Rec {
  rev: number
  seq: number
  deleted: boolean
  data: Uint8Array | null
}

export class FakeServer implements DiaryApi {
  keycheck: Uint8Array | null = null
  records = new Map<string, Rec>()
  blobs = new Map<string, Uint8Array>()
  seq = 0
  offline = false

  private check() {
    if (this.offline) throw new OfflineError('offline')
  }

  async vault() {
    this.check()
    return this.keycheck
  }
  async putVault(k: Uint8Array) {
    this.check()
    if (this.keycheck) throw new HttpError(409, 'vault_exists')
    this.keycheck = k
  }
  async changes(since: number, limit = 200) {
    this.check()
    const all = [...this.records.entries()].filter(([, r]) => r.seq > since).sort((a, b) => a[1].seq - b[1].seq)
    const page = all.slice(0, limit)
    const changes: Change[] = page.map(([id, r]) => ({ id, rev: r.rev, seq: r.seq, deleted: r.deleted, data: r.data }))
    return { changes, cursor: page.length ? page[page.length - 1][1].seq : since, more: all.length > limit }
  }
  async putRecord(id: string, baseRev: number, data: Uint8Array): Promise<WriteResult> {
    this.check()
    const cur = this.records.get(id)
    if ((cur?.rev ?? 0) !== baseRev) return { ok: false, rev: cur!.rev, deleted: cur!.deleted, data: cur!.data }
    const r = { rev: (cur?.rev ?? 0) + 1, seq: ++this.seq, deleted: false, data }
    this.records.set(id, r)
    return { ok: true, rev: r.rev, seq: r.seq }
  }
  async deleteRecord(id: string, baseRev: number): Promise<WriteResult> {
    this.check()
    const cur = this.records.get(id)
    if (!cur) return { ok: true, rev: 0, seq: this.seq }
    if (cur.rev !== baseRev) return { ok: false, rev: cur.rev, deleted: cur.deleted, data: cur.data }
    const r = { rev: cur.rev + 1, seq: ++this.seq, deleted: true, data: null }
    this.records.set(id, r)
    return { ok: true, rev: r.rev, seq: r.seq }
  }
  async headBlob(id: string) {
    this.check()
    return this.blobs.get(id)?.length ?? null
  }
  async putBlob(id: string, data: Blob) {
    this.check()
    this.blobs.set(id, new Uint8Array(await data.arrayBuffer()))
  }
  async getBlob(id: string) {
    this.check()
    const b = this.blobs.get(id)
    if (!b) throw new HttpError(404, 'not_found')
    return new Blob([b as Uint8Array<ArrayBuffer>])
  }
}
