package dev.livemediatranslator.app.capture

import android.content.Context
import dev.livemediatranslator.core.CaptionSnapshot
import dev.livemediatranslator.core.LanguageGuess
import dev.livemediatranslator.core.SubtitleLine

/** Release builds record nothing. */
object CaptureSinks {
    fun create(context: Context): CaptureSink = object : CaptureSink {
        override fun sessionStart(info: Map<String, String>) {}
        override fun window(info: CaptionWindowLocator.WindowInfo, uptimeMs: Long) {}
        override fun windowGone(windowId: Int, uptimeMs: Long) {}
        override fun tree(windowId: Int, reason: String, nodes: List<CaptionWindowLocator.NodeDump>, uptimeMs: Long) {}
        override fun event(e: CaptionEvent) {}
        override fun snapshot(s: CaptionSnapshot, nodes: List<CaptionWindowLocator.TextNode>) {}
        override fun language(sample: String, guesses: List<LanguageGuess>, chosen: String?) {}
        override fun translation(line: SubtitleLine, from: String?, to: String, latencyMs: Long) {}
        override fun overlay(visible: Boolean, reason: String) {}
        override fun health(state: String, uptimeMs: Long) {}
        override fun close() {}
    }
}
