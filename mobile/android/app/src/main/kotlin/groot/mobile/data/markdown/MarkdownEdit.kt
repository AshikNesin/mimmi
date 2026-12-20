package groot.mobile.data.markdown

/**
 * The formatting toolbar's operations on Markdown source (DESIGN.md §8.2). Pure functions over text and a
 * selection, so the phone and tests share them; the web app has the same rules in `web/src/ui/editing.ts`.
 */
data class Edit(val text: String, val start: Int, val end: Int)

enum class LineStyle(val marker: String) {
    Bullet("- "), Numbered("1. "), Checklist("- [ ] "), Quote("> ")
}

object MarkdownEdit {
    private val listMarker = Regex("""^(\s*)([-*+] \[[ xX]] |[-*+] |\d+[.)] |> )""")
    private val headingMarker = Regex("""^(#{1,6}) """)

    /** Bold `**`, italic `_`, strikethrough `~~`, inline code `` ` ``: wraps or unwraps the selection. */
    fun toggleInline(e: Edit, marker: String): Edit {
        val (s, t) = e.start to e.end
        val m = marker.length
        // Already wrapped just outside the selection: unwrap.
        if (s >= m && t + m <= e.text.length && e.text.substring(s - m, s) == marker && e.text.substring(t, t + m) == marker) {
            val text = e.text.removeRange(t, t + m).removeRange(s - m, s)
            return Edit(text, s - m, t - m)
        }
        val sel = e.text.substring(s, t)
        // Selection includes the markers: unwrap.
        if (sel.length >= 2 * m && sel.startsWith(marker) && sel.endsWith(marker)) {
            val inner = sel.substring(m, sel.length - m)
            return Edit(e.text.replaceRange(s, t, inner), s, s + inner.length)
        }
        // Wrap, keeping surrounding spaces outside the markers.
        val lead = sel.length - sel.trimStart().length
        val trail = sel.length - sel.trimEnd().length
        val core = sel.trim()
        val replaced = sel.take(lead) + marker + core + marker + sel.takeLast(trail).let { if (core.isEmpty()) "" else it }
        val text = e.text.replaceRange(s, t, if (core.isEmpty()) marker + marker else replaced)
        val cs = s + lead + m
        return Edit(text, cs, cs + core.length)
    }

    /** Cycles the current line(s) through H1, H2, H3 and back to none. */
    fun cycleHeading(e: Edit): Edit = mapLines(e) { line ->
        val match = headingMarker.find(line)
        val level = match?.groupValues?.get(1)?.length ?: 0
        val rest = if (match != null) line.substring(match.value.length) else line
        when (level) {
            0 -> "# $rest"
            1 -> "## $rest"
            2 -> "### $rest"
            else -> rest
        }
    }

    /** Applies or removes a list or quote marker on every selected line. */
    fun toggleLine(e: Edit, style: LineStyle): Edit {
        val lines = selectedLines(e)
        val allHave = lines.all { hasStyle(it, style) }
        var n = 0
        return mapLines(e) { line ->
            val m = listMarker.find(line)
            val indent = m?.groupValues?.get(1) ?: line.takeWhile { it == ' ' }
            val bare = if (m != null) line.substring(m.value.length) else line.trimStart()
            if (allHave) {
                indent + bare
            } else {
                n++
                indent + (if (style == LineStyle.Numbered) "$n. " else style.marker) + bare
            }
        }
    }

    private fun hasStyle(line: String, style: LineStyle): Boolean {
        val m = listMarker.find(line)?.groupValues?.get(2) ?: return false
        return when (style) {
            LineStyle.Checklist -> m.contains('[')
            LineStyle.Bullet -> !m.contains('[') && (m.startsWith("-") || m.startsWith("*") || m.startsWith("+"))
            LineStyle.Numbered -> m.first().isDigit()
            LineStyle.Quote -> m.startsWith(">")
        }
    }

    /** `[selection](https://)` with the URL selected, ready to type over. */
    fun link(e: Edit): Edit {
        val sel = e.text.substring(e.start, e.end).ifEmpty { "link" }
        val url = "https://"
        val inserted = "[$sel]($url)"
        val text = e.text.replaceRange(e.start, e.end, inserted)
        val us = e.start + sel.length + 3
        return Edit(text, us, us + url.length)
    }

    /** Inserts [snippet] at the cursor on its own line (an attachment reference, "Place here"). */
    fun insertBlock(e: Edit, snippet: String): Edit {
        val before = e.text.substring(0, e.start)
        val after = e.text.substring(e.end)
        val pre = if (before.isEmpty() || before.endsWith("\n")) "" else "\n"
        val post = if (after.startsWith("\n")) "" else "\n"
        val text = before + pre + snippet + post + after
        val c = before.length + pre.length + snippet.length + post.length
        return Edit(text, c, c)
    }

    /**
     * Enter continues a list; Enter on an empty item ends it, leaving one blank line between the list and the cursor. Call with the text before and after a change; returns
     * the adjusted edit, or null when the change was not a newline typed at the end of a list item.
     */
    fun continueList(old: String, new: Edit): Edit? {
        if (new.start != new.end || new.text.length != old.length + 1 || new.start == 0) return null
        if (new.text[new.start - 1] != '\n') return null
        if (old != new.text.removeRange(new.start - 1, new.start)) return null
        val lineStart = new.text.lastIndexOf('\n', new.start - 2) + 1
        val prev = new.text.substring(lineStart, new.start - 1)
        val m = listMarker.find(prev) ?: return null
        val marker = m.groupValues[2]
        val indent = m.groupValues[1]
        if (prev.substring(m.value.length).isBlank()) {
            // Empty item: remove its marker, ending the list. Under another list or quote line the line stays as a
            // blank one and the cursor moves below it, because text typed directly under a list is rendered as
            // part of its last item. With no list line above, the marker and the newline simply go.
            val above = if (lineStart == 0) "" else new.text.substring(new.text.lastIndexOf('\n', lineStart - 2) + 1, lineStart - 1)
            if (listMarker.find(above) == null) {
                return Edit(new.text.removeRange(lineStart, new.start), lineStart, lineStart)
            }
            val text = new.text.removeRange(lineStart, new.start - 1)
            return Edit(text, lineStart + 1, lineStart + 1)
        }
        val next = when {
            marker.contains('[') -> marker.first() + " [ ] "
            marker.first().isDigit() -> {
                val num = marker.takeWhile { it.isDigit() }.toInt()
                "${num + 1}${marker[marker.takeWhile { it.isDigit() }.length]} "
            }
            else -> marker
        }
        val ins = indent + next
        return Edit(new.text.substring(0, new.start) + ins + new.text.substring(new.start), new.start + ins.length, new.start + ins.length)
    }

    /** Ticks or unticks the [index]th checklist box in document order (W3, reading view). */
    fun toggleCheckbox(text: String, index: Int): String {
        var n = -1
        var inFence = false
        val box = Regex("""^(\s*(?:>\s*)*[-*+] \[)([ xX])(])""")
        return text.lines().joinToString("\n") { line ->
            if (line.trimStart().startsWith("```") || line.trimStart().startsWith("~~~")) inFence = !inFence
            if (inFence) return@joinToString line
            val m = box.find(line) ?: return@joinToString line
            n++
            if (n != index) return@joinToString line
            val ticked = m.groupValues[2] != " "
            m.groupValues[1] + (if (ticked) " " else "x") + m.groupValues[3] + line.substring(m.value.length)
        }
    }

    private fun lineBounds(text: String, start: Int, end: Int): Pair<Int, Int> {
        val a = text.lastIndexOf('\n', (start - 1).coerceAtLeast(-1)).let { if (start == 0) 0 else it + 1 }
        val b = text.indexOf('\n', end).let { if (it < 0) text.length else it }
        return a to b
    }

    private fun selectedLines(e: Edit): List<String> {
        val (a, b) = lineBounds(e.text, e.start, e.end)
        return e.text.substring(a, b).split('\n')
    }

    private fun mapLines(e: Edit, f: (String) -> String): Edit {
        val (a, b) = lineBounds(e.text, e.start, e.end)
        val old = e.text.substring(a, b)
        val new = old.split('\n').joinToString("\n", transform = f)
        val text = e.text.replaceRange(a, b, new)
        val delta = new.length - old.length
        return if (e.start == e.end) {
            // Keep the cursor at the same place relative to the end of the line.
            val c = (e.end + delta).coerceIn(a, a + new.length)
            Edit(text, c, c)
        } else {
            Edit(text, a, a + new.length)
        }
    }
}
