import { useRef, useState } from 'react'
import { bytes, useDiary } from '../ui/common'
import { Icon } from '../ui/Icon'
import { download } from '../ui/MediaBlock'
import { openExport, reportText, runImport, type Opened, type Result } from './run'

type Stage = { s: 'pick'; error?: string } | { s: 'reading' } | { s: 'summary'; opened: Opened } | { s: 'running'; done: number; total: number } | { s: 'done'; results: Result[]; cancelled: boolean }

export default function ImportView() {
  const diary = useDiary()
  const [stage, setStage] = useState<Stage>({ s: 'pick' })
  const [overwrite, setOverwrite] = useState(false)
  const [drag, setDrag] = useState(false)
  const [log, setLog] = useState<Result[]>([])
  const abort = useRef<AbortController | null>(null)

  const pick = async (f: File | undefined) => {
    if (!f) return
    setStage({ s: 'reading' })
    try {
      const opened = await openExport(diary, f)
      if (!opened.journals.length) return setStage({ s: 'pick', error: 'No Day One journals found. Choose the .zip from Day One’s “Export › JSON”.' })
      setStage({ s: 'summary', opened })
    } catch {
      setStage({ s: 'pick', error: 'That file isn’t a readable zip.' })
    }
  }

  const start = async (opened: Opened) => {
    abort.current = new AbortController()
    setLog([])
    setStage({ s: 'running', done: 0, total: opened.summary.entries })
    const results = await runImport(diary, opened, {
      overwrite,
      signal: abort.current.signal,
      onProgress: (done, total, r) => {
        setStage({ s: 'running', done, total })
        if (r && (r.status !== 'imported' || r.problems.length)) setLog((l) => [...l, r])
      },
    })
    await opened.close()
    setStage({ s: 'done', results, cancelled: abort.current.signal.aborted })
  }

  return (
    <div className="page settings">
      <h1 style={{ paddingLeft: 32 }}>Import from Day One</h1>
      {stage.s === 'pick' && (
        <>
          <p className="muted">In Day One choose Settings › Import/Export › Export › JSON, then drop the .zip here. It’s read and encrypted in this browser; nothing is sent unencrypted.</p>
          <label
            className={`dropzone${drag ? ' drop' : ''}`}
            style={{ display: 'block', cursor: 'pointer' }}
            onDragOver={(e) => {
              e.preventDefault()
              setDrag(true)
            }}
            onDragLeave={() => setDrag(false)}
            onDrop={(e) => {
              e.preventDefault()
              setDrag(false)
              void pick(e.dataTransfer.files[0])
            }}
          >
            <Icon name="upload" size={32} />
            <p>Drop your Day One export (.zip) here, or click to choose it.</p>
            <input type="file" accept=".zip,application/zip" className="sr-only" onChange={(e) => pick(e.target.files?.[0])} />
          </label>
          {stage.error && (
            <p className="error" role="alert">
              {stage.error}
            </p>
          )}
        </>
      )}
      {stage.s === 'reading' && <p className="muted">Reading the export…</p>}
      {stage.s === 'summary' && (
        <>
          <section>
            <div className="label">This export holds</div>
            {stage.opened.summary.journals.map((j) => (
              <div className="item" key={j.name}>
                <span className="grow">{j.name}</span>
                <span className="muted">{j.entries} entries</span>
              </div>
            ))}
            <div className="item">
              <span className="grow">Media</span>
              <span className="muted">
                {stage.opened.summary.photos} photos · {stage.opened.summary.videos} videos · {stage.opened.summary.audios} audio · {bytes(stage.opened.summary.bytes)}
              </span>
            </div>
            <div className="item">
              <span className="grow">Already in Mimmi</span>
              <span className="muted">{stage.opened.summary.existing} entries</span>
            </div>
          </section>
          <label className="row" style={{ marginBottom: 16 }}>
            <input type="checkbox" checked={overwrite} onChange={(e) => setOverwrite(e.target.checked)} /> Overwrite entries already imported (otherwise they’re skipped)
          </label>
          <div className="row">
            <button className="btn primary" onClick={() => start(stage.opened)}>
              Import {stage.opened.summary.entries} entries
            </button>
            <button className="btn ghost" onClick={() => setStage({ s: 'pick' })}>
              Cancel
            </button>
          </div>
        </>
      )}
      {stage.s === 'running' && (
        <section>
          <p role="status">
            Importing {stage.done} of {stage.total}… Keep this tab open.
          </p>
          <div className="progress">
            <div style={{ width: `${(100 * stage.done) / (stage.total || 1)}%` }} />
          </div>
          <button className="btn" style={{ marginTop: 16 }} onClick={() => abort.current?.abort()}>
            Stop
          </button>
        </section>
      )}
      {stage.s === 'done' && <Done results={stage.results} cancelled={stage.cancelled} onAgain={() => setStage({ s: 'pick' })} />}
      {(stage.s === 'running' || stage.s === 'done') && log.length > 0 && stage.s === 'running' && <Report results={log} />}
    </div>
  )
}

function Done({ results, cancelled, onAgain }: { results: Result[]; cancelled: boolean; onAgain: () => void }) {
  const c = (s: Result['status']) => results.filter((r) => r.status === s).length
  const issues = results.filter((r) => r.status !== 'imported' || r.problems.length)
  return (
    <section>
      <p role="status" id="import-result">
        {cancelled ? 'Stopped. ' : 'Done. '}Imported {c('imported')}, skipped {c('skipped')}, failed {c('failed')}.{cancelled && ' Start again any time: finished entries are skipped.'}
      </p>
      <div className="row">
        <button className="btn" onClick={onAgain}>
          <Icon name="upload" /> Import another file
        </button>
        <button className="btn" onClick={() => download(URL.createObjectURL(new Blob([reportText(results)], { type: 'text/plain' })), 'mimmi-import-report.txt')}>
          <Icon name="download" /> Save report
        </button>
      </div>
      {issues.length > 0 && <Report results={issues} />}
    </section>
  )
}

function Report({ results }: { results: Result[] }) {
  return (
    <table className="report" style={{ marginTop: 16 }}>
      <thead>
        <tr>
          <th>Entry</th>
          <th>Result</th>
          <th>Notes</th>
        </tr>
      </thead>
      <tbody>
        {results.slice(0, 500).map((r, i) => (
          <tr key={i}>
            <td>
              {r.date.slice(0, 10)} {r.title}
            </td>
            <td>{r.status}</td>
            <td>{r.problems.join('; ')}</td>
          </tr>
        ))}
      </tbody>
    </table>
  )
}
