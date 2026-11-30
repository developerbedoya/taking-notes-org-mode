package app.orgcards.org

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OrgSyntaxTest {

    @Test fun headlineWithKeywordPriorityAndTags() {
        val h = OrgSyntax.parseLine("** TODO [#A] Buy milk :home:errand:") as OrgLine.Headline
        assertEquals(2, h.level)
        assertEquals("TODO", h.keyword)
        assertEquals('A', h.priority)
        assertEquals("Buy milk", h.title)
        assertEquals(listOf("home", "errand"), h.tags)
    }

    @Test fun plainHeadline() {
        val h = OrgSyntax.parseLine("* Ideas") as OrgLine.Headline
        assertNull(h.keyword)
        assertEquals("Ideas", h.title)
    }

    @Test fun boldAtLineStartIsNotAHeadline() {
        assertTrue(OrgSyntax.parseLine("*bold* text") is OrgLine.Text)
    }

    @Test fun checkboxItems() {
        val a = OrgSyntax.parseLine("- [ ] eggs") as OrgLine.ListItem
        assertEquals(' ', a.checkbox)
        assertEquals("eggs", a.content)
        val b = OrgSyntax.parseLine("  1. [X] done") as OrgLine.ListItem
        assertEquals('X', b.checkbox)
        assertEquals(2, b.indent)
        assertEquals("1.", b.bullet)
        val c = OrgSyntax.parseLine("  * star item") as OrgLine.ListItem
        assertNull(c.checkbox)
    }

    @Test fun otherLineTypes() {
        assertTrue(OrgSyntax.parseLine("#+BEGIN_SRC kotlin") is OrgLine.BlockBegin)
        assertTrue(OrgSyntax.parseLine("#+end_src") is OrgLine.BlockEnd)
        assertTrue(OrgSyntax.parseLine("#+STARTUP: overview") is OrgLine.Keyword)
        assertTrue(OrgSyntax.parseLine(":PROPERTIES:") is OrgLine.DrawerBegin)
        assertTrue(OrgSyntax.parseLine(":END:") is OrgLine.DrawerEnd)
        assertTrue(OrgSyntax.parseLine("SCHEDULED: <2026-12-01 Tue>") is OrgLine.Planning)
        assertTrue(OrgSyntax.parseLine("| a | b |") is OrgLine.Table)
        assertTrue(OrgSyntax.parseLine("# comment") is OrgLine.Comment)
    }

    @Test fun inlineEmphasis() {
        val t = OrgSyntax.inline("a *b* /c d/ =e= ~f~ +g+ _h_")
        assertEquals(
            listOf(InlineType.BOLD, InlineType.ITALIC, InlineType.VERBATIM, InlineType.CODE, InlineType.STRIKE, InlineType.UNDERLINE),
            t.map { it.type },
        )
        val s = "a *b* /c d/"
        assertEquals("c d", s.substring(t[1].contentStart, t[1].contentEnd))
    }

    @Test fun emphasisNeedsBoundaries() {
        assertTrue(OrgSyntax.inline("2*3*4 and a/b/c").isEmpty())
        assertTrue(OrgSyntax.inline("* not bold *").isEmpty())
    }

    @Test fun linksAndTimestamps() {
        val s = "see [[https://orgmode.org][Org]] on <2026-11-30 Mon>"
        val t = OrgSyntax.inline(s)
        assertEquals(InlineType.LINK, t[0].type)
        assertEquals("https://orgmode.org", t[0].target)
        assertEquals("Org", s.substring(t[0].contentStart, t[0].contentEnd))
        assertEquals(InlineType.TIMESTAMP, t[1].type)
    }

    @Test fun emphasisInsideLinkIsIgnored() {
        val t = OrgSyntax.inline("[[https://x.org/a_b_c][x]]")
        assertEquals(1, t.size)
    }
}
