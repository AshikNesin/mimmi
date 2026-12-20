import { useEffect, useState } from 'react'
import { createPortal } from 'react-dom'
import { HttpError } from '../data/api'
import type { Attachment } from '../data/model'
import { bytes, duration, Thumb, useDiary, useEscape } from './common'
import { Icon } from './Icon'

const INLINE_LIMIT = 500 * 1024 * 1024

type Load = { s: 'idle' } | { s: 'loading'; got: number; total: number } | { s: 'ready'; url: string } | { s: 'missing' } | { s: 'failed' }

function useMedia(a: Attachment, auto: boolean, original = false) {
  const diary = useDiary()
  const [st, setSt] = useState<Load>({ s: 'idle' })
  const start = () => {
    setSt({ s: 'loading', got: 0, total: a.bytes })
    diary
      .mediaUrl(a, (got, total) => setSt({ s: 'loading', got, total: total || a.bytes }), original)
      .then((url) => setSt(url ? { s: 'ready', url } : { s: 'failed' }))
      .catch((e) => setSt(e instanceof HttpError && e.status === 404 ? { s: 'missing' } : { s: 'failed' }))
  }
  useEffect(() => {
    if (auto) start()
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [a.blob, auto])
  return [st, start] as const
}

function Progress({ got, total }: { got: number; total: number }) {
  return (
    <div className="pending-media" role="status">
      <span className="grow">
        Decrypting… {bytes(got)}
        {total ? ` of ${bytes(total)}` : ''}
      </span>
      <div className="progress" style={{ width: 120 }}>
        <div style={{ width: `${total ? (100 * got) / total : 0}%` }} />
      </div>
    </div>
  )
}

function Notice({ st, retry }: { st: Load; retry: () => void }) {
  if (st.s === 'missing') return <div className="pending-media">Media still uploading from another device.</div>
  return (
    <div className="pending-media">
      <span className="grow">Couldn’t load this file.</span>
      <button className="btn" onClick={retry}>
        Try again
      </button>
    </div>
  )
}

export function download(url: string, name: string) {
  const a = document.createElement('a')
  a.href = url
  a.download = name || 'download'
  a.click()
}

/** The box a photo or poster takes: full width, but never taller than most of the window, and the same before and after it loads. */
function frame(a: Attachment): React.CSSProperties | undefined {
  return a.width && a.height ? { aspectRatio: `${a.width} / ${a.height}`, width: `min(100%, 72vh * ${a.width / a.height})` } : undefined
}

function Photo({ a }: { a: Attachment }) {
  const [st, retry] = useMedia(a, true)
  const [zoom, setZoom] = useState(false)
  const diary = useDiary()
  useEscape(() => setZoom(false), zoom)
  if (st.s === 'missing' || st.s === 'failed') return a.thumb ? <Thumb a={a} className="photo" style={frame(a)} /> : <Notice st={st} retry={retry} />
  if (st.s !== 'ready') return a.thumb ? <Thumb a={a} className="photo" style={frame(a)} /> : <Progress got={st.s === 'loading' ? st.got : 0} total={a.bytes} />
  return (
    <>
      <img className="photo zoomable" src={st.url} alt={a.name} onClick={() => setZoom(true)} style={frame(a)} />
      {zoom &&
        createPortal(
          <div className="lightbox" role="dialog" aria-label={a.name} onClick={() => setZoom(false)}>
            <img src={st.url} alt={a.name} />
            <div className="row" style={{ position: 'absolute', top: 12, right: 12 }}>
              <button
                className="icon-btn"
                style={{ color: '#fff' }}
                aria-label="Download original"
                onClick={async (e) => {
                  e.stopPropagation()
                  const u = await diary.mediaUrl(a, undefined, true)
                  if (u) download(u, a.name)
                }}
              >
                <Icon name="download" />
              </button>
              <button className="icon-btn" style={{ color: '#fff', position: 'static' }} aria-label="Close" autoFocus>
                <Icon name="close" />
              </button>
            </div>
          </div>,
          document.body,
        )}
    </>
  )
}

function Video({ a }: { a: Attachment }) {
  const [st, start] = useMedia(a, false)
  const [unplayable, setUnplayable] = useState(false)
  const big = a.bytes > INLINE_LIMIT
  if (st.s === 'ready' && !unplayable)
    return <video className="player" src={st.url} controls autoPlay playsInline onError={() => setUnplayable(true)} />
  if (st.s === 'loading') return <Progress got={st.got} total={st.total} />
  if (st.s === 'missing' || st.s === 'failed') return <Notice st={st} retry={start} />
  return (
    <div className="poster" style={frame(a)}>
      {a.thumb ? <Thumb a={a} className="photo" style={{ width: '100%' }} /> : <div className="pending-media">{a.name}</div>}
      <div className="row" style={{ position: 'absolute', left: 12, bottom: 12 }}>
        {!big && !unplayable && (
          <button className="play" aria-label="Play video" onClick={start}>
            <Icon name="play" />
          </button>
        )}
        {(big || unplayable) && st.s === 'ready' ? (
          <button className="btn" onClick={() => download(st.url, a.name)}>
            <Icon name="download" /> Download decrypted
          </button>
        ) : (
          (big || unplayable) && (
            <button className="btn" onClick={start}>
              <Icon name="download" /> Download decrypted ({bytes(a.bytes)})
            </button>
          )
        )}
        {a.duration_ms > 0 && <span className="chip">{duration(a.duration_ms)}</span>}
      </div>
    </div>
  )
}

function Voice({ a }: { a: Attachment }) {
  const [st, start] = useMedia(a, false)
  if (st.s === 'missing' || st.s === 'failed') return <Notice st={st} retry={start} />
  return (
    <div className="voice">
      {st.s === 'ready' ? (
        <audio src={st.url} controls autoPlay />
      ) : (
        <>
          <button className="play" aria-label="Play voice note" onClick={start} disabled={st.s === 'loading'}>
            <Icon name="play" />
          </button>
          <span className="grow">Voice note</span>
          <span className="muted">{st.s === 'loading' ? `${Math.round((100 * st.got) / (st.total || 1))}%` : duration(a.duration_ms)}</span>
        </>
      )}
    </div>
  )
}

export function MediaBlock({ a }: { a: Attachment }) {
  if (a.kind === 'video') return <Video a={a} />
  if (a.kind === 'voice') return <Voice a={a} />
  return <Photo a={a} />
}
