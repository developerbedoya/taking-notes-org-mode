package app.orgcards.org

import app.orgcards.data.Note
import app.orgcards.data.NoteColor
import app.orgcards.data.OrgFile
import org.junit.Assert.assertEquals
import org.junit.Test

class OrgFileTest {

    @Test fun roundTrip() {
        val n = Note(
            id = "x", title = "Groceries", body = "* TODO bread\n- [ ] milk",
            color = NoteColor.SAGE, pinned = true, tags = listOf("home", "food"),
            created = 1_700_000_000_000 / 60000 * 60000, modified = 5,
        )
        val text = OrgFile.write(n)
        assertEquals(n, OrgFile.read("x", text, 5))
    }

    @Test fun plainOrgFileFromEmacs() {
        val n = OrgFile.read("y", "#+STARTUP: overview\n* Heading\ntext", 1)
        assertEquals("", n.title)
        assertEquals("#+STARTUP: overview\n* Heading\ntext", n.body)
    }

    @Test fun headlineTagsAreCollected() {
        val n = Note(id = "z", body = "* a :work:\n** b :work:urgent:", tags = listOf("home"))
        assertEquals(listOf("home", "work", "urgent"), n.allTags)
    }
}
