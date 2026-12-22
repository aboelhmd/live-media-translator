package dev.livemediatranslator.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CaptionLogTest {

    private val snap = CaptionSnapshot(
        wallTimeMs = 1_763_000_000_000,
        uptimeMs = 123_456,
        windowId = 42,
        lines = listOf("Привет, как дела?", "Line with \"quotes\" and \\ slash"),
        trigger = "event",
    )

    @Test
    fun `snapshot round-trips through one JSONL line`() {
        val line = CaptionLog.encodeSnapshot(snap)
        assertEquals(false, line.contains('\n'))
        assertEquals(snap, CaptionLog.decodeSnapshot(line))
    }

    @Test
    fun `live segment round-trips and is optional`() {
        val withDesc = snap.copy(liveSegment = "как дела?")
        assertEquals(withDesc, CaptionLog.decodeSnapshot(CaptionLog.encodeSnapshot(withDesc)))
        assertEquals(false, CaptionLog.encodeSnapshot(snap).contains("\"desc\""))
        assertNull(CaptionLog.decodeSnapshot(CaptionLog.encodeSnapshot(snap))!!.liveSegment)
    }

    @Test
    fun `non-snapshot and blank lines are skipped`() {
        val log = sequenceOf(
            """{"type":"session","t":1}""",
            "",
            CaptionLog.encodeSnapshot(snap),
            """{"type":"tree","win":42,"nodes":[]}""",
        )
        assertEquals(listOf(snap), CaptionLog.readSnapshots(log))
        assertNull(CaptionLog.decodeSnapshot("""{"type":"event"}"""))
    }

    @Test
    fun `text joins lines with newline`() {
        assertEquals("Привет, как дела?\nLine with \"quotes\" and \\ slash", snap.text)
    }
}
