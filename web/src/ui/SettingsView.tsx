import { useEffect, useState } from 'react'
import type { Session } from '../data/session'
import { LOCK_MINUTES_KEY } from './App'
import { Confirm, relative, useDiary } from './common'
import { Icon } from './Icon'
import { go } from './route'

export function SettingsView({ session, onLock, onForget }: { session: Session; onLock: () => void; onForget: () => void }) {
  const diary = useDiary()
  const s = diary.status
  const [remember, setRemember] = useState<boolean | null>(null)
  const [mins, setMins] = useState(() => localStorage.getItem(LOCK_MINUTES_KEY) ?? '15')
  const [forget, setForget] = useState(false)
  const [exporting, setExporting] = useState<string | null>(null)
  useEffect(() => {
    session.rememberedKeys().then((k) => setRemember(!!k))
  }, [session])

  const exportAll = async () => {
    setExporting('Preparing…')
    try {
      const { exportDiary } = await import('../import/export')
      await exportDiary(diary, setExporting)
      setExporting(null)
    } catch {
      setExporting('Export failed. Check the connection and try again.')
    }
  }

  return (
    <div className="page settings">
      <h1 style={{ paddingLeft: 32 }}>Settings</h1>
      <section>
        <div className="label">Server</div>
        <div className="item">
          <span className="grow">Address</span>
          <span className="muted">{location.host}</span>
        </div>
        <div className="item">
          <span className="grow">
            {s.lastSyncAt ? `Last synced ${relative(s.lastSyncAt)}` : 'Not synced yet'}
            {s.pending > 0 && <span className="muted"> · {s.pending} waiting to upload</span>}
            {s.error && <span className="error"> · {s.error === 'offline' ? 'can’t reach the server' : s.error === 'unauthorized' ? 'token rejected' : 'server error'}</span>}
          </span>
          <button className="btn" onClick={() => diary.sync()} disabled={s.running}>
            <Icon name="sync" /> {s.running ? 'Syncing…' : 'Sync now'}
          </button>
        </div>
        {[...diary.uploads.values()].map((u) => (
          <div className="item" key={u.id}>
            <span className="grow status">Uploading a file…</span>
            <div className="progress" style={{ width: 160 }}>
              <div style={{ width: `${(100 * u.sent) / (u.total || 1)}%` }} />
            </div>
          </div>
        ))}
      </section>
      <section>
        <div className="label">Privacy</div>
        <p className="muted" style={{ fontSize: 14 }}>
          Entries, photos and voice notes are encrypted in this browser. The server only ever stores ciphertext. Your recovery key is shown on Android in Settings › Recovery key.
        </p>
        <label className="item">
          <span className="grow">
            Remember this browser
            <br />
            <span className="status">Keeps the key on this computer, unreadable even to the page. Lock still hides the diary.</span>
          </span>
          <input
            type="checkbox"
            checked={!!remember}
            disabled={remember === null}
            onChange={async (e) => {
              await session.setRemember(e.target.checked ? diary.keys : null)
              setRemember(e.target.checked)
            }}
          />
        </label>
        <label className="item">
          <span className="grow">Lock after inactivity</span>
          <select
            className="field"
            style={{ width: 'auto' }}
            value={mins}
            onChange={(e) => {
              setMins(e.target.value)
              localStorage.setItem(LOCK_MINUTES_KEY, e.target.value)
            }}
          >
            <option value="5">5 minutes</option>
            <option value="15">15 minutes</option>
            <option value="60">1 hour</option>
            <option value="0">Never</option>
          </select>
        </label>
        <div className="item">
          <span className="grow">Lock now</span>
          <button className="btn" onClick={onLock}>
            <Icon name="lock" /> Lock
          </button>
        </div>
      </section>
      <section>
        <div className="label">Writing</div>
        <div className="item">
          <span className="grow">Templates</span>
          <button className="btn" onClick={() => go({ view: 'templates' })}>
            Open
          </button>
        </div>
        <div className="item">
          <span className="grow">Import from Day One</span>
          <button className="btn" onClick={() => go({ view: 'import' })}>
            <Icon name="upload" /> Import
          </button>
        </div>
        <div className="item">
          <span className="grow">
            Export everything
            <br />
            <span className="status">A zip of Markdown files and media, decrypted. Keep it somewhere safe.</span>
            {exporting && (
              <>
                <br />
                <span className="status" role="status">
                  {exporting}
                </span>
              </>
            )}
          </span>
          <button className="btn" onClick={exportAll} disabled={!!exporting && !exporting.startsWith('Export failed')}>
            <Icon name="download" /> Export
          </button>
        </div>
      </section>
      <section>
        <div className="item">
          <span className="grow">
            <span className="error">Forget this browser</span>
            <br />
            <span className="status">Removes the token, the key and everything cached here. Your server keeps the diary.</span>
          </span>
          <button className="btn danger" onClick={() => setForget(true)}>
            Forget
          </button>
        </div>
      </section>
      {forget && (
        <Confirm
          title="Forget this browser?"
          text={s.pending ? `${s.pending} changes haven’t reached the server yet and will be lost. You’ll need the token and recovery key to sign in again.` : 'You’ll need the token and recovery key to sign in again.'}
          action="Forget"
          onClose={() => setForget(false)}
          onConfirm={onForget}
        />
      )}
    </div>
  )
}
