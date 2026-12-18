import { useState } from 'react'
import type { Kind } from '../data/model'
import { duration, entryDate, Thumb, useDiary } from './common'
import { Icon } from './Icon'
import type { Selection } from './Main'
import { go } from './route'

export function MediaView({ sel }: { sel: Selection }) {
  const diary = useDiary()
  const [kind, setKind] = useState<Kind | null>(null)
  const items = diary.list(sel.journal).flatMap((e) => e.attachments.filter((a) => !kind || a.kind === kind).map((a) => ({ e, a })))
  const chips: [Kind | null, string][] = [
    [null, 'All'],
    ['photo', 'Photos'],
    ['video', 'Videos'],
    ['voice', 'Voice'],
  ]
  return (
    <div className="page" style={{ maxWidth: 'none' }}>
      <h1 style={{ paddingLeft: 32 }}>Media</h1>
      <div className="row" style={{ marginBottom: 16 }} role="radiogroup" aria-label="Kind">
        {chips.map(([k, label]) => (
          <button key={label} role="radio" aria-checked={kind === k} className={`chip${kind === k ? ' on' : ''}`} style={{ minHeight: 32, padding: '0 14px' }} onClick={() => setKind(k)}>
            {label}
          </button>
        ))}
      </div>
      {items.length === 0 ? (
        <p className="empty">Photos, videos and voice notes you add show up here.</p>
      ) : (
        <div className="grid">
          {items.map(({ e, a }) => (
            <button key={a.blob} aria-label={`${a.kind} from ${entryDate(e).key}`} onClick={() => go({ view: 'journal', entry: e.id })}>
              {a.thumb ? (
                <Thumb a={a} className="" />
              ) : (
                <span className="kind">
                  <Icon name={a.kind === 'voice' ? 'mic' : a.kind === 'video' ? 'video' : 'image'} size={32} />
                </span>
              )}
              <span className="badge">
                {entryDate(e).key}
                {a.duration_ms ? ` · ${duration(a.duration_ms)}` : ''}
              </span>
            </button>
          ))}
        </div>
      )}
    </div>
  )
}
