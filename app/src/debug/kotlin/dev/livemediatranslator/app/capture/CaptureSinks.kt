package dev.livemediatranslator.app.capture

import android.content.Context

/** Debug builds record to logcat and JSONL. */
object CaptureSinks {
    fun create(context: Context): CaptureSink = CaptionRecorder(context.applicationContext)
}
