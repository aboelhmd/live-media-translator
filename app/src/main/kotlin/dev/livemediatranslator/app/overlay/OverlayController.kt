package dev.livemediatranslator.app.overlay

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import dev.livemediatranslator.app.capture.CaptureSink
import dev.livemediatranslator.app.pipeline.Live
import dev.livemediatranslator.app.settings.OverlayPosition
import dev.livemediatranslator.app.settings.Settings
import dev.livemediatranslator.app.settings.SettingsRepository
import dev.livemediatranslator.app.translate.Languages
import dev.livemediatranslator.app.translate.ModelManager.Status
import dev.livemediatranslator.app.ui.MainActivity
import dev.livemediatranslator.core.CaptureState
import dev.livemediatranslator.core.OverlayContent
import dev.livemediatranslator.core.OverlayModel
import dev.livemediatranslator.core.SetupChecklist
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Feeds [Live.state] through [OverlayModel] into [OverlayWindow]: on every
 * state change and every [TICK_MS], so the hide rule fires. Runs on the
 * service's main-thread scope.
 *
 * A tap on the box opens its controls (closed again after [CONTROLS_MS]
 * without a touch); while a language model is missing, a tap downloads it
 * instead. Pinned, or with the controls open, the box stays up through
 * silence.
 *
 * @param context the accessibility service; its WindowManager hosts the overlay.
 */
class OverlayController(
    private val context: Context,
    private val settingsRepo: SettingsRepository,
    private val scope: CoroutineScope,
    private val sink: CaptureSink,
) : AutoCloseable, OverlayWindow.Listener {

    private val model = OverlayModel()
    private val window = OverlayWindow(context, this)
    private val unwatchStyle = OverlayStyle.watch(context) { applyStyle() }
    private val jobs = ArrayList<Job>()

    private var settings = Settings()
    private var captionWindowPresent = false
    private var visible = false
    private var seenMarked = false
    private var shownMarked = false
    private var controlsOpen = false
    private var closeControls: Job? = null
    /** Models the current error is about; a tap downloads them. */
    private var missingModels: List<String> = emptyList()
    /** The "can't read Live Caption" notice is up; a tap opens the app. */
    private var noticeShowing = false
    private val ticking = MutableStateFlow(false)

    init {
        applyStyle()
        jobs += scope.launch {
            settingsRepo.settings.collect { s ->
                val restyle = s.textScale != settings.textScale || s.backgroundOpacity != settings.backgroundOpacity
                settings = s
                seenMarked = seenMarked || s.liveCaptionSeen
                shownMarked = shownMarked || s.translationShown
                if (restyle) applyStyle()
                window.setLines(s.overlayLines)
                window.setPinned(s.overlayPinned)
                if (s.overlayEnabled) window.attach() else window.detach()
                window.moveTo(s.overlayPosition(window.isLandscape()))
                refresh()
            }
        }
        jobs += scope.launch { Live.state.collect { refresh() } }
        jobs += scope.launch { Live.models.status.collect { refresh() } }
        // The hide rule needs a clock only while the box shows (and is not
        // pinned) or a caption window is up; otherwise sleep.
        jobs += scope.launch {
            while (isActive) {
                ticking.first { it }
                delay(TICK_MS)
                refresh()
            }
        }
    }

    /** From the reader service: is a Live Caption window on screen? */
    fun setCaptionWindowPresent(present: Boolean) {
        if (present == captionWindowPresent) return
        captionWindowPresent = present
        if (present && !seenMarked) {
            seenMarked = true
            scope.launch { settingsRepo.markLiveCaptionSeen() }
        }
        refresh()
    }

    /** Rotation or screen size change: use the position stored for the new orientation. */
    fun onConfigurationChanged() {
        window.moveTo(settings.overlayPosition(window.isLandscape()))
    }

    // --- OverlayWindow.Listener ---

    override fun onMoved(landscape: Boolean, pos: OverlayPosition) {
        scope.launch { settingsRepo.setOverlayPosition(landscape, pos) }
    }

    override fun onTap() {
        if (noticeShowing) {
            openApp()
            return
        }
        val missing = missingModels
        if (missing.isNotEmpty()) {
            downloadMissing(missing)
            return
        }
        setControls(!controlsOpen)
    }

    override fun onControl(control: OverlayWindow.Control) {
        keepControlsOpen()
        val s = settings
        when (control) {
            OverlayWindow.Control.LANGUAGE -> {
                val detected = Live.state.value.source
                val options = (listOf<String?>(null) + s.videoLanguages.sortedBy { Languages.englishName(it) } +
                    listOfNotNull(detected?.takeIf { it !in s.videoLanguages })).distinct()
                val next = options[(options.indexOf(s.fixedSource) + 1) % options.size]
                scope.launch { settingsRepo.setFixedSource(next) }
            }
            OverlayWindow.Control.SMALLER -> scope.launch { settingsRepo.setTextScale(s.textScale - TEXT_STEP) }
            OverlayWindow.Control.LARGER -> scope.launch { settingsRepo.setTextScale(s.textScale + TEXT_STEP) }
            OverlayWindow.Control.PIN -> scope.launch { settingsRepo.setOverlayPinned(!s.overlayPinned) }
            OverlayWindow.Control.APP -> {
                setControls(false)
                openApp()
            }
        }
    }

    override fun onResized(lines: Int) {
        keepControlsOpen()
        scope.launch { settingsRepo.setOverlayLines(lines) }
    }

    override fun onInteraction() = keepControlsOpen()

    private fun openApp() {
        context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    // ---

    private fun setControls(open: Boolean) {
        controlsOpen = open
        closeControls?.cancel()
        if (open) keepControlsOpen()
        window.setControls(open, languageLabel())
        refresh()
    }

    /** Restarts the timer that closes the controls. */
    private fun keepControlsOpen() {
        if (!controlsOpen) return
        closeControls?.cancel()
        closeControls = scope.launch {
            delay(CONTROLS_MS)
            setControls(false)
        }
    }

    /** "Auto: Russian", "Auto" while nothing is detected, or the fixed language. */
    private fun languageLabel(): String {
        val fixed = settings.fixedSource
        if (fixed != null) return "🌐 ${Languages.englishName(fixed)}"
        val detected = Live.state.value.source
        return "🌐 Auto" + (detected?.let { ": ${Languages.englishName(it)}" } ?: "")
    }

    private fun downloadMissing(missing: List<String>) {
        val source = Live.state.value.source
        if (source != null && source !in settings.videoLanguages) {
            scope.launch { settingsRepo.setVideoLanguages(settings.videoLanguages + source) }
        }
        val status = Live.models.status.value
        missing.filter { status[it] != Status.DOWNLOADING }.forEach { Live.models.download(it) }
    }

    private fun refresh() {
        // The layout is not recognised: say so instead of staying blank.
        noticeShowing = Live.state.value.capture == CaptureState.UNRECOGNISED && window.isAttached
        if (noticeShowing) {
            if (controlsOpen) setControls(false)
            window.render(OverlayText(listOf(OverlayEntry(NOTICE))))
            if (!visible) {
                visible = true
                sink.overlay(true, "unrecognised-layout")
            }
            return
        }
        val hold = settings.overlayPinned || controlsOpen
        val c = model.update(Live.state.value.subtitle, captionWindowPresent, SystemClock.elapsedRealtime(), hold)
        val show = c.visible && window.isAttached && !sameLanguage()
        if (controlsOpen) window.setControls(true, languageLabel())
        window.render(if (show) format(c) else null)
        if (!show && controlsOpen) setControls(false)
        ticking.value = captionWindowPresent || controlsOpen || show && !settings.overlayPinned
        if (show != visible) {
            visible = show
            sink.overlay(show, reason(c))
            if (show && c.error == null && !shownMarked) {
                shownMarked = true
                scope.launch { settingsRepo.markTranslationShown() }
            }
        }
    }

    private fun applyStyle() = window.applyStyle(OverlayStyle.read(context, settings.textScale, settings.backgroundOpacity))

    /**
     * One sentence per line, with its source when "show original" is on.
     * Committed lines before the newest committed one are faded, so the eye
     * finds where it stopped reading. An error comes last.
     */
    private fun format(c: OverlayContent): OverlayText {
        val newestFinal = c.lines.indexOfLast { it.final }
        val rtl = Languages.isRightToLeft(settings.target)
        val entries = c.lines.map { OverlayEntry(it.text, it.source.takeIf { settings.showSource }, rtl) }
        missingModels = emptyList()
        val error = c.error?.let { OverlayEntry(errorText(it)) }
        return OverlayText(entries + listOfNotNull(error), faded = if (error != null) entries.size else maxOf(0, newestFinal))
    }

    /** A missing model says which and offers the tap; anything else as is. */
    private fun errorText(err: String): String {
        val source = Live.state.value.source ?: return "Translation unavailable: $err"
        val status = Live.models.status.value
        val missing = SetupChecklist.neededModels(setOf(source), settings.target).filter { status[it] != Status.DOWNLOADED }
        if (missing.isEmpty()) return "Translation unavailable: $err"
        val names = missing.joinToString(" and ") { Languages.englishName(it) }
        if (missing.all { status[it] == Status.DOWNLOADING }) return "Downloading $names…"
        missingModels = missing
        return "$names is not downloaded. Tap here to download it (about 30 MB)."
    }

    /** The video is already in the target language: a "translation" would repeat Live Caption. */
    private fun sameLanguage(): Boolean = Live.state.value.source == settings.target

    private fun reason(c: OverlayContent) = when {
        !window.isAttached -> "off"
        sameLanguage() -> "same-language"
        c.visible -> if (c.error != null) "error" else "text"
        !captionWindowPresent -> "caption-window-gone"
        c.lines.isEmpty() -> "nothing-translated"
        else -> "idle"
    }

    override fun close() {
        jobs.forEach { it.cancel() }
        closeControls?.cancel()
        unwatchStyle()
        window.detach()
    }

    private companion object {
        const val TICK_MS = 250L
        const val CONTROLS_MS = 5_000L
        const val TEXT_STEP = 0.25f
        const val NOTICE = "Media Translator can't read Live Caption on this phone. Tap to open the app."
    }
}
