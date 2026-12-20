import { useState } from 'react'
import { newId, normalizeTag, type Template } from '../data/model'
import { Confirm, useDiary } from './common'
import { Icon } from './Icon'
import type { Selection } from './Main'
import { go } from './route'

export function TemplatesView({ id }: { id?: string; sel: Selection }) {
  const diary = useDiary()
  const list = diary.sortedTemplates()
  if (id) return <TemplateEditor key={id} template={id === 'new' ? null : (diary.templates.get(id) ?? null)} order={list.length} />
  const move = async (t: Template, dir: number) => {
    const l = [...list]
    const i = l.indexOf(t)
    const k = i + dir
    if (k < 0 || k >= l.length) return
    ;[l[i], l[k]] = [l[k], l[i]]
    for (let n = 0; n < l.length; n++) if (l[n].order !== n) await diary.save({ ...l[n], order: n }, false)
    void diary.sync()
  }
  return (
    <div className="page settings">
      <div className="row page-head">
        <h1 className="grow" style={{ margin: 0 }}>
          Templates
        </h1>
        <button className="btn primary" onClick={() => go({ view: 'templates', id: 'new' })}>
          <Icon name="plus" /> New template
        </button>
      </div>
      {list.length === 0 && <p className="empty">No templates yet. A template is a starting text for entries you write often.</p>}
      {list.map((t, i) => (
        <div className="item" key={t.id}>
          <Icon name="template" />
          <button className="grow" style={{ border: 0, background: 'none', textAlign: 'left', padding: 0 }} onClick={() => go({ view: 'templates', id: t.id })}>
            <div style={{ fontWeight: 600 }}>{t.name}</div>
            <div className="status">{t.tags.map((x) => `#${x}`).join(' ')}</div>
          </button>
          <button className="btn ghost" aria-label={`New entry from ${t.name}`} onClick={() => go({ view: 'new', template: t.id })}>
            <Icon name="plus" /> Write
          </button>
          <button className="icon-btn" aria-label={`Move ${t.name} up`} title="Move up" disabled={i === 0} onClick={() => move(t, -1)} style={{ transform: 'rotate(180deg)' }}>
            <Icon name="chevronDown" />
          </button>
          <button className="icon-btn" aria-label={`Move ${t.name} down`} title="Move down" disabled={i === list.length - 1} onClick={() => move(t, 1)}>
            <Icon name="chevronDown" />
          </button>
        </div>
      ))}
    </div>
  )
}

function TemplateEditor({ template, order }: { template: Template | null; order: number }) {
  const diary = useDiary()
  const [name, setName] = useState(template?.name ?? '')
  const [text, setText] = useState(template?.text ?? '')
  const [tags, setTags] = useState(template?.tags.join(' ') ?? '')
  const [journal, setJournal] = useState(template?.journal ?? '')
  const [confirm, setConfirm] = useState(false)
  const save = async () => {
    const t: Template = {
      ...(template ?? { v: 1, type: 'template', id: newId(), order }),
      name: name.trim() || 'Untitled template',
      text,
      tags: [...new Set(tags.split(/[\s,]+/).map(normalizeTag).filter(Boolean))],
      journal: journal || null,
    } as Template
    await diary.save(t)
    go({ view: 'templates' }, true)
  }
  return (
    <div className="page settings">
      <div className="row page-head">
        <button className="icon-btn" aria-label="Back" onClick={() => go({ view: 'templates' }, true)}>
          <Icon name="back" />
        </button>
        <h1 className="grow" style={{ margin: 0 }}>
          {template ? 'Edit template' : 'New template'}
        </h1>
        {template && (
          <button className="icon-btn" aria-label="Delete template" onClick={() => setConfirm(true)}>
            <Icon name="trash" />
          </button>
        )}
        <button className="btn primary" onClick={save}>
          <Icon name="check" /> Save
        </button>
      </div>
      <div style={{ display: 'flex', flexDirection: 'column', gap: 12 }}>
        <input className="field" aria-label="Template name" placeholder="Template name" value={name} onChange={(e) => setName(e.target.value)} autoFocus />
        <textarea className="field" aria-label="Template text" rows={12} placeholder="What should a new entry start with?" style={{ fontFamily: 'var(--serif)', fontSize: 18, lineHeight: '30px' }} value={text} onChange={(e) => setText(e.target.value)} />
        <input className="field" aria-label="Default tags" placeholder="Default tags, separated by spaces" value={tags} onChange={(e) => setTags(e.target.value)} />
        <select className="field" aria-label="Default journal" value={journal} onChange={(e) => setJournal(e.target.value)}>
          <option value="">Journal being viewed</option>
          {diary.sortedJournals().map((j) => (
            <option key={j.id} value={j.id}>
              {j.name}
            </option>
          ))}
        </select>
      </div>
      {confirm && template && (
        <Confirm
          title={`Delete “${template.name}”?`}
          text="Entries written from it stay as they are."
          action="Delete"
          onClose={() => setConfirm(false)}
          onConfirm={async () => {
            await diary.remove(template.id)
            go({ view: 'templates' }, true)
          }}
        />
      )}
    </div>
  )
}
