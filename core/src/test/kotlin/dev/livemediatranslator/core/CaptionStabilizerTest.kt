package dev.livemediatranslator.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** One test per stabilizer rule, on small synthetic snapshot sequences. */
class CaptionStabilizerTest {

    private val st = CaptionStabilizer()
    private var now = 1_000L
    private val committed = ArrayList<Sentence>()
    private var tail = ""

    /** Feeds a snapshot 400 ms after the previous one (typical Live Caption rate). */
    private fun snap(text: String, desc: String? = null, win: Int = 1, gapMs: Long = 400) {
        now += gapMs
        val u = st.onSnapshot(CaptionSnapshot(now, now, win, text.split('\n'), "event", desc))
        committed += u.committed; tail = u.liveTail
    }

    private fun idle(ms: Long) {
        val end = now + ms
        while (now < end) {
            now += 100
            val u = st.onTick(now)
            committed += u.committed; tail = u.liveTail
        }
    }

    private fun texts() = committed.map { it.text }

    @Test
    fun `identical and empty snapshots change nothing`() {
        snap("Hello there. How", desc = "How")
        val before = texts()
        snap("Hello there. How", desc = "How")
        snap("", desc = null)
        assertEquals(before, texts())
        assertEquals("How", tail)
    }

    @Test
    fun `text before the live segment commits sentence by sentence`() {
        snap("Hello there", desc = "Hello there")
        assertTrue(committed.isEmpty())
        snap("Hello there. How are", desc = "How are")
        assertEquals(listOf("Hello there."), texts())
        assertEquals(CommitReason.PUNCTUATION, committed[0].reason)
        assertEquals("How are", tail)
    }

    @Test
    fun `rewrites inside the live segment are not committed`() {
        snap("We are fine. O this is", desc = "O this is")
        snap("We are fine. O, this is quite new. Thanks", desc = "O, this is quite new. Thanks")
        assertEquals(listOf("We are fine."), texts())
        snap("We are fine. O, this is quite new. Thanks a lot. Next", desc = "Next")
        assertEquals(listOf("We are fine.", "O, this is quite new.", "Thanks a lot."), texts())
    }

    @Test
    fun `age rule commits old sentences inside a long live segment`() {
        val first = "This sentence was said a while ago."
        snap(first, desc = first)
        var text = first
        repeat(8) { i -> // keeps talking without a pause; the live segment never restarts
            text += " word$i more words here"
            snap(text, desc = text)
        }
        assertEquals(first, texts().first())
        // The unpunctuated rest goes out in word-limit chunks only.
        assertTrue(committed.drop(1).all { it.reason == CommitReason.WORD_LIMIT })
    }

    @Test
    fun `re-punctuating earlier words does not restart the age of later ones`() {
        var first = "So this was said a while ago."
        var rest = ""
        fun say(more: String) {
            rest += " $more more words here"
            snap(first + rest, desc = first + rest)
        }
        snap(first, desc = first)
        repeat(2) { say("word$it") }         // 0.8 s: not old enough yet
        assertTrue(committed.isEmpty())
        first = "So, this was said a while ago." // Live Caption adds a comma at 1.2 s
        say("then")                           // ages kept: the sentence is 1.2 s old
        assertEquals(listOf("So, this was said a while ago."), texts())
    }

    @Test
    fun `a finished sentence commits once the next word comes and it is a second old`() {
        val first = "This one is done."
        snap(first, desc = first)
        snap("$first And", desc = "$first And", gapMs = 600)
        assertTrue(committed.isEmpty()) // 0.6 s old: Live Caption may still move the period
        snap("$first And then", desc = "$first And then", gapMs = 500)
        assertEquals(listOf(first), texts())
        assertEquals("And then", tail)
    }

    @Test
    fun `without a live segment the last 60 chars are held back`() {
        snap("Short one. And this part is still within the last sixty characters")
        assertEquals(emptyList<String>(), texts())
        snap("Short one. And this part is still within the last sixty characters, so it waits for more text to arrive")
        assertEquals(listOf("Short one."), texts())
    }

    @Test
    fun `front trim does not duplicate or lose sentences`() {
        snap("One two three. Four five six. Seven", desc = "Seven")
        snap("Four five six. Seven eight. Nine", desc = "Nine")      // "One two three." trimmed off
        snap("Seven eight. Nine ten. Eleven", desc = "Eleven")
        assertEquals(listOf("One two three.", "Four five six.", "Seven eight.", "Nine ten."), texts())
    }

    @Test
    fun `rotation keeps the transcript`() {
        snap("Before rotating. Still", desc = "Still", win = 1)
        snap("Before rotating. Still talking. After", desc = "After", win = 2)
        assertEquals(listOf("Before rotating.", "Still talking."), texts())
        assertEquals(setOf(0), committed.map { it.transcript }.toSet())
    }

    @Test
    fun `a new box after a pause starts a new transcript`() {
        snap("First box ends here. Last words", desc = "Last words", win = 1)
        snap("Brand new text", desc = "Brand new text", win = 2, gapMs = 6000)
        assertEquals(listOf("First box ends here.", "Last words"), texts())
        assertEquals(CommitReason.TRANSCRIPT_END, committed[1].reason)
        assertEquals("Brand new text", tail)
        snap("Brand new text. Then", desc = "Then", win = 2)
        assertEquals(1, committed.last().transcript)
    }

    @Test
    fun `pause commits everything pending once`() {
        snap("Said and then silence", desc = "Said and then silence")
        idle(1400)
        assertTrue(committed.isEmpty())
        idle(300)
        assertEquals(listOf("Said and then silence"), texts())
        assertEquals(CommitReason.PAUSE, committed[0].reason)
        idle(3000)
        assertEquals(1, committed.size)
        // Live Caption adds the period late; that must not re-commit the sentence.
        snap("Said and then silence.", desc = "Said and then silence.")
        snap("Said and then silence. New", desc = "New")
        assertEquals(1, committed.size)
        assertEquals("New", tail)
    }

    @Test
    fun `sound tags are dropped, inline and on their own lines`() {
        snap("[music]\n[alkış]\nMerhaba herkese.\n[müzik]\nBu gün", desc = "Bu gün")
        snap("after that [groaning] the box opens. Then", desc = "Then", win = 2, gapMs = 6000)
        assertEquals(listOf("Merhaba herkese.", "Bu gün", "after that the box opens."), texts())
    }

    @Test
    fun `long unpunctuated speech is cut by the word limit`() {
        val words = (1..30).joinToString(" ") { "kelime$it" }
        snap("$words son", desc = "son")
        assertEquals(1, committed.size)
        assertEquals(CommitReason.WORD_LIMIT, committed[0].reason)
        assertEquals(StabilizerConfig().wordLimit, committed[0].text.split(' ').size)
    }
}
