package dev.livemediatranslator.core.replay

import dev.livemediatranslator.core.CaptionLog
import dev.livemediatranslator.core.CaptionSnapshot
import org.junit.Assume.assumeTrue
import java.io.File

/**
 * Recorded caption logs in src/test/resources/fixtures. They transcribe other
 * people's videos, so they are not in the repository; tests that need them are
 * skipped when they are absent.
 */
object Fixtures {
    val ALL = listOf("ru-01-car-battery", "ru-02-sochi", "en-01-office", "tr-01-show", "ru-03-sochi-live")

    fun load(name: String): List<CaptionSnapshot> {
        val file = if (name.endsWith(".jsonl")) name else "$name.jsonl"
        val url = javaClass.classLoader.getResource("fixtures/$file")
        assumeTrue("fixture $file is not available", url != null)
        return File(url!!.toURI()).useLines { CaptionLog.readSnapshots(it) }
    }
}
