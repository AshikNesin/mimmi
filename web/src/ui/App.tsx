import { useCallback, useEffect, useRef, useState } from 'react'
import type { Keys } from '../crypto/record'
import type { Diary } from '../data/diary'
import { Session } from '../data/session'
import { DiaryContext } from './common'
import { Icon } from './Icon'
import { Main } from './Main'

type Stage =
  | { s: 'boot' }
  | { s: 'token'; error?: string }
  | { s: 'unreachable' }
  | { s: 'create'; masterKey: Uint8Array<ArrayBuffer>; recoveryKey: string }
  | { s: 'unlock'; keycheck: Uint8Array; error?: string }
  | { s: 'locked'; keys: Keys }
  | { s: 'open'; diary: Diary }

export const LOCK_MINUTES_KEY = 'mimmi.lockMinutes'

export function App() {
  const [session, setSession] = useState<Session | null>(null)
  const [stage, setStage] = useState<Stage>({ s: 'boot' })
  const [error, setError] = useState<string | null>(null)

  const start = useCallback(async (sess: Session) => {
    const token = await sess.token()
    if (!token) return setStage({ s: 'token' })
    const keys = await sess.rememberedKeys()
    if (keys) return setStage({ s: 'locked', keys })
    const r = await sess.tryToken(token)
    if (r.kind === 'existing') setStage({ s: 'unlock', keycheck: r.keycheck })
    else if (r.kind === 'fresh') setStage({ s: 'create', ...(await sess.newKey()) })
    // The saved token is still good as far as we know: offer to try again rather than ask for it.
    else if (r.offline) setStage({ s: 'unreachable' })
    else setStage({ s: 'token', error: r.message })
  }, [])

  useEffect(() => {
    if (!window.isSecureContext || !crypto.subtle) {
      setError('Mimmi needs a secure (https) address: browsers only allow its encryption there.')
      return
    }
    Session.open()
      .then((s) => {
        setSession(s)
        return start(s)
      })
      .catch(() => setError('This browser’s storage is unavailable (private window?).'))
  }, [start])

  const open = useCallback(async (diary: Diary) => {
    setStage({ s: 'open', diary })
    await diary.load()
  }, [])

  const lock = useCallback(async () => {
    if (!session) return
    const keys = await session.rememberedKeys()
    if (keys) setStage({ s: 'locked', keys })
    else {
      setStage({ s: 'boot' })
      await start(session)
    }
  }, [session, start])

  const forget = useCallback(async () => {
    await session?.forget()
    location.hash = ''
    location.reload()
  }, [session])

  useInactivityLock(stage.s === 'open', lock)

  if (error)
    return (
      <div className="center">
        <p className="error">{error}</p>
      </div>
    )
  if (!session || stage.s === 'boot') return <div className="center muted">Opening…</div>

  switch (stage.s) {
    case 'token':
      return <TokenCard error={stage.error} onSubmit={async (t) => {
        const r = await session.tryToken(t)
        if (r.kind === 'existing') setStage({ s: 'unlock', keycheck: r.keycheck })
        else if (r.kind === 'fresh') setStage({ s: 'create', ...(await session.newKey()) })
        else setStage({ s: 'token', error: r.message })
      }} />
    case 'unreachable':
      return (
        <div className="center">
          <div className="signin">
            <h1>Mimmi</h1>
            <p className="error" role="alert">
              Can’t reach your server. Is Tailscale on?
            </p>
            <div className="row">
              <button
                className="btn primary"
                autoFocus
                onClick={async () => {
                  setStage({ s: 'boot' })
                  await start(session)
                }}
              >
                Try again
              </button>
              <button
                className="btn ghost"
                onClick={async () => {
                  await session.forget()
                  setStage({ s: 'token' })
                }}
              >
                Use a different token
              </button>
            </div>
          </div>
        </div>
      )
    case 'create':
      return <CreateCard recoveryKey={stage.recoveryKey} onCreate={async (remember) => open(await session.create(stage.masterKey, remember)).then(() => undefined)} />
    case 'unlock':
      return (
        <UnlockCard
          error={stage.error}
          onBack={async () => {
            await session.forget()
            setStage({ s: 'token' })
          }}
          onSubmit={async (key, remember) => {
            const r = await session.unlock(key, stage.keycheck, remember)
            if (r === 'typo') setStage({ ...stage, error: 'There’s a typo in the key. Check each group.' })
            else if (r === 'invalid') setStage({ ...stage, error: 'That doesn’t look like a recovery key.' })
            else if (r === 'wrong') setStage({ ...stage, error: 'This key is for a different diary.' })
            else await open(r)
          }}
        />
      )
    case 'locked':
      return (
        <div className="center">
          <div className="signin" style={{ alignItems: 'center', textAlign: 'center' }}>
            <Icon name="lock" size={40} />
            <h1>Mimmi</h1>
            <p className="muted">Locked. This browser remembers your key.</p>
            <button className="btn primary" autoFocus onClick={async () => open(await session.diary(stage.keys))}>
              Unlock
            </button>
            <button className="btn ghost" onClick={forget}>
              Forget this browser
            </button>
          </div>
        </div>
      )
    case 'open':
      return (
        <DiaryContext.Provider value={stage.diary}>
          <Main session={session} onLock={lock} onForget={forget} />
        </DiaryContext.Provider>
      )
  }
}

/** P6: lock after a period with no keyboard, pointer or scroll activity. */
function useInactivityLock(active: boolean, lock: () => void) {
  const last = useRef(Date.now())
  useEffect(() => {
    if (!active) return
    last.current = Date.now()
    const bump = () => (last.current = Date.now())
    const events = ['keydown', 'pointerdown', 'pointermove', 'wheel', 'touchstart']
    events.forEach((e) => window.addEventListener(e, bump, { passive: true }))
    const t = setInterval(() => {
      const mins = Number(localStorage.getItem(LOCK_MINUTES_KEY) ?? 15)
      if (mins > 0 && Date.now() - last.current > mins * 60000) lock()
    }, 15000)
    return () => {
      events.forEach((e) => window.removeEventListener(e, bump))
      clearInterval(t)
    }
  }, [active, lock])
}

function Busy({ onSubmit, children, label, disabled, after }: { onSubmit: () => Promise<void>; children: React.ReactNode; label: string; disabled?: boolean; after?: React.ReactNode }) {
  const [busy, setBusy] = useState(false)
  return (
    <form
      className="signin"
      onSubmit={async (e) => {
        e.preventDefault()
        setBusy(true)
        try {
          await onSubmit()
        } finally {
          setBusy(false)
        }
      }}
    >
      {children}
      <div className="row">
        <button className="btn primary" disabled={busy || disabled}>
          {busy ? 'Working…' : label}
        </button>
        {after}
      </div>
    </form>
  )
}

function TokenCard({ error, onSubmit }: { error?: string; onSubmit: (t: string) => Promise<void> }) {
  const [token, setToken] = useState('')
  return (
    <div className="center">
      <Busy label="Connect" disabled={!token.trim()} onSubmit={() => onSubmit(token)}>
        <h1>Mimmi</h1>
        <p className="muted" style={{ margin: 0 }}>
          A private diary. Everything is encrypted in this browser before it’s sent to {location.host}.
        </p>
        <label className="label" htmlFor="token">
          Access token
        </label>
        <input id="token" className="field" type="password" autoComplete="current-password" value={token} onChange={(e) => setToken(e.target.value)} autoFocus />
        {error && <p className="error" role="alert" style={{ margin: 0 }}>{error}</p>}
      </Busy>
    </div>
  )
}

function CreateCard({ recoveryKey, onCreate }: { recoveryKey: string; onCreate: (remember: boolean) => Promise<void> }) {
  const [saved, setSaved] = useState(false)
  const [remember, setRemember] = useState(false)
  const [err, setErr] = useState<string | null>(null)
  const [copied, setCopied] = useState(false)
  return (
    <div className="center">
      <Busy
        label="Open my diary"
        disabled={!saved}
        onSubmit={async () => {
          try {
            await onCreate(remember)
          } catch {
            setErr('Couldn’t create the diary. Try again.')
          }
        }}
      >
        <h1>Your recovery key</h1>
        <p className="muted" style={{ margin: 0 }}>
          This key is the only way to open your diary on another device or browser. Mimmi can’t recover it for you. Store it in your password manager.
        </p>
        <div className="key" aria-label="Recovery key">{recoveryKey}</div>
        <button
          type="button"
          className="btn"
          style={{ alignSelf: 'flex-start' }}
          onClick={async () => {
            try {
              await navigator.clipboard.writeText(recoveryKey)
              setCopied(true)
              setTimeout(() => setCopied(false), 2500)
            } catch {
              setErr('Couldn’t copy. Select the key and copy it by hand.')
            }
          }}
        >
          <Icon name={copied ? 'check' : 'copy'} /> {copied ? 'Copied' : 'Copy key'}
        </button>
        <label className="row">
          <input type="checkbox" checked={saved} onChange={(e) => setSaved(e.target.checked)} /> I’ve saved it somewhere safe
        </label>
        <label className="row">
          <input type="checkbox" checked={remember} onChange={(e) => setRemember(e.target.checked)} /> Remember this browser
        </label>
        {err && <p className="error" role="alert" style={{ margin: 0 }}>{err}</p>}
      </Busy>
    </div>
  )
}

function UnlockCard({ error, onSubmit, onBack }: { error?: string; onSubmit: (key: string, remember: boolean) => Promise<void>; onBack: () => void }) {
  const [key, setKey] = useState('')
  const [remember, setRemember] = useState(false)
  return (
    <div className="center">
      <Busy
        label="Unlock"
        disabled={!key.trim()}
        onSubmit={() => onSubmit(key, remember)}
        after={
          <button type="button" className="btn ghost" onClick={onBack}>
            Use a different token
          </button>
        }
      >
        <h1>Unlock</h1>
        <p className="muted" style={{ margin: 0 }}>
          Enter your recovery key. It’s checked here, in the browser; it never leaves this computer.
        </p>
        <label className="label" htmlFor="rk">
          Recovery key
        </label>
        <textarea
          id="rk"
          className="field"
          rows={3}
          spellCheck={false}
          autoComplete="off"
          autoCapitalize="characters"
          placeholder="MIMI-XXXX-XXXX-…"
          value={key}
          onChange={(e) => setKey(e.target.value)}
          onKeyDown={(e) => {
            // The key is one value, not prose: Enter unlocks.
            if (e.key === 'Enter') {
              e.preventDefault()
              e.currentTarget.form?.requestSubmit()
            }
          }}
          autoFocus
          style={{ fontFamily: 'var(--mono)' }}
        />
        <label className="row">
          <input type="checkbox" checked={remember} onChange={(e) => setRemember(e.target.checked)} /> Remember this browser
        </label>
        {error && <p className="error" role="alert" style={{ margin: 0 }}>{error}</p>}
      </Busy>
    </div>
  )
}
