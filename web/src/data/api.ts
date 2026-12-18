// The server API (DESIGN.md §5). An interface so sync can be tested against a fake.
import { fromB64, toB64 } from '../crypto/bytes'

export class HttpError extends Error {
  constructor(
    readonly status: number,
    readonly code: string,
  ) {
    super(`HTTP ${status} ${code}`)
  }
}

export class OfflineError extends Error {}

export interface Change {
  id: string
  rev: number
  seq: number
  deleted: boolean
  data: Uint8Array | null
}

export type WriteResult = { ok: true; rev: number; seq: number } | { ok: false; rev: number; deleted: boolean; data: Uint8Array | null }

export interface DiaryApi {
  vault(): Promise<Uint8Array | null>
  putVault(keycheck: Uint8Array): Promise<void>
  changes(since: number, limit?: number): Promise<{ changes: Change[]; cursor: number; more: boolean }>
  putRecord(id: string, baseRev: number, data: Uint8Array, blobIds: string[]): Promise<WriteResult>
  deleteRecord(id: string, baseRev: number): Promise<WriteResult>
  headBlob(id: string): Promise<number | null>
  putBlob(id: string, data: Blob, onProgress?: (sent: number) => void): Promise<void>
  getBlob(id: string, onProgress?: (got: number, total: number) => void): Promise<Blob>
}

interface WireChange {
  id: string
  rev: number
  seq: number
  deleted: boolean
  data: string | null
}

export class HttpApi implements DiaryApi {
  constructor(
    private readonly token: string,
    private readonly base = '',
  ) {}

  private async req(path: string, init: RequestInit = {}): Promise<Response> {
    let res: Response
    try {
      res = await fetch(this.base + path, {
        ...init,
        headers: { Authorization: `Bearer ${this.token}`, ...(init.headers ?? {}) },
        credentials: 'omit',
        cache: 'no-store',
      })
    } catch {
      throw new OfflineError('offline')
    }
    return res
  }

  private async fail(res: Response): Promise<never> {
    let code = ''
    try {
      code = (await res.json()).error ?? ''
    } catch {
      // not JSON
    }
    throw new HttpError(res.status, code)
  }

  async vault() {
    const res = await this.req('/v1/vault')
    if (res.status === 404) {
      const body = await res.json().catch(() => null)
      if (body?.error === 'no_vault') return null
      await this.fail(res)
    }
    if (!res.ok) await this.fail(res)
    return fromB64((await res.json()).keycheck)
  }

  async putVault(keycheck: Uint8Array) {
    const res = await this.req('/v1/vault', { method: 'PUT', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ keycheck: toB64(keycheck) }) })
    if (!res.ok) await this.fail(res)
  }

  async changes(since: number, limit = 200) {
    const res = await this.req(`/v1/changes?since=${since}&limit=${limit}`)
    if (!res.ok) await this.fail(res)
    const j = await res.json()
    return {
      changes: (j.changes as WireChange[]).map((c) => ({ ...c, data: c.data ? fromB64(c.data) : null })),
      cursor: j.cursor as number,
      more: j.more as boolean,
    }
  }

  private async write(res: Response): Promise<WriteResult> {
    if (res.status === 409) {
      const j = await res.json()
      return { ok: false, rev: j.rev, deleted: !!j.deleted, data: j.data ? fromB64(j.data) : null }
    }
    if (!res.ok) await this.fail(res)
    const j = await res.json()
    return { ok: true, rev: j.rev, seq: j.seq }
  }

  async putRecord(id: string, baseRev: number, data: Uint8Array, blobIds: string[]) {
    return this.write(
      await this.req(`/v1/records/${id}`, {
        method: 'PUT',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ base_rev: baseRev, data: toB64(data), blob_ids: blobIds }),
      }),
    )
  }

  async deleteRecord(id: string, baseRev: number) {
    return this.write(await this.req(`/v1/records/${id}?base_rev=${baseRev}`, { method: 'DELETE' }))
  }

  async headBlob(id: string) {
    const res = await this.req(`/v1/blobs/${id}`, { method: 'HEAD' })
    if (res.status === 404) return null
    if (!res.ok) await this.fail(res)
    return Number(res.headers.get('Content-Length') ?? -1)
  }

  async putBlob(id: string, data: Blob, onProgress?: (sent: number) => void) {
    // fetch has no upload progress; XHR does.
    if (onProgress && typeof XMLHttpRequest !== 'undefined') {
      await new Promise<void>((resolve, reject) => {
        const x = new XMLHttpRequest()
        x.open('PUT', this.base + `/v1/blobs/${id}`)
        x.setRequestHeader('Authorization', `Bearer ${this.token}`)
        x.setRequestHeader('Content-Type', 'application/octet-stream')
        x.upload.onprogress = (e) => onProgress(e.loaded)
        x.onload = () => (x.status < 300 ? resolve() : reject(new HttpError(x.status, '')))
        x.onerror = () => reject(new OfflineError('offline'))
        x.send(data)
      })
      return
    }
    const res = await this.req(`/v1/blobs/${id}`, { method: 'PUT', headers: { 'Content-Type': 'application/octet-stream' }, body: data })
    if (!res.ok) await this.fail(res)
  }

  async getBlob(id: string, onProgress?: (got: number, total: number) => void) {
    const res = await this.req(`/v1/blobs/${id}`)
    if (!res.ok) await this.fail(res)
    if (!onProgress || !res.body) return res.blob()
    const total = Number(res.headers.get('Content-Length') ?? 0)
    const reader = res.body.getReader()
    const parts: BlobPart[] = []
    let got = 0
    for (;;) {
      const { done, value } = await reader.read()
      if (done) break
      parts.push(value)
      got += value.length
      onProgress(got, total)
    }
    return new Blob(parts)
  }
}
