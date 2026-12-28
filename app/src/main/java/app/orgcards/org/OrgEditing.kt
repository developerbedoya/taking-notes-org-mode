package app.orgcards.org

/** Result of an editing command: the new text and where the selection should go. */
data class TextEdit(val text: String, val selStart: Int, val selEnd: Int = selStart)

/**
 * Org-style editing commands, written as pure functions over (text, cursor) so they are
 * independent from the Android widget and easy to test. They mirror the usual Emacs keys:
 * C-c C-t (cycle TODO), C-c C-c (toggle checkbox), M-left / M-right (promote / demote),
 * M-RET (new item / headline).
 */
object OrgEditing {

    private val COOKIE = Regex("""\[(\d*)/(\d*)\]|\[(\d*)%\]""")

    fun lineStart(text: String, pos: Int): Int = if (pos <= 0) 0 else text.lastIndexOf('\n', pos - 1) + 1

    fun lineEnd(text: String, pos: Int): Int = text.indexOf('\n', pos).let { if (it == -1) text.length else it }

    private inline fun editLine(text: String, pos: Int, f: (line: String, col: Int) -> Pair<String, Int>): TextEdit {
        val s = lineStart(text, pos)
        val e = lineEnd(text, pos)
        val (newLine, newCol) = f(text.substring(s, e), pos - s)
        val out = text.substring(0, s) + newLine + text.substring(e)
        return TextEdit(out, (s + newCol).coerceIn(s, s + newLine.length))
    }

    /** C-c C-t: (none) → TODO → DONE → (none). A plain line becomes a TODO headline. */
    fun cycleTodo(text: String, pos: Int): TextEdit {
        val r = editLine(text, pos) { line, col ->
            when (val p = OrgSyntax.parseLine(line)) {
                is OrgLine.Headline -> {
                    val stars = "*".repeat(p.level)
                    var rest = line.substring(stars.length).trimStart()
                    if (p.keyword != null) rest = rest.substring(p.keyword.length).trimStart()
                    val next = when (p.keyword) {
                        null -> "TODO"
                        in OrgSyntax.TODO_KEYWORDS -> "DONE"
                        else -> null
                    }
                    val newLine = "$stars " + (if (next != null) "$next " else "") + rest
                    newLine to (col + newLine.length - line.length).coerceIn(stars.length + 1, newLine.length)
                }
                else -> {
                    val body = line.trimStart()
                    val newLine = "* TODO $body"
                    newLine to newLine.length
                }
            }
        }
        return r.copy(text = updateCookies(r.text))
    }

    /** C-c C-c on an item: toggles its checkbox, adding one (and a bullet) if missing. */
    fun toggleCheckbox(text: String, pos: Int): TextEdit {
        val r = editLine(text, pos) { line, col ->
            when (val p = OrgSyntax.parseLine(line)) {
                is OrgLine.ListItem -> {
                    val boxAt = line.indexOf('[', p.indent + p.bullet.length)
                    if (p.checkbox != null && boxAt >= 0) {
                        val c = if (p.checkbox == 'X') ' ' else 'X'
                        (line.substring(0, boxAt + 1) + c + line.substring(boxAt + 2)) to col
                    } else {
                        val prefix = " ".repeat(p.indent) + p.bullet + " "
                        val newLine = "$prefix[ ] " + p.content
                        newLine to col + 4
                    }
                }
                is OrgLine.Headline -> line to col
                else -> {
                    val indent = line.takeWhile { it == ' ' }
                    val newLine = "$indent- [ ] " + line.trimStart()
                    newLine to col + 6
                }
            }
        }
        return r.copy(text = updateCookies(r.text))
    }

    /** Toggles the checkbox on line number [lineIndex] (used by the reading view). */
    fun toggleCheckboxAtLine(text: String, lineIndex: Int): String {
        val pos = lineOffset(text, lineIndex) ?: return text
        val p = OrgSyntax.parseLine(text.substring(pos, lineEnd(text, pos)))
        if (p !is OrgLine.ListItem || p.checkbox == null) return text
        return toggleCheckbox(text, pos).text
    }

    /** Cycles TODO state on line [lineIndex] (used by the reading view). */
    fun cycleTodoAtLine(text: String, lineIndex: Int): String {
        val pos = lineOffset(text, lineIndex) ?: return text
        return cycleTodo(text, pos).text
    }

    fun lineOffset(text: String, lineIndex: Int): Int? {
        var pos = 0
        repeat(lineIndex) {
            val nl = text.indexOf('\n', pos)
            if (nl == -1) return null
            pos = nl + 1
        }
        return pos
    }

    /** M-right: demote a headline (one more star) or indent a list item. */
    fun demote(text: String, pos: Int): TextEdit = shiftAttached(text, pos, { "  $it" }, editLine(text, pos) { line, col ->
        when (OrgSyntax.parseLine(line)) {
            is OrgLine.Headline -> "*$line" to col + 1
            is OrgLine.ListItem -> "  $line" to col + 2
            else -> "  $line" to col + 2
        }
    })

    /** M-left: promote a headline (one less star) or outdent a list item. */
    fun promote(text: String, pos: Int): TextEdit = shiftAttached(text, pos, { outdent(it) }, editLine(text, pos) { line, col ->
        when (val p = OrgSyntax.parseLine(line)) {
            is OrgLine.Headline -> if (p.level > 1) line.substring(1) to col - 1 else line to col
            else -> {
                val out = outdent(line)
                out to col - (line.length - out.length)
            }
        }
    })

    private fun outdent(line: String) = line.substring(line.takeWhile { it == ' ' }.length.coerceAtMost(2))

    /**
     * After [edit] indented or outdented the list item at [pos], moves its drawers along with
     * it, so they stay part of the item.
     */
    private fun shiftAttached(text: String, pos: Int, shift: (String) -> String, edit: TextEdit): TextEdit {
        val old = text.split('\n')
        val at = lineIndex(text, pos)
        val item = OrgSyntax.parseLine(old[at]) as? OrgLine.ListItem ?: return edit
        val end = OrgClock.attachedEnd(old, at + 1, item)
        val new = edit.text.split('\n').toMutableList()
        if (end == at + 1 || new[at] == old[at]) return edit
        for (i in at + 1 until end) new[i] = shift(new[i])
        return edit.copy(text = new.joinToString("\n"))
    }

    private fun lineIndex(text: String, pos: Int) = text.substring(0, pos).count { it == '\n' }

    /** End of the entry's own line plus the planning lines and drawers attached to it. */
    private fun entryEnd(text: String, pos: Int, entry: OrgLine): Int {
        val lines = text.split('\n')
        val last = OrgClock.attachedEnd(lines, lineIndex(text, pos) + 1, entry) - 1
        return lineEnd(text, lineOffset(text, last)!!)
    }

    /**
     * Headline button: on an empty line inserts "* "; on a headline opens a sibling headline
     * below it (M-RET); on any other line turns it into a headline.
     */
    fun heading(text: String, pos: Int): TextEdit {
        val s = lineStart(text, pos)
        val e = lineEnd(text, pos)
        val line = text.substring(s, e)
        return when (val p = OrgSyntax.parseLine(line)) {
            is OrgLine.Headline -> {
                val ins = "\n" + "*".repeat(p.level) + " "
                insert(text, entryEnd(text, pos, p), ins)
            }
            is OrgLine.ListItem -> {
                val ins = "\n" + itemPrefix(p)
                insert(text, entryEnd(text, pos, p), ins)
            }
            OrgLine.Blank -> TextEdit(text.substring(0, s) + "* " + text.substring(e), s + 2)
            else -> {
                val newLine = "* " + line.trimStart()
                TextEdit(text.substring(0, s) + newLine + text.substring(e), s + newLine.length)
            }
        }
    }

    /** Turns the current line into a plain list item, or inserts one on an empty line. */
    fun listItem(text: String, pos: Int): TextEdit = editLine(text, pos) { line, col ->
        when (OrgSyntax.parseLine(line)) {
            is OrgLine.ListItem -> line to col
            is OrgLine.Headline -> line to col
            else -> {
                val indent = line.takeWhile { it == ' ' }
                val newLine = "$indent- " + line.trimStart()
                newLine to col + 2
            }
        }
    }

    private fun itemPrefix(p: OrgLine.ListItem): String {
        val bullet = p.bullet.toIntOrNullPrefix()?.let { (n, sep) -> "${n + 1}$sep" } ?: p.bullet
        return " ".repeat(p.indent) + bullet + " " + if (p.checkbox != null) "[ ] " else ""
    }

    private fun String.toIntOrNullPrefix(): Pair<Int, Char>? {
        if (length < 2 || !last().let { it == '.' || it == ')' }) return null
        return dropLast(1).toIntOrNull()?.let { it to last() }
    }

    /**
     * Called right after the user typed a newline at [pos] (the position after '\n').
     * Continues lists and checklists; on an empty item, ends the list instead.
     * Returns null when nothing needs to change.
     */
    fun afterNewline(text: String, pos: Int): TextEdit? {
        if (pos <= 0 || text.getOrNull(pos - 1) != '\n') return null
        val prevStart = lineStart(text, pos - 1)
        val prev = text.substring(prevStart, pos - 1)
        val p = OrgSyntax.parseLine(prev) as? OrgLine.ListItem ?: return null
        return if (p.content.isBlank()) {
            // Empty item + Enter: drop the bullet and the new line, like most outliners.
            val out = text.substring(0, prevStart) + text.substring(pos)
            TextEdit(out, prevStart)
        } else {
            val ins = itemPrefix(p)
            val lines = text.split('\n').toMutableList()
            val new = lineIndex(text, pos)
            val end = OrgClock.attachedEnd(lines, new + 1, p)
            if (end > new + 1) {
                // The item has a drawer (its logged time): the new item goes below it.
                val rest = lines.removeAt(new)
                lines.add(end - 1, ins + rest)
                val out = lines.joinToString("\n")
                return TextEdit(out, lineOffset(out, end - 1)!! + ins.length)
            }
            TextEdit(text.substring(0, pos) + ins + text.substring(pos), pos + ins.length)
        }
    }

    /** Wraps the selection with an emphasis marker, or inserts an empty pair at the cursor. */
    fun wrap(text: String, start: Int, end: Int, marker: String): TextEdit {
        val a = minOf(start, end)
        val b = maxOf(start, end)
        val out = text.substring(0, a) + marker + text.substring(a, b) + marker + text.substring(b)
        return if (a == b) TextEdit(out, a + marker.length)
        else TextEdit(out, a + marker.length, b + marker.length)
    }

    private fun insert(text: String, at: Int, s: String) = insert(text, at, at, s)

    fun insert(text: String, start: Int, end: Int, s: String, cursorOffset: Int = s.length): TextEdit {
        val a = minOf(start, end)
        val b = maxOf(start, end)
        return TextEdit(text.substring(0, a) + s + text.substring(b), a + cursorOffset)
    }

    /** Inserts a link; a selected text becomes the description. */
    fun link(text: String, start: Int, end: Int): TextEdit {
        val a = minOf(start, end)
        val b = maxOf(start, end)
        val sel = text.substring(a, b)
        return if (sel.isEmpty()) insert(text, a, b, "[[https://][]]", 10)
        else {
            val s = "[[https://][$sel]]"
            TextEdit(text.substring(0, a) + s + text.substring(b), a + 10)
        }
    }

    fun sourceBlock(text: String, pos: Int): TextEdit {
        val s = lineStart(text, pos)
        val e = lineEnd(text, pos)
        val needsNl = text.substring(s, e).isNotBlank()
        val block = (if (needsNl) "\n" else "") + "#+BEGIN_SRC \n\n#+END_SRC"
        val at = if (needsNl) e else s
        val out = text.substring(0, at) + block + text.substring(e)
        return TextEdit(out, at + block.indexOf("\n\n") + 1)
    }

    /**
     * Updates "[n/m]" and "[p%]" statistics cookies on headlines and list items, counting the
     * checkboxes (or, for headlines with no checkboxes, the TODO/DONE children) below them.
     */
    fun updateCookies(text: String): String {
        if (!text.contains('[')) return text
        val lines = text.split('\n').toMutableList()
        val parsed = lines.map(OrgSyntax::parseLine)
        var changed = false
        for ((i, p) in parsed.withIndex()) {
            val line = lines[i]
            val m = COOKIE.find(line) ?: continue
            val (done, total) = when (p) {
                is OrgLine.Headline -> countUnderHeadline(parsed, i, p.level)
                is OrgLine.ListItem -> countUnderItem(parsed, i, p.indent)
                else -> continue
            }
            val replacement = if (m.groupValues[3].isNotEmpty() || m.value.endsWith("%]")) {
                "[${if (total == 0) 0 else done * 100 / total}%]"
            } else "[$done/$total]"
            if (replacement != m.value) {
                lines[i] = line.replaceRange(m.range, replacement)
                changed = true
            }
        }
        return if (changed) lines.joinToString("\n") else text
    }

    private fun countUnderHeadline(parsed: List<OrgLine>, at: Int, level: Int): Pair<Int, Int> {
        var boxes = 0; var checked = 0; var todos = 0; var dones = 0
        for (j in at + 1 until parsed.size) {
            val q = parsed[j]
            if (q is OrgLine.Headline) {
                if (q.level <= level) break
                if (q.level == level + 1 && q.keyword != null) {
                    todos++
                    if (OrgSyntax.isDone(q.keyword)) dones++
                }
                continue
            }
            if (q is OrgLine.ListItem && q.checkbox != null && !insideChildHeadline(parsed, at, j, level)) {
                boxes++
                if (q.checkbox == 'X') checked++
            }
        }
        return if (boxes > 0) checked to boxes else dones to todos
    }

    private fun insideChildHeadline(parsed: List<OrgLine>, from: Int, to: Int, level: Int): Boolean =
        (from + 1 until to).any { (parsed[it] as? OrgLine.Headline)?.let { h -> h.level > level } == true }

    private fun countUnderItem(parsed: List<OrgLine>, at: Int, indent: Int): Pair<Int, Int> {
        var boxes = 0; var checked = 0
        var childIndent = -1
        var drawer = false
        for (j in at + 1 until parsed.size) {
            val q = parsed[j]
            if (drawer || q is OrgLine.DrawerBegin) {
                drawer = q !is OrgLine.DrawerEnd
                continue
            }
            if (q is OrgLine.Blank) continue
            if (q !is OrgLine.ListItem || q.indent <= indent) break
            if (childIndent == -1) childIndent = q.indent
            if (q.indent == childIndent && q.checkbox != null) {
                boxes++
                if (q.checkbox == 'X') checked++
            }
        }
        return checked to boxes
    }
}
