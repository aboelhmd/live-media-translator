package dev.livemediatranslator.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LanguageSamplerTest {

    @Test
    fun `short sentences are joined until there is enough text`() {
        val s = LanguageSampler()
        assertNull(s.onUpdate(listOf("Доброе утро."), "", languageUnknown = false))
        assertEquals("Доброе утро. Как дела. Анна, Анна.", s.onUpdate(listOf("Как дела.", "Анна, Анна."), "", languageUnknown = false))
    }

    @Test
    fun `the live tail is part of the sample`() {
        val s = LanguageSampler()
        assertEquals("Утро. Иду. Зелёным садом вдоль дороги", s.onUpdate(listOf("Утро.", "Иду."), "Зелёным садом вдоль дороги", languageUnknown = false))
    }

    @Test
    fun `tail changes are sampled only while the language is unknown`() {
        val s = LanguageSampler()
        val tail = "Мария открой мне окно в большой комнате"
        assertNull(s.onUpdate(emptyList(), tail, languageUnknown = false))
        assertEquals(tail, s.onUpdate(emptyList(), tail, languageUnknown = true))
    }

    @Test
    fun `only the last sentences count, cut at a word boundary`() {
        val s = LanguageSampler(maxChars = 40, keep = 2)
        s.onUpdate(listOf("Thank you very much."), "", languageUnknown = false)
        val sample = s.onUpdate(listOf("Завтра мы пойдём гулять, Анна.", "Я жду тебя, Анна."), "", languageUnknown = false)!!
        assertTrue(sample, "Thank" !in sample)
        assertTrue(sample, sample.length <= 40 && !sample.startsWith(" "))
        assertTrue(sample, sample.endsWith("Я жду тебя, Анна."))
    }
}
