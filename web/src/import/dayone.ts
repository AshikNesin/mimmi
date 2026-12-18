// Day One JSON export → Mimmi entries (DESIGN.md §9). Pure mapping; the run itself is in run.ts.
import { normalizeTag, type Entry } from '../data/model'

export interface DayOneMedia {
  identifier?: string
  md5?: string
  type?: string
  format?: string
  duration?: number
  [k: string]: unknown
}

export interface DayOneEntry {
  uuid: string
  creationDate?: string
  modifiedDate?: string
  timeZone?: string
  text?: string
  richText?: string
  tags?: string[]
  location?: { placeName?: string; localityName?: string; [k: string]: unknown }
  photos?: DayOneMedia[]
  videos?: DayOneMedia[]
  audios?: DayOneMedia[]
  pdfAttachments?: unknown[]
  [k: string]: unknown
}

export interface MediaRef {
  kind: 'photo' | 'video' | 'voice'
  identifier: string
  path: string
  mime: string
  name: string
}

export interface Planned {
  entry: Entry // without attachments; journal set by the caller
  media: MediaRef[]
  problems: string[]
}

const KNOWN = new Set(['uuid', 'creationDate', 'modifiedDate', 'timeZone', 'text', 'richText', 'tags', 'photos', 'videos', 'audios'])

const MIME: Record<string, string> = {
  jpeg: 'image/jpeg', jpg: 'image/jpeg', png: 'image/png', gif: 'image/gif', heic: 'image/heic', heif: 'image/heif', webp: 'image/webp', tiff: 'image/tiff',
  mov: 'video/quicktime', mp4: 'video/mp4', m4v: 'video/mp4',
  m4a: 'audio/mp4', aac: 'audio/aac', mp3: 'audio/mpeg', wav: 'audio/wav', caf: 'audio/x-caf',
}

/** Day One's 32-hex uuid written as a UUID, so a second import addresses the same record (I3). */
export function toUuid(dayOne: string): string | null {
  const h = dayOne.toLowerCase().replace(/[^0-9a-f]/g, '')
  if (h.length !== 32) return null
  return `${h.slice(0, 8)}-${h.slice(8, 12)}-${h.slice(12, 16)}-${h.slice(16, 20)}-${h.slice(20)}`
}

/** "2019-04-03T08:30:00Z" in "Asia/Kolkata" → "2019-04-03T14:00:00+05:30". */
export function inZone(iso: string, tz: string): string {
  const d = new Date(iso)
  if (Number.isNaN(d.getTime())) return iso
  try {
    const parts = Object.fromEntries(
      new Intl.DateTimeFormat('en-US', { timeZone: tz, hourCycle: 'h23', year: 'numeric', month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit', second: '2-digit' })
        .formatToParts(d)
        .map((p) => [p.type, p.value]),
    )
    const wall = Date.UTC(+parts.year, +parts.month - 1, +parts.day, +parts.hour, +parts.minute, +parts.second)
    const off = Math.round((wall - Math.floor(d.getTime() / 1000) * 1000) / 60000)
    const sign = off >= 0 ? '+' : '-'
    const a = Math.abs(off)
    return `${parts.year}-${parts.month}-${parts.day}T${parts.hour}:${parts.minute}:${parts.second}${sign}${String(Math.floor(a / 60)).padStart(2, '0')}:${String(a % 60).padStart(2, '0')}`
  } catch {
    return d.toISOString().replace(/\.\d{3}Z$/, '+00:00')
  }
}

function mediaRefs(raw: DayOneEntry, files: Set<string>, problems: string[]): MediaRef[] {
  const out: MediaRef[] = []
  const add = (list: DayOneMedia[] | undefined, kind: MediaRef['kind'], dir: string) => {
    for (const m of list ?? []) {
      const ext = String(m.type ?? m.format ?? (kind === 'photo' ? 'jpeg' : kind === 'video' ? 'mov' : 'm4a')).toLowerCase()
      const id = m.identifier ?? m.md5 ?? ''
      const candidates = [`${dir}/${m.md5}.${ext}`, `${dir}/${m.identifier}.${ext}`]
      if (kind === 'voice') candidates.push(`${dir}/${m.md5}.m4a`, `${dir}/${m.md5}.aac`)
      const path = candidates.find((p) => files.has(p))
      if (!path) {
        problems.push(`Missing ${kind === 'voice' ? 'audio' : kind} file ${m.md5 ?? m.identifier ?? '(no name)'}.${ext}`)
        continue
      }
      out.push({ kind, identifier: id, path, mime: MIME[ext] ?? 'application/octet-stream', name: path.split('/').pop()! })
    }
  }
  add(raw.photos, 'photo', 'photos')
  add(raw.videos, 'video', 'videos')
  add(raw.audios, 'voice', 'audios')
  return out
}

export function plan(raw: DayOneEntry, journalName: string, files: Set<string>): Planned | { error: string } {
  const id = raw.uuid ? toUuid(raw.uuid) : null
  if (!id) return { error: 'Entry without a valid uuid' }
  const problems: string[] = []
  const tz = raw.timeZone || 'UTC'
  const created = inZone(raw.creationDate ?? new Date().toISOString(), tz)
  const media = mediaRefs(raw, files, problems)
  if (raw.pdfAttachments?.length) problems.push(`${raw.pdfAttachments.length} PDF attachment(s) not imported`)
  const extra: Record<string, unknown> = {}
  for (const [k, v] of Object.entries(raw)) if (!KNOWN.has(k)) extra[k] = v
  const entry: Entry = {
    v: 1,
    type: 'entry',
    id,
    journal: '',
    created_at: created,
    edited_at: raw.modifiedDate ? inZone(raw.modifiedDate, tz) : created,
    tz,
    text: raw.text ?? '',
    tags: [...new Set((raw.tags ?? []).map(normalizeTag).filter(Boolean))],
    place: raw.location?.placeName || raw.location?.localityName || null,
    attachments: [],
    source: { app: 'dayone', uuid: raw.uuid, journal: journalName, extra },
  }
  return { entry, media, problems }
}

/** Day One's inline media references → `![](mimmi:<blob>)` at the same position (I2). */
export function rewriteText(text: string, blobFor: (identifier: string) => string | undefined): string {
  return text.replace(/!\[([^\]]*)]\(dayone-moment:\/*(?:(?:video|audio|photo)\/)?([0-9A-Za-z-]+)\)/g, (whole, _alt, ident: string) => {
    const b = blobFor(ident) ?? blobFor(ident.toUpperCase()) ?? blobFor(ident.toLowerCase())
    return b ? `![](mimmi:${b})` : whole
  })
}

export function journalNameOf(path: string): string {
  return path.split('/').pop()!.replace(/\.json$/i, '')
}
