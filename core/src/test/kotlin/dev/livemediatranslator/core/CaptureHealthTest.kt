package dev.livemediatranslator.core

import org.junit.Assert.assertEquals
import org.junit.Test

class CaptureHealthTest {

    @Test
    fun `an unrecognised layout is reported after 3 s and 3 scans`() {
        val h = CaptureHealth()
        assertEquals(CaptureState.OK, h.onScan(ScanResult.UNRECOGNISED, 0))
        assertEquals(CaptureState.OK, h.onScan(ScanResult.UNRECOGNISED, 1_000))
        assertEquals(CaptureState.OK, h.onScan(ScanResult.UNRECOGNISED, 2_000))
        assertEquals(CaptureState.UNRECOGNISED, h.onScan(ScanResult.UNRECOGNISED, 3_000))
    }

    @Test
    fun `one odd frame does not count`() {
        val h = CaptureHealth()
        h.onScan(ScanResult.UNRECOGNISED, 0)
        h.onScan(ScanResult.READABLE, 1_000)
        h.onScan(ScanResult.UNRECOGNISED, 2_000)
        assertEquals(CaptureState.OK, h.onScan(ScanResult.UNRECOGNISED, 4_000)) // only 2 bad scans since the reset
    }

    @Test
    fun `fast scans alone are not enough, time must pass too`() {
        val h = CaptureHealth()
        repeat(10) { assertEquals(CaptureState.OK, h.onScan(ScanResult.UNRECOGNISED, it * 100L)) }
    }

    @Test
    fun `a readable window, a known prompt or no window clear it at once`() {
        for (good in listOf(ScanResult.READABLE, ScanResult.PROMPT, ScanResult.NONE)) {
            val h = CaptureHealth()
            listOf(0L, 1_500, 3_000).forEach { h.onScan(ScanResult.UNRECOGNISED, it) }
            assertEquals(CaptureState.UNRECOGNISED, h.state)
            assertEquals(CaptureState.OK, h.onScan(good, 3_100))
        }
    }
}
