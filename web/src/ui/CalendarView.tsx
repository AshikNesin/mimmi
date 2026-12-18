import { useState } from 'react'
import { entryDate } from '../data/model'
import { preview, title } from '../data/text'
import { Icon } from './Icon'
import { monthLabel, timeOf, useDiary } from './common'
import type { Selection } from './Main'
import { go } from './route'

const WEEKDAYS = ['Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat', 'Sun']

export function CalendarView({ sel, day }: { sel: Selection; day?: string }) {
  const diary = useDiary()
  const now = new Date()
  const [ym, setYm] = useState(() => (day ? { y: Number(day.slice(0, 4)), m: Number(day.slice(5, 7)) - 1 } : { y: now.getFullYear(), m: now.getMonth() }))
  const entries = diary.list(sel.journal)
  const byDay = new Map<string, typeof entries>()
  for (const e of entries) {
    const k = entryDate(e).key
    byDay.set(k, [...(byDay.get(k) ?? []), e])
  }
  const first = new Date(ym.y, ym.m, 1)
  const lead = (first.getDay() + 6) % 7 // Monday first
  const days = new Date(ym.y, ym.m + 1, 0).getDate()
  const key = (d: number) => `${ym.y}-${String(ym.m + 1).padStart(2, '0')}-${String(d).padStart(2, '0')}`
  const todayKey = `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, '0')}-${String(now.getDate()).padStart(2, '0')}`
  const shift = (n: number) => setYm(({ y, m }) => ({ y: m + n < 0 ? y - 1 : m + n > 11 ? y + 1 : y, m: (m + n + 12) % 12 }))
  const monthPrefix = key(1).slice(0, 7)
  const shown = day ? (byDay.get(day) ?? []) : entries.filter((e) => entryDate(e).key.startsWith(monthPrefix))

  return (
    <div className="page">
      <div className="row" style={{ marginBottom: 16, paddingLeft: 32 }}>
        <h1 className="grow" style={{ margin: 0 }}>
          {monthLabel(ym.y, ym.m)}
        </h1>
        <button className="icon-btn" aria-label="Previous month" onClick={() => shift(-1)}>
          <Icon name="chevronLeft" />
        </button>
        <button className="btn ghost" onClick={() => setYm({ y: now.getFullYear(), m: now.getMonth() })}>
          Today
        </button>
        <button className="icon-btn" aria-label="Next month" onClick={() => shift(1)}>
          <Icon name="chevronRight" />
        </button>
      </div>
      <div className="cal" role="grid" aria-label={monthLabel(ym.y, ym.m)}>
        {WEEKDAYS.map((w) => (
          <div key={w} className="wd">
            {w}
          </div>
        ))}
        {Array.from({ length: lead }, (_, i) => (
          <button key={`l${i}`} disabled aria-hidden />
        ))}
        {Array.from({ length: days }, (_, i) => {
          const k = key(i + 1)
          const n = byDay.get(k)?.length ?? 0
          return (
            <button
              key={k}
              className={`${n ? 'has' : ''}${k === todayKey ? ' today' : ''}${k === day ? ' sel' : ''}`}
              aria-label={`${i + 1}${n ? `, ${n} entr${n === 1 ? 'y' : 'ies'}` : ''}`}
              aria-pressed={k === day}
              onClick={() => (n === 1 ? go({ view: 'journal', entry: byDay.get(k)![0].id }) : go({ view: 'calendar', day: k === day ? undefined : k }, true))}
            >
              {i + 1}
            </button>
          )
        })}
      </div>
      <div style={{ maxWidth: 560, marginTop: 24 }}>
        {day && (
          <div className="row" style={{ marginBottom: 8 }}>
            <span className="label grow">{new Date(day + 'T12:00').toLocaleDateString(undefined, { weekday: 'long', day: 'numeric', month: 'long' })}</span>
            <button className="btn ghost" onClick={() => go({ view: 'new', date: day })}>
              <Icon name="plus" /> Write on this day
            </button>
          </div>
        )}
        {shown.map((e) => (
          <button key={e.id} className="entry-row" style={{ gridTemplateColumns: '44px 1fr' }} onClick={() => go({ view: 'journal', entry: e.id })}>
            <span className="day">
              <b>{entryDate(e).d}</b>
            </span>
            <span style={{ minWidth: 0 }}>
              <span className="t ellipsis" style={{ display: 'block' }}>
                {title(e.text) || 'Untitled'}
              </span>
              <span className="p">
                {timeOf(e)} · {preview(e.text, 120)}
              </span>
            </span>
          </button>
        ))}
        {shown.length === 0 && <p className="muted">{day ? 'No entries this day.' : 'No entries this month.'}</p>}
      </div>
    </div>
  )
}
