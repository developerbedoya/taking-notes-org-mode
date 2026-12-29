package app.orgcards.org

import android.graphics.Typeface
import android.text.Editable
import android.text.Spanned

/**
 * Syntax highlighting for the raw-text editor. The markup stays visible (as in Emacs) but
 * is dimmed, while the content takes the matching style.
 */
class OrgHighlighter(private val style: OrgStyle) {

    /** What a line looks like: its text and whether it is inside a block or a drawer. */
    private data class Key(val line: String, val block: String?, val drawer: Boolean)

    /** A span and where it goes, relative to the start of its line. */
    private class Mark(val span: OrgSpan, val start: Int, val end: Int)

    private class Look(val marks: List<Mark>, val block: String?, val drawer: Boolean)

    /** The lines of the last pass, so that typing only parses the line that changed. */
    private var looks = HashMap<Key, Look>()

    /**
     * Brings the highlighting of [text] up to date. This runs on every key press, and Android
     * lays out a paragraph again for each span added to or removed from it, so only the lines
     * whose highlighting is no longer right are touched.
     */
    fun apply(text: Editable) {
        val lines = text.toString().split('\n')
        val starts = IntArray(lines.size)
        for (i in 1 until lines.size) starts[i] = starts[i - 1] + lines[i - 1].length + 1

        val present = arrayOfNulls<ArrayList<OrgSpan>>(lines.size)
        for (s in text.getSpans(0, text.length, OrgSpan::class.java)) {
            val found = starts.binarySearch(text.getSpanStart(s))
            val i = if (found >= 0) found else -found - 2
            (present[i] ?: ArrayList<OrgSpan>().also { present[i] = it }).add(s)
        }

        val seen = HashMap<Key, Look>()
        // Android 7 can return the spans of a long text out of order, so they carry their own.
        for (spans in present) spans?.sortBy { it.order }
        val stale = ArrayList<Int>()
        val wanted = ArrayList<List<Mark>>(lines.size)
        var block: String? = null
        var drawer = false
        for ((i, line) in lines.withIndex()) {
            if (line.isEmpty()) {
                wanted += emptyList<Mark>()
            } else {
                val key = Key(line, block, drawer)
                val look = seen.getOrPut(key) { looks[key] ?: look(key) }
                block = look.block
                drawer = look.drawer
                wanted += look.marks
            }
            if (!matches(text, starts[i], present[i].orEmpty(), wanted[i])) stale += i
        }
        looks = seen

        // Later spans win where they overlap, so a line is always redone as a whole. All the old
        // spans go first: after joining or splitting lines they may reach into another line.
        for (i in stale) present[i]?.forEach(text::removeSpan)
        for (i in stale) wanted[i].forEachIndexed { n, m ->
            val span = m.span.copy().apply { order = n }
            text.setSpan(span, starts[i] + m.start, starts[i] + m.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    private fun matches(text: Editable, start: Int, present: List<OrgSpan>, wanted: List<Mark>): Boolean =
        present.size == wanted.size && present.indices.all { i ->
            val s = present[i]
            val m = wanted[i]
            s.javaClass == m.span.javaClass && s.value == m.span.value &&
                text.getSpanStart(s) == start + m.start && text.getSpanEnd(s) == start + m.end
        }

    private fun look(key: Key): Look {
        val marks = ArrayList<Mark>()
        val (block, drawer) = highlightLine(marks, key.line, key.block, key.drawer)
        return Look(marks, block, drawer)
    }

    private fun MutableList<Mark>.span(what: OrgSpan, start: Int, end: Int) {
        if (end > start) add(Mark(what, start, end))
    }

    /** Returns the (block, drawer) state after this line. */
    private fun highlightLine(t: MutableList<Mark>, line: String, block: String?, drawer: Boolean): Pair<String?, Boolean> {
        val p = OrgSyntax.parseLine(line)
        val e = line.length
        if (block != null) {
            if (p is OrgLine.BlockEnd) {
                t.span(OrgColor(style.dim), 0, e)
                return null to drawer
            }
            t.span(OrgMono(), 0, e)
            t.span(OrgBackground(style.codeBackground), 0, e)
            return block to drawer
        }
        if (drawer) {
            t.span(OrgColor(style.dim), 0, e)
            return null to (p !is OrgLine.DrawerEnd)
        }
        when (p) {
            is OrgLine.Headline -> {
                t.span(OrgColor(style.dim), 0, p.level)
                val color = if (OrgSyntax.isDone(p.keyword)) style.dim else style.heading(p.level)
                t.span(OrgColor(color), p.titleStart, e)
                t.span(OrgStyleSpan(Typeface.BOLD), p.titleStart, e)
                t.span(OrgSize(headingSize(p.level)), 0, e)
                if (p.keyword != null) {
                    val k = line.indexOf(p.keyword, p.level)
                    t.span(OrgBadge(if (OrgSyntax.isDone(p.keyword)) style.done else style.todo), k, k + p.keyword.length)
                }
                if (p.tagsStart >= 0) t.span(OrgColor(style.tag), p.tagsStart, e)
                inline(t, line.substring(0, if (p.tagsStart >= 0) p.tagsStart else line.length), p.titleStart)
            }
            is OrgLine.ListItem -> {
                val bulletEnd = p.indent + p.bullet.length
                t.span(OrgColor(style.heading(1)), p.indent, bulletEnd)
                t.span(OrgStyleSpan(Typeface.BOLD), p.indent, bulletEnd)
                if (p.checkbox != null) {
                    val b = line.indexOf('[', p.indent + p.bullet.length)
                    t.span(OrgColor(if (p.checkbox == 'X') style.done else style.todo), b, b + 3)
                    t.span(OrgMono(), b, b + 3)
                    if (p.checkbox == 'X') {
                        t.span(OrgStrike(), p.contentStart, e)
                        t.span(OrgColor(style.dim), p.contentStart, e)
                    }
                }
                inline(t, line, p.contentStart)
            }
            is OrgLine.BlockBegin -> {
                t.span(OrgColor(style.dim), 0, e)
                return p.type to false
            }
            is OrgLine.DrawerBegin -> {
                t.span(OrgColor(style.dim), 0, e)
                return null to true
            }
            is OrgLine.Keyword, is OrgLine.BlockEnd, OrgLine.DrawerEnd, OrgLine.Comment -> t.span(OrgColor(style.dim), 0, e)
            is OrgLine.Planning -> {
                t.span(OrgColor(style.todo), 0, line.indexOf(':') + 1)
                inline(t, line, 0)
            }
            OrgLine.Table -> {
                t.span(OrgMono(), 0, e)
                inline(t, line, 0)
            }
            is OrgLine.Text -> inline(t, line, 0)
            OrgLine.Blank -> Unit
        }
        return null to false
    }

    private fun inline(t: MutableList<Mark>, line: String, from: Int) {
        if (from >= line.length) return
        val sub = line.substring(from)
        for (tok in OrgSyntax.inline(sub)) {
            val a = from + tok.start
            val b = from + tok.end
            val ca = from + tok.contentStart
            val cb = from + tok.contentEnd
            when (tok.type) {
                InlineType.LINK -> {
                    t.span(OrgColor(style.dim), a, b)
                    t.span(OrgColor(style.link), ca, cb)
                    t.span(OrgUnderline(), ca, cb)
                }
                InlineType.TIMESTAMP -> t.span(OrgColor(style.timestamp), a, b)
                else -> {
                    t.span(OrgColor(style.dim), a, ca)
                    t.span(OrgColor(style.dim), cb, b)
                    emphasis(tok.type).forEach { t.span(it, ca, cb) }
                }
            }
        }
    }

    private fun emphasis(type: InlineType): List<OrgSpan> = when (type) {
        InlineType.BOLD -> listOf(OrgStyleSpan(Typeface.BOLD))
        InlineType.ITALIC -> listOf(OrgStyleSpan(Typeface.ITALIC))
        InlineType.UNDERLINE -> listOf(OrgUnderline())
        InlineType.STRIKE -> listOf(OrgStrike())
        InlineType.VERBATIM, InlineType.CODE -> listOf(OrgMono(), OrgBackground(style.codeBackground))
        else -> emptyList()
    }
}
