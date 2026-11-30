package app.orgcards.org

import android.graphics.Typeface
import android.text.Editable
import android.text.Spannable
import android.text.Spanned

/**
 * Syntax highlighting for the raw-text editor. The markup stays visible (as in Emacs) but
 * is dimmed, while the content takes the matching style.
 */
class OrgHighlighter(private val style: OrgStyle) {

    fun apply(text: Editable) {
        for (s in text.getSpans(0, text.length, OrgSpan::class.java)) text.removeSpan(s)
        var pos = 0
        var block: String? = null
        var drawer = false
        val all = text.toString()
        for (line in all.split('\n')) {
            val end = pos + line.length
            if (line.isNotEmpty()) highlightLine(text, line, pos, end, block, drawer).let { (b, d) -> block = b; drawer = d }
            pos = end + 1
        }
    }

    private fun Spannable.span(what: Any, start: Int, end: Int) {
        if (end > start) setSpan(what, start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    /** Returns the (block, drawer) state after this line. */
    private fun highlightLine(t: Editable, line: String, s: Int, e: Int, block: String?, drawer: Boolean): Pair<String?, Boolean> {
        val p = OrgSyntax.parseLine(line)
        if (block != null) {
            if (p is OrgLine.BlockEnd) {
                t.span(OrgColor(style.dim), s, e)
                return null to drawer
            }
            t.span(OrgMono(), s, e)
            t.span(OrgBackground(style.codeBackground), s, e)
            return block to drawer
        }
        if (drawer) {
            t.span(OrgColor(style.dim), s, e)
            return null to (p !is OrgLine.DrawerEnd)
        }
        when (p) {
            is OrgLine.Headline -> {
                t.span(OrgColor(style.dim), s, s + p.level)
                val color = if (OrgSyntax.isDone(p.keyword)) style.dim else style.heading(p.level)
                t.span(OrgColor(color), s + p.titleStart, e)
                t.span(OrgStyleSpan(Typeface.BOLD), s + p.titleStart, e)
                t.span(OrgSize(headingSize(p.level)), s, e)
                if (p.keyword != null) {
                    val k = line.indexOf(p.keyword, p.level)
                    t.span(OrgBadge(if (OrgSyntax.isDone(p.keyword)) style.done else style.todo), s + k, s + k + p.keyword.length)
                }
                if (p.tagsStart >= 0) t.span(OrgColor(style.tag), s + p.tagsStart, e)
                inline(t, line.substring(0, if (p.tagsStart >= 0) p.tagsStart else line.length), s, p.titleStart)
            }
            is OrgLine.ListItem -> {
                val bulletEnd = s + p.indent + p.bullet.length
                t.span(OrgColor(style.heading(1)), s + p.indent, bulletEnd)
                t.span(OrgStyleSpan(Typeface.BOLD), s + p.indent, bulletEnd)
                if (p.checkbox != null) {
                    val b = line.indexOf('[', p.indent + p.bullet.length)
                    t.span(OrgColor(if (p.checkbox == 'X') style.done else style.todo), s + b, s + b + 3)
                    t.span(OrgMono(), s + b, s + b + 3)
                    if (p.checkbox == 'X') {
                        t.span(OrgStrike(), s + p.contentStart, e)
                        t.span(OrgColor(style.dim), s + p.contentStart, e)
                    }
                }
                inline(t, line, s, p.contentStart)
            }
            is OrgLine.BlockBegin -> {
                t.span(OrgColor(style.dim), s, e)
                return p.type to false
            }
            is OrgLine.DrawerBegin -> {
                t.span(OrgColor(style.dim), s, e)
                return null to true
            }
            is OrgLine.Keyword, is OrgLine.BlockEnd, OrgLine.DrawerEnd, OrgLine.Comment -> t.span(OrgColor(style.dim), s, e)
            is OrgLine.Planning -> {
                t.span(OrgColor(style.todo), s, s + line.indexOf(':') + 1)
                inline(t, line, s, 0)
            }
            OrgLine.Table -> {
                t.span(OrgMono(), s, e)
                inline(t, line, s, 0)
            }
            is OrgLine.Text -> inline(t, line, s, 0)
            OrgLine.Blank -> Unit
        }
        return null to false
    }

    private fun inline(t: Editable, line: String, base: Int, from: Int) {
        if (from >= line.length) return
        val sub = line.substring(from)
        val off = base + from
        for (tok in OrgSyntax.inline(sub)) {
            val a = off + tok.start
            val b = off + tok.end
            val ca = off + tok.contentStart
            val cb = off + tok.contentEnd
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

    private fun emphasis(type: InlineType): List<Any> = when (type) {
        InlineType.BOLD -> listOf(OrgStyleSpan(Typeface.BOLD))
        InlineType.ITALIC -> listOf(OrgStyleSpan(Typeface.ITALIC))
        InlineType.UNDERLINE -> listOf(OrgUnderline())
        InlineType.STRIKE -> listOf(OrgStrike())
        InlineType.VERBATIM, InlineType.CODE -> listOf(OrgMono(), OrgBackground(style.codeBackground))
        else -> emptyList()
    }
}
