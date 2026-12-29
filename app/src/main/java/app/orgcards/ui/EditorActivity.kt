package app.orgcards.ui

import android.app.DatePickerDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.text.format.DateUtils
import android.text.method.LinkMovementMethod
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.TooltipCompat
import androidx.core.content.ContextCompat
import androidx.core.widget.doAfterTextChanged
import app.orgcards.R
import app.orgcards.data.Note
import app.orgcards.data.NoteStore
import app.orgcards.data.OrgFile
import app.orgcards.org.OrgClock
import app.orgcards.org.OrgEditing
import app.orgcards.org.OrgHighlighter
import app.orgcards.org.OrgRenderer
import app.orgcards.org.OrgStyle
import app.orgcards.org.OrgLine
import app.orgcards.org.OrgSyntax
import app.orgcards.org.TextEdit
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.color.MaterialColors
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

class EditorActivity : AppCompatActivity() {

    private lateinit var store: NoteStore
    private lateinit var note: Note
    private var isNew = false
    /** Text as last written to disk, to avoid rewriting unchanged notes. */
    private var savedSnapshot = ""

    private lateinit var root: View
    private lateinit var toolbar: MaterialToolbar
    private lateinit var title: EditText
    private lateinit var body: EditText
    private lateinit var tagsEdit: TextView
    private lateinit var editScroll: ScrollView
    private lateinit var readScroll: ScrollView
    private lateinit var readTitle: TextView
    private lateinit var readTags: TextView
    private lateinit var readBody: TextView
    private lateinit var orgBar: View
    private lateinit var footer: TextView

    private lateinit var highlighter: OrgHighlighter
    private lateinit var renderer: OrgRenderer

    private var reading = false
    private val folded = HashSet<Int>()
    private var applying = false
    private var pendingNewline = -1
    /** Set after C-c on a hardware keyboard: the next key completes the Emacs chord. */
    private var ctrlCPrefix = false
    /** Set after C-c C-x, the prefix of the clock commands. */
    private var ctrlXPrefix = false

    /** Keeps the elapsed time of a running timer current in the reading view. */
    private val clockTick = object : Runnable {
        override fun run() {
            if (reading && OrgClock.isRunning(body.text.toString())) renderReading()
            root.postDelayed(this, 20_000)
        }
    }

    private var autosavePending = false
    /** Saves while typing, so that little is lost if the app is closed abruptly. */
    private val autosave = Runnable {
        autosavePending = false
        // Saving an empty note deletes it; while editing, it may be about to be filled again.
        if (currentNote().isEmpty) return@Runnable
        // E.g. a full disk: don't interrupt the typing, the next edit tries again.
        try { save() } catch (e: IOException) { Log.w("OrgCards", "Autosave failed", e) }
    }

    private val exportFile = registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        uri ?: return@registerForActivityResult
        runCatching {
            contentResolver.openOutputStream(uri)!!.bufferedWriter().use { it.write(OrgFile.write(currentNote())) }
        }.onSuccess { Toast.makeText(this, R.string.exported, Toast.LENGTH_SHORT).show() }
            .onFailure { Toast.makeText(this, it.message ?: it.toString(), Toast.LENGTH_LONG).show() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_editor)
        root = findViewById(R.id.root)
        applyInsets(root)

        store = NoteStore(this)
        toolbar = findViewById(R.id.toolbar)
        title = findViewById(R.id.title)
        body = findViewById(R.id.body)
        tagsEdit = findViewById(R.id.tags_edit)
        editScroll = findViewById(R.id.edit_scroll)
        readScroll = findViewById(R.id.read_scroll)
        readTitle = findViewById(R.id.read_title)
        readTags = findViewById(R.id.read_tags)
        readBody = findViewById(R.id.read_body)
        orgBar = findViewById(R.id.org_bar)
        footer = findViewById(R.id.footer)

        val style = OrgStyle.from(this)
        highlighter = OrgHighlighter(style)
        renderer = OrgRenderer(style, resources.displayMetrics.density)
        readBody.movementMethod = LinkMovementMethod.getInstance()

        // The activity is exported (for "Share to"), so never trust an id coming from outside:
        // it becomes a file name.
        val id = (savedInstanceState?.getString(EXTRA_ID)
            ?: intent.getStringExtra(EXTRA_ID).takeIf { intent.action != Intent.ACTION_SEND })
            ?.takeIf { SAFE_ID.matches(it) }
        val existing = id?.let { store.get(it) }
        if (existing != null) {
            note = existing
        } else {
            isNew = true
            note = Note(id = id ?: store.newId())
            if (intent.action == Intent.ACTION_SEND) {
                note = note.copy(
                    title = intent.getStringExtra(Intent.EXTRA_SUBJECT).orEmpty(),
                    body = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty(),
                )
            }
        }
        savedSnapshot = if (isNew) "" else OrgFile.write(note)

        title.setText(note.title)
        body.setText(note.body)
        highlighter.apply(body.text)
        body.addTextChangedListener(bodyWatcher)
        body.accessibilityDelegate = plainTextEvents
        body.setOnKeyListener { _, keyCode, event -> onHardwareKey(keyCode, event) }
        title.doAfterTextChanged { if (!applying) onEdited() }

        buildOrgBar()
        tagsEdit.setOnClickListener { editTags() }
        readTitle.setOnClickListener { setReading(false); title.requestFocus() }

        toolbar.setNavigationOnClickListener { finish() }
        toolbar.setOnMenuItemClickListener { onMenu(it.itemId); true }

        applyColor()
        updateTags()
        updatePin()
        updateFooter(edited = false)
        // Existing notes open in the reading view so tasks can be ticked straight away.
        setReading(!isNew && note.body.isNotBlank() && savedInstanceState?.getBoolean("reading") != false)
        if (isNew) body.requestFocus()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        save()
        outState.putString(EXTRA_ID, note.id)
        outState.putBoolean("reading", reading)
    }

    override fun onResume() {
        super.onResume()
        clockTick.run()
    }

    override fun onPause() {
        super.onPause()
        root.removeCallbacks(clockTick)
        root.removeCallbacks(autosave)
        autosavePending = false
        save()
    }

    // ------------------------------------------------------------------ state

    private fun currentNote(): Note = note.copy(
        title = title.text.toString().trim(),
        body = body.text.toString(),
    )

    /** Writes the note if it changed. Empty new notes are discarded, like a scratch card. */
    private fun save() {
        val n = currentNote()
        val text = OrgFile.write(n)
        if (text == savedSnapshot) return
        if (n.isEmpty && n.tags.isEmpty()) {
            if (!isNew) store.delete(n.id)
            savedSnapshot = text
            return
        }
        note = store.save(n)
        isNew = false
        savedSnapshot = text
    }

    private fun applyColor() {
        val c = cardColor(note.color)
        root.setBackgroundColor(c)
        window.decorView.setBackgroundColor(c)
    }

    private fun updatePin() {
        toolbar.menu.findItem(R.id.action_pin)?.apply {
            setIcon(if (note.pinned) R.drawable.ic_pin_filled else R.drawable.ic_pin)
            title = getString(if (note.pinned) R.string.unpin else R.string.pin)
        }
        toolbar.menu.findItem(R.id.action_archive)?.setTitle(if (note.archived) R.string.unarchive else R.string.archive)
    }

    private fun updateTags() {
        val text = note.tags.joinToString("  ") { "#$it" }
        tagsEdit.text = text
        tagsEdit.visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
        readTags.text = text
        readTags.visibility = tagsEdit.visibility
    }

    private fun updateFooter(edited: Boolean) {
        val whenText = if (edited || isNew) getString(R.string.edited, getString(R.string.edited_now))
        else getString(
            R.string.edited,
            DateUtils.getRelativeTimeSpanString(note.modified, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS),
        )
        footer.text = "$whenText  ·  ${note.id}.org"
    }

    /** The text changed: a save follows within [AUTOSAVE_MS], also during continuous typing. */
    private fun onEdited() {
        updateFooter(edited = true)
        if (autosavePending) return
        autosavePending = true
        root.postDelayed(autosave, AUTOSAVE_MS)
    }

    private fun setReading(on: Boolean) {
        reading = on
        editScroll.visibility = if (on) View.GONE else View.VISIBLE
        orgBar.visibility = if (on) View.GONE else View.VISIBLE
        readScroll.visibility = if (on) View.VISIBLE else View.GONE
        toolbar.menu.findItem(R.id.action_mode)?.apply {
            setIcon(if (on) R.drawable.ic_edit else R.drawable.ic_eye)
            title = getString(if (on) R.string.edit_mode else R.string.read_mode)
        }
        if (on) {
            hideKeyboard()
            renderReading()
        }
    }

    private fun renderReading() {
        val t = title.text.toString().trim()
        readTitle.text = t
        readTitle.visibility = if (t.isEmpty()) View.GONE else View.VISIBLE
        readBody.text = renderer.render(body.text.toString(), readActions, folded)
    }

    private val readActions = object : OrgRenderer.Actions {
        override fun toggleCheckbox(line: Int) = finishAtLine(line, OrgEditing::toggleCheckboxAtLine)
        override fun cycleTodo(line: Int) = finishAtLine(line, OrgEditing::cycleTodoAtLine)
        override fun toggleFold(line: Int) {
            if (!folded.remove(line)) folded.add(line)
            renderReading()
        }
        override fun toggleClock(line: Int) {
            OrgEditing.lineOffset(body.text.toString(), line)?.let { clock(it, OrgClock::toggle) }
        }
        override fun openLink(target: String) {
            val uri = Uri.parse(if (target.contains(':')) target else "https://$target")
            try {
                startActivity(Intent(Intent.ACTION_VIEW, uri))
            } catch (_: ActivityNotFoundException) {
                Toast.makeText(this@EditorActivity, getString(R.string.link_failed, target), Toast.LENGTH_SHORT).show()
            }
        }
    }

    /** Ticks or cycles the task on [line] from the reading view; finishing it stops its timer. */
    private fun finishAtLine(line: Int, f: (text: String, line: Int) -> String) {
        val text = body.text.toString()
        val pos = OrgEditing.lineOffset(text, line) ?: return
        replaceBody(OrgClock.stopIfDone(text, pos, TextEdit(f(text, line), 0), System.currentTimeMillis()).text)
    }

    private fun replaceBody(text: String) {
        val old = body.text.toString()
        if (text == old) return
        // Folds are kept by line number; lines may move, but the headlines stay the same.
        val before = headlineLines(old)
        val after = headlineLines(text)
        val moved = folded.mapNotNull { after.getOrNull(before.indexOf(it)) }
        folded.clear()
        folded.addAll(moved)
        applyEdit(TextEdit(text, body.selectionStart.coerceAtMost(text.length)))
        save()
        onEdited()
        renderReading()
    }

    private fun headlineLines(text: String): List<Int> =
        text.split('\n').withIndex().filter { OrgSyntax.parseLine(it.value) is OrgLine.Headline }.map { it.index }

    // ------------------------------------------------------------------ timers

    /** Runs a start/stop command on the entry at [pos] and saves right away. */
    private fun clock(pos: Int, f: (text: String, pos: Int, now: Long) -> TextEdit?) {
        val text = body.text.toString()
        val now = System.currentTimeMillis()
        val edit = f(text, pos, now)
        if (edit == null) {
            Toast.makeText(this, R.string.clock_no_entry, Toast.LENGTH_SHORT).show()
            return
        }
        if (edit.text == text) return
        if (OrgClock.isRunning(edit.text)) stopOtherNotes(now)
        applyClockEdit(edit)
    }

    /** As in Emacs, there is a single running clock, even across notes. */
    private fun stopOtherNotes(now: Long) {
        for (n in store.all()) {
            if (n.id == note.id || !OrgClock.isRunning(n.body)) continue
            store.save(n.copy(body = OrgClock.stop(n.body, 0, now).text))
            Toast.makeText(this, getString(R.string.clock_stopped_in, n.title.ifBlank { n.id }), Toast.LENGTH_SHORT).show()
        }
    }

    private fun clockReport() {
        val text = body.text.toString()
        val edit = OrgClock.report(text, System.currentTimeMillis())
        if (edit == null) {
            Toast.makeText(this, R.string.clock_nothing, Toast.LENGTH_SHORT).show()
            return
        }
        applyClockEdit(edit)
        if (reading) showTable(added = text.lines().size != edit.text.lines().size)
        Toast.makeText(this, R.string.clock_report_done, Toast.LENGTH_SHORT).show()
    }

    /** Unfolds the headlines around the clock table; a table just [added] is at the end of the note. */
    private fun showTable(added: Boolean) {
        val outline = OrgClock.outline(body.text.toString().split('\n'), System.currentTimeMillis())
        var entry = outline.table?.let { outline.owner[it.first] }
        while (entry != null) {
            folded.remove(entry.line)
            entry = entry.parent
        }
        renderReading()
        if (added) readScroll.post { readScroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun applyClockEdit(edit: TextEdit) {
        if (reading) replaceBody(edit.text)
        else {
            applyEdit(edit)
            save()
        }
    }

    // ------------------------------------------------------------------ editing

    /**
     * With any accessibility service on, Android sends the whole text to it on every key press.
     * Sending it without the highlighting makes that much cheaper, and services only need the words.
     */
    private val plainTextEvents = object : View.AccessibilityDelegate() {
        override fun onPopulateAccessibilityEvent(host: View, event: AccessibilityEvent) {
            super.onPopulateAccessibilityEvent(host, event)
            val text = event.text
            for (i in text.indices) text[i] = text[i]?.toString()
        }
        override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(host, info)
            info.text = info.text?.toString()
        }
    }

    private val bodyWatcher = object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(s: CharSequence, start: Int, before: Int, count: Int) {
            if (!applying && count == 1 && before == 0 && s[start] == '\n') pendingNewline = start + 1
        }
        override fun afterTextChanged(s: Editable) {
            if (applying) return
            val nl = pendingNewline
            pendingNewline = -1
            if (nl >= 0) OrgEditing.afterNewline(s.toString(), nl)?.let { applyEdit(it); return }
            applying = true
            highlighter.apply(s)
            applying = false
            onEdited()
        }
    }

    /**
     * Applies [edit] by replacing only the region that changed, which keeps the scroll
     * position, the IME state and the system undo history intact.
     */
    private fun applyEdit(edit: TextEdit) {
        val e = body.text
        val old = e.toString()
        val new = edit.text
        val min = minOf(old.length, new.length)
        var p = 0
        while (p < min && old[p] == new[p]) p++
        var s = 0
        while (s < min - p && old[old.length - 1 - s] == new[new.length - 1 - s]) s++
        applying = true
        e.replace(p, old.length - s, new, p, new.length - s)
        highlighter.apply(e)
        applying = false
        body.setSelection(edit.selStart.coerceIn(0, e.length), edit.selEnd.coerceIn(0, e.length))
        onEdited()
    }

    private fun command(f: (text: String, start: Int, end: Int) -> TextEdit) {
        if (!body.hasFocus()) body.requestFocus()
        val start = body.selectionStart.coerceAtLeast(0)
        val end = body.selectionEnd.coerceAtLeast(0)
        applyEdit(f(body.text.toString(), start, end))
    }

    /** A command that may finish the task at the cursor, which stops its timer. */
    private fun taskCommand(f: (text: String, pos: Int) -> TextEdit) =
        command { t, s, _ ->
            val pos = OrgClock.taskPosition(t, s)
            OrgClock.stopIfDone(t, pos, f(t, pos), System.currentTimeMillis())
        }

    private fun buildOrgBar() {
        val bar = findViewById<LinearLayout>(R.id.org_bar_buttons)
        val color = MaterialColors.getColor(bar, com.google.android.material.R.attr.colorOnSurface)
        fun button(label: String, hint: String, action: () -> Unit) {
            val b = TextView(this).apply {
                text = label
                typeface = android.graphics.Typeface.MONOSPACE
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                textSize = 15f
                setTextColor(color)
                gravity = Gravity.CENTER
                minWidth = dp(44)
                setPadding(dp(10), dp(12), dp(10), dp(12))
                background = ContextCompat.getDrawable(
                    this@EditorActivity,
                    obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground)).run {
                        getResourceId(0, 0).also { recycle() }
                    },
                )
                contentDescription = hint
                TooltipCompat.setTooltipText(this, hint)
                setOnClickListener { action() }
            }
            bar.addView(b)
        }
        button("*", "Headline / new sibling (M-RET)") { command { t, s, _ -> OrgEditing.heading(t, s) } }
        button("«", "Promote (M-←)") { command { t, s, _ -> OrgEditing.promote(t, s) } }
        button("»", "Demote (M-→)") { command { t, s, _ -> OrgEditing.demote(t, s) } }
        button("TODO", "Cycle TODO → DONE (C-c C-t)") { taskCommand(OrgEditing::cycleTodo) }
        button("[ ]", "Checkbox / toggle (C-c C-c)") { taskCommand(OrgEditing::toggleCheckbox) }
        button("⏱\uFE0E", "Start / stop timer (C-c C-x C-i / C-o)") { clockHere(OrgClock::toggle) }
        button("Σ", "Time summary table (C-c C-x C-r)") { clockReport() }
        button("-", "List item") { command { t, s, _ -> OrgEditing.listItem(t, s) } }
        button("[/]", "Progress cookie") { command { t, s, e -> OrgEditing.insert(t, s, e, "[/]").let { it.copy(text = OrgEditing.updateCookies(it.text)) } } }
        button("B", "*bold*") { command { t, s, e -> OrgEditing.wrap(t, s, e, "*") } }
        button("I", "/italic/") { command { t, s, e -> OrgEditing.wrap(t, s, e, "/") } }
        button("U", "_underline_") { command { t, s, e -> OrgEditing.wrap(t, s, e, "_") } }
        button("~", "~code~") { command { t, s, e -> OrgEditing.wrap(t, s, e, "~") } }
        button("+", "+strike+") { command { t, s, e -> OrgEditing.wrap(t, s, e, "+") } }
        button("[[]]", "Link") { command { t, s, e -> OrgEditing.link(t, s, e) } }
        button("<date>", "Timestamp") { pickDate { stamp -> command { t, s, e -> OrgEditing.insert(t, s, e, stamp) } } }
        button("SCHED", "SCHEDULED:") { pickDate { stamp -> command { t, s, e -> plannedLine(t, s, "SCHEDULED: $stamp") } } }
        button("DL", "DEADLINE:") { pickDate { stamp -> command { t, s, e -> plannedLine(t, s, "DEADLINE: $stamp") } } }
        button("SRC", "#+BEGIN_SRC block") { command { t, s, _ -> OrgEditing.sourceBlock(t, s) } }
    }

    private fun clockHere(f: (text: String, pos: Int, now: Long) -> TextEdit?) = clock(body.selectionStart.coerceAtLeast(0), f)

    /** Inserts a planning line right below the current headline (where Org expects it). */
    private fun plannedLine(text: String, pos: Int, planning: String): TextEdit {
        val e = OrgEditing.lineEnd(text, pos)
        val ins = "\n" + planning
        return TextEdit(text.substring(0, e) + ins + text.substring(e), e + ins.length)
    }

    private fun pickDate(onPicked: (String) -> Unit) {
        val c = Calendar.getInstance()
        DatePickerDialog(this, { _, y, m, d ->
            c.set(y, m, d)
            onPicked("<" + SimpleDateFormat("yyyy-MM-dd EEE", Locale.US).format(c.time) + ">")
        }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)).show()
    }

    /** Emacs-flavoured chords for hardware keyboards. */
    private fun onHardwareKey(keyCode: Int, event: KeyEvent): Boolean {
        if (event.action != KeyEvent.ACTION_DOWN || KeyEvent.isModifierKey(keyCode)) return false
        if (ctrlXPrefix) {
            ctrlXPrefix = false
            if (event.isCtrlPressed) when (keyCode) {
                KeyEvent.KEYCODE_I -> { clockHere(OrgClock::start); return true }
                KeyEvent.KEYCODE_O -> { clockHere(OrgClock::stop); return true }
                KeyEvent.KEYCODE_R -> { clockReport(); return true }
            }
        }
        if (ctrlCPrefix && event.isCtrlPressed) {
            ctrlCPrefix = false
            when (keyCode) {
                KeyEvent.KEYCODE_X -> { ctrlXPrefix = true; return true }
                KeyEvent.KEYCODE_T -> { taskCommand(OrgEditing::cycleTodo); return true }
                KeyEvent.KEYCODE_C -> { taskCommand(OrgEditing::toggleCheckbox); return true }
            }
        }
        if (event.isCtrlPressed && keyCode == KeyEvent.KEYCODE_C && body.selectionStart == body.selectionEnd) {
            ctrlCPrefix = true
            return true
        }
        if (event.isAltPressed) {
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> { command { t, s, _ -> OrgEditing.promote(t, s) }; return true }
                KeyEvent.KEYCODE_DPAD_RIGHT -> { command { t, s, _ -> OrgEditing.demote(t, s) }; return true }
                KeyEvent.KEYCODE_ENTER -> { command { t, s, _ -> OrgEditing.heading(t, s) }; return true }
            }
        }
        return false
    }

    private fun hideKeyboard() {
        currentFocus?.let { v ->
            getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                ?.hideSoftInputFromWindow(v.windowToken, 0)
            v.clearFocus()
        }
    }

    // ------------------------------------------------------------------ menu

    private fun editTags() = editTags(note.tags) { tags ->
        note = note.copy(tags = tags)
        updateTags()
        save()
    }

    private fun onMenu(id: Int) {
        when (id) {
            R.id.action_mode -> setReading(!reading)
            R.id.action_pin -> {
                note = note.copy(pinned = !note.pinned, archived = if (!note.pinned) false else note.archived)
                updatePin(); save()
            }
            R.id.action_color -> pickColor(note.color) { c -> note = note.copy(color = c); applyColor(); save() }
            R.id.action_clock_report -> clockReport()
            R.id.action_tags -> editTags()
            R.id.action_archive -> {
                note = note.copy(archived = !note.archived, pinned = false)
                save()
                Toast.makeText(this, if (note.archived) R.string.archived else R.string.unarchived, Toast.LENGTH_SHORT).show()
                finish()
            }
            R.id.action_share -> {
                val n = currentNote()
                val send = Intent(Intent.ACTION_SEND)
                    .setType("text/plain")
                    .putExtra(Intent.EXTRA_SUBJECT, n.title)
                    .putExtra(Intent.EXTRA_TEXT, OrgFile.write(n))
                startActivity(Intent.createChooser(send, getString(R.string.share)))
            }
            R.id.action_export -> {
                val base = currentNote().title.ifBlank { note.id }.replace(Regex("[^\\p{L}\\p{N}_ -]"), "").trim()
                exportFile.launch("${base.ifBlank { note.id }}.org")
            }
            R.id.action_delete -> {
                note = currentNote().copy(trashed = true, pinned = false)
                if (!note.isEmpty) store.save(note) else if (!isNew) store.delete(note.id)
                savedSnapshot = OrgFile.write(note)
                Toast.makeText(this, R.string.moved_to_trash, Toast.LENGTH_SHORT).show()
                finish()
            }
        }
    }

    companion object {
        const val EXTRA_ID = "id"
        private const val AUTOSAVE_MS = 3_000L
        private val SAFE_ID = Regex("[A-Za-z0-9_-]{1,80}")
    }
}
