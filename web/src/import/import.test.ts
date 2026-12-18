import 'fake-indexeddb/auto'
import { BlobReader, BlobWriter, TextReader, ZipWriter } from '@zip.js/zip.js'
import { describe, expect, it } from 'vitest'
import { decryptBlob } from '../crypto/blob'
import { fromB64 } from '../crypto/bytes'
import { deriveKeys } from '../crypto/record'
import { MemoryCache } from '../data/cache'
import { Diary } from '../data/diary'
import { FakeServer } from '../data/fake'
import { inZone, rewriteText, toUuid } from './dayone'
import { openExport, runImport } from './run'
import { entryMarkdown } from './export'

const U1 = 'A1B2C3D4E5F60718293A4B5C6D7E8F90'
const U2 = '0F1E2D3C4B5A69788796A5B4C3D2E1F0'
const U3 = '11111111222233334444555555555555'
const P1 = 'AAAA000011112222333344445555FFFF'

/** A small synthetic Day One export: two journals, inline photo/video/audio, tags, a missing file. */
async function syntheticExport(): Promise<Blob> {
  const zip = new ZipWriter(new BlobWriter('application/zip'))
  const journal = {
    metadata: { version: '1.0' },
    entries: [
      {
        uuid: U1,
        creationDate: '2019-04-03T08:30:00Z',
        modifiedDate: '2019-04-03T09:00:00Z',
        timeZone: 'Asia/Kolkata',
        text: `# Beach\\. day\n\nWe swam.\n\n![](dayone-moment://${P1})\n\n![](dayone-moment:/video/VID1)\n\n![](dayone-moment:/audio/AUD1)`,
        tags: ['Travel', 'family'],
        starred: true,
        weather: { temperatureCelsius: 31 },
        location: { placeName: 'Kovalam', latitude: 8.4, longitude: 76.9 },
        photos: [{ identifier: P1, md5: 'md5photo', type: 'jpeg', width: 10, height: 10 }],
        videos: [{ identifier: 'VID1', md5: 'md5video', type: 'mov', duration: 3 }],
        audios: [{ identifier: 'AUD1', md5: 'md5audio', format: 'm4a', duration: 2 }],
      },
      { uuid: U2, creationDate: '2020-01-01T00:00:00Z', timeZone: 'Europe/London', text: 'New year', photos: [{ identifier: 'GONE', md5: 'missing', type: 'jpeg' }] },
    ],
  }
  await zip.add('Journal.json', new TextReader(JSON.stringify(journal)))
  await zip.add('Work Log.json', new TextReader(JSON.stringify({ entries: [{ uuid: U3, creationDate: '2021-06-01T12:00:00Z', timeZone: 'UTC', text: 'Standup', tags: ['work'] }] })))
  await zip.add('photos/md5photo.jpeg', new BlobReader(new Blob([new Uint8Array(3000).fill(1)])))
  await zip.add('videos/md5video.mov', new BlobReader(new Blob([new Uint8Array(4000).fill(2)])))
  await zip.add('audios/md5audio.m4a', new BlobReader(new Blob([new Uint8Array(2000).fill(3)])))
  return zip.close()
}

describe('Day One mapping', () => {
  it('maps uuids and times', () => {
    expect(toUuid(U1)).toBe('a1b2c3d4-e5f6-0718-293a-4b5c6d7e8f90')
    expect(inZone('2019-04-03T08:30:00Z', 'Asia/Kolkata')).toBe('2019-04-03T14:00:00+05:30')
    expect(inZone('2019-07-01T12:00:00Z', 'America/New_York')).toBe('2019-07-01T08:00:00-04:00')
    expect(rewriteText('a ![](dayone-moment://AB12) b ![](dayone-moment:/video/CD) c', (i) => ({ AB12: 'x', CD: 'y' })[i])).toBe('a ![](mimmi:x) b ![](mimmi:y) c')
  })
})

describe('Day One import', () => {
  it('imports everything once, twice without duplicates, and reports what it could not bring', async () => {
    const server = new FakeServer()
    const diary = new Diary(server, new MemoryCache(), await deriveKeys(new Uint8Array(32).fill(5)))
    await diary.load()
    await diary.seed()
    const zip = await syntheticExport()

    const opened = await openExport(diary, zip)
    expect(opened.summary).toMatchObject({ entries: 3, photos: 1, videos: 1, audios: 1, existing: 0 })
    expect(opened.summary.journals.map((j) => j.name).sort()).toEqual(['Journal', 'Work Log'])
    const results = await runImport(diary, opened, { overwrite: false })
    expect(results.filter((r) => r.status === 'imported')).toHaveLength(3)
    expect(results.find((r) => r.id === toUuid(U2))?.problems[0]).toMatch(/Missing photo/)

    const e = diary.entries.get(toUuid(U1)!)!
    expect(e.created_at).toBe('2019-04-03T14:00:00+05:30')
    expect(e.tz).toBe('Asia/Kolkata')
    expect(e.tags).toEqual(['travel', 'family'])
    expect(e.place).toBe('Kovalam')
    expect(e.attachments.map((a) => a.kind)).toEqual(['photo', 'video', 'voice'])
    for (const a of e.attachments) expect(e.text).toContain(`![](mimmi:${a.blob})`)
    expect(e.source?.extra).toMatchObject({ starred: true, weather: { temperatureCelsius: 31 } })
    expect(diary.journals.size).toBe(2) // "Journal" reused, "Work Log" created
    expect(diary.journalOf(diary.entries.get(toUuid(U3)!)!)?.name).toBe('Work Log')

    // Media went up encrypted and decrypts back.
    const photo = e.attachments[0]
    const back = await decryptBlob(fromB64(photo.key), photo.blob, new Blob([server.blobs.get(photo.blob)! as Uint8Array<ArrayBuffer>]))
    expect(back.size).toBe(3000)

    const records = server.records.size
    const blobs = server.blobs.size
    const again = await runImport(diary, await openExport(diary, zip), { overwrite: false })
    expect(again.every((r) => r.status === 'skipped')).toBe(true)
    expect(server.records.size).toBe(records)
    expect(server.blobs.size).toBe(blobs)

    const md = entryMarkdown(diary, e, (a) => `media/${a.blob}`)
    expect(md).toMatch(/^---\nid: a1b2c3d4-/)
    expect(md).toContain(`![](media/${photo.blob})`)
  })
})
