// Plain-text views of an entry's Markdown, matching the Android app's Markdown object.

const attachmentRef = /!\[[^\]]*]\(mimmi:[0-9a-f-]+\)/g

export function title(text: string): string {
  const first = text.split('\n').find((l) => l.trim() !== '')
  if (!first) return ''
  return strip(first.trimStart().replace(/^#+/, '').trim()).trim()
}

export function body(text: string): string {
  const lines = text.split('\n')
  const i = lines.findIndex((l) => l.trim() !== '')
  return i < 0 ? '' : lines.slice(i + 1).join('\n').trim()
}

export function strip(md: string): string {
  return md
    .replace(attachmentRef, '')
    .replace(/!\[([^\]]*)]\([^)]*\)/g, '$1')
    .replace(/\[([^\]]*)]\([^)]*\)/g, '$1')
    .split('\n')
    .map((line) =>
      line.replace(/^\s{0,3}(#{1,6}\s+|>\s?|[-*+]\s+\[[ xX]]\s+|[-*+]\s+|\d+[.)]\s+)/, '').replace(/^\s*(```.*|---+|\*\*\*+)\s*$/, ''),
    )
    .join('\n')
    .replace(/(\*\*|__|~~|`)/g, '')
    .replace(/(?<![\w*])[*_](?=\S)([^*_\n]+?)(?<=\S)[*_](?![\w*])/g, '$1')
    .replace(/\\([\\`*_{}[\]()#+\-.!>~|])/g, '$1')
}

export function preview(text: string, max = 200): string {
  return strip(body(text))
    .split('\n')
    .map((l) => l.trim())
    .filter(Boolean)
    .join(' ')
    .slice(0, max)
}

export function inlineRefs(text: string): string[] {
  return [...text.matchAll(/!\[[^\]]*]\(mimmi:([0-9a-f-]+)\)/g)].map((m) => m[1])
}
