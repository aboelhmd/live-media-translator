package dev.livemediatranslator.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** Sanity checks on the recorded Phase 0 fixtures, not on stabilizer logic. */
class FixturesTest {

    private fun fixture(name: String): List<CaptionSnapshot> {
        val url = javaClass.classLoader.getResource("fixtures/$name")
        assumeTrue("fixture $name is not available", url != null)
        return File(url!!.toURI()).useLines { CaptionLog.readSnapshots(it) }
    }

    @Test
    fun `ru-01 parses and is in time order`() {
        val snaps = fixture("ru-01-car-battery.jsonl")
        assertEquals(632, snaps.size)
        assertTrue(snaps.zipWithNext().all { (a, b) -> b.uptimeMs >= a.uptimeMs })
        // Live Caption keeps the scrollback in one node with no line breaks.
        assertTrue(snaps.all { it.lines.size <= 1 })
        assertTrue(snaps.none { s -> s.lines.any { it.startsWith("Russian (") || it.startsWith("Download ") } })
    }

    @Test
    fun `en-01 parses and its live segment is always a suffix of the text`() {
        val snaps = fixture("en-01-office.jsonl")
        assertEquals(398, snaps.size)
        assertTrue(snaps.zipWithNext().all { (a, b) -> b.uptimeMs >= a.uptimeMs })
        val withDesc = snaps.filter { it.liveSegment != null }
        assertEquals(397, withDesc.size)
        assertTrue(withDesc.all { it.text.endsWith(it.liveSegment!!) })
    }

    @Test
    fun `tr-01 parses, sound tags sit on their own lines, live segment is a suffix`() {
        val snaps = fixture("tr-01-show.jsonl")
        assertEquals(368, snaps.size) // one empty: language picker open
        assertTrue(snaps.zipWithNext().all { (a, b) -> b.uptimeMs >= a.uptimeMs })
        assertTrue(snaps.any { it.lines.size > 1 })
        assertTrue(snaps.any { s -> s.lines.any { it == "[alkış]" || it == "[müzik]" } })
        assertTrue(snaps.all { s -> s.liveSegment == null || s.text.endsWith(s.liveSegment!!) })
    }
}
