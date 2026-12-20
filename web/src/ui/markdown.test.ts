import { readFileSync } from 'node:fs'
import { describe, expect, it } from 'vitest'
import { continueList, toggleCheckbox, toggleInline, toggleLine, cycleHeading } from './editing'
import { render } from './markdown'
import { title } from '../data/text'

describe('markdown sample (spec/markdown)', () => {
  const text = readFileSync(new URL('../../../spec/markdown/everything.md', import.meta.url), 'utf8')
  const html = render(text)
  it('renders the documented structure', () => {
    expect(title(text)).toBe('A day by the sea')
    expect(html).toContain('<strong>tide</strong>')
    expect(html).toContain('<em>light</em>')
    expect(html).toContain('<s>grey</s>')
    expect(html).toContain('<h2>Plans</h2>')
    expect(html.match(/class="box/g)?.length).toBe(3)
    expect(html.match(/class="box on"/g)?.length).toBe(1)
    expect(html).toMatch(/<ol>\s*<li>Pack the camera<\/li>/)
    expect(html).toContain('<blockquote>')
    expect(html).toContain('<span class="att" data-blob="7d0c8b3e-1a2b-4c3d-8e9f-0a1b2c3d4e5f"></span>')
    expect(html).toContain('href="https://example.com/tides"')
    expect(html).toContain('<code>HW 06:42</code>')
    expect(html).toContain('<pre><code>plain code block\nkept as written\n</code></pre>')
  })
  it('never renders raw HTML or remote images', () => {
    const h = render('<script>alert(1)</script>\n\n![x](https://evil.example/a.png) [y](javascript:alert(1))')
    expect(h).not.toContain('<script>')
    expect(h).not.toContain('<img')
    expect(h).not.toContain('href="javascript')
  })
})

describe('editing', () => {
  it('wraps and unwraps bold', () => {
    const on = toggleInline({ text: 'a word here', start: 2, end: 6 }, '**')
    expect(on.text).toBe('a **word** here')
    expect(toggleInline(on, '**').text).toBe('a word here')
  })
  it('lists, headings and checkboxes', () => {
    expect(toggleLine({ text: 'milk\neggs', start: 0, end: 9 }, 'checklist').text).toBe('- [ ] milk\n- [ ] eggs')
    expect(toggleLine({ text: 'a\nb', start: 0, end: 3 }, 'numbered').text).toBe('1. a\n2. b')
    expect(cycleHeading({ text: 'Title', start: 0, end: 0 }).text).toBe('# Title')
    expect(toggleCheckbox('- [ ] a\n- [x] b', 1)).toBe('- [ ] a\n- [ ] b')
  })
  it('continues and ends lists on Enter', () => {
    expect(continueList('- one', { text: '- one\n', start: 6, end: 6 })?.text).toBe('- one\n- ')
    expect(continueList('3. x', { text: '3. x\n', start: 5, end: 5 })?.text).toBe('3. x\n4. ')
    // An empty item ends the list and leaves a blank line, so the next paragraph is not read as part of the item.
    expect(continueList('- one\n- ', { text: '- one\n- \n', start: 9, end: 9 })).toEqual({ text: '- one\n\n', start: 7, end: 7 })
    expect(continueList('- one\n- \nafter', { text: '- one\n- \n\nafter', start: 9, end: 9 })?.text).toBe('- one\n\n\nafter')
    // A lone empty marker is just removed.
    expect(continueList('text\n- ', { text: 'text\n- \n', start: 8, end: 8 })).toEqual({ text: 'text\n', start: 5, end: 5 })
    expect(continueList('- ', { text: '- \n', start: 3, end: 3 })).toEqual({ text: '', start: 0, end: 0 })
  })
})
