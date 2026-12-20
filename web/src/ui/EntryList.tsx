import { useMemo, useState } from 'react'
import { entryDate, type Entry } from '../data/model'
import { promptOfDay } from '../data/prompts'
import { search, type Hit } from '../data/search'
import { preview, title } from '../data/text'
import { Highlight, JournalDot, monthLabel, Thumb, timeOf, useDiary, weekday } from './common'
import { Icon } from './Icon'
import type { Selection } from './Main'
import { go, type Route } from './route'

const OFFSET_KEY = 'mimmi.promptOffset'

export function EntryList({ sel, route, onMenu }: { sel: Selection; route: Route; onMenu: () => void }) {
  const diary = useDiary()
  const [q, setQ] = useState('')
  const [from, setFrom] = useState('')
  const [to, setTo] = useState('')
  const [filters, setFilters] = useState(false)
  const open = route.view === 'journal' ? route.entry : undefined
  const journal = sel.journal ? diary.journals.get(sel.journal) : null
  const searching = q.trim() !== '' || !!from || !!to
  const entries = diary.list(sel.journal, sel.tag)
  const hits: Hit[] | null = searching ? search(diary, { q, journal: sel.journal, tag: sel.tag, from: from || null, to: to || null }) : null

  const groups = useMemo(() => {
    const m: { label: string; items: Entry[] }[] = []
    for (const e of entries) {
      const d = entryDate(e)
      const label = monthLabel(d.y, d.m)
      if (m[m.length - 1]?.label !== label) m.push({ label, items: [] })
      m[m.length - 1].items.push(e)
    }
    return m
  }, [entries])

  return (
    <section className="list" aria-label="Entries">
      <div className="list-head">
        <div className="row">
          <button className="icon-btn menu-btn back" aria-label="Menu" onClick={onMenu}>
            <Icon name="menu" />
          </button>
          <h1 className="grow ellipsis" style={{ font: '600 24px/30px var(--serif)', margin: 0 }}>
            {journal?.name ?? 'All entries'}
          </h1>
          <button
            className={`icon-btn${filters ? ' on' : ''}`}
            aria-label="Date range"
            title="Filter by date"
            aria-pressed={filters}
            onClick={() => {
              // Closing the range clears it: a filter that can't be seen shouldn't keep hiding entries.
              if (filters) (setFrom(''), setTo(''))
              setFilters(!filters)
            }}
          >
            <Icon name="calendar" />
          </button>
        </div>
        <div className="search">
          <Icon name="search" />
          <input id="search" className="field" type="search" placeholder="Search…" aria-label="Search your diary" value={q} onChange={(e) => setQ(e.target.value)} onKeyDown={(e) => {
              if (e.key === 'Escape') (setQ(''), e.currentTarget.blur())
              // Enter opens the best match, so a search can end without the mouse.
              else if (e.key === 'Enter' && hits?.length) (go({ view: 'journal', entry: hits[0].entry.id }), e.currentTarget.blur())
            }}
          />
          {!q && <kbd>{/Mac|iPhone|iPad/.test(navigator.platform) ? '⌘K' : 'Ctrl K'}</kbd>}
        </div>
        {filters && (
          <div className="row">
            <input className="field" type="date" aria-label="From" value={from} onChange={(e) => setFrom(e.target.value)} />
            <span className="muted">–</span>
            <input className="field" type="date" aria-label="To" value={to} onChange={(e) => setTo(e.target.value)} />
          </div>
        )}
        {sel.tag && (
          <div className="row">
            <button className="chip on" onClick={() => sel.setTag(null)} aria-label={`Clear filter #${sel.tag}`}>
              #{sel.tag} <Icon name="close" size={14} />
            </button>
          </div>
        )}
      </div>
      <div className="list-body">
        {hits ? (
          <>
            <p className="status" style={{ padding: '8px 16px' }}>
              {hits.length} result{hits.length === 1 ? '' : 's'} · search runs in this browser only
            </p>
            {hits.map((h) => (
              <Row key={h.entry.id} e={h.entry} on={open === h.entry.id} all={!sel.journal} snippet={h.snippet} words={h.words} onTag={sel.setTag} />
            ))}
            {hits.length === 0 && <p className="empty">Nothing matches.</p>}
          </>
        ) : (
          <>
            {!sel.tag && <PromptCard />}
            {!sel.tag && <LookingBack journal={sel.journal} open={open} />}
            {groups.map((g) => (
              <div key={g.label}>
                <div className="month label">{g.label}</div>
                {g.items.map((e) => (
                  <Row key={e.id} e={e} on={open === e.id} all={!sel.journal} onTag={sel.setTag} />
                ))}
              </div>
            ))}
            {diary.status.loaded && entries.length === 0 && <p className="empty">{sel.tag ? 'No entries with this tag.' : 'Nothing here yet. Press N or New to write your first entry.'}</p>}
          </>
        )}
      </div>
      <button className="play fab" aria-label="New entry" onClick={() => go({ view: 'new' })}>
        <Icon name="plus" />
      </button>
    </section>
  )
}

function Row({ e, on, all, snippet, words = [], onTag }: { e: Entry; on: boolean; all: boolean; snippet?: string; words?: string[]; onTag: (t: string) => void }) {
  const diary = useDiary()
  const d = entryDate(e)
  const t = title(e.text) || (e.attachments.length ? 'Photo entry' : 'Untitled')
  const thumb = e.attachments.find((a) => a.thumb)
  const j = all ? diary.journalOf(e) : undefined
  return (
    <div
      role="button"
      tabIndex={0}
      className={`entry-row${on ? ' on' : ''}`}
      data-entry={e.id}
      aria-current={on ? 'true' : undefined}
      onClick={() => go({ view: 'journal', entry: e.id })}
      onKeyDown={(k) => k.key === 'Enter' && go({ view: 'journal', entry: e.id })}
    >
      <div className="day">
        <b>{d.d}</b>
        <span>{weekday(e)}</span>
      </div>
      <div style={{ minWidth: 0 }}>
        <div className="t ellipsis">
          <Highlight text={t} words={words} />
        </div>
        <div className="p">
          <Highlight text={snippet ?? preview(e.text)} words={words} />
        </div>
        <div className="meta">
          {j && (
            <span className="row" style={{ gap: 4 }}>
              <JournalDot j={j} /> {j.name}
            </span>
          )}
          <span>{timeOf(e)}</span>
          {e.place && <span>{e.place}</span>}
          {e.tags.map((t) => (
            <button
              key={t}
              className="chip"
              onClick={(ev) => {
                ev.stopPropagation()
                onTag(t)
              }}
            >
              #{t}
            </button>
          ))}
        </div>
      </div>
      {thumb ? <Thumb a={thumb} /> : <span />}
    </div>
  )
}

function PromptCard() {
  const [offset, setOffset] = useState(() => Number(localStorage.getItem(OFFSET_KEY) ?? 0))
  const p = promptOfDay(new Date(), offset)
  return (
    <div className="card">
      <div className="label accent-label">Prompt of the day</div>
      <div className="q">{p}</div>
      <div className="row">
        <button className="btn primary" onClick={() => go({ view: 'new', prompt: p })}>
          <Icon name="pen" /> Write
        </button>
        <button
          className="icon-btn"
          aria-label="Another prompt"
            title="Another prompt"
          onClick={() => {
            const n = offset + 1 + Math.floor(Math.random() * 7)
            localStorage.setItem(OFFSET_KEY, String(n))
            setOffset(n)
          }}
        >
          <Icon name="shuffle" />
        </button>
      </div>
    </div>
  )
}

function LookingBack({ journal, open }: { journal: string | null; open?: string }) {
  const diary = useDiary()
  const now = new Date()
  const items = diary.list(journal).filter((e) => {
    const d = entryDate(e)
    return d.m === now.getMonth() && d.d === now.getDate() && d.y < now.getFullYear()
  })
  if (!items.length) return null
  return (
    <div className="card" style={{ paddingBottom: 8 }}>
      <div className="label">Looking back</div>
      {items.slice(0, 3).map((e) => (
        <button key={e.id} className={`entry-row${open === e.id ? ' on' : ''}`} style={{ gridTemplateColumns: '56px 1fr', padding: '8px 0' }} onClick={() => go({ view: 'journal', entry: e.id })}>
          <span className="muted">{entryDate(e).y}</span>
          <span className="t ellipsis">{title(e.text) || preview(e.text) || 'Untitled'}</span>
        </button>
      ))}
    </div>
  )
}
