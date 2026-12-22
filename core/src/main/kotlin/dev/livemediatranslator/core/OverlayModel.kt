package dev.livemediatranslator.core

data class OverlayConfig(
    /**
     * Committed translations kept above the tail. More than a box can show:
     * the window keeps as many whole ones as fit, so a bigger box shows
     * more history and a smaller one only the newest.
     */
    val committedLines: Int = 12,
    /** Hide this long after the content last changed. */
    val hideAfterMs: Long = 5_000,
)

/** One entry of the overlay: a committed translation ([final]) or the tail's, with its [source]. */
data class OverlayLine(val id: Long, val text: String, val final: Boolean, val source: String = "")

/**
 * What the floating window shows. [error] is set only while the newest text
 * waits for a translation that failed; the window shows it after [lines].
 */
data class OverlayContent(val lines: List<OverlayLine>, val error: String?, val visible: Boolean) {
    companion object {
        val HIDDEN = OverlayContent(emptyList(), null, visible = false)
    }
}

/**
 * Decides what the overlay shows and when, from the scheduler's
 * [SubtitleState]. Pure: the caller samples it on every state change and on a
 * timer, so the hide rule can fire.
 *
 * - The last [OverlayConfig.committedLines] committed translations, oldest
 *   first, then the live tail's translation. Lines without a translation yet
 *   are skipped (it usually arrives within 100 ms).
 * - Hidden [OverlayConfig.hideAfterMs] after the content last changed, at once
 *   when the caption window goes away, and whenever there is nothing to show.
 *   While an error shows, new untranslated speech counts as a change, so the
 *   error stays up as long as people talk.
 * - `hold` (the user pinned the box, or its controls are open) keeps it up
 *   whenever there is something to show.
 */
class OverlayModel(private val config: OverlayConfig = OverlayConfig()) {

    private var last: Triple<List<OverlayLine>, String?, String?>? = null
    private var lastChangeMs = 0L

    fun update(state: SubtitleState, captionWindowPresent: Boolean, nowMs: Long, hold: Boolean = false): OverlayContent {
        val lines = state.lines
            .mapNotNull { l -> l.translation?.takeIf { it.isNotBlank() }?.let { OverlayLine(l.id, it, final = true, source = l.source) } }
            .takeLast(config.committedLines) +
            listOfNotNull(state.tail?.takeIf { it.source.isNotBlank() }?.translation?.takeIf { it.isNotBlank() }
                ?.let { OverlayLine(-1, it, final = false, source = state.tail.source) })
        val newest = state.tail?.takeIf { it.source.isNotBlank() } ?: state.lines.lastOrNull()
        val error = state.error?.takeIf { newest != null && newest.translation == null }

        val key = Triple(lines, error, error?.let { newest?.source })
        if (key != last) {
            last = key
            lastChangeMs = nowMs
        }
        val something = lines.isNotEmpty() || error != null
        val visible = something && (hold || captionWindowPresent && nowMs - lastChangeMs < config.hideAfterMs)
        return OverlayContent(lines, error, visible)
    }
}
