package app.orgcards.data

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Converts a [Note] to and from the text of an .org file. App metadata lives in ordinary
 * in-buffer keywords at the top of the file, so the file opens cleanly in Emacs:
 *
 *     #+TITLE: Groceries
 *     #+FILETAGS: :home:shopping:
 *     #+CREATED: [2026-11-30 Mon 12:50]
 *     #+CARD_COLOR: sage
 *     #+PINNED: t
 *
 *     * TODO Buy bread
 */
object OrgFile {
    private val META = Regex("""^#\+(TITLE|FILETAGS|CREATED|CARD_COLOR|PINNED|ARCHIVED|TRASHED):[ \t]*(.*)$""", RegexOption.IGNORE_CASE)
    private const val STAMP = "yyyy-MM-dd EEE HH:mm"

    fun write(n: Note): String = buildString {
        append("#+TITLE: ").append(n.title.replace('\n', ' ').trim()).append('\n')
        if (n.tags.isNotEmpty()) append("#+FILETAGS: :").append(n.tags.joinToString(":")).append(":\n")
        append("#+CREATED: [").append(SimpleDateFormat(STAMP, Locale.US).format(Date(n.created))).append("]\n")
        if (n.color != NoteColor.DEFAULT) append("#+CARD_COLOR: ").append(n.color.key).append('\n')
        if (n.pinned) append("#+PINNED: t\n")
        if (n.archived) append("#+ARCHIVED: t\n")
        if (n.trashed) append("#+TRASHED: t\n")
        append('\n')
        append(n.body)
        if (n.body.isNotEmpty() && !n.body.endsWith('\n')) append('\n')
    }

    fun read(id: String, text: String, modified: Long): Note {
        val lines = text.replace("\r\n", "\n").split('\n')
        var i = 0
        val meta = HashMap<String, String>()
        while (i < lines.size) {
            val m = META.matchEntire(lines[i]) ?: break
            meta[m.groupValues[1].uppercase()] = m.groupValues[2].trim()
            i++
        }
        if (meta.isNotEmpty() && i < lines.size && lines[i].isEmpty()) i++
        val body = lines.drop(i).joinToString("\n").trimEnd('\n')
        val created = meta["CREATED"]?.trim('[', ']', '<', '>')?.let {
            runCatching { SimpleDateFormat(STAMP, Locale.US).parse(it)?.time }.getOrNull()
        } ?: modified
        return Note(
            id = id,
            title = meta["TITLE"].orEmpty(),
            body = body,
            color = NoteColor.of(meta["CARD_COLOR"]),
            pinned = meta["PINNED"].isTrue(),
            archived = meta["ARCHIVED"].isTrue(),
            trashed = meta["TRASHED"].isTrue(),
            tags = parseTags(meta["FILETAGS"].orEmpty()),
            created = created,
            modified = modified,
        )
    }

    /** Accepts ":a:b:" (Org style) as well as "a b, c" typed by the user. */
    fun parseTags(s: String): List<String> =
        s.split(':', ' ', ',', '\t').map { it.trim().removePrefix("#") }.filter { it.isNotEmpty() }.distinct()

    private fun String?.isTrue() = this != null && (this.equals("t", true) || this.equals("true", true) || this == "1")
}
