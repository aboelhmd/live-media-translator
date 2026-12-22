package dev.livemediatranslator.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SourceLanguagePolicyTest {

    private val long = "x".repeat(40)
    private fun g(vararg p: Pair<String, Float>) = p.map { LanguageGuess(it.first, it.second) }

    @Test
    fun `first confident sample of enough text sets the language`() {
        val p = SourceLanguagePolicy()
        assertNull(p.onSample("коротко", g("ru" to 0.99f)))           // too short
        assertNull(p.onSample(long, g("und" to 1f)))                   // undetermined
        assertNull(p.onSample(long, g("ru" to 0.4f, "uk" to 0.3f)))    // not confident
        assertEquals("ru", p.onSample(long, g("ru" to 0.8f, "uk" to 0.1f)))
    }

    @Test
    fun `switching needs two confident samples in a row`() {
        val p = SourceLanguagePolicy()
        p.onSample(long, g("ru" to 0.9f))
        assertEquals("ru", p.onSample(long, g("tr" to 0.95f)))   // one sample is not enough
        assertEquals("ru", p.onSample(long, g("ru" to 0.9f)))    // streak broken
        assertEquals("ru", p.onSample(long, g("tr" to 0.95f)))
        assertEquals("ru", p.onSample(long, g("tr" to 0.6f)))    // not confident enough to count
        assertEquals("ru", p.onSample(long, g("tr" to 0.95f)))
        assertEquals("tr", p.onSample(long, g("tr" to 0.9f)))
    }

    @Test
    fun `a fixed language overrides detection`() {
        val p = SourceLanguagePolicy()
        p.onSample(long, g("ru" to 0.9f))
        p.fixed = "tr"
        assertEquals("tr", p.current)
        assertEquals("tr", p.onSample(long, g("en" to 0.99f)))
        p.fixed = null
        assertEquals("ru", p.current) // back to the detected one
    }

    private val latin = "Thank you so much, see you all next week."
    private val cyrillic = "Завтра мы пойдём гулять по берегу реки."

    @Test
    fun `a confident sample in another script switches at once`() {
        val p = SourceLanguagePolicy()
        assertEquals("en", p.onSample(latin, g("en" to 0.99f)))
        assertEquals("ru", p.onSample(cyrillic, g("ru" to 0.95f)))
    }

    @Test
    fun `a related language in the same script still needs two samples`() {
        val p = SourceLanguagePolicy()
        p.onSample(cyrillic, g("ru" to 0.99f))
        assertEquals("ru", p.onSample(cyrillic, g("bg" to 0.92f))) // ru-03
        assertEquals("ru", p.onSample(cyrillic, g("ru" to 0.9f)))
    }

    @Test
    fun `a seed is the language until detection says otherwise`() {
        val p = SourceLanguagePolicy()
        p.seed("ru")
        assertEquals("ru", p.current)
        assertEquals("ru", p.onSample(latin, g("en" to 0.95f)))  // script of the seed unknown: two samples
        assertEquals("en", p.onSample(latin, g("en" to 0.95f)))
        p.seed("tr")
        assertEquals("en", p.current) // seeding never overrides detection
    }

    @Test
    fun `dominant script needs two thirds of the letters`() {
        assertEquals(Character.UnicodeScript.CYRILLIC, dominantScript("Анна, Анна. ok"))
        assertNull(dominantScript("Thank you. Спасибо."))
        assertNull(dominantScript("123 ..."))
    }
}
