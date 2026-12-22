package dev.livemediatranslator.core

/** One language-identification candidate (BCP-47 tag, "und" = undetermined). */
data class LanguageGuess(val tag: String, val confidence: Float)

/**
 * Decides the source language from language-identification samples.
 *
 * Live Caption switches its recognizer language on its own and its dropdown
 * can disagree with the text (tr-01), so the language is detected from the
 * caption text. A sample counts only with enough text. The first confident
 * sample sets the language; changing it needs [switchSamples] confident
 * samples in a row for the same other language, so one ambiguous sentence
 * cannot flip it (ru-03: Russian once read as Bulgarian at 0.92). A confident
 * sample in another script (Cyrillic after Latin, say) switches at once:
 * that cannot be a near-miss between related languages. [fixed] (a user
 * setting) overrides detection.
 */
class SourceLanguagePolicy(
    private val minChars: Int = 30,
    private val firstConfidence: Float = 0.5f,
    private val switchConfidence: Float = 0.7f,
    private val switchSamples: Int = 2,
) {
    var fixed: String? = null

    private var detected: String? = null
    private var detectedScript: Character.UnicodeScript? = null
    private var candidate: String? = null
    private var streak = 0

    val current: String? get() = fixed ?: detected

    /**
     * Starts from a language known earlier (the last session's), so captions
     * translate at once instead of waiting for the first sample. No-op once
     * a language is detected.
     */
    fun seed(tag: String?) {
        if (detected == null) detected = tag
    }

    /** Feeds one sample; returns the current source language (null while unknown). */
    fun onSample(text: String, guesses: List<LanguageGuess>): String? {
        if (text.trim().length < minChars) return current
        val top = guesses.filter { it.tag != "und" }.maxByOrNull { it.confidence } ?: return current
        val script = dominantScript(text)
        val now = detected
        when {
            now == null -> if (top.confidence >= firstConfidence) set(top.tag, script)
            top.tag == now -> { candidate = null; streak = 0; if (script != null) detectedScript = script }
            top.confidence >= switchConfidence -> {
                streak = if (candidate == top.tag) streak + 1 else 1
                candidate = top.tag
                val otherScript = script != null && detectedScript != null && script != detectedScript
                if (otherScript || streak >= switchSamples) set(top.tag, script)
            }
            else -> { candidate = null; streak = 0 }
        }
        return current
    }

    private fun set(tag: String, script: Character.UnicodeScript?) {
        detected = tag
        detectedScript = script
        candidate = null
        streak = 0
    }
}

/** The script of at least two thirds of the letters in [text], or null if mixed or none. */
internal fun dominantScript(text: String): Character.UnicodeScript? {
    val counts = HashMap<Character.UnicodeScript, Int>()
    var i = 0
    while (i < text.length) {
        val cp = text.codePointAt(i)
        if (Character.isLetter(cp)) Character.UnicodeScript.of(cp).let { counts[it] = (counts[it] ?: 0) + 1 }
        i += Character.charCount(cp)
    }
    val top = counts.maxByOrNull { it.value } ?: return null
    return top.key.takeIf { top.value * 3 >= counts.values.sum() * 2 }
}
