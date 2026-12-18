// Search over decrypted entries (DESIGN.md §8.5): every query word must appear; no index, no library.
import type { Diary } from './diary'
import { entryDate, type Entry } from './model'
import { strip } from './text'

export interface Query {
  q: string
  journal?: string | null
  tag?: string | null
  from?: string | null // YYYY-MM-DD
  to?: string | null
}

export interface Hit {
  entry: Entry
  snippet: string
  words: string[]
}

const index = new WeakMap<Entry, string>()

function haystack(e: Entry): string {
  let h = index.get(e)
  if (h === undefined) {
    h = [strip(e.text), e.tags.join(' '), e.place ?? ''].join('\n').toLowerCase()
    index.set(e, h)
  }
  return h
}

export function words(q: string): string[] {
  return q.toLowerCase().split(/\s+/).map((w) => w.replace(/^#/, '')).filter(Boolean)
}

export function search(diary: Diary, query: Query, limit = 200): Hit[] {
  const ws = words(query.q)
  const out: Hit[] = []
  for (const e of diary.list(query.journal ?? null, query.tag ?? null)) {
    if (query.from || query.to) {
      const k = entryDate(e).key
      if (query.from && k < query.from) continue
      if (query.to && k > query.to) continue
    }
    const h = haystack(e)
    if (!ws.every((w) => h.includes(w))) continue
    out.push({ entry: e, snippet: snippet(strip(e.text), ws), words: ws })
    if (out.length >= limit) break
  }
  return out
}

/** One line of text around the first match. */
export function snippet(text: string, ws: string[]): string {
  const flat = text.replace(/\s+/g, ' ').trim()
  const lower = flat.toLowerCase()
  const at = ws.map((w) => lower.indexOf(w)).filter((i) => i >= 0).sort((a, b) => a - b)[0] ?? 0
  const start = Math.max(0, at - 40)
  return (start > 0 ? '…' : '') + flat.slice(start, start + 140) + (start + 140 < flat.length ? '…' : '')
}
