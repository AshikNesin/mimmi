import { useState } from 'react'
import type { Diary } from '../data/diary'
import { isoLocal, JOURNAL_COLORS, newId, normalizeTag, type Journal } from '../data/model'
import { promptOfDay } from '../data/prompts'
import { Confirm, Dialog, JournalDot, MenuButton, useDiary, type MenuItem } from './common'
import { Icon } from './Icon'
import type { Selection } from './Main'
import { go, type Route } from './route'

const TAGS_SHOWN = 8

export function Sidebar({ sel, route, onLock }: { sel: Selection; route: Route; onLock: () => void }) {
  const diary = useDiary()
  const journals = diary.sortedJournals()
  const tags = diary.tagCounts(sel.journal)
  const [editJournal, setEditJournal] = useState<Journal | 'new' | null>(null)
  const [deleteJournal, setDeleteJournal] = useState<Journal | null>(null)
  const [renameTag, setRenameTag] = useState<string | null>(null)
  const [deleteTag, setDeleteTag] = useState<string | null>(null)
  const [allTags, setAllTags] = useState(false)
  // The most used tags; the rest fold away so Settings and Lock stay in reach. The selected one always shows.
  const shownTags = allTags || tags.length <= TAGS_SHOWN + 1 ? tags : tags.filter(([t], i) => i < TAGS_SHOWN || t === sel.tag)
  const counts = new Map<string, number>()
  for (const e of diary.list(null)) {
    const j = diary.journalOf(e)?.id ?? ''
    counts.set(j, (counts.get(j) ?? 0) + 1)
  }
  const nav = (r: Route, label: string, icon: Parameters<typeof Icon>[0]['name'], on: boolean) => (
    <button className={`nav${on ? ' on' : ''}`} aria-current={on ? 'page' : undefined} onClick={() => go(r)}>
      <Icon name={icon} /> {label}
    </button>
  )

  return (
    <nav className="side" aria-label="Mimmi">
      <div className="brand">Mimmi</div>
      <div className="row" style={{ padding: '0 4px 8px' }}>
        <button className="btn primary grow" onClick={() => go({ view: 'new' })}>
          <Icon name="plus" /> New
        </button>
        <MenuButton
          label="New from template or prompt"
          className="icon-btn"
          items={[
            { label: 'Blank entry', icon: 'pen', onClick: () => go({ view: 'new' }) },
            { label: 'Today’s prompt', icon: 'book', onClick: () => go({ view: 'new', prompt: promptOfDay(new Date(), Number(localStorage.getItem('mimmi.promptOffset') ?? 0)) }) },
            ...(diary.templates.size ? [null] : []),
            ...diary.sortedTemplates().map((t) => ({ label: t.name, icon: 'template' as const, onClick: () => go({ view: 'new', template: t.id }) })),
          ]}
        >
          <Icon name="chevronDown" />
        </MenuButton>
      </div>
      {nav({ view: 'journal' }, 'Journal', 'book', route.view === 'journal')}
      {nav({ view: 'calendar' }, 'Calendar', 'calendar', route.view === 'calendar')}
      {nav({ view: 'media' }, 'Media', 'grid', route.view === 'media')}

      <div className="section">
        <span className="label">Journals</span>
        <button className="icon-btn" aria-label="New journal" onClick={() => setEditJournal('new')}>
          <Icon name="plus" size={16} />
        </button>
      </div>
      <button className={`nav${sel.journal === null ? ' on' : ''}`} onClick={() => sel.setJournal(null)}>
        All entries <span className="count">{diary.entries.size}</span>
      </button>
      {journals.map((j, i) => (
        <div key={j.id} className="row" style={{ gap: 0 }}>
          <button className={`nav${sel.journal === j.id ? ' on' : ''}`} onClick={() => sel.setJournal(j.id)}>
            <JournalDot j={j} /> <span className="ellipsis">{j.name}</span> <span className="count">{counts.get(j.id) ?? 0}</span>
          </button>
          <MenuButton
            label={`${j.name} options`}
            className="icon-btn"
            items={([
              { label: 'Rename and colour', icon: 'edit', onClick: () => setEditJournal(j) },
              i > 0 ? { label: 'Move up', onClick: () => reorder(diary, j, -1) } : null,
              i < journals.length - 1 ? { label: 'Move down', onClick: () => reorder(diary, j, 1) } : null,
              journals.length > 1 ? { label: 'Delete…', icon: 'trash', danger: true, onClick: () => setDeleteJournal(j) } : null,
            ] as (MenuItem | null)[]).filter(Boolean)}
          >
            <Icon name="more" size={16} />
          </MenuButton>
        </div>
      ))}

      <div className="section">
        <span className="label">Tags</span>
      </div>
      {tags.length === 0 && <p className="muted" style={{ margin: '0 8px', fontSize: 13 }}>{sel.journal ? 'No tags in this journal.' : 'No tags yet.'}</p>}
      {shownTags.map(([t, n]) => (
        <div key={t} className="row" style={{ gap: 0 }}>
          <button
            className={`nav${sel.tag === t ? ' on' : ''}`}
            onClick={() => {
              sel.setTag(sel.tag === t ? null : t)
              if (route.view !== 'journal') go({ view: 'journal' })
            }}
          >
            <span className="ellipsis">#{t}</span> <span className="count">{n}</span>
          </button>
          <MenuButton
            label={`#${t} options`}
            items={[
              { label: 'Rename', icon: 'edit', onClick: () => setRenameTag(t) },
              { label: 'Delete…', icon: 'trash', danger: true, onClick: () => setDeleteTag(t) },
            ]}
          >
            <Icon name="more" size={16} />
          </MenuButton>
        </div>
      ))}

      {tags.length > TAGS_SHOWN + 1 && (
        <button className="nav muted" aria-expanded={allTags} onClick={() => setAllTags(!allTags)}>
          {allTags ? 'Show fewer' : `Show all ${tags.length}`}
        </button>
      )}

      <div style={{ height: 16 }} />
      {nav({ view: 'templates' }, 'Templates', 'template', route.view === 'templates')}
      {nav({ view: 'import' }, 'Import', 'upload', route.view === 'import')}
      {nav({ view: 'settings' }, 'Settings', 'settings', route.view === 'settings')}
      <button className="nav" onClick={onLock}>
        <Icon name="lock" /> Lock
      </button>
      <SyncLine />

      {editJournal && <JournalDialog journal={editJournal === 'new' ? null : editJournal} onClose={() => setEditJournal(null)} />}
      {deleteJournal && <DeleteJournalDialog journal={deleteJournal} onClose={() => setDeleteJournal(null)} onDeleted={() => sel.journal === deleteJournal.id && sel.setJournal(null)} />}
      {renameTag && <RenameTagDialog tag={renameTag} onClose={() => setRenameTag(null)} onRenamed={(n) => sel.tag === renameTag && sel.setTag(n)} />}
      {deleteTag && (
        <Confirm
          title={`Delete #${deleteTag}?`}
          text={`It’s removed from ${countTag(diary, deleteTag)} entries. The entries stay.`}
          action="Delete"
          onClose={() => setDeleteTag(null)}
          onConfirm={() => {
            rewriteTag(diary, deleteTag, null)
            if (sel.tag === deleteTag) sel.setTag(null)
          }}
        />
      )}
    </nav>
  )
}

function SyncLine() {
  const d = useDiary()
  const s = d.status
  let text = 'Encrypted'
  let warn = false
  if (s.error === 'offline') [text, warn] = ['Can’t reach your server. Is Tailscale on?', true]
  else if (s.error === 'unauthorized') [text, warn] = ['Token rejected. In Settings, forget this browser and sign in again.', true]
  else if (s.error === 'server') [text, warn] = ['Server error · retrying', true]
  else if (s.running) text = 'Encrypted · syncing…'
  else if (s.pending) text = `Encrypted · ${s.pending} waiting to upload`
  else if (s.lastSyncAt) text = 'Encrypted · synced'
  return (
    <p className={`status${warn ? ' warn' : ''}`} role="status" style={{ margin: '16px 8px 0' }}>
      {text}
      {s.undecryptable > 0 && <><br />{s.undecryptable} item{s.undecryptable === 1 ? '' : 's'} can’t be decrypted</>}
    </p>
  )
}

async function reorder(diary: Diary, j: Journal, dir: number) {
  const list = diary.sortedJournals()
  const i = list.findIndex((x) => x.id === j.id)
  const k = i + dir
  if (k < 0 || k >= list.length) return
  ;[list[i], list[k]] = [list[k], list[i]]
  for (let n = 0; n < list.length; n++) if (list[n].order !== n) await diary.save({ ...list[n], order: n }, false)
  void diary.sync()
}

function JournalDialog({ journal, onClose }: { journal: Journal | null; onClose: () => void }) {
  const diary = useDiary()
  const [name, setName] = useState(journal?.name ?? '')
  const [color, setColor] = useState(journal?.color ?? JOURNAL_COLORS[diary.journals.size % JOURNAL_COLORS.length])
  return (
    <Dialog title={journal ? 'Rename and colour' : 'New journal'} onClose={onClose}>
      <form
        onSubmit={async (e) => {
          e.preventDefault()
          if (!name.trim()) return
          const order = journal?.order ?? diary.sortedJournals().length
          await diary.save(journal ? { ...journal, name: name.trim(), color } : { v: 1, type: 'journal', id: newId(), name: name.trim(), color, order })
          onClose()
        }}
        style={{ display: 'flex', flexDirection: 'column', gap: 12 }}
      >
        <input className="field" aria-label="Name" placeholder="Name" value={name} onChange={(e) => setName(e.target.value)} />
        <div className="swatches" role="radiogroup" aria-label="Colour">
          {JOURNAL_COLORS.map((c) => (
            <button key={c} type="button" role="radio" aria-checked={color === c} aria-label={c} className={`swatch${color === c ? ' on' : ''}`} style={{ background: `var(--j-${c})` }} onClick={() => setColor(c)} />
          ))}
        </div>
        <div className="actions">
          <button type="button" className="btn ghost" onClick={onClose}>
            Cancel
          </button>
          <button className="btn primary" disabled={!name.trim()}>
            Save
          </button>
        </div>
      </form>
    </Dialog>
  )
}

function DeleteJournalDialog({ journal, onClose, onDeleted }: { journal: Journal; onClose: () => void; onDeleted: () => void }) {
  const diary = useDiary()
  const others = diary.sortedJournals().filter((j) => j.id !== journal.id)
  const entries = diary.list(journal.id)
  const [target, setTarget] = useState(others[0]?.id ?? '')
  const finish = async (move: boolean) => {
    for (const e of entries) {
      if (move) await diary.save({ ...e, journal: target, edited_at: isoLocal(new Date()) }, false)
      else await diary.remove(e.id, false)
    }
    await diary.remove(journal.id, false)
    void diary.sync()
    onDeleted()
    onClose()
  }
  return (
    <Dialog title={`Delete “${journal.name}”?`} onClose={onClose}>
      <p className="muted" style={{ margin: 0 }}>
        It has {entries.length} entr{entries.length === 1 ? 'y' : 'ies'}.
      </p>
      {entries.length > 0 && (
        <label className="row">
          {entries.length === 1 ? 'Move it to' : 'Move them to'}
          <select className="field grow" value={target} onChange={(e) => setTarget(e.target.value)}>
            {others.map((j) => (
              <option key={j.id} value={j.id}>
                {j.name}
              </option>
            ))}
          </select>
        </label>
      )}
      <div className="actions" style={{ flexWrap: 'wrap' }}>
        <button className="btn ghost" onClick={onClose}>
          Cancel
        </button>
        {entries.length > 0 && (
          <button className="btn danger" onClick={() => finish(false)}>
            Delete journal and {entries.length} entr{entries.length === 1 ? 'y' : 'ies'}
          </button>
        )}
        <button className="btn primary" onClick={() => finish(true)}>
          {entries.length ? 'Move and delete journal' : 'Delete journal'}
        </button>
      </div>
    </Dialog>
  )
}

function countTag(diary: Diary, tag: string) {
  return diary.list(null, tag).length
}

/** Renaming or deleting a tag rewrites the entries that carry it, as ordinary edits (DESIGN.md §8.3). */
export async function rewriteTag(diary: Diary, from: string, to: string | null) {
  for (const e of diary.list(null, from)) {
    const tags = e.tags.flatMap((t) => (t === from ? (to ? [to] : []) : [t]))
    await diary.save({ ...e, tags: [...new Set(tags)] }, false)
  }
  void diary.sync()
}

function RenameTagDialog({ tag, onClose, onRenamed }: { tag: string; onClose: () => void; onRenamed: (t: string) => void }) {
  const diary = useDiary()
  const [name, setName] = useState(tag)
  const n = countTag(diary, tag)
  return (
    <Dialog title="Rename tag" onClose={onClose}>
      <form
        onSubmit={async (e) => {
          e.preventDefault()
          const to = normalizeTag(name)
          if (!to || to === tag) return onClose()
          await rewriteTag(diary, tag, to)
          onRenamed(to)
          onClose()
        }}
        style={{ display: 'flex', flexDirection: 'column', gap: 12 }}
      >
        <input className="field" aria-label="Tag name" value={name} onChange={(e) => setName(e.target.value)} />
        <p className="muted" style={{ margin: 0 }}>
          {n} entr{n === 1 ? 'y' : 'ies'} will be updated.
        </p>
        <div className="actions">
          <button type="button" className="btn ghost" onClick={onClose}>
            Cancel
          </button>
          <button className="btn primary">Rename</button>
        </div>
      </form>
    </Dialog>
  )
}
