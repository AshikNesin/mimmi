import { createContext, useContext, useEffect, useLayoutEffect, useRef, useState, useSyncExternalStore, type ReactNode } from 'react'
import type { Diary } from '../data/diary'
import { entryDate, type Attachment, type Entry, type Journal } from '../data/model'
import { Icon } from './Icon'

export const DiaryContext = createContext<Diary | null>(null)

/** The diary, re-rendering the caller whenever it changes. */
export function useDiary(): Diary {
  const d = useContext(DiaryContext)!
  useSyncExternalStore(d.subscribe, d.getVersion)
  return d
}

// ---------- formats ----------

const fmt = (o: Intl.DateTimeFormatOptions, tz?: string) => {
  try {
    return new Intl.DateTimeFormat(undefined, { ...o, timeZone: tz })
  } catch {
    return new Intl.DateTimeFormat(undefined, o)
  }
}

export function dateLine(e: Pick<Entry, 'created_at' | 'tz'>): string {
  const d = new Date(e.created_at)
  return `${fmt({ weekday: 'short', day: 'numeric', month: 'long', year: 'numeric' }, e.tz).format(d)} · ${fmt({ hour: 'numeric', minute: '2-digit' }, e.tz).format(d)}`
}

export function timeOf(e: Pick<Entry, 'created_at' | 'tz'>): string {
  return fmt({ hour: 'numeric', minute: '2-digit' }, e.tz).format(new Date(e.created_at))
}

export function weekday(e: Pick<Entry, 'created_at' | 'tz'>): string {
  return fmt({ weekday: 'short' }, e.tz).format(new Date(e.created_at))
}

export function monthLabel(y: number, m: number): string {
  return new Intl.DateTimeFormat(undefined, { month: 'long', year: 'numeric' }).format(new Date(y, m, 1))
}

export function relative(ms: number): string {
  const mins = Math.floor((Date.now() - ms) / 60000)
  if (mins < 1) return 'just now'
  if (mins < 60) return `${mins} minute${mins === 1 ? '' : 's'} ago`
  if (mins < 1440) return `${Math.floor(mins / 60)} hour${mins < 120 ? '' : 's'} ago`
  const d = Math.floor(mins / 1440)
  return `${d} day${d === 1 ? '' : 's'} ago`
}

export function duration(ms: number): string {
  const s = Math.round(ms / 1000)
  return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`
}

export function bytes(n: number): string {
  if (n < 1024) return `${n} B`
  if (n < 1024 ** 2) return `${(n / 1024).toFixed(0)} KB`
  if (n < 1024 ** 3) return `${(n / 1024 ** 2).toFixed(1)} MB`
  return `${(n / 1024 ** 3).toFixed(2)} GB`
}

export { entryDate }

// ---------- small components ----------

export function JournalDot({ j }: { j?: Journal }) {
  return <span className="dot" style={{ background: `var(--j-${j?.color ?? 'blue'}, var(--muted))` }} aria-hidden />
}

export function Thumb({ a, className = 'thumb' }: { a: Attachment; className?: string }) {
  const d = useContext(DiaryContext)!
  const [url, setUrl] = useState<string | null>(null)
  useEffect(() => {
    let live = true
    d.thumbUrl(a).then((u) => live && setUrl(u))
    return () => {
      live = false
    }
  }, [d, a])
  if (url) return <img className={className} src={url} alt="" />
  return (
    <span className={className} style={{ display: 'grid', placeItems: 'center', color: 'var(--muted)' }}>
      <Icon name={a.kind === 'video' ? 'video' : a.kind === 'voice' ? 'mic' : 'image'} />
    </span>
  )
}

export interface MenuItem {
  label: string
  onClick: () => void
  danger?: boolean
  icon?: Parameters<typeof Icon>[0]['name']
}

/** A popover menu anchored under its button. Esc or a click outside closes it. */
export function MenuButton({ label, children, items, className = 'icon-btn' }: { label: string; children: ReactNode; items: (MenuItem | null)[]; className?: string }) {
  const [open, setOpen] = useState(false)
  const ref = useRef<HTMLDivElement>(null)
  const menu = useRef<HTMLDivElement>(null)
  useEffect(() => {
    if (!open) return
    const close = (e: Event) => {
      if (e instanceof KeyboardEvent && e.key !== 'Escape') return
      if (e instanceof MouseEvent && ref.current?.contains(e.target as Node)) return
      setOpen(false)
    }
    document.addEventListener('mousedown', close)
    document.addEventListener('keydown', close)
    return () => {
      document.removeEventListener('mousedown', close)
      document.removeEventListener('keydown', close)
    }
  }, [open])
  useLayoutEffect(() => {
    if (open) menu.current?.querySelector('button')?.focus()
  }, [open])
  return (
    <div ref={ref} style={{ position: 'relative', display: 'inline-block' }}>
      <button type="button" className={className} aria-label={label} aria-haspopup="menu" aria-expanded={open} onClick={() => setOpen(!open)}>
        {children}
      </button>
      {open && (
        <div className="menu" role="menu" ref={menu} style={{ right: 0, top: '100%' }}>
          {items.map((it, i) =>
            it ? (
              <button
                key={i}
                role="menuitem"
                type="button"
                className={it.danger ? 'danger' : undefined}
                onClick={() => {
                  setOpen(false)
                  it.onClick()
                }}
              >
                {it.icon && <Icon name={it.icon} />}
                {it.label}
              </button>
            ) : (
              <hr key={i} />
            ),
          )}
        </div>
      )}
    </div>
  )
}

export function Dialog({ title, children, onClose }: { title: string; children: ReactNode; onClose: () => void }) {
  const ref = useRef<HTMLDivElement>(null)
  useEffect(() => {
    const prev = document.activeElement as HTMLElement | null
    ref.current?.querySelector<HTMLElement>('input, textarea, button.primary, button')?.focus()
    const esc = (e: KeyboardEvent) => e.key === 'Escape' && onClose()
    document.addEventListener('keydown', esc)
    return () => {
      document.removeEventListener('keydown', esc)
      prev?.focus?.()
    }
  }, [onClose])
  return (
    <div className="scrim" onMouseDown={(e) => e.target === e.currentTarget && onClose()}>
      <div className="dialog" role="dialog" aria-modal="true" aria-label={title} ref={ref}>
        <h2>{title}</h2>
        {children}
      </div>
    </div>
  )
}

export function Confirm({ title, text, action, onConfirm, onClose }: { title: string; text: string; action: string; onConfirm: () => void; onClose: () => void }) {
  return (
    <Dialog title={title} onClose={onClose}>
      <p className="muted" style={{ margin: 0 }}>
        {text}
      </p>
      <div className="actions">
        <button className="btn ghost" onClick={onClose}>
          Cancel
        </button>
        <button
          className="btn danger"
          onClick={() => {
            onConfirm()
            onClose()
          }}
        >
          {action}
        </button>
      </div>
    </Dialog>
  )
}

/** Highlights query words in a snippet. */
export function Highlight({ text, words }: { text: string; words: string[] }) {
  if (!words.length) return <>{text}</>
  const re = new RegExp(`(${words.map((w) => w.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')).join('|')})`, 'gi')
  return <>{text.split(re).map((p, i) => (i % 2 ? <mark key={i}>{p}</mark> : p))}</>
}
