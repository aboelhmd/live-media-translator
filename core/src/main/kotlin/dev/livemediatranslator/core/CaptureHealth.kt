package dev.livemediatranslator.core

/** What one full scan of the screen found. */
enum class ScanResult {
    /** No Live Caption window. */
    NONE,
    /** A Live Caption window with its caption text view. */
    READABLE,
    /** A Live Caption window showing a known prompt instead of text (e.g. "Download German"). */
    PROMPT,
    /** Something that looks like Live Caption, but not the layout we know. */
    UNRECOGNISED,
}

enum class CaptureState { OK, UNRECOGNISED }

/**
 * Turns scan results into "can we read Live Caption?". UNRECOGNISED only
 * after it has held for [holdMs] across at least [minScans] scans, so one odd
 * frame (a window mid-animation) does not raise the notice; any other result
 * clears it at once. Pure.
 */
class CaptureHealth(private val holdMs: Long = 3_000, private val minScans: Int = 3) {

    var state = CaptureState.OK
        private set

    private var badSince = -1L
    private var badScans = 0

    fun onScan(result: ScanResult, nowMs: Long): CaptureState {
        if (result != ScanResult.UNRECOGNISED) {
            badSince = -1
            badScans = 0
            state = CaptureState.OK
            return state
        }
        if (badSince < 0) badSince = nowMs
        badScans++
        if (badScans >= minScans && nowMs - badSince >= holdMs) state = CaptureState.UNRECOGNISED
        return state
    }
}
