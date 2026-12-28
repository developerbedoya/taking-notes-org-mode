package app.orgcards.org

/**
 * A small, line-oriented reader for the subset of Org syntax the app understands.
 * Everything here is plain Kotlin (no Android types) so it can be unit tested.
 */
sealed class OrgLine {
    data class Headline(
        val level: Int,
        val keyword: String?,
        val priority: Char?,
        val title: String,
        val tags: List<String>,
        /** Offset of [title] inside the raw line. */
        val titleStart: Int,
        /** Offset where the trailing ":tag:" group starts, or -1. */
        val tagsStart: Int,
    ) : OrgLine()

    data class ListItem(
        val indent: Int,
        val bullet: String,
        /** ' ', 'X' or '-' when the item has a checkbox, null otherwise. */
        val checkbox: Char?,
        val content: String,
        /** Offset of [content] inside the raw line. */
        val contentStart: Int,
    ) : OrgLine()

    data class Keyword(val key: String, val value: String) : OrgLine()
    data class BlockBegin(val type: String, val args: String) : OrgLine()
    data class BlockEnd(val type: String) : OrgLine()
    data class DrawerBegin(val name: String) : OrgLine()
    object DrawerEnd : OrgLine()
    data class Planning(val text: String) : OrgLine()
    object Comment : OrgLine()
    object Table : OrgLine()
    object Blank : OrgLine()
    data class Text(val text: String) : OrgLine()
}

enum class InlineType { BOLD, ITALIC, UNDERLINE, VERBATIM, CODE, STRIKE, LINK, TIMESTAMP }

/**
 * An inline construct found in a line. [start]/[end] cover the whole construct including
 * markup; [contentStart]/[contentEnd] cover what should be displayed.
 */
data class InlineToken(
    val type: InlineType,
    val start: Int,
    val end: Int,
    val contentStart: Int,
    val contentEnd: Int,
    val target: String? = null,
)

object OrgSyntax {
    val TODO_KEYWORDS = listOf("TODO", "NEXT", "WAITING")
    val DONE_KEYWORDS = listOf("DONE", "CANCELLED")
    private val ALL_KEYWORDS = TODO_KEYWORDS + DONE_KEYWORDS

    private val HEADLINE = Regex("""^(\*+)\s+(.*)$""")
    private val HEADLINE_EMPTY = Regex("""^(\*+)\s*$""")
    private val PRIORITY = Regex("""^\[#([A-Z])\]\s*""")
    private val TAGS = Regex("""\s+(:[\p{L}\p{N}_@#%]+(?::[\p{L}\p{N}_@#%]+)*:)\s*$""")
    private val LIST_ITEM = Regex("""^(\s*)([-+*]|\d+[.)])(\s+|$)(\[([ Xx-])\](\s+|$))?(.*)$""")
    private val KEYWORD = Regex("""^\s*#\+(\w+):\s*(.*)$""", RegexOption.IGNORE_CASE)
    private val BLOCK_BEGIN = Regex("""^\s*#\+begin_(\w+)\s*(.*)$""", RegexOption.IGNORE_CASE)
    private val BLOCK_END = Regex("""^\s*#\+end_(\w+)\s*$""", RegexOption.IGNORE_CASE)
    private val DRAWER_BEGIN = Regex("""^\s*:([\w-]+):\s*$""")
    private val DRAWER_END = Regex("""^\s*:END:\s*$""", RegexOption.IGNORE_CASE)
    private val PLANNING = Regex("""^\s*(SCHEDULED|DEADLINE|CLOSED):.*$""")
    private val COMMENT = Regex("""^\s*#(\s.*)?$""")
    private val TABLE = Regex("""^\s*\|.*$""")

    fun parseLine(line: String): OrgLine {
        if (line.isBlank()) return OrgLine.Blank
        HEADLINE_EMPTY.matchEntire(line)?.let {
            return OrgLine.Headline(it.groupValues[1].length, null, null, "", emptyList(), line.length, -1)
        }
        HEADLINE.matchEntire(line)?.let { return parseHeadline(line, it) }
        BLOCK_BEGIN.matchEntire(line)?.let {
            return OrgLine.BlockBegin(it.groupValues[1].lowercase(), it.groupValues[2].trim())
        }
        BLOCK_END.matchEntire(line)?.let { return OrgLine.BlockEnd(it.groupValues[1].lowercase()) }
        KEYWORD.matchEntire(line)?.let {
            return OrgLine.Keyword(it.groupValues[1].uppercase(), it.groupValues[2])
        }
        if (DRAWER_END.matches(line)) return OrgLine.DrawerEnd
        DRAWER_BEGIN.matchEntire(line)?.let { return OrgLine.DrawerBegin(it.groupValues[1]) }
        if (PLANNING.matches(line)) return OrgLine.Planning(line.trim())
        if (COMMENT.matches(line)) return OrgLine.Comment
        if (TABLE.matches(line)) return OrgLine.Table
        LIST_ITEM.matchEntire(line)?.takeUnless { it.groupValues[1].isEmpty() && it.groupValues[2] == "*" }?.let { m ->
            val box = m.groups[5]?.value?.single()?.let { if (it == 'x') 'X' else it }
            val content = m.groups[7]!!
            return OrgLine.ListItem(
                indent = m.groupValues[1].length,
                bullet = m.groupValues[2].trim(),
                checkbox = box,
                content = content.value,
                contentStart = content.range.first.coerceAtMost(line.length),
            )
        }
        return OrgLine.Text(line)
    }

    private fun parseHeadline(line: String, m: MatchResult): OrgLine.Headline {
        val level = m.groupValues[1].length
        var pos = m.groups[2]!!.range.first
        var rest = m.groupValues[2]

        var keyword: String? = null
        for (k in ALL_KEYWORDS) {
            if (rest == k || rest.startsWith("$k ")) {
                keyword = k
                val skip = k.length + (rest.length - k.length - rest.substring(k.length).trimStart().length)
                pos += skip
                rest = rest.substring(skip)
                break
            }
        }

        var priority: Char? = null
        PRIORITY.find(rest)?.let {
            priority = it.groupValues[1].single()
            pos += it.value.length
            rest = rest.substring(it.value.length)
        }

        var tags = emptyList<String>()
        var tagsStart = -1
        TAGS.find(rest)?.let {
            tags = it.groupValues[1].trim(':').split(':').filter(String::isNotEmpty)
            tagsStart = pos + it.groups[1]!!.range.first
            rest = rest.substring(0, it.range.first)
        }
        return OrgLine.Headline(level, keyword, priority, rest, tags, pos, tagsStart)
    }

    fun isDone(keyword: String?) = keyword != null && keyword in DONE_KEYWORDS
    fun isTodo(keyword: String?) = keyword != null && keyword in TODO_KEYWORDS

    // ---------------------------------------------------------------- inline markup

    private const val PRE = " \t-({'\""
    private const val POST = " \t-.,;:!?')}\"\\["
    private val LINK = Regex("""\[\[([^\[\]]+)\](?:\[([^\[\]]+)\])?\]""")
    private val TIMESTAMP = Regex("""[<\[]\d{4}-\d{2}-\d{2}(?: [^\]>\n]*)?[>\]]""")
    private val BARE_URL = Regex("""\bhttps?://[^\s\]\[<>"]+""")

    private fun emphasisType(c: Char) = when (c) {
        '*' -> InlineType.BOLD
        '/' -> InlineType.ITALIC
        '_' -> InlineType.UNDERLINE
        '=' -> InlineType.VERBATIM
        '~' -> InlineType.CODE
        '+' -> InlineType.STRIKE
        else -> null
    }

    /** Finds non-overlapping inline constructs in [s], ordered by position. */
    fun inline(s: String): List<InlineToken> {
        val out = ArrayList<InlineToken>()
        val taken = BooleanArray(s.length)
        fun free(r: IntRange) = r.none { taken[it] }
        fun take(t: InlineToken) {
            for (i in t.start until t.end) taken[i] = true
            out += t
        }

        for (m in LINK.findAll(s)) {
            val target = m.groupValues[1]
            val desc = m.groups[2]
            val t = if (desc != null) {
                InlineToken(InlineType.LINK, m.range.first, m.range.last + 1, desc.range.first, desc.range.last + 1, target)
            } else {
                val r = m.groups[1]!!.range
                InlineToken(InlineType.LINK, m.range.first, m.range.last + 1, r.first, r.last + 1, target)
            }
            take(t)
        }
        for (m in TIMESTAMP.findAll(s)) {
            if (free(m.range)) take(InlineToken(InlineType.TIMESTAMP, m.range.first, m.range.last + 1, m.range.first, m.range.last + 1))
        }
        for (m in BARE_URL.findAll(s)) {
            if (free(m.range)) take(InlineToken(InlineType.LINK, m.range.first, m.range.last + 1, m.range.first, m.range.last + 1, m.value))
        }

        // Emphasis: MARKER, non-space, ..., non-space, MARKER, with Org's PRE/POST rules.
        var i = 0
        while (i < s.length) {
            val c = s[i]
            val type = emphasisType(c)
            val preOk = i == 0 || s[i - 1] in PRE
            if (type == null || !preOk || taken[i] || i + 1 >= s.length || s[i + 1].isWhitespace()) {
                i++; continue
            }
            var j = i + 1
            var close = -1
            while (j < s.length) {
                if (taken[j]) break
                if (s[j] == c && !s[j - 1].isWhitespace() && j > i + 1 &&
                    (j + 1 == s.length || s[j + 1] in POST)
                ) {
                    close = j; break
                }
                j++
            }
            if (close == -1) { i++; continue }
            take(InlineToken(type, i, close + 1, i + 1, close))
            i = close + 1
        }
        out.sortBy { it.start }
        return out
    }
}
