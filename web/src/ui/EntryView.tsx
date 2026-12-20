import { useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react'
import { createPortal } from 'react-dom'
import { isoLocal } from '../data/model'
import { inlineRefs, title } from '../data/text'
import { Confirm, dateLine, JournalDot, MenuButton, useDiary } from './common'
import { toggleCheckbox } from './editing'
import { Icon } from './Icon'
import { render, withoutTitle } from './markdown'
import { MediaBlock } from './MediaBlock'
import { go } from './route'

export function EntryView({ id, onTag }: { id: string; onTag: (t: string) => void }) {
  const diary = useDiary()
  const e = diary.entries.get(id)
  const body = useRef<HTMLDivElement>(null)
  const [slots, setSlots] = useState<{ el: Element; blob: string }[]>([])
  const [confirm, setConfirm] = useState(false)
  const html = useMemo(() => (e ? render(withoutTitle(e.text)) : ''), [e])

  useLayoutEffect(() => {
    const els = body.current ? [...body.current.querySelectorAll('.att')] : []
    setSlots(els.map((el) => ({ el, blob: (el as HTMLElement).dataset.blob! })))
  }, [html])

  useEffect(() => {
    document.getElementById('pane')?.scrollTo(0, 0)
  }, [id])

  if (!e)
    return (
      <div className="empty">
        <p>{diary.status.loaded ? 'This entry was deleted.' : 'Loading…'}</p>
      </div>
    )

  const inline = new Set(inlineRefs(e.text))
  const top = e.attachments.filter((a) => !inline.has(a.blob))
  const j = diary.journalOf(e)

  const onClick = async (ev: React.MouseEvent) => {
    const box = (ev.target as HTMLElement).closest<HTMLElement>('[data-box]')
    if (!box) return
    const text = toggleCheckbox(e.text, Number(box.dataset.box) + countBoxesInTitle(e.text))
    await diary.save({ ...e, text, edited_at: isoLocal(new Date()) })
  }

  return (
    <article>
      <div className="pane-top">
        <button className="icon-btn back" aria-label="Back" onClick={() => go({ view: 'journal' })}>
          <Icon name="back" />
        </button>
        <span className="dateline grow">{dateLine(e)}</span>
        <button className="btn ghost" onClick={() => go({ view: 'edit', id: e.id })}>
          <Icon name="edit" /> Edit
        </button>
        <MenuButton label="More" items={[{ label: 'Delete entry', icon: 'trash', danger: true, onClick: () => setConfirm(true) }]}>
          <Icon name="more" />
        </MenuButton>
      </div>
      <div className="pane-inner" style={{ paddingTop: 0 }}>
        {top.length > 0 && (
          <div className={`media-top${top.filter((a) => a.kind !== 'voice').length > 1 ? ' multi' : ''}`}>
            {top.map((a) => (
              <MediaBlock key={a.blob} a={a} />
            ))}
          </div>
        )}
        {title(e.text) && <h1 className="etitle">{title(e.text)}</h1>}
        <div className="prose" ref={body} onClick={onClick} dangerouslySetInnerHTML={{ __html: html }} />
        {slots.map((s) => {
          const a = e.attachments.find((x) => x.blob === s.blob)
          return createPortal(a ? <MediaBlock a={a} /> : <span className="muted">(missing attachment)</span>, s.el, s.blob)
        })}
        <div className="row" style={{ flexWrap: 'wrap', marginTop: 24 }}>
          {diary.journals.size > 1 && (
            <span className="row muted" style={{ gap: 4, fontSize: 13 }}>
              <JournalDot j={j} /> {j?.name}
            </span>
          )}
          {e.tags.map((t) => (
            <button
              key={t}
              className="chip"
              onClick={() => {
                onTag(t)
                go({ view: 'journal' })
              }}
            >
              #{t}
            </button>
          ))}
          {e.place && (
            <span className="row muted" style={{ gap: 4, fontSize: 13 }}>
              <Icon name="place" size={16} /> {e.place}
            </span>
          )}
        </div>
      </div>
      {confirm && (
        <Confirm
          title="Delete this entry?"
          text="It’s removed from all your devices, with its media. This can’t be undone."
          action="Delete"
          onClose={() => setConfirm(false)}
          onConfirm={async () => {
            await diary.remove(e.id)
            go({ view: 'journal' }, true)
          }}
        />
      )}
    </article>
  )
}

/** The rendered body leaves out the title line; a checklist title (rare) still counts as box 0. */
function countBoxesInTitle(text: string): number {
  const first = text.split('\n').find((l) => l.trim() !== '') ?? ''
  return /^\s*(?:>\s*)*[-*+] \[[ xX]]/.test(first) ? 1 : 0
}
