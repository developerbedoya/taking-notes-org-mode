package app.orgcards.org

import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextPaint
import android.text.style.ClickableSpan
import android.text.style.LeadingMarginSpan
import android.text.style.QuoteSpan
import android.view.View

/**
 * Renders Org text for reading: markup is hidden, headlines become titles, checkboxes become
 * glyphs. When [Actions] is given, checkboxes, TODO keywords, headlines (folding), timers and
 * links are tappable; without it the output is a static preview (used on the cards).
 */
class OrgRenderer(private val style: OrgStyle, private val density: Float) {

    interface Actions {
        fun toggleCheckbox(line: Int)
        fun cycleTodo(line: Int)
        fun toggleFold(line: Int)
        fun toggleClock(line: Int)
        fun openLink(target: String)
    }

    fun render(
        body: String,
        actions: Actions? = null,
        folded: Set<Int> = emptySet(),
        maxChars: Int = Int.MAX_VALUE,
    ): CharSequence {
        val lines = body.split('\n')
        val parsed = lines.map(OrgSyntax::parseLine)
        val clocks = if (!body.contains("CLOCK:", ignoreCase = true)) emptyMap()
        else OrgClock.outline(lines, System.currentTimeMillis()).entries.filter { it.clocked }.associateBy { it.line }
        val out = SpannableStringBuilder()
        var block: String? = null
        var drawer = false
        var foldLevel = 0
        var lastBlank = true

        for ((i, p) in parsed.withIndex()) {
            if (out.length > maxChars) {
                out.append("…")
                break
            }
            if (foldLevel > 0) {
                if (p is OrgLine.Headline && p.level <= foldLevel) foldLevel = 0 else continue
            }
            if (block != null) {
                if (p is OrgLine.BlockEnd) { block = null; continue }
                val start = out.length
                out.append(lines[i].ifEmpty { " " })
                if (block == "quote") {
                    renderInlineInto(out, start, out.length, actions)
                    out.span(OrgStyleSpan(Typeface.ITALIC), start, out.length)
                    out.span(QuoteSpan(style.heading(1)), start, out.length)
                } else {
                    out.span(OrgMono(), start, out.length)
                    out.span(OrgBackground(style.codeBackground), start, out.length)
                }
                out.append('\n')
                lastBlank = false
                continue
            }
            if (drawer) {
                if (p is OrgLine.DrawerEnd) drawer = false
                continue
            }

            when (p) {
                OrgLine.Blank -> {
                    if (!lastBlank) out.append('\n')
                    lastBlank = true
                    continue
                }
                is OrgLine.Headline -> {
                    val hasChildren = hasChildren(parsed, i, p.level)
                    val isFolded = i in folded && hasChildren
                    headline(out, i, p, hasChildren, isFolded, clocks[i], actions)
                    if (isFolded) foldLevel = p.level
                }
                is OrgLine.ListItem -> listItem(out, i, p, clocks[i], actions)
                is OrgLine.BlockBegin -> {
                    block = p.type
                    if (p.type == "src" && p.args.isNotBlank()) {
                        val s = out.length
                        out.append(p.args.substringBefore(' '))
                        out.span(OrgColor(style.dim), s, out.length)
                        out.span(OrgSize(0.8f), s, out.length)
                        out.append('\n')
                    }
                    lastBlank = false
                    continue
                }
                is OrgLine.DrawerBegin -> { drawer = true; continue }
                is OrgLine.Keyword, is OrgLine.BlockEnd, OrgLine.DrawerEnd, OrgLine.Comment -> continue
                is OrgLine.Planning -> {
                    val s = out.length
                    out.append(p.text)
                    renderInlineInto(out, s, out.length, actions)
                    out.span(OrgColor(style.dim), s, out.length)
                    out.span(OrgSize(0.85f), s, out.length)
                }
                OrgLine.Table -> {
                    val s = out.length
                    out.append(lines[i])
                    out.span(OrgMono(), s, out.length)
                }
                is OrgLine.Text -> {
                    val s = out.length
                    out.append(lines[i].trimStart())
                    renderInlineInto(out, s, out.length, actions)
                }
            }
            out.append('\n')
            lastBlank = false
        }
        while (out.isNotEmpty() && out[out.length - 1] == '\n') out.delete(out.length - 1, out.length)
        return out
    }

    private fun hasChildren(parsed: List<OrgLine>, at: Int, level: Int): Boolean {
        for (j in at + 1 until parsed.size) {
            val q = parsed[j]
            if (q is OrgLine.Headline) return q.level > level
            if (q !is OrgLine.Blank) return true
        }
        return false
    }

    private fun headline(
        out: SpannableStringBuilder, line: Int, p: OrgLine.Headline,
        hasChildren: Boolean, folded: Boolean, clock: OrgClock.Entry?, actions: Actions?,
    ) {
        val start = out.length
        if (hasChildren && actions != null) {
            val s = out.length
            out.append(if (folded) "▸ " else "▾ ")
            out.span(OrgColor(style.dim), s, out.length)
        }
        if (p.keyword != null) {
            val s = out.length
            out.append(p.keyword)
            out.span(OrgBadge(if (OrgSyntax.isDone(p.keyword)) style.done else style.todo), s, out.length)
            actions?.let { a -> out.span(click { a.cycleTodo(line) }, s, out.length) }
            out.append(' ')
        }
        if (p.priority != null) {
            val s = out.length
            out.append("#").append(p.priority).append(' ')
            out.span(OrgColor(style.todo), s, out.length)
        }
        val ts = out.length
        out.append(p.title.trim())
        renderInlineInto(out, ts, out.length, actions)
        val te = out.length
        val done = OrgSyntax.isDone(p.keyword)
        out.span(OrgColor(if (done) style.dim else style.heading(p.level)), ts, te)
        out.span(OrgStyleSpan(Typeface.BOLD), ts, te)
        if (done) out.span(OrgStrike(), ts, te)
        if (folded) {
            val s = out.length
            out.append(" …")
            out.span(OrgColor(style.dim), s, out.length)
        }
        if (p.tags.isNotEmpty()) {
            val s = out.length
            out.append("  ").append(p.tags.joinToString(" ") { "#$it" })
            out.span(OrgColor(style.tag), s, out.length)
            out.span(OrgSize(0.8f), s, out.length)
        }
        out.span(OrgSize(headingSize(p.level)), start, out.length)
        // Open tasks can start a timer; finished ones only show the time they took.
        val button = actions.takeIf { clock?.running == true || OrgSyntax.isTodo(p.keyword) || (clock != null && !done) }
        if (clock != null || button != null) timer(out, line, clock, button)
        if (hasChildren && actions != null) {
            // Tapping the title (not the keyword) folds/unfolds the subtree.
            out.span(click(underline = false) { actions.toggleFold(line) }, ts, te)
        }
        indent(out, start, (p.level - 1) * 12)
    }

    private fun listItem(out: SpannableStringBuilder, line: Int, p: OrgLine.ListItem, clock: OrgClock.Entry?, actions: Actions?) {
        val start = out.length
        if (p.checkbox != null) {
            val s = out.length
            out.append(
                when (p.checkbox) {
                    'X' -> "☑"
                    '-' -> "◩"
                    else -> "☐"
                }
            ).append(' ')
            out.span(OrgColor(if (p.checkbox == 'X') style.done else style.heading(1)), s, s + 1)
            out.span(OrgSize(1.2f), s, s + 1)
            actions?.let { a -> out.span(click(underline = false) { a.toggleCheckbox(line) }, s, s + 1) }
        } else {
            val s = out.length
            out.append(if (p.bullet.first().isDigit()) p.bullet else "•").append(' ')
            out.span(OrgColor(style.heading(1)), s, out.length)
            out.span(OrgStyleSpan(Typeface.BOLD), s, out.length)
        }
        val cs = out.length
        out.append(p.content)
        renderInlineInto(out, cs, out.length, actions)
        if (p.checkbox == 'X') {
            out.span(OrgStrike(), cs, out.length)
            out.span(OrgColor(style.dim), cs, out.length)
        }
        // Every open item can start a timer; ticked ones only show the time they took.
        val button = actions.takeIf { p.checkbox != 'X' || clock?.running == true }
        if (clock != null || button != null) timer(out, line, clock, button)
        indent(out, start, p.indent * 6)
    }

    /** Time spent plus, in the reading view, a start (▶) / stop (■) button. */
    private fun timer(out: SpannableStringBuilder, line: Int, clock: OrgClock.Entry?, actions: Actions?) {
        val running = clock?.running == true
        out.append(' ')
        val s = out.length
        out.append('\u00A0')
        if (actions != null) out.append("\u00A0").append(if (running) "■" else "▶\uFE0E").append("\u00A0\u00A0")
        if (clock != null) out.append(OrgClock.format(clock.total)).append('\u00A0')
        out.span(OrgColor(if (running) style.todo else style.dim), s, out.length)
        if (running) out.span(OrgStyleSpan(Typeface.BOLD), s, out.length)
        out.span(OrgSize(if (actions != null) 1f else 0.85f), s, out.length)
        if (actions != null) {
            out.span(click { actions.toggleClock(line) }, s, out.length)
            // A tap past the end of a line counts as a tap on its last character; keep that
            // character out of the button so it is not pressed by accident.
            out.append('\u00A0')
        }
    }

    private fun indent(out: SpannableStringBuilder, start: Int, dp: Int) {
        if (dp > 0) out.setSpan(
            LeadingMarginSpan.Standard((dp * density).toInt()), start, out.length, Spanned.SPAN_INCLUSIVE_EXCLUSIVE,
        )
    }

    /**
     * Replaces the raw text between [start] and [end] in [out] with its rendered form
     * (markup removed, styles applied).
     */
    private fun renderInlineInto(out: SpannableStringBuilder, start: Int, end: Int, actions: Actions?) {
        val raw = out.substring(start, end)
        val tokens = OrgSyntax.inline(raw)
        if (tokens.isEmpty()) return
        // Work from the end so earlier offsets stay valid.
        for (t in tokens.asReversed()) {
            val content = raw.substring(t.contentStart, t.contentEnd)
            val a = start + t.start
            out.replace(a, start + t.end, content)
            val b = a + content.length
            when (t.type) {
                InlineType.BOLD -> out.span(OrgStyleSpan(Typeface.BOLD), a, b)
                InlineType.ITALIC -> out.span(OrgStyleSpan(Typeface.ITALIC), a, b)
                InlineType.UNDERLINE -> out.span(OrgUnderline(), a, b)
                InlineType.STRIKE -> out.span(OrgStrike(), a, b)
                InlineType.VERBATIM, InlineType.CODE -> {
                    out.span(OrgMono(), a, b)
                    out.span(OrgBackground(style.codeBackground), a, b)
                }
                InlineType.TIMESTAMP -> out.span(OrgColor(style.timestamp), a, b)
                InlineType.LINK -> {
                    out.span(OrgColor(style.link), a, b)
                    out.span(OrgUnderline(), a, b)
                    val target = t.target
                    if (actions != null && target != null) out.span(click { actions.openLink(target) }, a, b)
                }
            }
        }
    }

    private fun click(underline: Boolean = false, f: () -> Unit) = object : ClickableSpan() {
        override fun onClick(widget: View) = f()
        override fun updateDrawState(ds: TextPaint) {
            ds.isUnderlineText = underline
        }
    }

    private fun SpannableStringBuilder.span(what: Any, start: Int, end: Int) {
        if (end > start) setSpan(what, start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
}
