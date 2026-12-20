import { lazy, Suspense, useCallback, useEffect, useState } from 'react'
import type { Session } from '../data/session'
import { promptOfDay } from '../data/prompts'
import { CalendarView } from './CalendarView'
import { useDiary, useEscape } from './common'
import { EditorView } from './EditorView'
import { EntryList } from './EntryList'
import { EntryView } from './EntryView'
import { Icon } from './Icon'
import { MediaView } from './MediaView'
import { go, leave, useRoute } from './route'
import { SettingsView } from './SettingsView'
import { Sidebar } from './Sidebar'
import { TemplatesView } from './TemplatesView'

const ImportView = lazy(() => import('../import/ImportView'))

const JOURNAL_KEY = 'mimmi.journal'
const SYNC_MS = 30_000

export interface Selection {
  journal: string | null
  setJournal: (j: string | null) => void
  tag: string | null
  setTag: (t: string | null) => void
}

export function Main({ session, onLock, onForget }: { session: Session; onLock: () => void; onForget: () => void }) {
  const diary = useDiary()
  const route = useRoute()
  const [journal, setJournalState] = useState<string | null>(() => localStorage.getItem(JOURNAL_KEY) || null)
  const [tag, setTag] = useState<string | null>(null)
  const [menu, setMenu] = useState(false)
  const setJournal = useCallback((j: string | null) => {
    setJournalState(j)
    if (j) localStorage.setItem(JOURNAL_KEY, j)
    else localStorage.removeItem(JOURNAL_KEY)
  }, [])
  const sel: Selection = { journal: journal && diary.journals.has(journal) ? journal : null, setJournal, tag, setTag }

  // S7: pull every 30 s while the tab is visible, and on focus.
  useEffect(() => {
    const tick = () => document.visibilityState === 'visible' && void diary.sync()
    const t = setInterval(tick, SYNC_MS)
    window.addEventListener('focus', tick)
    document.addEventListener('visibilitychange', tick)
    return () => {
      clearInterval(t)
      window.removeEventListener('focus', tick)
      document.removeEventListener('visibilitychange', tick)
    }
  }, [diary])

  // Warn before closing while files are still uploading.
  useEffect(() => {
    const on = (e: BeforeUnloadEvent) => {
      if (diary.status.pending > 0) e.preventDefault()
    }
    window.addEventListener('beforeunload', on)
    return () => window.removeEventListener('beforeunload', on)
  }, [diary])

  useEffect(() => setMenu(false), [route, journal, tag])
  useEscape(() => setMenu(false), menu)

  // Keyboard (DESIGN.md §10.4): N new, / or Ctrl/Cmd+K search, J/K next/previous, E edit, Esc back.
  useEffect(() => {
    const on = (e: KeyboardEvent) => {
      const t = e.target as HTMLElement
      const typing = t.closest('input, textarea, select, [contenteditable]')
      if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'k') {
        e.preventDefault()
        focusSearch()
        return
      }
      // The editor owns its keys (Esc there has to ask about unsaved changes).
      if (route.view === 'edit' || route.view === 'new') return
      if (typing || e.ctrlKey || e.metaKey || e.altKey || document.querySelector('.scrim, .menu, .lightbox')) return
      if (e.key === 'n') go({ view: 'new' })
      else if (e.key === '/') {
        e.preventDefault()
        focusSearch()
      } else if ((e.key === 'j' || e.key === 'k') && route.view === 'journal') {
        const ids = [...document.querySelectorAll<HTMLElement>('[data-entry]')].map((x) => x.dataset.entry!)
        if (!ids.length) return
        const i = route.entry ? ids.indexOf(route.entry) : -1
        const next = ids[Math.max(0, Math.min(ids.length - 1, i + (e.key === 'j' ? 1 : -1)))]
        go({ view: 'journal', entry: next }, true)
        document.querySelector(`[data-entry="${next}"]`)?.scrollIntoView({ block: 'nearest' })
      } else if (e.key === 'e' && route.view === 'journal' && route.entry) go({ view: 'edit', id: route.entry })
      else if (e.key === 'Escape' && route.view !== 'journal') leave()
      else if (e.key === 'Escape' && route.view === 'journal' && route.entry) go({ view: 'journal' })
    }
    window.addEventListener('keydown', on)
    return () => window.removeEventListener('keydown', on)
  }, [route])

  const wide = route.view !== 'journal'
  const reading = route.view === 'journal' && !!route.entry
  let pane: React.ReactNode
  switch (route.view) {
    case 'journal':
      pane = route.entry ? (
        <EntryView id={route.entry} onTag={(t) => setTag(t)} />
      ) : (
        <div className="empty">
          <p>Pick an entry, or press N to write.</p>
          <p className="muted" style={{ fontFamily: 'var(--serif)', fontSize: 18 }}>
            “{promptOfDay(new Date())}”
          </p>
        </div>
      )
      break
    case 'edit':
      pane = <EditorView key={route.id} id={route.id} sel={sel} />
      break
    case 'new':
      pane = <EditorView key={`new-${route.template}-${route.prompt}-${route.date}`} template={route.template} prompt={route.prompt} date={route.date} sel={sel} />
      break
    case 'calendar':
      pane = <CalendarView sel={sel} day={route.day} />
      break
    case 'media':
      pane = <MediaView sel={sel} />
      break
    case 'templates':
      pane = <TemplatesView id={route.id} sel={sel} />
      break
    case 'import':
      pane = (
        <Suspense fallback={<div className="page muted">Loading the importer…</div>}>
          <ImportView />
        </Suspense>
      )
      break
    case 'settings':
      pane = <SettingsView session={session} onLock={onLock} onForget={onForget} />
      break
  }

  return (
    <div className={`app${wide ? ' wide' : ''}${reading ? ' reading' : ''}${menu ? ' menu' : ''}`}>
      <Sidebar sel={sel} route={route} onLock={onLock} />
      {menu && <div className="drawer-scrim" onClick={() => setMenu(false)} />}
      {!wide && <EntryList sel={sel} route={route} onMenu={() => setMenu(true)} />}
      <main className="pane" id="pane">
        {wide && (
          <button className="icon-btn menu-btn floating" aria-label="Menu" onClick={() => setMenu(true)}>
            <Icon name="menu" />
          </button>
        )}
        {pane}
      </main>
    </div>
  )
}

function focusSearch() {
  if (location.hash.startsWith('#/') && !/^#\/(entry\/.*)?$/.test(location.hash)) go({ view: 'journal' })
  setTimeout(() => document.querySelector<HTMLInputElement>('#search')?.focus(), 0)
}
