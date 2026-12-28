package app.orgcards.data

import app.orgcards.org.OrgLine
import app.orgcards.org.OrgSyntax

data class Note(
    val id: String,
    val title: String = "",
    val body: String = "",
    val color: NoteColor = NoteColor.DEFAULT,
    val pinned: Boolean = false,
    val archived: Boolean = false,
    val trashed: Boolean = false,
    /** Tags from #+FILETAGS. */
    val tags: List<String> = emptyList(),
    val created: Long = System.currentTimeMillis(),
    val modified: Long = created,
) {
    val isEmpty get() = title.isBlank() && body.isBlank()

    /** File tags plus every tag used on a headline inside the note. */
    val allTags: List<String> by lazy {
        val inBody = body.lineSequence().mapNotNull { (OrgSyntax.parseLine(it) as? OrgLine.Headline)?.tags }.flatten()
        (tags + inBody).distinct()
    }

    /** Checkbox progress (done, total) over the whole note. */
    val checkboxes: Pair<Int, Int> by lazy {
        var done = 0; var total = 0
        for (l in body.lineSequence()) {
            val p = OrgSyntax.parseLine(l)
            if (p is OrgLine.ListItem && p.checkbox != null) {
                total++
                if (p.checkbox == 'X') done++
            }
        }
        done to total
    }

    /** Number of headlines still in a TODO-like state. */
    val openTodos: Int by lazy {
        body.lineSequence().count { OrgSyntax.isTodo((OrgSyntax.parseLine(it) as? OrgLine.Headline)?.keyword) }
    }

    val hasOpenTasks get() = openTodos > 0 || checkboxes.let { it.first < it.second }
}

/** Card colours. Kept as names in the file so they survive a theme change. */
enum class NoteColor(val key: String) {
    DEFAULT("default"), CLAY("clay"), AMBER("amber"), BUTTER("butter"), SAGE("sage"),
    TEAL("teal"), SKY("sky"), IRIS("iris"), ROSE("rose"), STONE("stone");

    companion object {
        fun of(key: String?) = entries.firstOrNull { it.key.equals(key?.trim(), ignoreCase = true) } ?: DEFAULT
    }
}
