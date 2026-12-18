import { useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react'
import { addMedia, kindOf } from '../data/media'
import { blobIds, isoLocal, localTz, newId, normalizeTag, type Attachment, type Entry } from '../data/model'
import { draftFromPrompt } from '../data/prompts'
import { bytes, Confirm, duration, Thumb, useDiary } from './common'
import * as ed from './editing'
import { Icon, type IconName } from './Icon'
import type { Selection } from './Main'
import { render } from './markdown'
import { go } from './route'

interface Draft {
  for: string // 'new' or an entry id
  entry: Entry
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
  const [confirm, setConfirm] = useState(false)
  const [drag, setDrag] = useState(false)
  const area = useRef<HTMLTextAreaElement>(null)
  const pendingSel = useRef<[number, number] | null>(null)
  const added = useRef(new Set<string>())
  const initial = useRef<string>('')

  // Start: a saved draft for this slot, else the entry, a template, a prompt or a blank page.
  useEffect(() => {
    let live = true
    ;(async () => {
      const d = await diary.loadDraft<Draft>()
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
      initial.current = JSON.stringify(original ?? null)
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
    const t = setTimeout(() => void diary.saveDraft({ for: slot, entry } satisfies Draft), 400)
    return () => clearTimeout(t)
  }, [diary, entry, slot])

  useLayoutEffect(() => {
    if (pendingSel.current && area.current) {
      area.current.focus()
      area.current.setSelectionRange(...pendingSel.current)
      pendingSel.current = null
    }
  })

  const tagSuggestions = useMemo(() => diary.tagCounts(null).map(([t]) => t), [diary, diary.version]) // eslint-disable-line react-hooks/exhaustive-deps

  if (!entry) return <div className="page muted">Opening…</div>

  const set = (patch: Partial<Entry>) => setEntry({ ...entry, ...patch })
  const changed = JSON.stringify(original ?? null) !== JSON.stringify(entry) && (!!original || entry.text.trim() !== '' || entry.attachments.length > 0)

  const apply = (f: (e: ed.Edit) => ed.Edit) => {
    const ta = area.current!
    const r = f({ text: entry.text, start: ta.selectionStart, end: ta.selectionEnd })
    pendingSel.current = [r.start, r.end]
    set({ text: r.text })
  }

  const done = async () => {
    if (busy) return
    const empty = entry.text.trim() === '' && entry.attachments.length === 0
    if (empty) {
      if (original) setConfirm(true)
      else await discard()
      return
    }
    const saved: Entry = { ...entry, tags: [...new Set(entry.tags.map(normalizeTag).filter(Boolean))], edited_at: isoLocal(new Date()) }
    // Drop files of attachments removed while editing that nothing else uses.
    const keep = new Set(blobIds(saved))
    for (const b of added.current) if (!keep.has(b)) await diary.dropOutbox(b)
    await diary.save(saved)
    await diary.clearDraft()
    go({ view: 'journal', entry: saved.id }, true)
  }

  const discard = async () => {
    for (const b of added.current) await diary.dropOutbox(b)
    await diary.clearDraft()
    if (history.length > 1) history.back()
    else go({ view: 'journal' }, true)
  }

  const close = () => (changed ? setConfirm(true) : discard())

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
    setEntry((cur) => (cur ? { ...cur, attachments: [...cur.attachments, ...atts] } : cur))
  }

  const onKeyDown = (e: React.KeyboardEvent) => {
    const mod = e.ctrlKey || e.metaKey
    if (mod && e.key === 'Enter') {
      e.preventDefault()
      void done()
    } else if (mod && e.key.toLowerCase() === 'b') {
      e.preventDefault()
      apply((x) => ed.toggleInline(x, '**'))
    } else if (mod && e.key.toLowerCase() === 'i') {
      e.preventDefault()
      apply((x) => ed.toggleInline(x, '_'))
    } else if (mod && e.key.toLowerCase() === 'k') {
      e.preventDefault()
      e.stopPropagation()
      apply(ed.link)
    } else if (e.key === 'Escape') {
      e.preventDefault()
      close()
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
        <label className="grow row dateline" style={{ gap: 4 }}>
          <span className="sr-only">Date and time</span>
          <input className="field" style={{ width: 'auto', border: 0, padding: 4, textTransform: 'none' }} type="datetime-local" value={toInput(entry.created_at)} onChange={(e) => set({ created_at: fromInput(e.target.value, entry.created_at), tz: localTz() })} />
        </label>
        <button className={`btn ghost${preview ? ' on' : ''}`} aria-pressed={preview} onClick={() => setPreview(!preview)}>
          <Icon name="eye" /> Preview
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
          <div className="prose" dangerouslySetInnerHTML={{ __html: render(entry.text) || '<p class="muted">Nothing to preview.</p>' }} />
        ) : (
          <textarea
            ref={area}
            className="text"
            aria-label="Entry text. The first line is the title."
            placeholder="Start writing… The first line is the title."
            value={entry.text}
            onKeyDown={onKeyDown}
            onChange={(e) => {
              const next: ed.Edit = { text: e.target.value, start: e.target.selectionStart, end: e.target.selectionEnd }
              const cont = ed.continueList(entry.text, next)
              if (cont) pendingSel.current = [cont.start, cont.end]
              set({ text: (cont ?? next).text })
            }}
            onInput={(e) => {
              const t = e.currentTarget
              t.style.height = 'auto'
              t.style.height = `${Math.max(t.scrollHeight, window.innerHeight * 0.5)}px`
            }}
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
      {confirm && (
        <Confirm
          title={entry.text.trim() === '' && original ? 'Delete this entry?' : 'Discard this entry?'}
          text={entry.text.trim() === '' && original ? 'The text is empty. Delete the entry from all your devices?' : 'What you’ve written here will be lost.'}
          action={entry.text.trim() === '' && original ? 'Delete' : 'Discard'}
          onClose={() => setConfirm(false)}
          onConfirm={async () => {
            if (entry.text.trim() === '' && original && entry.attachments.length === 0) {
              await diary.remove(original.id)
              await diary.clearDraft()
              go({ view: 'journal' }, true)
            } else await discard()
          }}
        />
      )}
    </div>
  )
}

function TagInput({ tags, suggestions, onChange }: { tags: string[]; suggestions: string[]; onChange: (t: string[]) => void }) {
  const [v, setV] = useState('')
  const add = (raw: string) => {
    const t = normalizeTag(raw)
    if (t && !tags.includes(t)) onChange([...tags, t])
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
            if (e.key === 'Enter') {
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
