package dev.livemediatranslator.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SetupChecklistTest {

    private val allSet = SetupFacts(
        liveCaptionOn = true,
        captionWindowSeen = true,
        serviceEnabled = true,
        serviceConnected = true,
        videoLanguages = setOf("ru"),
        target = "en",
        downloadedModels = setOf("ru", "en"),
        downloadingModels = emptySet(),
        translationShown = true,
    )

    private fun status(f: SetupFacts, id: SetupStepId) = SetupChecklist.evaluate(f).step(id).status

    @Test
    fun `everything set means ready with no next step`() {
        val r = SetupChecklist.evaluate(allSet)
        assertTrue(r.ready)
        assertNull(r.next)
    }

    @Test
    fun `a fresh install starts at the permission`() {
        val fresh = SetupFacts(false, false, false, false, emptySet(), "en", setOf("en"), emptySet(), false)
        val r = SetupChecklist.evaluate(fresh)
        assertFalse(r.ready)
        assertEquals(SetupStepId.SERVICE, r.next)
        assertEquals(listOf(SetupStepId.SERVICE, SetupStepId.LIVE_CAPTION, SetupStepId.LANGUAGES, SetupStepId.TRY_IT), r.steps.map { it.id })
        assertEquals(listOf(SetupStatus.TODO, SetupStatus.TODO, SetupStatus.TODO, SetupStatus.TODO), r.steps.map { it.status })
    }

    @Test
    fun `unreadable Live Caption state is unknown until a caption window is seen`() {
        assertEquals(SetupStatus.UNKNOWN, status(allSet.copy(liveCaptionOn = null, captionWindowSeen = false), SetupStepId.LIVE_CAPTION))
        assertEquals(SetupStatus.DONE, status(allSet.copy(liveCaptionOn = null, captionWindowSeen = true), SetupStepId.LIVE_CAPTION))
        // A readable "off" wins over an old sighting.
        assertEquals(SetupStatus.TODO, status(allSet.copy(liveCaptionOn = false, captionWindowSeen = true), SetupStepId.LIVE_CAPTION))
    }

    @Test
    fun `an enabled service that is not bound yet is waiting`() {
        val f = allSet.copy(serviceConnected = false)
        assertEquals(SetupStatus.WAITING, status(f, SetupStepId.SERVICE))
        assertEquals(SetupStepId.SERVICE, SetupChecklist.evaluate(f).next)
        assertFalse(SetupChecklist.evaluate(f).ready)
    }

    @Test
    fun `languages need a video language and every model including English`() {
        assertEquals(SetupStatus.TODO, status(allSet.copy(videoLanguages = emptySet()), SetupStepId.LANGUAGES))
        val noTr = SetupChecklist.evaluate(allSet.copy(videoLanguages = setOf("ru", "tr"), target = "de", downloadedModels = setOf("ru")))
        assertEquals(SetupStatus.TODO, noTr.step(SetupStepId.LANGUAGES).status)
        assertEquals(listOf("tr", "de", "en"), noTr.step(SetupStepId.LANGUAGES).missingModels)
    }

    @Test
    fun `languages are waiting while every missing model downloads`() {
        val f = allSet.copy(downloadedModels = setOf("en"), downloadingModels = setOf("ru"))
        assertEquals(SetupStatus.WAITING, status(f, SetupStepId.LANGUAGES))
        val partly = allSet.copy(videoLanguages = setOf("ru", "tr"), downloadedModels = setOf("en"), downloadingModels = setOf("ru"))
        assertEquals(SetupStatus.TODO, status(partly, SetupStepId.LANGUAGES))
    }

    @Test
    fun `try it does not block ready`() {
        val r = SetupChecklist.evaluate(allSet.copy(translationShown = false))
        assertTrue(r.ready)
        assertEquals(SetupStepId.TRY_IT, r.next)
    }

    @Test
    fun `needed models list video languages, then target, then English, once each`() {
        assertEquals(listOf("ru", "tr", "en"), SetupChecklist.neededModels(setOf("tr", "ru", "en"), "en"))
        assertEquals(listOf("ru", "de", "en"), SetupChecklist.neededModels(setOf("ru"), "de"))
    }
}
