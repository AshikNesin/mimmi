import 'fake-indexeddb/auto'
import { describe, expect, it } from 'vitest'
import { encryptRecord, deriveKeys } from '../crypto/record'
import { newBlobKey } from '../crypto/blob'
import { toB64 } from '../crypto/bytes'
import { IdbCache, MemoryCache } from './cache'
import { Diary } from './diary'
import { FakeServer } from './fake'
import { CONFLICT_TAG, type Entry } from './model'
import { search } from './search'

const mk = new Uint8Array(32).fill(7)

function entry(id: string, text: string, extra: Partial<Entry> = {}): Entry {
  return { v: 1, type: 'entry', id, journal: 'j1', created_at: '2026-03-01T09:00:00+05:30', edited_at: '2026-03-01T09:00:00+05:30', tz: 'Asia/Kolkata', text, tags: ['morning'], place: null, attachments: [], ...extra }
}

async function device(server: FakeServer) {
  const d = new Diary(server, new MemoryCache(), await deriveKeys(mk))
  await d.load()
  return d
}

describe('web sync', () => {
  it('round trips an entry between two browsers, ciphertext only on the server', async () => {
    const server = new FakeServer()
    const a = await device(server)
    const b = await device(server)
    await a.save(entry('e1', '# Hello\nfirst words'), false)
    expect(await a.sync()).toBe(true)
    expect(a.status.pending).toBe(0)
    expect(new TextDecoder('latin1').decode(server.records.get('e1')!.data!)).not.toContain('first words')
    await b.sync()
    expect(b.entries.get('e1')?.text).toBe('# Hello\nfirst words')
  })

  it('keeps both texts when two browsers edit the same entry', async () => {
    const server = new FakeServer()
    const a = await device(server)
    const b = await device(server)
    await a.save(entry('e1', 'original'), false)
    await a.sync()
    await b.sync()
    await a.save(entry('e1', 'edited in a'), false)
    await b.save(entry('e1', 'edited in b'), false)
    await a.sync()
    await b.sync()
    await a.sync()
    for (const d of [a, b]) {
      const texts = [...d.entries.values()].map((e) => e.text).sort()
      expect(texts).toEqual(['edited in a', 'edited in b'])
      expect(d.entries.get('e1')?.text).toBe('edited in b')
      expect([...d.entries.values()].find((e) => e.id !== 'e1')?.tags).toContain(CONFLICT_TAG)
    }
  })

  it('propagates deletes and keeps working offline', async () => {
    const server = new FakeServer()
    const a = await device(server)
    const b = await device(server)
    await a.save(entry('e1', 'short-lived'), false)
    await a.sync()
    await b.sync()
    server.offline = true
    await b.remove('e1', false)
    expect(await b.sync()).toBe(false)
    expect(b.status.error).toBe('offline')
    expect(b.status.pending).toBe(1)
    server.offline = false
    expect(await b.sync()).toBe(true)
    await a.sync()
    expect(a.entries.has('e1')).toBe(false)
  })

  it('counts and skips records from another key, and keeps unknown types', async () => {
    const server = new FakeServer()
    await server.putRecord('x', 0, await encryptRecord(await deriveKeys(new Uint8Array(32)), 'x', '{}'))
    const keys = await deriveKeys(mk)
    await server.putRecord('n', 0, await encryptRecord(keys, 'n', JSON.stringify({ v: 2, type: 'mood', id: 'n', score: 4 })))
    const a = await device(server)
    expect(a.status.undecryptable).toBe(1)
    expect(a.others.get('n')).toMatchObject({ type: 'mood', score: 4 })
  })

  it('uploads media encrypted and another browser decrypts the thumbnail', async () => {
    const server = new FakeServer()
    const a = await device(server)
    const key = newBlobKey()
    const plain = new Blob([new Uint8Array(5000).fill(9)])
    const id = await a.enqueueBlob(plain, key)
    await a.save(entry('e1', 'photo', { attachments: [{ blob: id, thumb: id, display: null, kind: 'photo', mime: 'image/jpeg', name: 'p.jpg', bytes: 5000, duration_ms: 0, width: 1, height: 1, key: toB64(key), thumb_key: toB64(key), display_key: null }] }), false)
    await a.sync()
    expect(server.blobs.size).toBe(1)
    const b = await device(server)
    const url = await b.thumbUrl(b.entries.get('e1')!.attachments[0])
    expect(url).toMatch(/^blob:/)
  })

  it('restores from the IndexedDB cache and keeps drafts encrypted', async () => {
    const server = new FakeServer()
    const cache = await IdbCache.open('test-restore')
    const keys = await deriveKeys(mk)
    const a = new Diary(server, cache, keys)
    await a.load()
    await a.save(entry('e1', 'cached'))
    await a.sync()
    await a.saveDraft({ text: 'secret draft' })
    server.offline = true
    const again = new Diary(server, await IdbCache.open('test-restore'), keys)
    await again.load()
    expect(again.entries.get('e1')?.text).toBe('cached')
    expect(await again.loadDraft()).toEqual({ text: 'secret draft' })
  })

  it('search matches every word across title, body, tags and place', async () => {
    const server = new FakeServer()
    const a = await device(server)
    await a.save(entry('e1', '# Beach day\nWe swam at **Kovalam**', { place: 'Kerala', tags: ['travel'] }), false)
    await a.save(entry('e2', '# Office\nmeetings', { tags: ['work'] }), false)
    expect(search(a, { q: 'kovalam beach' }).map((r) => r.entry.id)).toEqual(['e1'])
    expect(search(a, { q: 'kerala' }).map((r) => r.entry.id)).toEqual(['e1'])
    expect(search(a, { q: 'meet' }).map((r) => r.entry.id)).toEqual(['e2'])
    expect(search(a, { q: '', tag: 'travel' }).map((r) => r.entry.id)).toEqual(['e1'])
    expect(search(a, { q: 'swam office' })).toEqual([])
  })
})
