package app.orgcards.data

import android.content.Context
import java.io.File
import java.util.UUID

/** Notes are stored one per file under files/notes/<id>.org. */
class NoteStore(context: Context) {
    val dir: File = File(context.filesDir, "notes").apply { mkdirs() }

    fun file(id: String) = File(dir, "$id.org")

    fun all(): List<Note> = (dir.listFiles { f -> f.isFile && f.name.endsWith(".org") } ?: emptyArray())
        .mapNotNull { f -> runCatching { OrgFile.read(f.nameWithoutExtension, f.readText(), f.lastModified()) }.getOrNull() }

    fun get(id: String): Note? = file(id).takeIf { it.exists() }?.let { OrgFile.read(id, it.readText(), it.lastModified()) }

    fun newId(): String = "note-" + System.currentTimeMillis().toString(36) + "-" + UUID.randomUUID().toString().take(6)

    /** Writes atomically so a crash never leaves a half-written note. */
    fun save(note: Note): Note {
        val f = file(note.id)
        val tmp = File(dir, ".${note.id}.tmp")
        tmp.writeText(OrgFile.write(note))
        if (!tmp.renameTo(f)) {
            f.delete(); tmp.renameTo(f)
        }
        return note.copy(modified = f.lastModified())
    }

    fun delete(id: String) {
        file(id).delete()
    }

    fun update(id: String, f: (Note) -> Note): Note? = get(id)?.let { save(f(it)) }
}
