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
  if (replace) history.replaceState(null, '', h)
  else location.hash = h
  if (replace) window.dispatchEvent(new HashChangeEvent('hashchange'))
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
