package dev.livemediatranslator.core

/** One line the overlay shows: the source text and, once ready, its translation. */
data class SubtitleLine(
    val id: Long,
    val source: String,
    val translation: String?,
    /** True for committed sentences; false for the live tail. */
    val final: Boolean,
)

/**
 * What the overlay renders: the last few committed lines, oldest first,
 * plus the live tail (whose translation may lag behind its source).
 */
data class SubtitleState(
    val lines: List<SubtitleLine> = emptyList(),
    val tail: SubtitleLine? = null,
    /** Last translator error, kept until the next error replaces it. */
    val error: String? = null,
)
