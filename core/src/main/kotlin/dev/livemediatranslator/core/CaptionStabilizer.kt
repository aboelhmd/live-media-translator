package dev.livemediatranslator.core

import dev.livemediatranslator.core.CaptionText.Word

enum class CommitReason { PUNCTUATION, LINE_BREAK, WORD_LIMIT, PAUSE, TRANSCRIPT_END }

/**
 * A final piece of caption text. Never changes after it is emitted.
 *
 * @param transcript       Counter that increases when Live Caption starts a
 *                         fresh transcript (new caption box after a pause).
 * @param lastWordSeenAtMs When the sentence's last word last changed (uptime).
 */
data class Sentence(
    val id: Long,
    val text: String,
    val transcript: Int,
    val committedAtMs: Long,
    val lastWordSeenAtMs: Long,
    val reason: CommitReason,
)

/** Result of one input: sentences committed by it, and the current live tail. */
data class StabilizerUpdate(val committed: List<Sentence>, val liveTail: String)

/**
 * Thresholds, measured on the Phase 0 fixtures
 * (docs/caption-window-notes.md) and tuned for commit latency on the
 * Phase 2 phone recording (ru-03): a sweep of the age, sentence-end and
 * word-limit values kept every fixture at 0 duplicated / 0 missing runs,
 * so the faster end was chosen with some margin (800 ms ages scored the same).
 */
data class StabilizerConfig(
    /** Committed words used to find our place again in a changed text. */
    val anchorWords: Int = 8,
    /** Fuzzy anchor: matching words needed out of [anchorWords]. */
    val anchorMinMatch: Int = 6,
    /** Without a live segment, the last N chars are held back (ru-01 rewrites reach 41). */
    val noDescHoldChars: Int = 60,
    /** Age rule: words inside the live segment this far from the end ... */
    val ageMinCharsFromEnd: Int = 20,
    /** ... and unchanged (by key) this long count as settled. */
    val ageStableMs: Long = 1000,
    /** A sentence end (terminal punctuation) needs only this many chars after it: 1 = any next word. */
    val terminalMinCharsFromEnd: Int = 1,
    /** No change for this long: commit everything pending. */
    val pauseMs: Long = 1500,
    /** Unpunctuated speech is cut after this many words (at a comma if there is one). */
    val wordLimit: Int = 18,
)

/**
 * Turns Live Caption snapshots into committed sentences plus a live tail.
 *
 * Live Caption shows the whole transcript and keeps rewriting its end. The
 * caption node's content description ([CaptionSnapshot.liveSegment]) is the
 * phrase since the last pause; in every recording, rewrites stayed inside
 * it. So text before the live segment is settled. Inside a long live segment,
 * words that are old and far enough from the end count as settled too
 * (age rule). After [StabilizerConfig.pauseMs] without change, everything
 * pending is committed.
 *
 * The stabilizer never offsets by characters: it re-finds the end of the
 * committed text in each new snapshot by word keys, which survives front
 * trims (Live Caption drops whole sentences past ~2000 chars), rotation (new
 * window, same text) and late rewrites of committed words.
 *
 * Pure and synchronous: feed [onSnapshot] for each read and [onTick]
 * regularly (e.g. every 100 ms) so the pause rule can fire.
 */
class CaptionStabilizer(private val config: StabilizerConfig = StabilizerConfig()) {

    private val segmenter = SentenceSegmenter(config.wordLimit)

    private var words: List<Word> = emptyList()
    private var births = LongArray(0)
    private var windowId = Int.MIN_VALUE
    /** Index in [words] of the first word not committed yet. */
    private var committed = 0
    /** Keys of the most recently committed words, for re-anchoring. */
    private val committedTail = ArrayDeque<String>()

    private var transcript = 0
    private var nextId = 1L
    private var lastIdentity: String? = null
    private var lastChangeMs = 0L

    /** Sizes of the internal state, for the long-session test. */
    internal fun stateSizes(): Map<String, Int> =
        mapOf("words" to words.size, "births" to births.size, "committedTail" to committedTail.size)

    fun onSnapshot(s: CaptionSnapshot): StabilizerUpdate {
        val t = CaptionText.words(s.lines)
        if (t.isEmpty()) return update(emptyList()) // no reading (e.g. language picker open)
        val desc = CaptionText.words(s.liveSegment)
        val identity = t.joinToString(" ") { it.raw } + "\u0000" + desc.joinToString(" ") { it.raw }
        if (identity == lastIdentity) return update(emptyList())
        lastIdentity = identity
        lastChangeMs = s.uptimeMs

        val out = ArrayList<Sentence>()
        align(t, s.windowId, s.uptimeMs, out)
        windowId = s.windowId

        val settled = settledEnd(desc, s.uptimeMs)
        if (settled > committed) commitRange(settled, final = false, CommitReason.PAUSE, s.uptimeMs, out)
        return update(out)
    }

    fun onTick(uptimeMs: Long): StabilizerUpdate {
        if (committed >= words.size || uptimeMs - lastChangeMs < config.pauseMs) return update(emptyList())
        val out = ArrayList<Sentence>()
        flushPending(CommitReason.PAUSE, uptimeMs, out)
        return update(out)
    }

    // --- alignment -------------------------------------------------------

    private fun align(t: List<Word>, win: Int, now: Long, out: MutableList<Sentence>) {
        val p = words
        if (p.isEmpty()) {
            startTranscript(t, now); return
        }
        val trim = trimOffset(p, t)
        if (trim == null) {
            val anchor = findAnchor(t, expected = committed)
            when {
                anchor != null -> { // same text, rewritten at the start
                    words = t; births = LongArray(t.size) { now }; committed = anchor
                }
                win == windowId && committed == 0 -> { // nothing committed: plain rewrite
                    words = t; births = LongArray(t.size) { now }
                }
                else -> { // a fresh transcript (new box after a pause)
                    flushPending(CommitReason.TRANSCRIPT_END, now, out)
                    transcript++
                    startTranscript(t, now)
                }
            }
            return
        }
        // Words trimmed off the front before we committed them are final.
        if (trim > committed) commitRange(trim, final = true, CommitReason.PUNCTUATION, now, out)
        val pd = p.subList(trim, p.size)
        var same = 0
        while (same < pd.size && same < t.size && pd[same].key == t[same].key) same++
        val newBirths = carryBirths(pd, trim, t, now)
        val expected = (committed - trim).coerceAtLeast(0)
        val newCommitted = if (expected <= same) {
            expected
        } else {
            // Live Caption rewrote words we already committed: find our place by keys.
            findAnchor(t, expected) ?: expected.coerceAtMost(t.size)
        }
        words = t
        births = newBirths
        committed = newCommitted
    }

    private fun startTranscript(t: List<Word>, now: Long) {
        words = t
        births = LongArray(t.size) { now }
        committed = 0
        committedTail.clear()
    }

    /**
     * Birth times for [t], carried over from the previous words [pd] (which
     * start at [offset] in [births]) for every word that survives by key.
     *
     * Live Caption often re-punctuates or re-capitalizes earlier words
     * ("да" -> "да.", "а" -> "А") and inserts or drops a word in the middle;
     * the words around such a change are not new and keep their age. Matching
     * is by common prefix and suffix, then LCS on what is left between them.
     */
    private fun carryBirths(pd: List<Word>, offset: Int, t: List<Word>, now: Long): LongArray {
        val out = LongArray(t.size) { now }
        var pre = 0
        while (pre < pd.size && pre < t.size && pd[pre].key == t[pre].key) {
            out[pre] = births[offset + pre]; pre++
        }
        var suf = 0
        while (suf < pd.size - pre && suf < t.size - pre && pd[pd.size - 1 - suf].key == t[t.size - 1 - suf].key) {
            out[t.size - 1 - suf] = births[offset + pd.size - 1 - suf]; suf++
        }
        val a = pd.subList(pre, pd.size - suf)
        val b = t.subList(pre, t.size - suf)
        if (a.isEmpty() || b.isEmpty() || a.size.toLong() * b.size > MAX_LCS_CELLS) return out
        val dp = Array(a.size + 1) { IntArray(b.size + 1) }
        for (i in a.indices.reversed()) for (j in b.indices.reversed()) {
            dp[i][j] = if (a[i].key == b[j].key) dp[i + 1][j + 1] + 1 else maxOf(dp[i + 1][j], dp[i][j + 1])
        }
        var i = 0
        var j = 0
        while (i < a.size && j < b.size) {
            when {
                a[i].key == b[j].key -> { out[pre + j] = births[offset + pre + i]; i++; j++ }
                dp[i + 1][j] >= dp[i][j + 1] -> i++
                else -> j++
            }
        }
        return out
    }

    /** Smallest d such that [t] continues [p] from word d (by key). */
    private fun trimOffset(p: List<Word>, t: List<Word>): Int? {
        for (d in p.indices) {
            val m = minOf(MATCH, p.size - d, t.size)
            if (m < minOf(3, p.size)) break
            if ((0 until m).all { p[d + it].key == t[it].key }) return d
        }
        return if (p.size < 3 && t.isNotEmpty() && committed == 0) 0 else null
    }

    /**
     * End index in [t] of the committed words, by fuzzy match of their last
     * keys; the candidate closest to [expected] wins.
     */
    private fun findAnchor(t: List<Word>, expected: Int): Int? {
        val anchor = committedTail.toList()
        if (anchor.isEmpty()) return null
        val need = if (anchor.size >= config.anchorWords) config.anchorMinMatch else anchor.size
        var best: Int? = null
        var bestScore = -1
        var bestDist = Int.MAX_VALUE
        for (end in 1..t.size) {
            val from = (end - anchor.size - 2).coerceAtLeast(0)
            val window = t.subList(from, end).map { it.key }
            if (window.last() != anchor.last() && (end < 2 || t[end - 2].key != anchor.last())) continue
            val score = lcs(anchor, window)
            if (score < need) continue
            val e = if (window.last() == anchor.last()) end else end - 1
            val dist = kotlin.math.abs(e - expected)
            if (score > bestScore || (score == bestScore && dist < bestDist)) {
                best = e; bestScore = score; bestDist = dist
            }
        }
        return best
    }

    private fun lcs(a: List<String>, b: List<String>): Int {
        val dp = Array(a.size + 1) { IntArray(b.size + 1) }
        for (i in a.indices.reversed()) for (j in b.indices.reversed()) {
            dp[i][j] = if (a[i] == b[j]) dp[i + 1][j + 1] + 1 else maxOf(dp[i + 1][j], dp[i][j + 1])
        }
        return dp[0][0]
    }

    // --- settling and committing ------------------------------------------

    /** Exclusive word index up to which the text is settled. */
    private fun settledEnd(desc: List<Word>, now: Long): Int {
        val n = words.size
        val ends = IntArray(n)
        var chars = 0
        for (i in 0 until n) {
            chars += words[i].raw.length + if (i > 0) 1 else 0
            ends[i] = chars
        }
        val total = chars
        val descMatches = desc.isNotEmpty() && desc.size <= n &&
            desc.indices.all { desc[it].key == words[n - desc.size + it].key }
        var end = if (descMatches) {
            n - desc.size
        } else {
            (0 until n).firstOrNull { total - ends[it] < config.noDescHoldChars } ?: n
        }
        var k = end
        while (k < n && now - births[k] >= config.ageStableMs) {
            val after = total - ends[k]
            when {
                after >= config.ageMinCharsFromEnd -> end = k + 1
                after >= config.terminalMinCharsFromEnd && segmenter.isTerminal(words[k].raw) -> end = k + 1
                after < config.terminalMinCharsFromEnd -> break
            }
            k++
        }
        return end
    }

    private fun flushPending(reason: CommitReason, now: Long, out: MutableList<Sentence>) {
        if (committed < words.size) commitRange(words.size, final = true, reason, now, out)
    }

    /** Segments words[committed until to] and commits the complete sentences. */
    private fun commitRange(to: Int, final: Boolean, finalReason: CommitReason, now: Long, out: MutableList<Sentence>) {
        val base = committed
        val region = words.subList(base, to).toList()
        for (cut in segmenter.cuts(region, final, finalReason)) commit(committed, base + cut.end, cut.reason, now, out)
    }

    /** Commits words[from until to] and moves [committed] to [to]. */
    private fun commit(from: Int, to: Int, reason: CommitReason, now: Long, out: MutableList<Sentence>) {
        if (to <= from) return
        val ws = words.subList(from, to)
        out += Sentence(nextId++, CaptionText.join(ws), transcript, now, births[to - 1], reason)
        for (w in ws) {
            committedTail.addLast(w.key)
            if (committedTail.size > config.anchorWords) committedTail.removeFirst()
        }
        committed = to
    }

    private fun update(committedNow: List<Sentence>) =
        StabilizerUpdate(committedNow, CaptionText.join(words.subList(committed.coerceAtMost(words.size), words.size)))

    private companion object {
        const val MATCH = 5
        const val MAX_LCS_CELLS = 40_000L
    }
}
