# Markdown samples

Both apps render these the same way. `everything.md` uses every construct the editors produce
(DESIGN.md §9): one `#` title line, `##`/`###` headings, bold, italic, strikethrough, bullet,
numbered and checklist items, quotes, inline code, fenced code, links and an inline attachment
reference `![](mimmi:<attachment blob id>)`.

Expected structure of `everything.md`:

| Block | Content |
|---|---|
| title | "A day by the sea" (first line `# `; list views show it, the body starts after it) |
| paragraph | strong "tide", emphasis "light", strikethrough "grey" |
| heading 2 | "Plans" |
| checklist | 3 items, first checked |
| ordered list | 2 items |
| blockquote | "What made today different?" |
| attachment | blob id `7d0c8b3e-…`, rendered inline in place, not again at the top |
| paragraph | link to https://example.com/tides, inline code "HW 06:42" |
| code block | 2 lines |

Anything else (HTML, images by URL, tables) is shown as plain text, never fetched or executed.
