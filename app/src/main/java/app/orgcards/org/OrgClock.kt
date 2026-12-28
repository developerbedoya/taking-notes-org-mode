package app.orgcards.org

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Org clocking for list items and headlines. Time is stored the way Emacs does it, as CLOCK
 * lines in a LOGBOOK drawer right below the entry:
 *
 *     - [ ] Write report
 *       :LOGBOOK:
 *       CLOCK: [2026-12-28 Mon 10:00]--[2026-12-28 Mon 10:30] =>  0:30
 *       :END:
 *
 * A CLOCK line without an end is a running timer, so it survives closing the app.
 */
object OrgClock {

    class Clock(val line: Int, val minutes: Int, val running: Boolean)

    /** A headline or list item, with the clocks logged directly on it. */
    class Entry(val line: Int, val title: String, val parent: Entry?, internal val level: Int, internal val indent: Int) {
        val depth: Int = if (parent == null) 0 else parent.depth + 1
        val clocks = ArrayList<Clock>()
        val running get() = clocks.any { it.running }
        /** Time logged on this entry and everything below it. */
        var total = 0
            internal set
        /** True when this entry or one below it has a clock, even a 0:00 one. */
        var clocked = false
            internal set
        internal val isItem get() = level == 0
    }

    class Outline(
        val entries: List<Entry>,
        /** For each line, the entry it belongs to. */
        val owner: List<Entry?>,
        /** Lines of the clock table, from #+BEGIN: to #+END:, if there is one. */
        val table: IntRange?,
    )

    private const val STAMP = """\[(\d{4}-\d{2}-\d{2})[^\]\d]*(\d{1,2}:\d{2})\]"""
    private val CLOCK = Regex("""^\s*CLOCK:\s*(?:$STAMP(?:--$STAMP)?)?\s*(?:=>\s*(\d+):(\d{2}))?\s*$""", RegexOption.IGNORE_CASE)
    private val COOKIE = Regex("""\s*\[(\d*/\d*|\d*%)\]""")
    private const val MAX_TITLE = 24

    fun format(minutes: Int) = "${minutes / 60}:${(minutes % 60).toString().padStart(2, '0')}"

    private fun stamp(time: Long) = SimpleDateFormat("yyyy-MM-dd EEE HH:mm", Locale.US).format(Date(time))

    private fun parseTime(date: String, time: String): Long =
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).parse("$date $time")!!.time

    private fun minutesBetween(from: Long, to: Long) = ((to - from) / 60_000).toInt().coerceAtLeast(0)

    private fun parseClock(line: String, index: Int, now: Long): Clock? {
        val m = CLOCK.matchEntire(line) ?: return null
        val (d1, t1, d2, t2, h, min) = m.destructured
        return when {
            d1.isNotEmpty() && d2.isNotEmpty() -> Clock(index, minutesBetween(parseTime(d1, t1), parseTime(d2, t2)), false)
            h.isNotEmpty() -> Clock(index, h.toInt() * 60 + min.toInt(), false)
            d1.isNotEmpty() -> Clock(index, minutesBetween(parseTime(d1, t1), now), true)
            else -> null
        }
    }

    fun outline(lines: List<String>, now: Long): Outline {
        val parsed = lines.map(OrgSyntax::parseLine)
        val entries = ArrayList<Entry>()
        val owner = ArrayList<Entry?>(lines.size)
        var current: Entry? = null
        var block: String? = null
        var drawerEnd = -1
        var tableStart = -1
        var table: IntRange? = null

        fun leaveItems(indent: Int) {
            while (current?.let { it.isItem && it.indent >= indent } == true) current = current?.parent
        }

        for ((i, p) in parsed.withIndex()) {
            val line = lines[i]
            val inBlock = block
            if (inBlock != null) {
                if (p is OrgLine.BlockEnd && p.type == inBlock) block = null
                owner += current
                continue
            }
            val indent = line.indexOfFirst { !it.isWhitespace() }
            when {
                i <= drawerEnd || p is OrgLine.Blank -> Unit
                p is OrgLine.Headline -> {
                    while (current?.let { it.isItem || it.level >= p.level } == true) current = current?.parent
                    current = Entry(i, p.title, current, p.level, 0).also { entries += it }
                    tableStart = -1
                }
                p is OrgLine.ListItem -> {
                    leaveItems(p.indent)
                    current = Entry(i, p.content, current, 0, p.indent).also { entries += it }
                }
                else -> {
                    leaveItems(indent)
                    if (p is OrgLine.BlockBegin) block = p.type
                    if (p is OrgLine.DrawerBegin) drawerEnd = drawerEnd(parsed, i)
                    if (p is OrgLine.Keyword && p.key == "BEGIN") {
                        tableStart = if (p.value.trim().substringBefore(' ').equals("clocktable", true)) i else -1
                    }
                    if (p is OrgLine.Keyword && p.key == "END" && tableStart >= 0) {
                        if (table == null) table = tableStart..i
                        tableStart = -1
                    }
                }
            }
            owner += current
            val e = current ?: continue
            val clock = parseClock(line, i, now) ?: continue
            e.clocks += clock
            var up: Entry? = e
            while (up != null) {
                up.total += clock.minutes
                up.clocked = true
                up = up.parent
            }
        }
        return Outline(entries, owner, table)
    }

    /** Index of the :END: closing the drawer opened at [begin], or -1 if it is never closed. */
    private fun drawerEnd(parsed: List<OrgLine>, begin: Int): Int {
        for (j in begin + 1 until parsed.size) when (parsed[j]) {
            OrgLine.DrawerEnd -> return j
            is OrgLine.Headline, is OrgLine.DrawerBegin -> return -1
            else -> Unit
        }
        return -1
    }

    /**
     * Index just past the planning lines and drawers that start at line [from] and belong to
     * [owner]; [from] itself when there are none.
     */
    fun attachedEnd(lines: List<String>, from: Int, owner: OrgLine): Int {
        var i = from
        while (i < lines.size) {
            val line = lines[i]
            if (owner is OrgLine.ListItem && line.indexOfFirst { !it.isWhitespace() } <= owner.indent) break
            i = when (OrgSyntax.parseLine(line)) {
                is OrgLine.Planning -> i + 1
                is OrgLine.DrawerBegin -> {
                    val end = drawerEnd(lines.map(OrgSyntax::parseLine), i)
                    if (end < 0) return i
                    end + 1
                }
                else -> return i
            }
        }
        return i
    }

    // ---------------------------------------------------------------- commands

    /** The text as lines, plus a cursor that stays on its line while lines come and go. */
    private class Buffer(text: String, pos: Int) {
        val lines = text.split('\n').toMutableList()
        var row = text.substring(0, pos).count { it == '\n' }
        val col = pos - OrgEditing.lineStart(text, pos)

        fun replace(from: Int, count: Int, new: List<String>) {
            repeat(count) { lines.removeAt(from) }
            lines.addAll(from, new)
            if (row >= from + count) row += new.size - count
            else if (row >= from + new.size) row = (from + new.size - 1).coerceAtLeast(0)
        }

        fun toEdit(): TextEdit {
            val before = (0 until row).sumOf { lines[it].length + 1 }
            return TextEdit(lines.joinToString("\n"), before + col.coerceAtMost(lines[row].length))
        }
    }

    fun isRunning(text: String): Boolean =
        text.contains("CLOCK:", ignoreCase = true) && outline(text.split('\n'), 0).entries.any { it.running }

    /**
     * Starts the timer of the entry at [pos], or stops it if it is running. Only one timer
     * runs at a time. Returns null when [pos] is not in a list item or under a headline.
     */
    fun toggle(text: String, pos: Int, now: Long): TextEdit? {
        val entry = entryAt(text, pos, now) ?: return null
        return if (entry.running) stop(text, pos, now) else start(text, pos, now)
    }

    /** C-c C-x C-i. Does nothing when the timer of this entry is already running. */
    fun start(text: String, pos: Int, now: Long): TextEdit? {
        val entry = entryAt(text, pos, now) ?: return null
        if (entry.running) return TextEdit(text, pos)
        val b = Buffer(text, pos)
        val stopped = closeAll(b, now)

        val owner = OrgSyntax.parseLine(b.lines[entry.line])
        val indent = if (owner is OrgLine.ListItem) " ".repeat(owner.indent + owner.bullet.length + 1) else ""
        val end = attachedEnd(b.lines, entry.line + 1, owner)
        val logbook = (entry.line + 1 until end).firstOrNull {
            (OrgSyntax.parseLine(b.lines[it]) as? OrgLine.DrawerBegin)?.name.equals("LOGBOOK", ignoreCase = true)
        }
        if (logbook != null) {
            val drawerIndent = b.lines[logbook].takeWhile { it.isWhitespace() }
            b.replace(logbook + 1, 0, listOf("${drawerIndent}CLOCK: [${stamp(now)}]"))
        } else {
            b.replace(end, 0, listOf("$indent:LOGBOOK:", "${indent}CLOCK: [${stamp(now)}]", "$indent:END:"))
        }
        if (stopped) refreshTable(b, now)
        return b.toEdit()
    }

    /** C-c C-x C-o. Stops whatever timer is running and refreshes the clock table, if any. */
    fun stop(text: String, pos: Int, now: Long): TextEdit {
        val b = Buffer(text, pos)
        if (closeAll(b, now)) refreshTable(b, now)
        return b.toEdit()
    }

    /**
     * To be called with the [edit] that ticked or cycled the entry at [pos] of [before]: if that
     * left the entry done, stops the timer running on it or on anything below it.
     */
    fun stopIfDone(before: String, pos: Int, edit: TextEdit, now: Long): TextEdit {
        val lines = edit.text.split('\n')
        val row = before.substring(0, pos).count { it == '\n' }
        val done = when (val p = OrgSyntax.parseLine(lines[row])) {
            is OrgLine.Headline -> OrgSyntax.isDone(p.keyword)
            is OrgLine.ListItem -> p.checkbox == 'X'
            else -> false
        }
        if (!done) return edit
        val running = outline(lines, now).entries.filter { it.running }
        val affected = running.any { r -> generateSequence(r) { it.parent }.any { it.line == row } }
        return if (affected) stop(edit.text, edit.selStart.coerceAtMost(edit.text.length), now) else edit
    }

    /**
     * Where a task command at [pos] should act: inside the drawers or planning lines of an entry
     * that is the entry's own line, so the command never rewrites a CLOCK line.
     */
    fun taskPosition(text: String, pos: Int): Int {
        val lines = text.split('\n')
        val row = text.substring(0, pos).count { it == '\n' }
        val entry = outline(lines, 0).owner[row] ?: return pos
        val end = attachedEnd(lines, entry.line + 1, OrgSyntax.parseLine(lines[entry.line]))
        return if (row > entry.line && row < end) OrgEditing.lineEnd(text, OrgEditing.lineOffset(text, entry.line)!!) else pos
    }

    private fun entryAt(text: String, pos: Int, now: Long): Entry? =
        outline(text.split('\n'), now).owner[text.substring(0, pos).count { it == '\n' }]

    private fun closeAll(b: Buffer, now: Long): Boolean {
        val open = outline(b.lines, now).entries.flatMap { it.clocks }.filter { it.running }
        for (c in open) {
            b.lines[c.line] = b.lines[c.line].trimEnd() + "--[${stamp(now)}] => " + format(c.minutes).padStart(5)
        }
        return open.isNotEmpty()
    }

    // ---------------------------------------------------------------- summary table

    /**
     * Updates the clock table, or adds one at the end of the note, and puts the cursor on it.
     * A running timer counts up to [now]. Returns null when no time has been logged.
     */
    fun report(text: String, now: Long): TextEdit? {
        val b = Buffer(text, 0)
        val o = outline(b.lines, now)
        if (o.entries.none { it.clocked }) return null
        if (o.table == null) {
            while (b.lines.isNotEmpty() && b.lines.last().isBlank()) b.lines.removeAt(b.lines.lastIndex)
            b.lines += listOf("", "#+BEGIN: clocktable :scope file", "#+END:")
        }
        refreshTable(b, now)
        b.row = outline(b.lines, now).table!!.first
        return b.toEdit()
    }

    private fun refreshTable(b: Buffer, now: Long) {
        val o = outline(b.lines, now)
        val at = o.table ?: return
        // Keep the #+BEGIN: line, which may carry parameters meant for Emacs.
        b.replace(at.first + 1, at.last - at.first - 1, tableLines(o, now))
    }

    private fun tableLines(o: Outline, now: Long): List<String> {
        val rows = o.entries.filter { it.clocked }.map { e ->
            val prefix = if (e.depth == 0) "" else "\\_" + " ".repeat(e.depth * 2 - 1)
            prefix + cellText(e.title) to format(e.total)
        }
        val total = "Total" to format(o.entries.filter { it.parent == null }.sumOf { it.total })
        val all = rows + total + ("Item" to "Time")
        val w1 = all.maxOf { it.first.length }
        val w2 = all.maxOf { it.second.length }
        fun row(r: Pair<String, String>) = "| ${r.first.padEnd(w1)} | ${r.second.padStart(w2)} |"
        val rule = "|${"-".repeat(w1 + 2)}+${"-".repeat(w2 + 2)}|"
        return listOf("#+CAPTION: Clock summary at [${stamp(now)}]", row("Item" to "Time"), rule) +
            rows.map(::row) + rule + row(total)
    }

    /** Plain, short title: links become their description, progress cookies are dropped. */
    private fun cellText(title: String): String {
        var s = title
        for (t in OrgSyntax.inline(title).asReversed()) {
            if (t.type == InlineType.LINK) s = s.replaceRange(t.start, t.end, title.substring(t.contentStart, t.contentEnd))
        }
        s = s.replace(COOKIE, "").replace('|', '¦').trim()
        return if (s.length > MAX_TITLE) s.take(MAX_TITLE - 1).trimEnd() + "…" else s
    }
}
