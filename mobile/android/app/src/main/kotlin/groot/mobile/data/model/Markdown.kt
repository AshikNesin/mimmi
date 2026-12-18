package groot.mobile.data.model

/** Plain-text views of an entry's Markdown, shared by the list, search and the FTS index. */
object Markdown {
    private val attachmentRef = Regex("""!\[[^\]]*]\(mimmi:[0-9a-f-]+\)""")

    fun title(text: String): String {
        val first = text.lineSequence().firstOrNull { it.isNotBlank() } ?: return ""
        return strip(first.trimStart().trimStart('#').trim()).trim()
    }

    fun body(text: String): String {
        val lines = text.lines()
        val idx = lines.indexOfFirst { it.isNotBlank() }
        return if (idx < 0) "" else lines.drop(idx + 1).joinToString("\n").trim()
    }

    /** Marker-stripped text for previews and search. */
    fun strip(md: String): String = md
        .replace(attachmentRef, "")
        .replace(Regex("""!\[([^\]]*)]\([^)]*\)"""), "$1")
        .replace(Regex("""\[([^\]]*)]\([^)]*\)"""), "$1")
        .lines()
        .joinToString("\n") { line ->
            line.replace(Regex("""^\s{0,3}(#{1,6}\s+|>\s?|[-*+]\s+\[[ xX]]\s+|[-*+]\s+|\d+[.)]\s+)"""), "")
                .replace(Regex("""^\s*(```.*|---+|\*\*\*+)\s*$"""), "")
        }
        .replace(Regex("""(\*\*|__|~~|`)"""), "")
        .replace(Regex("""(?<![\w*])[*_](?=\S)([^*_\n]+?)(?<=\S)[*_](?![\w*])"""), "$1")
        .replace(Regex("""\\([\\`*_{}\[\]()#+\-.!>~|])"""), "$1")

    fun preview(text: String, max: Int = 200): String =
        strip(body(text)).lines().map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" ").take(max)

    /** Blob ids referenced inline, in order. */
    fun inlineRefs(text: String): List<String> =
        Regex("""!\[[^\]]*]\(mimmi:([0-9a-f-]+)\)""").findAll(text).map { it.groupValues[1] }.toList()
}
