package dev.livemediatranslator.core

/**
 * One read of the Live Caption window: every non-blank text line it showed at
 * that moment, top to bottom.
 *
 * @param wallTimeMs   System.currentTimeMillis() at the read.
 * @param uptimeMs     Monotonic clock (elapsedRealtime) at the read; use this
 *                     for intervals, the wall clock can jump.
 * @param windowId     Accessibility window id; changes when the caption window
 *                     is recreated.
 * @param trigger      What caused the read, e.g. "event" or "poll".
 * @param liveSegment  The part Live Caption may still rewrite, when it exposes
 *                     one (the caption node's content description: the phrase
 *                     since the last pause, always a suffix of [text]). Null
 *                     when unknown.
 */
data class CaptionSnapshot(
    val wallTimeMs: Long,
    val uptimeMs: Long,
    val windowId: Int,
    val lines: List<String>,
    val trigger: String,
    val liveSegment: String? = null,
) {
    val text: String get() = lines.joinToString("\n")
}
