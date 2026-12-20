// The formatting toolbar's operations on Markdown source (DESIGN.md §8.2). Same rules as the Android app's
// MarkdownEdit; pure functions over text and a selection.

export interface Edit {
  text: string
  start: number
  end: number
}

export type LineStyle = 'bullet' | 'numbered' | 'checklist' | 'quote'
const MARKERS: Record<LineStyle, string> = { bullet: '- ', numbered: '1. ', checklist: '- [ ] ', quote: '> ' }

const listMarker = /^(\s*)([-*+] \[[ xX]] |[-*+] |\d+[.)] |> )/
const headingMarker = /^(#{1,6}) /

export function toggleInline(e: Edit, marker: string): Edit {
  const { start: s, end: t, text } = e
  const m = marker.length
  if (s >= m && t + m <= text.length && text.slice(s - m, s) === marker && text.slice(t, t + m) === marker) {
    return { text: text.slice(0, s - m) + text.slice(s, t) + text.slice(t + m), start: s - m, end: t - m }
  }
  const sel = text.slice(s, t)
  if (sel.length >= 2 * m && sel.startsWith(marker) && sel.endsWith(marker)) {
    const inner = sel.slice(m, sel.length - m)
    return { text: text.slice(0, s) + inner + text.slice(t), start: s, end: s + inner.length }
  }
  const lead = sel.length - sel.trimStart().length
  const trail = sel.length - sel.trimEnd().length
  const core = sel.trim()
  const replaced = core ? sel.slice(0, lead) + marker + core + marker + sel.slice(sel.length - trail) : marker + marker
  const cs = s + (core ? lead : 0) + m
  return { text: text.slice(0, s) + replaced + text.slice(t), start: cs, end: cs + core.length }
}

function lineBounds(text: string, start: number, end: number): [number, number] {
  const a = start === 0 ? 0 : text.lastIndexOf('\n', start - 1) + 1
  const bi = text.indexOf('\n', end)
  return [a, bi < 0 ? text.length : bi]
}

function mapLines(e: Edit, f: (line: string) => string): Edit {
  const [a, b] = lineBounds(e.text, e.start, e.end)
  const lines = e.text.slice(a, b).split('\n')
  const out = lines.map(f).join('\n')
  const text = e.text.slice(0, a) + out + e.text.slice(b)
  if (lines.length === 1) {
    const shift = out.length - lines[0].length
    return { text, start: Math.max(a, e.start + shift), end: Math.max(a, e.end + shift) }
  }
  return { text, start: a, end: a + out.length }
}

export function cycleHeading(e: Edit): Edit {
  return mapLines(e, (line) => {
    const m = headingMarker.exec(line)
    const level = m ? m[1].length : 0
    const rest = m ? line.slice(m[0].length) : line
    return level === 0 ? `# ${rest}` : level === 1 ? `## ${rest}` : level === 2 ? `### ${rest}` : rest
  })
}

function hasStyle(line: string, style: LineStyle): boolean {
  const m = listMarker.exec(line)?.[2]
  if (!m) return false
  if (style === 'checklist') return m.includes('[')
  if (style === 'bullet') return !m.includes('[') && /^[-*+]/.test(m)
  if (style === 'numbered') return /^\d/.test(m)
  return m.startsWith('>')
}

export function toggleLine(e: Edit, style: LineStyle): Edit {
  const [a, b] = lineBounds(e.text, e.start, e.end)
  const allHave = e.text.slice(a, b).split('\n').every((l) => hasStyle(l, style))
  let n = 0
  return mapLines(e, (line) => {
    const m = listMarker.exec(line)
    const indent = m ? m[1] : (/^ */.exec(line)?.[0] ?? '')
    const bare = m ? line.slice(m[0].length) : line.trimStart()
    if (allHave) return indent + bare
    n++
    return indent + (style === 'numbered' ? `${n}. ` : MARKERS[style]) + bare
  })
}

export function link(e: Edit): Edit {
  const sel = e.text.slice(e.start, e.end) || 'link'
  const url = 'https://'
  const text = e.text.slice(0, e.start) + `[${sel}](${url})` + e.text.slice(e.end)
  const us = e.start + sel.length + 3
  return { text, start: us, end: us + url.length }
}

export function insertBlock(e: Edit, snippet: string): Edit {
  const before = e.text.slice(0, e.start)
  const after = e.text.slice(e.end)
  const pre = before === '' || before.endsWith('\n') ? '' : '\n'
  const post = after.startsWith('\n') ? '' : '\n'
  const c = before.length + pre.length + snippet.length + post.length
  return { text: before + pre + snippet + post + after, start: c, end: c }
}

/** Enter continues a list; Enter on an empty item ends it. Null when the change was not that. */
export function continueList(old: string, e: Edit): Edit | null {
  const { text, start } = e
  if (start !== e.end || text.length !== old.length + 1 || start === 0 || text[start - 1] !== '\n') return null
  if (old !== text.slice(0, start - 1) + text.slice(start)) return null
  const lineStart = text.lastIndexOf('\n', start - 2) + 1
  const prev = text.slice(lineStart, start - 1)
  const m = listMarker.exec(prev)
  if (!m) return null
  const [whole, indent, marker] = m
  if (prev.slice(whole.length).trim() === '') {
    // Ends the list. After another item, a blank line is left between the list and what is typed next:
    // without it Markdown reads the next line as more of the last item.
    const before = text.slice(0, lineStart)
    const above = before.slice(before.lastIndexOf('\n', before.length - 2) + 1, Math.max(0, before.length - 1))
    const gap = listMarker.test(above) ? '\n' : ''
    const at = lineStart + gap.length
    return { text: before + gap + text.slice(start), start: at, end: at }
  }
  let next = marker
  if (marker.includes('[')) next = marker[0] + ' [ ] '
  else if (/^\d/.test(marker)) {
    const digits = /^\d+/.exec(marker)![0]
    next = `${Number(digits) + 1}${marker[digits.length]} `
  }
  const ins = indent + next
  return { text: text.slice(0, start) + ins + text.slice(start), start: start + ins.length, end: start + ins.length }
}

/** Ticks or unticks the index-th checklist box in document order (W3). */
export function toggleCheckbox(text: string, index: number): string {
  let n = -1
  let inFence = false
  const box = /^(\s*(?:>\s*)*[-*+] \[)([ xX])(])/
  return text
    .split('\n')
    .map((line) => {
      const t = line.trimStart()
      if (t.startsWith('```') || t.startsWith('~~~')) inFence = !inFence
      if (inFence) return line
      const m = box.exec(line)
      if (!m) return line
      n++
      if (n !== index) return line
      return m[1] + (m[2] === ' ' ? 'x' : ' ') + m[3] + line.slice(m[0].length)
    })
    .join('\n')
}
