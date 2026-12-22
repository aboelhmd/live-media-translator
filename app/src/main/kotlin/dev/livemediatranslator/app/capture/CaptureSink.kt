package dev.livemediatranslator.app.capture

import dev.livemediatranslator.core.CaptionSnapshot
import dev.livemediatranslator.core.LanguageGuess
import dev.livemediatranslator.core.SubtitleLine

/**
 * Where the reader service sends what it sees. Debug builds plug in
 * CaptionRecorder (logcat + JSONL); release builds get a no-op.
 * The implementation comes from CaptureSinks in the debug / release source set.
 */
interface CaptureSink {
    fun sessionStart(info: Map<String, String>)
    fun window(info: CaptionWindowLocator.WindowInfo, uptimeMs: Long)
    fun windowGone(windowId: Int, uptimeMs: Long)
    fun tree(windowId: Int, reason: String, nodes: List<CaptionWindowLocator.NodeDump>, uptimeMs: Long)
    fun event(e: CaptionEvent)
    fun snapshot(s: CaptionSnapshot, nodes: List<CaptionWindowLocator.TextNode>)
    fun language(sample: String, guesses: List<LanguageGuess>, chosen: String?)
    fun translation(line: SubtitleLine, from: String?, to: String, latencyMs: Long)
    /** The floating window was shown or hidden; [reason] says why. */
    fun overlay(visible: Boolean, reason: String)
    /** Whether Live Caption can be read changed ([state] is a CaptureState name). */
    fun health(state: String, uptimeMs: Long)
    fun close()
}

/** An accessibility event from the caption package, reduced to plain data. */
data class CaptionEvent(
    val wallTimeMs: Long,
    val uptimeMs: Long,
    val type: String,
    val contentChangeTypes: Int,
    val windowId: Int,
    val className: String?,
    val text: String,
)
