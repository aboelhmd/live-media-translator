package dev.livemediatranslator.core

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TranslationSchedulerTest {

    private var nextId = 1L
    private fun sentence(text: String) = Sentence(nextId++, text, 0, 0, 0, CommitReason.PUNCTUATION)
    private fun update(tail: String, vararg committed: String) =
        StabilizerUpdate(committed.map(::sentence), tail)

    private fun TestScope.scheduler(fake: FakeTranslator) =
        TranslationScheduler(fake, backgroundScope, "ru", "en", clock = { testScheduler.currentTime })

    @Test
    fun `committed sentences are translated once each, in order`() = runTest {
        val fake = FakeTranslator(delayMs = 100)
        val s = scheduler(fake)
        s.submit(update("", "Один.", "Два.", "Три.", "Четыре."))
        advanceTimeBy(1000); runCurrent()
        assertEquals(listOf("Один.", "Два.", "Три.", "Четыре."), fake.calls)
        val lines = s.state.value.lines
        assertEquals(listOf("Один.", "Два.", "Три.", "Четыре."), lines.map { it.source }) // up to keepLines (12)
        assertEquals(listOf("EN<Один.>", "EN<Два.>", "EN<Три.>", "EN<Четыре.>"), lines.map { it.translation })
        assertTrue(lines.all { it.final })
    }

    @Test
    fun `repeated text hits the cache`() = runTest {
        val fake = FakeTranslator()
        val s = scheduler(fake)
        s.submit(update("", "Да."))
        advanceTimeBy(500); runCurrent()
        s.submit(update("", "Да."))
        advanceTimeBy(500); runCurrent()
        assertEquals(listOf("Да."), fake.calls)
        assertEquals("EN<Да.>", s.state.value.lines.last().translation)
    }

    @Test
    fun `a sentence committed while its text is in flight as the tail is not sent again`() = runTest {
        val fake = FakeTranslator(delayMs = 300)
        val s = scheduler(fake)
        s.submit(update("Привет всем."))
        advanceTimeBy(401); runCurrent()                 // tail request sent
        s.submit(update("", "Привет всем.")); runCurrent() // committed 1 ms later
        advanceTimeBy(500); runCurrent()
        assertEquals(listOf("Привет всем."), fake.calls)
        assertEquals("EN<Привет всем.>", s.state.value.lines.last().translation)
    }

    @Test
    fun `tail is translated 400 ms after it stops changing`() = runTest {
        val fake = FakeTranslator(delayMs = 50)
        val s = scheduler(fake)
        s.submit(update("Привет"))
        runCurrent()
        assertEquals("Привет", s.state.value.tail?.source)
        assertNull(s.state.value.tail?.translation)
        advanceTimeBy(399); runCurrent()
        assertTrue(fake.calls.isEmpty())
        advanceTimeBy(2); runCurrent()
        assertEquals(listOf("Привет"), fake.calls)
        advanceTimeBy(100); runCurrent()
        assertEquals("EN<Привет>", s.state.value.tail?.translation)
    }

    @Test
    fun `continuously changing tail is translated at least every 1500 ms`() = runTest {
        val fake = FakeTranslator(delayMs = 50)
        val s = scheduler(fake)
        var text = "слово"
        repeat(16) { // a change every 200 ms for 3.2 s: the debounce alone would never fire
            s.submit(update(text)); runCurrent()
            advanceTimeBy(200)
            text += " ещё"
        }
        runCurrent()
        assertEquals(2, fake.calls.size)
        assertTrue(fake.calls[0].split(' ').size in 7..9)   // fired at ~1.5 s
        assertTrue(fake.calls[1].split(' ').size in 14..16) // fired at ~3.0 s
    }

    @Test
    fun `a stale tail result is dropped`() = runTest {
        val fake = FakeTranslator(delayMs = 1000) // slow engine
        val s = scheduler(fake)
        s.submit(update("старый")); runCurrent()
        advanceTimeBy(401); runCurrent()          // request "старый" in flight
        s.submit(update("старый новый")); runCurrent()
        advanceTimeBy(401); runCurrent()          // newer request replaces it
        advanceTimeBy(2000); runCurrent()
        assertEquals(listOf("старый", "старый новый"), fake.calls)
        assertEquals("EN<старый новый>", s.state.value.tail?.translation)
    }

    @Test
    fun `no tail request once the tail has been committed`() = runTest {
        val fake = FakeTranslator(delayMs = 50)
        val s = scheduler(fake)
        s.submit(update("Привет")); runCurrent()
        advanceTimeBy(200)
        s.submit(update("", "Привет.")); runCurrent()
        advanceTimeBy(2000); runCurrent()
        assertEquals(listOf("Привет."), fake.calls)
        assertNull(s.state.value.tail)
    }

    @Test
    fun `a failing translation shows an error and the next sentence still translates`() = runTest {
        val fake = FakeTranslator(delayMs = 50, failOn = setOf("Плохо."))
        val s = scheduler(fake)
        s.submit(update("", "Плохо.", "Хорошо."))
        advanceTimeBy(1000); runCurrent()
        val lines = s.state.value.lines
        assertNull(lines[0].translation)
        assertEquals("EN<Хорошо.>", lines[1].translation)
        assertTrue(s.state.value.error!!.contains("model missing"))
    }

    @Test
    fun `nothing is translated until the source language is known`() = runTest {
        val fake = FakeTranslator(delayMs = 50)
        val s = TranslationScheduler(fake, backgroundScope, null, "en", clock = { testScheduler.currentTime })
        s.submit(update("хвост", "Первое."))
        advanceTimeBy(2000); runCurrent()
        assertTrue(fake.calls.isEmpty())
        s.setLanguages("ru", "en")
        advanceTimeBy(1000); runCurrent()
        assertEquals(listOf("Первое.", "хвост"), fake.calls)
        assertEquals("EN<хвост>", s.state.value.tail?.translation)
    }

    @Test
    fun `a language switch translates new text with the new pair`() = runTest {
        val fake = FakeTranslator(delayMs = 50)
        val s = scheduler(fake)
        s.submit(update("", "Merhaba."))
        advanceTimeBy(500); runCurrent()
        s.setLanguages("tr", "en")
        s.submit(update("", "Merhaba."))
        advanceTimeBy(500); runCurrent()
        assertEquals(listOf("ru>en", "tr>en"), fake.pairs) // cache is per language pair
    }

    @Test
    fun `a tail that becomes a sentence unchanged reuses its translation`() = runTest {
        val fake = FakeTranslator(delayMs = 50)
        val s = scheduler(fake)
        s.submit(update("Хорошо.")); runCurrent()
        advanceTimeBy(1000); runCurrent()
        s.submit(update("", "Хорошо.")); runCurrent()
        advanceTimeBy(1000); runCurrent()
        assertEquals(listOf("Хорошо."), fake.calls)
        assertEquals("EN<Хорошо.>", s.state.value.lines.single().translation)
    }

    @Test
    fun `changing the target drops history in the old language`() = runTest {
        val s = scheduler(FakeTranslator())
        s.submit(update("", "Один.")); advanceTimeBy(500); runCurrent()
        s.setLanguages("ru", "ar"); runCurrent()
        assertTrue(s.state.value.lines.isEmpty())
    }

    @Test
    fun `leaving a same-language stretch drops the pass-through lines`() = runTest {
        val s = scheduler(FakeTranslator())
        s.setLanguages("en", "en"); runCurrent()
        s.submit(update("", "Hello.")); advanceTimeBy(500); runCurrent()
        s.setLanguages("ru", "en"); runCurrent()
        assertTrue(s.state.value.lines.isEmpty())
    }

    @Test
    fun `lines waiting for a source language, or from another source, stay`() = runTest {
        val s = TranslationScheduler(FakeTranslator(), backgroundScope, null, "en", clock = { testScheduler.currentTime })
        s.submit(update("", "Один.")); runCurrent()
        s.setLanguages("ru", "en"); advanceTimeBy(500); runCurrent()
        assertEquals(listOf("Один."), s.state.value.lines.map { it.source })
        s.setLanguages("tr", "en"); runCurrent()
        assertEquals(1, s.state.value.lines.size)
    }
}
