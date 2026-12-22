package dev.livemediatranslator.core

/**
 * Caption text normalization shared by the stabilizer and the tests.
 *
 * Live Caption mixes sound tags into the text: inline in English
 * ("after that [groaning] the box opens.") and as lines of their own in Turkish
 * ("[alkış]\nMerhaba ..."). Tags are localized, so they are recognized by shape
 * (a short bracketed run), not by word.
 */
object CaptionText {

    private val TAG = Regex("""\[[^\[\]\n]{1,30}]""")
    private val SPACE = Regex("""\s+""")
    private val NON_WORD = Regex("""[^\p{L}\p{N}]+""")

    /** One word of caption text. [lineBreakBefore] marks a hard boundary. */
    data class Word(val raw: String, val key: String, val lineBreakBefore: Boolean)

    /** Removes sound tags, trims each line, drops empty lines, collapses spaces. */
    fun normalizeLines(lines: List<String>): List<String> =
        lines.flatMap { it.split('\n') }
            .map { TAG.replace(it, " ").replace(SPACE, " ").trim() }
            .filter { it.isNotEmpty() }

    /** The words of [lines] after normalization, with line boundaries kept. */
    fun words(lines: List<String>): List<Word> {
        val out = ArrayList<Word>()
        for (line in normalizeLines(lines)) {
            var first = true
            for (raw in line.split(' ')) {
                val k = key(raw)
                if (k.isEmpty() && raw.all { !it.isLetterOrDigit() } && out.isNotEmpty() && !first) {
                    // Stray punctuation ("-", "—") sticks to the previous word.
                    val prev = out.removeAt(out.lastIndex)
                    out += prev.copy(raw = prev.raw + " " + raw)
                    continue
                }
                out += Word(raw, k, lineBreakBefore = first && out.isNotEmpty())
                first = false
            }
        }
        return out
    }

    fun words(text: String?): List<Word> = if (text.isNullOrBlank()) emptyList() else words(listOf(text))

    /** Match key: lower case, letters and digits only. */
    fun key(raw: String): String = NON_WORD.replace(raw.lowercase(), "")

    fun join(words: List<Word>): String = words.joinToString(" ") { it.raw }
}
