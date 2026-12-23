// Record shapes (DESIGN.md §3.1). Unknown fields are kept: every record carries its raw JSON.

export type Kind = 'photo' | 'video' | 'voice'

/** A blob that holds its file in a smaller, exactly reversible form. `bytes` is the packed size, `sha256` the original's. */
export interface Packed {
  codec: string
  bytes: number
  sha256: string
}

export interface Attachment {
  blob: string
  thumb: string | null
  display: string | null
  kind: Kind
  mime: string
  name: string
  bytes: number
  duration_ms: number
  width: number
  height: number
  key: string
  thumb_key: string | null
  display_key: string | null
  /** Set when `blob` (or `display`) is stored packed. `mime`, `name` and `bytes` always describe the original. */
  packed?: Packed
  display_packed?: Packed
  [extra: string]: unknown
}

export interface Entry {
  v: 1
  type: 'entry'
  id: string
  journal: string
  created_at: string
  edited_at: string
  tz: string
  text: string
  tags: string[]
  place: string | null
  attachments: Attachment[]
  source?: { app: string; uuid?: string; journal?: string; extra?: Record<string, unknown> }
  [extra: string]: unknown
}

export interface Journal {
  v: 1
  type: 'journal'
  id: string
  name: string
  color: string
  order: number
  [extra: string]: unknown
}

export interface Template {
  v: 1
  type: 'template'
  id: string
  name: string
  text: string
  tags: string[]
  journal: string | null
  order: number
  [extra: string]: unknown
}

export type AnyRecord = Entry | Journal | Template | { type: string; id: string; [extra: string]: unknown }

export const JOURNAL_COLORS = ['blue', 'teal', 'green', 'olive', 'orange', 'red', 'pink', 'violet'] as const

export const CONFLICT_TAG = 'conflicted-copy'

export function newId(): string {
  return crypto.randomUUID()
}

/** One lowercase word: no leading #, no commas, and spaces (Day One allows them) become hyphens. */
export function normalizeTag(t: string): string {
  return t.replace(/,/g, ' ').trim().replace(/^#+/, '').trim().replace(/\s+/g, '-').toLowerCase()
}

export function blobIds(e: Entry): string[] {
  return e.attachments.flatMap((a) => [a.blob, a.thumb, a.display].filter((x): x is string => !!x))
}

/** Local wall-clock time with its offset, e.g. 2026-12-18T21:14:00+05:30. */
export function isoLocal(d: Date): string {
  const pad = (n: number) => String(Math.abs(n)).padStart(2, '0')
  const off = -d.getTimezoneOffset()
  return (
    `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}` +
    `${off >= 0 ? '+' : '-'}${pad(Math.floor(Math.abs(off) / 60))}:${pad(Math.abs(off) % 60)}`
  )
}

export function localTz(): string {
  return Intl.DateTimeFormat().resolvedOptions().timeZone || 'UTC'
}

/** The parts of an entry's date as written: wall clock in the entry's own zone. */
export function entryDate(e: { created_at: string; tz: string }): { date: Date; y: number; m: number; d: number; key: string } {
  const date = new Date(e.created_at)
  let y = date.getFullYear()
  let m = date.getMonth()
  let d = date.getDate()
  try {
    const parts = new Intl.DateTimeFormat('en-CA', { timeZone: e.tz, year: 'numeric', month: '2-digit', day: '2-digit' }).formatToParts(date)
    const get = (t: string) => Number(parts.find((p) => p.type === t)?.value)
    y = get('year')
    m = get('month') - 1
    d = get('day')
  } catch {
    // unknown zone: browser local
  }
  return { date, y, m, d, key: `${y}-${String(m + 1).padStart(2, '0')}-${String(d).padStart(2, '0')}` }
}

export function starterTemplates(): Template[] {
  const t = (name: string, text: string, tag: string, order: number): Template => ({ v: 1, type: 'template', id: newId(), name, text, tags: [tag], journal: null, order })
  return [
    t('Daily note', 'Today\n\n## What happened\n\n## How I feel\n\n## Tomorrow\n\n- [ ] ', 'daily', 0),
    t('Gratitude', 'Grateful for\n\n1. \n2. \n3. \n', 'gratitude', 1),
    t('Weekly review', 'Weekly review\n\n## Wins\n\n- \n\n## Lessons\n\n- \n\n## Next week\n\n- [ ] ', 'weekly', 2),
  ]
}
