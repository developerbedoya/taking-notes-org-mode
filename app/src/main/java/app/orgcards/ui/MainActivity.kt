package app.orgcards.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.Menu
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.GravityCompat
import androidx.core.widget.doAfterTextChanged
import androidx.drawerlayout.widget.DrawerLayout
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.StaggeredGridLayoutManager
import app.orgcards.R
import app.orgcards.data.Note
import app.orgcards.data.NoteStore
import app.orgcards.data.OrgFile
import app.orgcards.org.OrgRenderer
import app.orgcards.org.OrgStyle
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton
import com.google.android.material.navigation.NavigationView
import com.google.android.material.snackbar.Snackbar

class MainActivity : AppCompatActivity() {

    private sealed class Filter {
        object Notes : Filter()
        object Tasks : Filter()
        object Archive : Filter()
        object Trash : Filter()
        data class Tag(val name: String) : Filter()
    }

    private lateinit var store: NoteStore
    private lateinit var adapter: NotesAdapter
    private lateinit var drawer: DrawerLayout
    private lateinit var nav: NavigationView
    private lateinit var list: RecyclerView
    private lateinit var empty: TextView
    private lateinit var fab: ExtendedFloatingActionButton
    private lateinit var search: EditText
    private lateinit var sectionRow: View
    private lateinit var sectionTitle: TextView
    private lateinit var sectionAction: Button
    private lateinit var layoutButton: ImageButton

    private var notes: List<Note> = emptyList()
    private var filter: Filter = Filter.Notes
    private var grid = true

    private val importFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(::importOrg)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        applyInsets(findViewById(R.id.content))

        store = NoteStore(this)
        drawer = findViewById(R.id.drawer)
        nav = findViewById(R.id.nav)
        list = findViewById(R.id.list)
        empty = findViewById(R.id.empty)
        fab = findViewById(R.id.fab)
        search = findViewById(R.id.search)
        sectionRow = findViewById(R.id.section_row)
        sectionTitle = findViewById(R.id.section_title)
        sectionAction = findViewById(R.id.btn_section_action)
        layoutButton = findViewById(R.id.btn_layout)

        grid = getPreferences(MODE_PRIVATE).getBoolean("grid", true)

        val renderer = OrgRenderer(OrgStyle.from(this), resources.displayMetrics.density)
        adapter = NotesAdapter(renderer, ::open, ::quickActions)
        list.adapter = adapter
        applyLayout()

        findViewById<ImageButton>(R.id.btn_menu).setOnClickListener { drawer.openDrawer(GravityCompat.START) }
        layoutButton.setOnClickListener {
            grid = !grid
            getPreferences(MODE_PRIVATE).edit().putBoolean("grid", grid).apply()
            applyLayout()
        }
        search.doAfterTextChanged { refresh() }
        fab.setOnClickListener { startActivity(Intent(this, EditorActivity::class.java)) }
        list.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
                if (dy > 8) fab.shrink() else if (dy < -8) fab.extend()
            }
        })

        nav.setNavigationItemSelectedListener { item ->
            when (item.itemId) {
                ID_NOTES -> filter = Filter.Notes
                ID_TASKS -> filter = Filter.Tasks
                ID_ARCHIVE -> filter = Filter.Archive
                ID_TRASH -> filter = Filter.Trash
                ID_IMPORT -> importFile.launch(arrayOf("*/*"))
                else -> filter = Filter.Tag(item.title.toString().removePrefix("#"))
            }
            drawer.closeDrawers()
            refresh()
            true
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    drawer.isDrawerOpen(GravityCompat.START) -> drawer.closeDrawers()
                    search.text.isNotEmpty() -> search.setText("")
                    filter != Filter.Notes -> { filter = Filter.Notes; refresh() }
                    else -> { isEnabled = false; onBackPressedDispatcher.onBackPressed() }
                }
            }
        })
    }

    override fun onResume() {
        super.onResume()
        reload()
    }

    private fun reload() {
        notes = store.all()
        buildNav()
        refresh()
    }

    private fun applyLayout() {
        list.layoutManager = StaggeredGridLayoutManager(if (grid) 2 else 1, StaggeredGridLayoutManager.VERTICAL)
        layoutButton.setImageResource(if (grid) R.drawable.ic_list else R.drawable.ic_grid)
    }

    private fun buildNav() {
        val m = nav.menu
        m.clear()
        m.add(G_MAIN, ID_NOTES, 0, R.string.nav_notes).setIcon(R.drawable.ic_note)
        m.add(G_MAIN, ID_TASKS, 1, R.string.nav_tasks).setIcon(R.drawable.ic_task)
        val tags = notes.filter { !it.trashed }.flatMap { it.allTags }.distinct().sortedBy { it.lowercase() }
        if (tags.isNotEmpty()) {
            val sub = m.addSubMenu(G_TAGS, Menu.NONE, 2, R.string.nav_tags)
            tags.forEachIndexed { i, t -> sub.add(G_TAGS, ID_TAG_BASE + i, i, "#$t").setIcon(R.drawable.ic_label).isCheckable = true }
        }
        val more = m.addSubMenu(G_MORE, Menu.NONE, 3, " ")
        more.add(G_MORE, ID_ARCHIVE, 0, R.string.nav_archive).setIcon(R.drawable.ic_archive)
        more.add(G_MORE, ID_TRASH, 1, R.string.nav_trash).setIcon(R.drawable.ic_delete)
        more.add(G_MORE, ID_IMPORT, 2, R.string.nav_import).setIcon(R.drawable.ic_import).isCheckable = false
        m.setGroupCheckable(G_MAIN, true, true)
    }

    private fun refresh() {
        val q = search.text.toString().trim().lowercase()
        val base = when (val f = filter) {
            Filter.Notes -> notes.filter { !it.archived && !it.trashed }
            Filter.Tasks -> notes.filter { !it.archived && !it.trashed && it.hasOpenTasks }
            Filter.Archive -> notes.filter { it.archived && !it.trashed }
            Filter.Trash -> notes.filter { it.trashed }
            is Filter.Tag -> notes.filter { !it.trashed && f.name in it.allTags }
        }
        val matched = if (q.isEmpty()) base else base.filter {
            it.title.lowercase().contains(q) || it.body.lowercase().contains(q) ||
                it.allTags.any { t -> t.lowercase().contains(q.removePrefix("#")) }
        }
        val sorted = matched.sortedWith(compareByDescending<Note> { it.modified })
        val usesPins = filter == Filter.Notes || filter is Filter.Tag || filter == Filter.Tasks
        val pinned = if (usesPins) sorted.filter { it.pinned } else emptyList()
        val others = sorted - pinned.toSet()
        adapter.rows = buildList {
            if (pinned.isNotEmpty()) {
                add(Row.Header(getString(R.string.pinned)))
                pinned.forEach { add(Row.Card(it)) }
                if (others.isNotEmpty()) add(Row.Header(getString(R.string.others)))
            }
            others.forEach { add(Row.Card(it)) }
        }

        empty.visibility = if (matched.isEmpty()) View.VISIBLE else View.GONE
        empty.text = getString(
            when {
                q.isNotEmpty() -> R.string.empty_search
                filter == Filter.Trash -> R.string.empty_trash
                else -> R.string.empty_notes
            }
        )

        val title = when (val f = filter) {
            Filter.Notes -> null
            Filter.Tasks -> getString(R.string.nav_tasks)
            Filter.Archive -> getString(R.string.nav_archive)
            Filter.Trash -> getString(R.string.nav_trash)
            is Filter.Tag -> "#${f.name}"
        }
        sectionRow.visibility = if (title == null) View.GONE else View.VISIBLE
        sectionTitle.text = title
        val trashAction = filter == Filter.Trash && matched.isNotEmpty()
        sectionAction.visibility = if (trashAction) View.VISIBLE else View.GONE
        sectionAction.setText(R.string.empty_trash_action)
        sectionAction.setOnClickListener { confirmEmptyTrash() }
        if (filter == Filter.Trash || filter == Filter.Archive) fab.hide() else fab.show()

        val checkedId = when (filter) {
            Filter.Notes -> ID_NOTES
            Filter.Tasks -> ID_TASKS
            Filter.Archive -> ID_ARCHIVE
            Filter.Trash -> ID_TRASH
            is Filter.Tag -> null
        }
        for (i in 0 until nav.menu.size()) nav.menu.getItem(i).isChecked = false
        checkedId?.let { nav.menu.findItem(it)?.isChecked = true }
    }

    private fun open(n: Note) {
        if (n.trashed) {
            MaterialAlertDialogBuilder(this)
                .setTitle(n.title.ifBlank { getString(R.string.nav_trash) })
                .setPositiveButton(R.string.restore) { _, _ -> store.update(n.id) { it.copy(trashed = false) }; reload() }
                .setNegativeButton(R.string.delete_forever) { _, _ -> store.delete(n.id); reload() }
                .setNeutralButton(R.string.cancel, null)
                .show()
            return
        }
        startActivity(Intent(this, EditorActivity::class.java).putExtra(EditorActivity.EXTRA_ID, n.id))
    }

    /** Long press on a card: the common actions without opening the note. */
    private fun quickActions(n: Note) {
        if (n.trashed) return open(n)
        val labels = arrayOf(
            getString(if (n.pinned) R.string.unpin else R.string.pin),
            getString(R.string.color),
            getString(if (n.archived) R.string.unarchive else R.string.archive),
            getString(R.string.delete),
        )
        MaterialAlertDialogBuilder(this)
            .setTitle(n.title.ifBlank { null })
            .setItems(labels) { _, which ->
                when (which) {
                    0 -> { store.update(n.id) { it.copy(pinned = !it.pinned) }; reload() }
                    1 -> pickColor(n.color) { c -> store.update(n.id) { it.copy(color = c) }; reload() }
                    2 -> {
                        store.update(n.id) { it.copy(archived = !it.archived, pinned = false) }
                        reload()
                        if (!n.archived) undoable(R.string.archived) { store.update(n.id) { it.copy(archived = false, pinned = n.pinned) } }
                    }
                    3 -> {
                        store.update(n.id) { it.copy(trashed = true) }
                        reload()
                        undoable(R.string.moved_to_trash) { store.update(n.id) { it.copy(trashed = false) } }
                    }
                }
            }
            .show()
    }

    private fun undoable(msg: Int, undo: () -> Unit) {
        Snackbar.make(findViewById(R.id.content), msg, Snackbar.LENGTH_LONG)
            .setAction(R.string.undo) { undo(); reload() }
            .setAnchorView(fab.takeIf { it.isShown })
            .show()
    }

    private fun confirmEmptyTrash() {
        MaterialAlertDialogBuilder(this)
            .setMessage(R.string.empty_trash_confirm)
            .setPositiveButton(R.string.empty_trash_action) { _, _ ->
                notes.filter { it.trashed }.forEach { store.delete(it.id) }
                reload()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun importOrg(uri: Uri) {
        runCatching {
            val text = contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText() }
            val name = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }?.substringBeforeLast('.') ?: ""
            val id = store.newId()
            val parsed = OrgFile.read(id, text, System.currentTimeMillis())
            val note = parsed.copy(
                title = parsed.title.ifBlank { name },
                created = System.currentTimeMillis(),
                archived = false,
                trashed = false,
            )
            store.save(note)
            note
        }.onSuccess {
            Toast.makeText(this, getString(R.string.imported, it.title), Toast.LENGTH_SHORT).show()
            filter = Filter.Notes
            reload()
        }.onFailure {
            Toast.makeText(this, it.message ?: it.toString(), Toast.LENGTH_LONG).show()
        }
    }

    companion object {
        private const val G_MAIN = 1
        private const val G_TAGS = 2
        private const val G_MORE = 3
        private const val ID_NOTES = 1
        private const val ID_TASKS = 2
        private const val ID_ARCHIVE = 3
        private const val ID_TRASH = 4
        private const val ID_IMPORT = 5
        private const val ID_TAG_BASE = 100
    }
}
