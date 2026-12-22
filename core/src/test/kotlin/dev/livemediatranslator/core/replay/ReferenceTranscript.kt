package dev.livemediatranslator.core.replay

import dev.livemediatranslator.core.CaptionSnapshot
import dev.livemediatranslator.core.CaptionText
import dev.livemediatranslator.core.CaptionText.Word

/**
 * Offline oracle: what the viewer finally saw, reconstructed with the whole
 * history in hand. Independent of the stabilizer's online logic.
 *
 * - A transcript lasts while the window stays the same, or while a new window
 *   starts with the old text (rotation).
 * - When Live Caption trims sentences off the front, the trimmed words are
 *   kept as they were just before the trim.
 * - The transcript's final text is its last snapshot.
 */
object ReferenceTranscript {

    private const val MATCH = 5

    fun build(snapshots: List<CaptionSnapshot>): List<List<Word>> {
        val transcripts = ArrayList<List<Word>>()
        var stitched = ArrayList<Word>()
        var prev: List<Word>? = null
        var prevWin = Int.MIN_VALUE
        for (s in snapshots) {
            val t = CaptionText.words(s.lines)
            if (t.isEmpty()) continue
            val p = prev
            if (p == null) {
                prev = t; prevWin = s.windowId; continue
            }
            val d = trimOffset(p, t, sameWindow = s.windowId == prevWin)
            if (s.windowId != prevWin && d == null) {
                transcripts += stitched + p
                stitched = ArrayList()
            } else if (d != null && d > 0) {
                stitched.addAll(p.subList(0, d))
            }
            prev = t; prevWin = s.windowId
        }
        prev?.let { transcripts += stitched + it }
        return transcripts
    }

    /**
     * Smallest d such that the new text starts with the old text from word d
     * (by key, a few words). Null when the new text does not continue the old.
     */
    fun trimOffset(p: List<Word>, t: List<Word>, sameWindow: Boolean): Int? {
        for (d in p.indices) {
            val m = minOf(MATCH, p.size - d, t.size)
            if (m < minOf(3, p.size)) break
            if ((0 until m).all { p[d + it].key == t[it].key }) return d
        }
        // Very short texts being rewritten at the start ("Пр" -> "Привет"),
        // only within one window: a new box after a pause is a new transcript.
        return if (sameWindow && p.size < 3 && t.isNotEmpty()) 0 else null
    }
}
