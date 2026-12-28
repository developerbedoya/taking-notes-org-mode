package app.orgcards.org

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OrgEditingTest {

    @Test fun cycleTodo() {
        val a = OrgEditing.cycleTodo("* Task", 3)
        assertEquals("* TODO Task", a.text)
        val b = OrgEditing.cycleTodo(a.text, 8)
        assertEquals("* DONE Task", b.text)
        val c = OrgEditing.cycleTodo(b.text, 8)
        assertEquals("* Task", c.text)
    }

    @Test fun cycleTodoKeepsPriorityAndTags() {
        assertEquals("** DONE [#B] x :t:", OrgEditing.cycleTodo("** TODO [#B] x :t:", 0).text)
    }

    @Test fun cycleTodoOnPlainLineMakesHeadline() {
        assertEquals("a\n* TODO buy", OrgEditing.cycleTodo("a\nbuy", 3).text)
    }

    @Test fun toggleCheckbox() {
        assertEquals("- [X] a", OrgEditing.toggleCheckbox("- [ ] a", 0).text)
        assertEquals("- [ ] a", OrgEditing.toggleCheckbox("- [X] a", 0).text)
        assertEquals("- [ ] a", OrgEditing.toggleCheckbox("- a", 0).text)
        assertEquals("- [ ] a", OrgEditing.toggleCheckbox("a", 0).text)
    }

    @Test fun cookiesFollowCheckboxes() {
        val text = "* Shopping [/]\n- [X] a\n- [ ] b\n- [ ] c"
        assertEquals("* Shopping [2/3]\n- [X] a\n- [X] b\n- [ ] c", OrgEditing.toggleCheckboxAtLine(text, 2))
        val pct = "* S [%]\n- [X] a\n- [ ] b"
        assertEquals("* S [50%]\n- [X] a\n- [ ] b", OrgEditing.updateCookies(pct))
    }

    @Test fun cookiesCountTodoChildren() {
        val text = "* Project [/]\n** TODO a\n** DONE b\n*** TODO deep"
        assertEquals("* Project [1/2]\n** TODO a\n** DONE b\n*** TODO deep", OrgEditing.updateCookies(text))
    }

    @Test fun promoteDemote() {
        assertEquals("** a", OrgEditing.demote("* a", 0).text)
        assertEquals("* a", OrgEditing.promote("** a", 0).text)
        assertEquals("* a", OrgEditing.promote("* a", 0).text)
        assertEquals("  - a", OrgEditing.demote("- a", 0).text)
        assertEquals("- a", OrgEditing.promote("  - a", 3).text)
    }

    @Test fun newlineContinuesLists() {
        val t = "- [X] a\n"
        val r = OrgEditing.afterNewline(t, t.length)!!
        assertEquals("- [X] a\n- [ ] ", r.text)
        assertEquals(r.text.length, r.selStart)

        val n = "  3. x\n"
        assertEquals("  3. x\n  4. ", OrgEditing.afterNewline(n, n.length)!!.text)
    }

    @Test fun newlineOnEmptyItemEndsList() {
        val t = "- a\n- \n"
        val r = OrgEditing.afterNewline(t, t.length)!!
        assertEquals("- a\n", r.text)
        assertEquals(4, r.selStart)
    }

    @Test fun newlineOnTextDoesNothing() {
        assertNull(OrgEditing.afterNewline("hello\n", 6))
    }

    @Test fun headingCommand() {
        assertEquals("** a\n** ", OrgEditing.heading("** a", 1).text)
        assertEquals("* ", OrgEditing.heading("", 0).text)
        assertEquals("* text", OrgEditing.heading("text", 2).text)
    }

    @Test fun wrapSelection() {
        val r = OrgEditing.wrap("make bold", 5, 9, "*")
        assertEquals("make *bold*", r.text)
        assertEquals(6, r.selStart)
        assertEquals(10, r.selEnd)
    }
}
