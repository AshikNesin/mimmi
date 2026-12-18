// I7: the whole diary, decrypted, as a zip of Markdown files plus media.
import { BlobWriter, configure, TextReader, ZipWriter, BlobReader } from '@zip.js/zip.js'
import { decryptBlob } from '../crypto/blob'
import { fromB64 } from '../crypto/bytes'
import type { Diary } from '../data/diary'
import { entryDate, type Attachment, type Entry } from '../data/model'
import { title } from '../data/text'

configure({ useWebWorkers: false })

function ext(a: Attachment): string {
  const fromName = /\.([a-z0-9]{1,5})$/i.exec(a.name)?.[1]
  if (fromName) return fromName.toLowerCase()
  return { 'image/jpeg': 'jpg', 'image/png': 'png', 'image/heic': 'heic', 'video/mp4': 'mp4', 'video/quicktime': 'mov', 'audio/mp4': 'm4a', 'audio/webm': 'webm' }[a.mime] ?? 'bin'
}

function slug(s: string): string {
  return (
    s
      .toLowerCase()
      .normalize('NFKD')
      .replace(/[^\w\s-]/g, '')
      .trim()
      .replace(/\s+/g, '-')
      .slice(0, 50) || 'entry'
  )
}

const yamlStr = (s: string) => JSON.stringify(s)

export function entryMarkdown(diary: Diary, e: Entry, mediaPath: (a: Attachment) => string): string {
  const j = diary.journalOf(e)
  const front = [
    '---',
    `id: ${e.id}`,
    `date: ${e.created_at}`,
    `timezone: ${yamlStr(e.tz)}`,
    `journal: ${yamlStr(j?.name ?? '')}`,
    `tags: [${e.tags.map(yamlStr).join(', ')}]`,
    ...(e.place ? [`place: ${yamlStr(e.place)}`] : []),
    '---',
    '',
  ].join('\n')
  let text = e.text.replace(/!\[([^\]]*)]\(mimmi:([0-9a-f-]+)\)/g, (whole, alt, id) => {
    const a = e.attachments.find((x) => x.blob === id)
    return a ? `![${alt}](${mediaPath(a)})` : whole
  })
  const inline = new Set([...e.text.matchAll(/\(mimmi:([0-9a-f-]+)\)/g)].map((m) => m[1]))
  const top = e.attachments.filter((a) => !inline.has(a.blob)).map((a) => `![${a.name}](${mediaPath(a)})`)
  if (top.length) text = top.join('\n') + '\n\n' + text
  return front + text + (text.endsWith('\n') ? '' : '\n')
}

export async function exportDiary(diary: Diary, progress: (s: string) => void): Promise<void> {
  const zip = new ZipWriter(new BlobWriter('application/zip'), { level: 0 })
  const entries = diary.list(null).reverse()
  const used = new Set<string>()
  let n = 0
  for (const e of entries) {
    const d = entryDate(e)
    let base = `${d.y}/${d.key}-${slug(title(e.text))}`
    while (used.has(base)) base += '-'
    used.add(base)
    const mediaPath = (a: Attachment) => `media/${a.blob}.${ext(a)}`
    await zip.add(`${base}.md`, new TextReader(entryMarkdown(diary, e, (a) => `../${mediaPath(a)}`)))
    for (const a of e.attachments) {
      progress(`Exporting entry ${n + 1} of ${entries.length}: ${a.name || a.kind}…`)
      try {
        const enc = await diary.api.getBlob(a.blob)
        const plain = await decryptBlob(fromB64(a.key), a.blob, enc)
        await zip.add(mediaPath(a), new BlobReader(plain))
      } catch {
        await zip.add(`${mediaPath(a)}.missing.txt`, new TextReader(`Could not download ${a.name} (${a.blob}).\n`))
      }
    }
    n++
    if (n % 50 === 0) progress(`Exporting entry ${n} of ${entries.length}…`)
  }
  progress('Writing the zip…')
  const blob = await zip.close()
  const url = URL.createObjectURL(blob)
  const link = document.createElement('a')
  link.href = url
  link.download = `mimmi-export-${new Date().toISOString().slice(0, 10)}.zip`
  link.click()
  setTimeout(() => URL.revokeObjectURL(url), 60000)
}
