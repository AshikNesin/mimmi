// Runs a Day One import against the unlocked diary (DESIGN.md §9). Reads the zip by byte range with
// zip.js, so a multi-gigabyte export never sits in memory.
import { BlobReader, BlobWriter, configure, TextWriter, ZipReader, type Entry as ZipEntry, type FileEntry } from '@zip.js/zip.js'
import type { Diary } from '../data/diary'
import { addMedia, MAX_BLOB } from '../data/media'
import { JOURNAL_COLORS, newId, type Attachment, type Entry, type Journal } from '../data/model'
import { title } from '../data/text'
import { journalNameOf, plan, rewriteText, type DayOneEntry } from './dayone'

// Workers would need blob: script URLs, which the content security policy forbids.
configure({ useWebWorkers: false })

export interface Summary {
  journals: { name: string; entries: number }[]
  entries: number
  photos: number
  videos: number
  audios: number
  bytes: number
  existing: number
}

export interface Opened {
  summary: Summary
  journals: { name: string; entries: DayOneEntry[] }[]
  files: Map<string, FileEntry>
  close: () => Promise<void>
}

export interface Result {
  id: string
  title: string
  date: string
  journal: string
  status: 'imported' | 'skipped' | 'failed'
  problems: string[]
}

function isFile(e: ZipEntry): e is FileEntry {
  return !e.directory
}

export async function openExport(diary: Diary, file: Blob): Promise<Opened> {
  const reader = new ZipReader(new BlobReader(file))
  const all = (await reader.getEntries()).filter(isFile)
  const files = new Map<string, FileEntry>()
  // Exports are sometimes zipped inside a top folder; address everything relative to the JSON files.
  const jsons = all.filter((e) => /\.json$/i.test(e.filename) && !e.filename.split('/').some((p) => p.startsWith('__MACOSX') || p.startsWith('.')))
  const root = jsons.length ? jsons[0].filename.slice(0, jsons[0].filename.lastIndexOf('/') + 1) : ''
  for (const e of all) if (e.filename.startsWith(root)) files.set(e.filename.slice(root.length), e)
  const journals: Opened['journals'] = []
  for (const j of jsons) {
    let data: { entries?: DayOneEntry[] }
    try {
      data = JSON.parse(await j.getData(new TextWriter()))
    } catch {
      continue
    }
    if (!Array.isArray(data.entries)) continue
    journals.push({ name: journalNameOf(j.filename), entries: data.entries })
  }
  const media = [...files.keys()]
  const summary: Summary = {
    journals: journals.map((j) => ({ name: j.name, entries: j.entries.length })),
    entries: journals.reduce((n, j) => n + j.entries.length, 0),
    photos: media.filter((p) => p.startsWith('photos/')).length,
    videos: media.filter((p) => p.startsWith('videos/')).length,
    audios: media.filter((p) => p.startsWith('audios/')).length,
    bytes: [...files.entries()].filter(([p]) => /^(photos|videos|audios)\//.test(p)).reduce((n, [, e]) => n + e.uncompressedSize, 0),
    existing: journals.reduce((n, j) => n + j.entries.filter((e) => e.uuid && diary.entries.has(uuidOf(e.uuid))).length, 0),
  }
  return { summary, journals, files, close: () => reader.close() }
}

function uuidOf(u: string) {
  const h = u.toLowerCase().replace(/[^0-9a-f]/g, '')
  return h.length === 32 ? `${h.slice(0, 8)}-${h.slice(8, 12)}-${h.slice(12, 16)}-${h.slice(16, 20)}-${h.slice(20)}` : ''
}

export interface RunOptions {
  overwrite: boolean
  signal?: AbortSignal
  onProgress?: (done: number, total: number, result?: Result) => void
}

export async function runImport(diary: Diary, opened: Opened, opts: RunOptions): Promise<Result[]> {
  // I4: one Mimmi journal per Day One journal, reusing one with the same name.
  const journalIds = new Map<string, string>()
  for (const j of opened.journals) {
    const existing = diary.sortedJournals().find((x) => x.name.toLowerCase() === j.name.toLowerCase())
    if (existing) journalIds.set(j.name, existing.id)
    else {
      const nj: Journal = { v: 1, type: 'journal', id: newId(), name: j.name, color: JOURNAL_COLORS[diary.journals.size % JOURNAL_COLORS.length], order: diary.journals.size }
      await diary.save(nj, false)
      journalIds.set(j.name, nj.id)
    }
  }
  const names = new Set(opened.files.keys())
  const queue = opened.journals
    .flatMap((j) => j.entries.map((raw) => ({ raw, journal: j.name })))
    .sort((a, b) => Date.parse(a.raw.creationDate ?? '') - Date.parse(b.raw.creationDate ?? ''))
  const results: Result[] = []
  let done = 0
  let sinceSync = 0

  const one = async (raw: DayOneEntry, journal: string): Promise<Result> => {
    const p = plan(raw, journal, names)
    if ('error' in p) return { id: '', title: (raw.text ?? '').slice(0, 60), date: raw.creationDate ?? '', journal, status: 'failed', problems: [p.error] }
    const e: Entry = { ...p.entry, journal: journalIds.get(journal)! }
    const base = { id: e.id, title: title(e.text) || '(no title)', date: e.created_at, journal }
    const existing = diary.entries.get(e.id)
    if (existing && !opts.overwrite) return { ...base, status: 'skipped', problems: [] }
    const problems = [...p.problems]
    const atts: Attachment[] = []
    const byIdent = new Map<string, string>()
    for (const m of p.media) {
      const f = opened.files.get(m.path)!
      if (f.uncompressedSize > MAX_BLOB) {
        problems.push(`${m.name} is over 2 GB`)
        continue
      }
      try {
        const blob = await f.getData(new BlobWriter(m.mime))
        const a = await addMedia(diary, blob, m.name, m.mime, true)
        atts.push(a)
        byIdent.set(m.identifier, a.blob)
      } catch {
        problems.push(`Couldn’t read or upload ${m.name}`)
      }
    }
    e.attachments = atts
    e.text = rewriteText(e.text, (ident) => byIdent.get(ident))
    if (existing) e.journal = existing.journal
    await diary.save(e, false)
    return { ...base, status: 'imported', problems }
  }

  let next = 0
  const worker = async () => {
    while (next < queue.length && !opts.signal?.aborted) {
      const { raw, journal } = queue[next++]
      let r: Result
      try {
        r = await one(raw, journal)
      } catch {
        r = { id: raw.uuid, title: '', date: raw.creationDate ?? '', journal, status: 'failed', problems: ['Unreadable entry'] }
      }
      results.push(r)
      done++
      if (r.status === 'imported' && ++sinceSync >= 25) {
        sinceSync = 0
        await diary.sync()
      }
      opts.onProgress?.(done, queue.length, r)
    }
  }
  // Two entries in flight bounds memory (§9).
  await Promise.all([worker(), worker()])
  await diary.sync()
  return results
}

export function reportText(results: Result[]): string {
  const lines = ['Mimmi import report', '']
  for (const r of results) if (r.status !== 'imported' || r.problems.length) lines.push(`${r.status.toUpperCase()}\t${r.date}\t${r.journal}\t${r.title}\t${r.problems.join('; ')}`)
  const count = (s: Result['status']) => results.filter((r) => r.status === s).length
  lines.splice(1, 0, `Imported ${count('imported')}, skipped ${count('skipped')}, failed ${count('failed')}.`)
  return lines.join('\n') + '\n'
}
