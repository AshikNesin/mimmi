import { useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react'
import { addMedia, kindOf } from '../data/media'
import { blobIds, CONFLICT_TAG, isoLocal, localTz, newId, normalizeTag, type Attachment, type Entry } from '../data/model'
import { draftFromPrompt } from '../data/prompts'
import { title } from '../data/text'
import { bytes, Confirm, duration, Thumb, useDiary } from './common'
import * as ed from './editing'
import { Icon, type IconName } from './Icon'
import type { Selection } from './Main'
import { render, withoutTitle } from './markdown'
import { go, leave } from './route'

interface Draft {
  for: string // 'new' or an entry id
  entry: Entry
  /** The saved entry as it was when editing began. */
  base?: Entry
}

/** Whether two versions of an entry say different things; when it was last edited does not count. */
function differs(a: Entry, b: Entry): boolean {
  const c = (e: Entry) => JSON.stringify({ ...e, edited_at: '' })
  return c(a) !== c(b)
}

function blank(journal: string): Entry {
  const now = new Date()
  return { v: 1, type: 'entry', id: newId(), journal, created_at: isoLocal(now), edited_at: isoLocal(now), tz: localTz(), text: '', tags: [], place: null, attachments: [] }
}

/** "2026-12-18T21:14" for <input type=datetime-local>, in the entry's own offset. */
function toInput(iso: string): string {
  return iso.slice(0, 16)
}

function fromInput(v: string, prev: string): string {
  const d = new Date(v)
  return Number.isNaN(d.getTime()) ? prev : isoLocal(d)
}

export function EditorView({ id, template, prompt, date, sel }: { id?: string; template?: string; prompt?: string; date?: string; sel: Selection }) {
  const diary = useDiary()
  const slot = id ?? 'new'
  const original = id ? diary.entries.get(id) : undefined
  const [entry, setEntry] = useState<Entry | null>(null)
  const [preview, setPreview] = useState(false)
  const [busy, setBusy] = useState<string | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [confirm, setConfirm] = useState<'discard' | 'delete' | null>(null)
  const [drag, setDrag] = useState(false)
  const area = useRef<HTMLTextAreaElement>(null)
  const pendingSel = useRef<[number, number] | null>(null)
  const added = useRef(new Set<string>())
  const initial = useRef<string>('')
  // The saved entry as it was when editing began. `original` follows sync, so a change from another device shows as a difference.
  const base = useRef<Entry | null>(null)
  const cur = useRef<Entry | null>(null)
  const closing = useRef(false)
  const sized = useRef<string | null>(null)
  cur.current = entry

  // Start: a saved draft for this slot, else the entry, a template, a prompt or a blank page.
  useEffect(() => {
    let live = true
    ;(async () => {
      const d = await diary.loadDraft<Draft>(slot)
      let e: Entry
      if (d && d.for === slot && (!template && !prompt && !date)) e = d.entry
      else if (original) e = structuredClone(original)
      else {
        e = blank(diary.defaultJournal(sel.journal))
        const t = template ? diary.templates.get(template) : undefined
        if (t) {
          e.text = t.text
          e.tags = [...t.tags]
          if (t.journal && diary.journals.has(t.journal)) e.journal = t.journal
        }
        if (prompt) e.text = draftFromPrompt(prompt)
        if (date) {
          const now = new Date()
          const [y, m, dd] = date.split('-').map(Number)
          e.created_at = isoLocal(new Date(y, m - 1, dd, now.getHours(), now.getMinutes()))
        }
      }
      if (!live) return
      base.current = original ? ((e === d?.entry && d.base) || structuredClone(original)) : null
      // What this page started as: the saved entry, or the untouched template, prompt or blank page.
      initial.current = JSON.stringify(original ?? (d && d.for === slot && e === d.entry ? blank(e.journal) : e))
      setEntry(e)
      pendingSel.current = [e.text.length, e.text.length]
    })()
    return () => {
      live = false
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [])

  // E7: the draft is kept, encrypted, until it is saved or discarded.
  useEffect(() => {
    if (!entry) return
    // Not once the entry is being saved or discarded: a late write would bring it back as the next new entry.
    const t = setTimeout(() => closing.current || void diary.saveDraft({ for: slot, entry, ...(base.current ? { base: base.current } : {}) } satisfies Draft, slot), 400)
    return () => clearTimeout(t)
  }, [diary, entry, slot])

  useLayoutEffect(() => {
    const ta = area.current
    if (!ta) return
    // Grow with the text, so the page scrolls rather than the box. Measuring collapses the box for a moment,
    // which would throw a long entry back to its top: only when the text changed, and the scroll is put back.
    if (sized.current !== ta.value) {
      sized.current = ta.value
      const pane = ta.closest<HTMLElement>('.pane')
      const top = pane?.scrollTop ?? 0
      ta.style.height = 'auto'
      ta.style.height = `${ta.scrollHeight}px`
      if (pane) pane.scrollTop = top
    }
    if (pendingSel.current) {
      ta.focus({ preventScroll: true })
      ta.setSelectionRange(...pendingSel.current)
      // Opening a long entry puts the caret at its end: bring that into view.
      if (pendingSel.current[0] === ta.value.length) ta.scrollIntoView({ block: 'end' })
      pendingSel.current = null
    }
  })

  // A narrower or wider window wraps the text differently: measure again.
  const [, remeasure] = useState(0)
  useEffect(() => {
    const on = () => {
      sized.current = null
      remeasure((n) => n + 1)
    }
    window.addEventListener('resize', on)
    return () => window.removeEventListener('resize', on)
  }, [])

  // Ctrl+Enter saves and Esc closes wherever the focus is while the editor is open: in the text, a tag box,
  // or nowhere at all after a toolbar click.
  const keys = useRef<{ done: () => void; close: () => void } | null>(null)
  useEffect(() => {
    const on = (e: KeyboardEvent) => {
      if (!keys.current || e.defaultPrevented) return
      if ((e.ctrlKey || e.metaKey) && e.key === 'Enter') {
        e.preventDefault()
        keys.current.done()
      } else if (e.key === 'Escape') {
        e.preventDefault()
        keys.current.close()
      }
    }
    window.addEventListener('keydown', on)
    return () => window.removeEventListener('keydown', on)
  }, [])

  const tagSuggestions = useMemo(() => diary.tagCounts(null).map(([t]) => t).filter((t) => t !== CONFLICT_TAG), [diary, diary.version]) // eslint-disable-line react-hooks/exhaustive-deps

  if (!entry) return <div className="page muted">Opening…</div>

  // `cur` is ahead of the render, so a save in the same key press as an edit (Ctrl+Enter in the tag box) sees it.
  const set = (patch: Partial<Entry>) => {
    cur.current = { ...(cur.current ?? entry), ...patch }
    setEntry(cur.current)
  }
  const comparable = (e: Entry) => JSON.stringify({ ...e, id: '', created_at: original ? e.created_at : '', edited_at: '' })
  const changed = original ? JSON.stringify(base.current ?? original) !== JSON.stringify(entry) : comparable(JSON.parse(initial.current)) !== comparable(entry)

  /** Replaces the text through the browser's own editing, so Ctrl+Z undoes toolbar actions like typing. */
  const write = (r: ed.Edit) => {
    const ta = area.current
    const old = entry.text
    pendingSel.current = [r.start, r.end]
    if (!ta || r.text === old) return set({ text: r.text })
    let a = 0
    while (a < old.length && a < r.text.length && old[a] === r.text[a]) a++
    let b = 0
    while (b < old.length - a && b < r.text.length - a && old[old.length - 1 - b] === r.text[r.text.length - 1 - b]) b++
    const insert = r.text.slice(a, r.text.length - b)
    ta.focus()
    ta.setSelectionRange(a, old.length - b)
    const ok = insert ? document.execCommand('insertText', false, insert) : document.execCommand('delete')
    if (!ok || ta.value !== r.text) set({ text: r.text })
  }

  const apply = (f: (e: ed.Edit) => ed.Edit) => {
    const ta = area.current
    if (!ta) return
    write(f({ text: entry.text, start: ta.selectionStart, end: ta.selectionEnd }))
  }

  const done = async () => {
    if (busy) return
    ;(document.activeElement as HTMLElement | null)?.blur?.() // commits a half-typed tag
    const entry = cur.current!
    const empty = entry.text.trim() === '' && entry.attachments.length === 0
    if (empty) {
      if (original) setConfirm('delete')
      else await discard()
      return
    }
    // Nothing was changed: leave the saved entry alone, including a newer version that came in from another device.
    if (base.current && JSON.stringify(base.current) === JSON.stringify(entry)) {
      await discard()
      return
    }
    closing.current = true
    const saved: Entry = { ...entry, tags: [...new Set(entry.tags.map(normalizeTag).filter(Boolean))], edited_at: isoLocal(new Date()) }
    // Drop files of attachments removed while editing that nothing else uses.
    const keep = new Set(blobIds(saved))
    for (const b of added.current) if (!keep.has(b)) await diary.dropOutbox(b)
    // Another device changed this entry while it was open here. This edit is saved, and theirs is kept beside it
    // as a conflicted copy, the same as when two saves meet at the server: nothing written is lost.
    const theirs = diary.entries.get(saved.id)
    if (theirs && base.current && differs(theirs, base.current) && differs(theirs, saved)) {
      await diary.save({ ...structuredClone(theirs), id: newId(), tags: [...new Set([...theirs.tags, CONFLICT_TAG])] })
    }
    await diary.save(saved)
    await diary.clearDraft(slot)
    go({ view: 'journal', entry: saved.id }, true)
  }

  const discard = async () => {
    closing.current = true
    for (const b of added.current) await diary.dropOutbox(b)
    await diary.clearDraft(slot)
    leave(original ? { view: 'journal', entry: original.id } : { view: 'journal' })
  }

  const close = () => (changed ? setConfirm('discard') : discard())

  keys.current = { done: () => void done(), close }

  const attach = async (files: FileList | File[]) => {
    setError(null)
    const list = [...files]
    const atts: Attachment[] = []
    for (const [i, f] of list.entries()) {
      if (!kindOf(f)) {
        setError(`${f.name}: not a photo, video or audio file.`)
        continue
      }
      setBusy(`Encrypting ${f.name}${list.length > 1 ? ` (${i + 1} of ${list.length})` : ''}…`)
      try {
        const a = await addMedia(diary, f, f.name)
        for (const b of [a.blob, a.thumb, a.display]) if (b) added.current.add(b)
        atts.push(a)
      } catch (e) {
        setError(e instanceof Error && e.message === 'too_large' ? `${f.name} is over 2 GB.` : `Couldn’t add ${f.name}.`)
      }
    }
    setBusy(null)
    if (cur.current) set({ attachments: [...cur.current.attachments, ...atts] })
  }

  const onKeyDown = (e: React.KeyboardEvent) => {
    const mod = e.ctrlKey || e.metaKey
    if (mod && e.key.toLowerCase() === 'b') {
      e.preventDefault()
      apply((x) => ed.toggleInline(x, '**'))
    } else if (mod && e.key.toLowerCase() === 'i') {
      e.preventDefault()
      apply((x) => ed.toggleInline(x, '_'))
    } else if (mod && e.key.toLowerCase() === 'k') {
      e.preventDefault()
      e.stopPropagation()
      apply(ed.link)
    } else if (e.key === 'Enter' && !mod && !e.shiftKey && !e.altKey && !e.nativeEvent.isComposing) {
      // Enter continues a list, or ends it on an empty item.
      const ta = e.currentTarget as HTMLTextAreaElement
      const [s, t] = [ta.selectionStart, ta.selectionEnd]
      if (s !== t) return
      const typed = entry.text.slice(0, s) + '\n' + entry.text.slice(s)
      const cont = ed.continueList(entry.text, { text: typed, start: s + 1, end: s + 1 })
      if (cont) {
        e.preventDefault()
        write(cont)
      }
    }
  }

  const tools: [IconName, string, () => void][] = [
    ['bold', 'Bold (Ctrl+B)', () => apply((x) => ed.toggleInline(x, '**'))],
    ['italic', 'Italic (Ctrl+I)', () => apply((x) => ed.toggleInline(x, '_'))],
    ['strike', 'Strikethrough', () => apply((x) => ed.toggleInline(x, '~~'))],
    ['heading', 'Heading', () => apply(ed.cycleHeading)],
    ['listBullet', 'Bulleted list', () => apply((x) => ed.toggleLine(x, 'bullet'))],
    ['listNumbered', 'Numbered list', () => apply((x) => ed.toggleLine(x, 'numbered'))],
    ['checklist', 'Checklist', () => apply((x) => ed.toggleLine(x, 'checklist'))],
    ['quote', 'Quote', () => apply((x) => ed.toggleLine(x, 'quote'))],
    ['link', 'Link (Ctrl+K)', () => apply(ed.link)],
    ['code', 'Code', () => apply((x) => ed.toggleInline(x, '`'))],
  ]

  return (
    <div
      className={`editor${drag ? ' drop' : ''}`}
      onDragOver={(e) => {
        if (e.dataTransfer.types.includes('Files')) {
          e.preventDefault()
          setDrag(true)
        }
      }}
      onDragLeave={(e) => e.currentTarget === e.target && setDrag(false)}
      onDrop={(e) => {
        e.preventDefault()
        setDrag(false)
        if (e.dataTransfer.files.length) void attach(e.dataTransfer.files)
      }}
    >
      <div className="pane-top">
        <button className="icon-btn" aria-label="Close" onClick={close}>
          <Icon name="close" />
        </button>
        <label className="grow when">
          <span className="sr-only">Date and time</span>
          <input type="datetime-local" value={toInput(entry.created_at)} onChange={(e) => set({ created_at: fromInput(e.target.value, entry.created_at), tz: localTz() })} />
        </label>
        <button className={`btn ghost collapse${preview ? ' on' : ''}`} aria-pressed={preview} aria-label="Preview" title="Preview" onClick={() => (sized.current = null, setPreview(!preview))}>
          <Icon name="eye" /> <span>Preview</span>
        </button>
        <button className="btn primary" onClick={done} disabled={!!busy} title="Ctrl+Enter">
          <Icon name="check" /> Done
        </button>
      </div>
      {!preview && (
        <div className="toolbar" role="toolbar" aria-label="Formatting">
          {tools.map(([icon, label, f]) => (
            <button key={icon} className="icon-btn" aria-label={label} title={label} onMouseDown={(e) => e.preventDefault()} onClick={f}>
              <Icon name={icon} />
            </button>
          ))}
          <span className="sep" />
          <label className="icon-btn" aria-label="Add photos or videos" title="Add photos, videos or audio">
            <Icon name="image" />
            <input type="file" multiple accept="image/*,video/*,audio/*" className="sr-only" onChange={(e) => e.target.files && attach(e.target.files).then(() => (e.target.value = ''))} />
          </label>
          <Recorder onDone={(f) => attach([f])} />
        </div>
      )}
      <div className="pane-inner" style={{ paddingTop: 16 }}>
        {busy && (
          <p className="status" role="status">
            {busy}
          </p>
        )}
        {error && (
          <p className="error" role="alert">
            {error}
          </p>
        )}
        {preview ? (
          <>
            {title(entry.text) && <h1 className="etitle">{title(entry.text)}</h1>}
            <div className="prose" dangerouslySetInnerHTML={{ __html: render(withoutTitle(entry.text)) || (title(entry.text) ? '' : '<p class="muted">Nothing to preview.</p>') }} />
          </>
        ) : (
          <textarea
            ref={area}
            className="text"
            aria-label="Entry text. The first line is the title."
            placeholder="Start writing… The first line is the title."
            value={entry.text}
            onKeyDown={onKeyDown}
            onChange={(e) => set({ text: e.target.value })}
          />
        )}
        {entry.attachments.length > 0 && (
          <div className="attachments">
            {entry.attachments.map((a) => {
              const inline = entry.text.includes(`(mimmi:${a.blob})`)
              return (
                <div className="attachment" key={a.blob}>
                  <Thumb a={a} />
                  <div className="grow" style={{ minWidth: 0 }}>
                    <div className="ellipsis">{a.name || a.kind}</div>
                    <div className="status">
                      {bytes(a.bytes)}
                      {a.duration_ms ? ` · ${duration(a.duration_ms)}` : ''} · {inline ? 'Placed in the text' : 'Shown at the top'}
                    </div>
                  </div>
                  {!inline && !preview && (
                    <button className="btn ghost" onClick={() => apply((x) => ed.insertBlock(x, `![](mimmi:${a.blob})`))}>
                      Place here
                    </button>
                  )}
                  <button
                    className="icon-btn"
                    aria-label={`Remove ${a.name}`}
                    onClick={() => set({ attachments: entry.attachments.filter((x) => x !== a), text: entry.text.replace(new RegExp(`\\n?!\\[[^\\]]*]\\(mimmi:${a.blob}\\)\\n?`, 'g'), '\n') })}
                  >
                    <Icon name="trash" />
                  </button>
                </div>
              )
            })}
          </div>
        )}
        <div className="meta-row">
          <label className="label" htmlFor="journal">
            Journal
          </label>
          <select id="journal" className="field" value={diary.journals.has(entry.journal) ? entry.journal : diary.sortedJournals()[0]?.id} onChange={(e) => set({ journal: e.target.value })}>
            {diary.sortedJournals().map((j) => (
              <option key={j.id} value={j.id}>
                {j.name}
              </option>
            ))}
          </select>
          <span className="label">Tags</span>
          <TagInput tags={entry.tags} suggestions={tagSuggestions} onChange={(tags) => set({ tags })} />
          <label className="label" htmlFor="place">
            Place
          </label>
          <div>
            <input id="place" className="field" list="places" placeholder="Where were you?" value={entry.place ?? ''} onChange={(e) => set({ place: e.target.value || null })} />
            <datalist id="places">
              {diary.recentPlaces().map((p) => (
                <option key={p} value={p} />
              ))}
            </datalist>
          </div>
        </div>
      </div>
      {confirm &&
        (confirm === 'delete' && original ? (
          // Done on an entry emptied out: that is a delete, and says so.
          <Confirm
            title="Delete this entry?"
            text="It’s empty now. Delete it from all your devices?"
            action="Delete"
            onClose={() => setConfirm(null)}
            onConfirm={async () => {
              closing.current = true
              // Changed on another device meanwhile: that version is kept rather than deleted unseen.
              const kept = base.current && differs(original, base.current)
              if (!kept) await diary.remove(original.id)
              await diary.clearDraft(slot)
              go(kept ? { view: 'journal', entry: original.id } : { view: 'journal' }, true)
            }}
          />
        ) : (
          <Confirm
            title={original ? 'Discard your changes?' : 'Discard this entry?'}
            text={original ? 'The entry stays as it was before you started editing.' : 'What you’ve written here will be lost.'}
            action="Discard"
            onClose={() => setConfirm(null)}
            onConfirm={discard}
          />
        ))}
    </div>
  )
}

function TagInput({ tags, suggestions, onChange }: { tags: string[]; suggestions: string[]; onChange: (t: string[]) => void }) {
  const [v, setV] = useState('')
  const add = (raw: string) => {
    const next = [...tags]
    for (const t of raw.split(/[,\s]+/).map(normalizeTag)) if (t && !next.includes(t)) next.push(t)
    if (next.length !== tags.length) onChange(next)
    setV('')
  }
  const prefix = normalizeTag(v)
  const offer = suggestions.filter((s) => !tags.includes(s) && (!prefix || s.startsWith(prefix))).slice(0, 8)
  return (
    <div>
      <div className="tag-input">
        {tags.map((t) => (
          <button key={t} className="chip" aria-label={`Remove tag ${t}`} onClick={() => onChange(tags.filter((x) => x !== t))}>
            #{t} <Icon name="close" size={12} />
          </button>
        ))}
        <input
          aria-label="Add tag"
          placeholder={tags.length ? '' : 'Add tags'}
          value={v}
          onChange={(e) => (/[,\s]$/.test(e.target.value) ? add(e.target.value) : setV(e.target.value))}
          onKeyDown={(e) => {
            if (e.key === 'Enter' && !e.ctrlKey && !e.metaKey) {
              e.preventDefault()
              add(v)
            } else if (e.key === 'Backspace' && !v && tags.length) onChange(tags.slice(0, -1))
          }}
          onBlur={() => v && add(v)}
        />
      </div>
      {offer.length > 0 && (v || tags.length < 3) && (
        <div className="suggest">
          {offer.map((s) => (
            <button key={s} className="chip" onMouseDown={(e) => e.preventDefault()} onClick={() => add(s)}>
              #{s}
            </button>
          ))}
        </div>
      )}
    </div>
  )
}

/** Voice note in the browser (E4, P1): MediaRecorder, one button. */
function Recorder({ onDone }: { onDone: (f: File) => void }) {
  const [rec, setRec] = useState<MediaRecorder | null>(null)
  const [secs, setSecs] = useState(0)
  useEffect(() => {
    if (!rec) return
    const t = setInterval(() => setSecs((s) => s + 1), 1000)
    return () => clearInterval(t)
  }, [rec])
  if (typeof MediaRecorder === 'undefined') return null
  const start = async () => {
    try {
      const stream = await navigator.mediaDevices.getUserMedia({ audio: true })
      const type = ['audio/mp4', 'audio/webm;codecs=opus', 'audio/webm'].find((t) => MediaRecorder.isTypeSupported(t)) ?? ''
      const r = new MediaRecorder(stream, type ? { mimeType: type, audioBitsPerSecond: 64000 } : undefined)
      const chunks: Blob[] = []
      r.ondataavailable = (e) => chunks.push(e.data)
      r.onstop = () => {
        stream.getTracks().forEach((t) => t.stop())
        const mime = (r.mimeType || 'audio/webm').split(';')[0]
        const ext = mime.includes('mp4') ? 'm4a' : 'webm'
        onDone(new File(chunks, `Voice note ${new Date().toLocaleString()}.${ext}`, { type: mime }))
      }
      r.start(1000)
      setSecs(0)
      setRec(r)
    } catch {
      alert('Mimmi needs the microphone to record a voice note.')
    }
  }
  return rec ? (
    <button
      className="btn primary"
      aria-label="Stop recording"
      onClick={() => {
        rec.stop()
        setRec(null)
      }}
    >
      <Icon name="stop" /> {duration(secs * 1000)}
    </button>
  ) : (
    <button className="icon-btn" aria-label="Record a voice note" title="Record a voice note" onClick={start}>
      <Icon name="mic" />
    </button>
  )
}
