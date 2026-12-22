package dev.livemediatranslator.core

/**
 * Picks the text to run language identification on. Captions often come in
 * short sentences ("Да, Анна."), too short to identify one by one, so a
 * sample is the last [keep] committed sentences plus the live tail, cut to
 * the last [maxChars] at a word boundary. It is taken on every commit, and
 * on tail changes too while the language is unknown. Null when there is
 * less than [minChars] of text.
 */
class LanguageSampler(
    private val minChars: Int = 30,
    private val maxChars: Int = 120,
    private val keep: Int = 3,
) {
    private val recent = ArrayDeque<String>()

    fun onUpdate(committed: List<String>, tail: String, languageUnknown: Boolean): String? {
        for (c in committed) {
            if (c.isBlank()) continue
            recent.addLast(c.trim())
            if (recent.size > keep) recent.removeFirst()
        }
        if (committed.isEmpty() && !languageUnknown) return null
        val all = (recent + tail.trim()).filter { it.isNotEmpty() }.joinToString(" ")
        val text = if (all.length <= maxChars) all else all.takeLast(maxChars).let { cut ->
            val space = cut.indexOf(' ')
            if (space in 0 until cut.length - 1) cut.substring(space + 1) else cut
        }
        return text.takeIf { it.length >= minChars }
    }
}
