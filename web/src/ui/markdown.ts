// Markdown rendering (DESIGN.md §8.1): CommonMark plus strikethrough and checklists, raw HTML off.
// Images are only attachment references (`mimmi:<blob id>`); any other image renders as a plain link.
import MarkdownIt from 'markdown-it'

const md = new MarkdownIt('commonmark', { html: false, linkify: false, typographer: false }).enable('strikethrough')

// Checklists: a list item whose text starts with "[ ] " or "[x] " gets a numbered checkbox.
md.core.ruler.push('checklist', (state) => {
  let n = 0
  const t = state.tokens
  for (let i = 2; i < t.length; i++) {
    if (t[i].type !== 'inline' || t[i - 1].type !== 'paragraph_open' || t[i - 2].type !== 'list_item_open') continue
    const m = /^\[([ xX])] /.exec(t[i].content)
    if (!m || !t[i].children?.length || t[i].children![0].type !== 'text') continue
    const first = t[i].children![0]
    first.content = first.content.replace(/^\[[ xX]] /, '')
    const box = new state.Token('html_inline', '', 0)
    const checked = m[1] !== ' '
    box.content = `<button type="button" class="box${checked ? ' on' : ''}" role="checkbox" aria-checked="${checked}" data-box="${n++}"></button>`
    t[i].children!.unshift(box)
    t[i - 2].attrJoin('class', 'task')
  }
})

md.renderer.rules.image = (tokens, idx) => {
  const tok = tokens[idx]
  const src = String(tok.attrGet('src') ?? '')
  const m = /^mimmi:([0-9a-f-]+)$/.exec(src)
  if (m) return `<span class="att" data-blob="${m[1]}"></span>`
  const alt = md.utils.escapeHtml(tok.content || src)
  return md.validateLink(src) ? `<a href="${md.utils.escapeHtml(src)}" target="_blank" rel="noopener noreferrer">${alt}</a>` : alt
}

const defaultLinkOpen = md.renderer.rules.link_open ?? ((tokens, idx, options, _env, self) => self.renderToken(tokens, idx, options))
md.renderer.rules.link_open = (tokens, idx, options, env, self) => {
  tokens[idx].attrSet('target', '_blank')
  tokens[idx].attrSet('rel', 'noopener noreferrer')
  return defaultLinkOpen(tokens, idx, options, env, self)
}

/** The rendered body. Only our own checklist button is injected as HTML; user HTML is escaped. */
export function render(text: string): string {
  return md.render(text)
}

/** The body without its title line, for the reading view (the title is shown separately). */
export function withoutTitle(text: string): string {
  const lines = text.split('\n')
  const i = lines.findIndex((l) => l.trim() !== '')
  return i < 0 ? '' : lines.slice(i + 1).join('\n')
}
