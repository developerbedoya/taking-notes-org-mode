package app.orgcards.org

import java.text.SimpleDateFormat
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OrgClockTest {

    private fun at(time: String) = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).parse("2026-12-28 $time")!!.time

    private val logged = "- [ ] a\n  :LOGBOOK:\n  CLOCK: [2026-12-28 Mon 10:00]--[2026-12-28 Mon 10:30] =>  0:30\n  :END:"

    @Test fun startAndStopOnItem() {
        val a = OrgClock.toggle("- [ ] a\n- b", 7, at("10:00"))!!
        assertEquals("- [ ] a\n  :LOGBOOK:\n  CLOCK: [2026-12-28 Mon 10:00]\n  :END:\n- b", a.text)
        assertEquals(7, a.selStart)
        assertTrue(OrgClock.isRunning(a.text))
        val b = OrgClock.toggle(a.text, 7, at("10:30"))!!
        assertEquals("$logged\n- b", b.text)
        assertFalse(OrgClock.isRunning(b.text))
    }

    @Test fun restartReusesTheDrawerNewestFirst() {
        val r = OrgClock.toggle(logged, 0, at("11:00"))!!.text.split('\n')
        assertEquals("  CLOCK: [2026-12-28 Mon 11:00]", r[2])
        assertEquals(5, r.size)
    }

    @Test fun startingAnotherItemStopsTheFirst() {
        val a = OrgClock.toggle("- a\n- b", 0, at("10:00"))!!.text
        val b = OrgClock.toggle(a, a.length, at("11:05"))!!
        assertEquals(
            "- a\n  :LOGBOOK:\n  CLOCK: [2026-12-28 Mon 10:00]--[2026-12-28 Mon 11:05] =>  1:05\n  :END:\n" +
                "- b\n  :LOGBOOK:\n  CLOCK: [2026-12-28 Mon 11:05]\n  :END:",
            b.text,
        )
        assertEquals("- b", b.text.substring(OrgEditing.lineStart(b.text, b.selStart), b.selStart))
    }

    @Test fun cursorInsideDrawerStopsItsItem() {
        val a = OrgClock.toggle("- a", 0, at("10:00"))!!.text
        assertFalse(OrgClock.isRunning(OrgClock.toggle(a, a.length, at("10:01"))!!.text))
    }

    @Test fun headlineDrawerGoesBelowPlanning() {
        val r = OrgClock.toggle("* TODO x\nSCHEDULED: <2026-12-28 Mon>\ntext", 0, at("10:00"))!!.text
        assertEquals("* TODO x\nSCHEDULED: <2026-12-28 Mon>\n:LOGBOOK:\nCLOCK: [2026-12-28 Mon 10:00]\n:END:\ntext", r)
    }

    @Test fun textWithoutEntryHasNoTimer() {
        assertNull(OrgClock.toggle("hello", 2, at("10:00")))
        assertNull(OrgClock.toggle("- a\nhello", 6, at("10:00")))
        assertNull(OrgClock.toggle("#+BEGIN_SRC\n- a\n#+END_SRC", 13, at("10:00")))
    }

    @Test fun clocksPastMidnight() {
        val o = OrgClock.outline(listOf("- a", "  CLOCK: [2026-12-27 dom 23:50]--[2026-12-28 seg 00:20] =>  0:30"), 0)
        assertEquals(30, o.entries.single().total)
    }

    @Test fun reportSumsNestedItems() {
        val text = """
            * Work [0/2]
            - a | [[https://x.org][site]]
              CLOCK: [2026-12-28 Mon 10:00]--[2026-12-28 Mon 10:30] =>  0:30
              - child
                CLOCK: [2026-12-28 Mon 11:00]--[2026-12-28 Mon 12:15] =>  1:15
            - untimed
        """.trimIndent()
        val r = OrgClock.report(text, at("13:00"))!!
        val table = """
            #+BEGIN: clocktable :scope file
            #+CAPTION: Clock summary at [2026-12-28 Mon 13:00]
            | Item        | Time |
            |-------------+------|
            | Work        | 1:45 |
            | \_ a ¦ site | 1:45 |
            | \_   child  | 1:15 |
            |-------------+------|
            | Total       | 1:45 |
            #+END:
        """.trimIndent()
        assertEquals("$text\n\n$table", r.text)
        // Updating replaces the table in place, keeping what follows.
        val again = OrgClock.report(r.text + "\nafter", at("13:00"))!!
        assertEquals(r.text + "\nafter", again.text)
    }

    @Test fun stoppingRefreshesTheTable() {
        val running = OrgClock.toggle("- a", 0, at("10:00"))!!.text
        val withTable = OrgClock.report(running, at("10:10"))!!.text
        assertTrue(withTable.contains("| Total | 0:10 |"))
        assertTrue(OrgClock.toggle(withTable, 0, at("10:45"))!!.text.contains("| Total | 0:45 |"))
    }

    @Test fun reportNeedsClocks() = assertNull(OrgClock.report("- a", at("10:00")))

    @Test fun enterAndNewItemGoBelowTheDrawer() {
        val typed = logged.replaceFirst("- [ ] a\n", "- [ ] a\n\n")
        val r = OrgEditing.afterNewline(typed, 8)!!
        assertEquals("$logged\n- [ ] ", r.text)
        assertEquals(r.text.length, r.selStart)
        assertEquals("$logged\n- [ ] ", OrgEditing.heading(logged, 3).text)
    }

    @Test fun drawerMovesWithItsItem() {
        val r = OrgEditing.demote(logged, 0).text
        assertEquals(logged.split('\n').joinToString("\n") { "  $it" }, r)
        assertEquals(logged, OrgEditing.promote(r, 2).text)
    }

    @Test fun cookiesSkipDrawers() {
        val text = "- p [/]\n  :LOGBOOK:\n  CLOCK: [2026-12-28 Mon 10:00]\n  :END:\n  - [X] a\n  - [ ] b"
        assertTrue(OrgEditing.updateCookies(text).startsWith("- p [1/2]"))
    }
}
