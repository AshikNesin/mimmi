import { useEffect, useState } from 'react'

// Five-ish views switched on the URL hash; no router (DESIGN.md §2).
export type Route =
  | { view: 'journal'; entry?: string }
  | { view: 'edit'; id: string }
  | { view: 'new'; template?: string; prompt?: string; date?: string }
  | { view: 'calendar'; day?: string }
  | { view: 'media' }
  | { view: 'templates'; id?: string }
  | { view: 'import' }
  | { view: 'settings' }

export function parse(hash: string): Route {
  const [path, qs] = hash.replace(/^#\/?/, '').split('?')
  const q = new URLSearchParams(qs ?? '')
  const [a, b] = path.split('/')
  switch (a) {
    case 'entry':
      return { view: 'journal', entry: b }
    case 'edit':
      return b ? { view: 'edit', id: b } : { view: 'journal' }
    case 'new':
      return { view: 'new', template: q.get('template') ?? undefined, prompt: q.get('prompt') ?? undefined, date: q.get('date') ?? undefined }
    case 'calendar':
      return { view: 'calendar', day: b }
    case 'media':
      return { view: 'media' }
    case 'templates':
      return { view: 'templates', id: b }
    case 'import':
      return { view: 'import' }
    case 'settings':
      return { view: 'settings' }
    default:
      return { view: 'journal' }
  }
}

export function href(r: Route): string {
  switch (r.view) {
    case 'journal':
      return r.entry ? `#/entry/${r.entry}` : '#/'
    case 'edit':
      return `#/edit/${r.id}`
    case 'new': {
      const q = new URLSearchParams()
      if (r.template) q.set('template', r.template)
      if (r.prompt) q.set('prompt', r.prompt)
      if (r.date) q.set('date', r.date)
      const s = q.toString()
      return `#/new${s ? `?${s}` : ''}`
    }
    case 'calendar':
      return r.day ? `#/calendar/${r.day}` : '#/calendar'
    case 'templates':
      return r.id ? `#/templates/${r.id}` : '#/templates'
    default:
      return `#/${r.view}`
  }
}

export function go(r: Route, replace = false) {
  const h = href(r)
  if (replace) history.replaceState({ d: depth }, '', h)
  else location.hash = h
  if (replace) window.dispatchEvent(new HashChangeEvent('hashchange'))
}

// How many in-app steps back exist, kept in each history entry's state. A tab opened straight on #/new has
// none, and history.back() there would leave Mimmi for whatever page came before.
let depth = 0
if (typeof window !== 'undefined') {
  const d = (history.state as { d?: number } | null)?.d
  if (typeof d === 'number') depth = d
  else history.replaceState({ d: 0 }, '')
  window.addEventListener('hashchange', () => {
    const at = (history.state as { d?: number } | null)?.d
    if (typeof at === 'number') depth = at // back, forward, or a replace
    else history.replaceState({ d: ++depth }, '') // a new step
  })
}

/** Back to where the user came from inside the app, or to `fallback` when there is nowhere to go back to. */
export function leave(fallback: Route = { view: 'journal' }) {
  if (depth > 0) history.back()
  else go(fallback, true)
}

export function useRoute(): Route {
  const [r, setR] = useState(() => parse(location.hash))
  useEffect(() => {
    const on = () => setR(parse(location.hash))
    window.addEventListener('hashchange', on)
    return () => window.removeEventListener('hashchange', on)
  }, [])
  return r
}
