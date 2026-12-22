package dev.livemediatranslator.app.capture

import android.accessibilityservice.AccessibilityService
import android.content.res.Configuration
import android.os.Build
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import dev.livemediatranslator.app.overlay.OverlayController
import dev.livemediatranslator.app.pipeline.CaptionPipeline
import dev.livemediatranslator.app.settings.SettingsRepository
import dev.livemediatranslator.app.pipeline.Live
import dev.livemediatranslator.core.CaptionSnapshot
import dev.livemediatranslator.core.CaptureHealth
import dev.livemediatranslator.core.CaptureState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Reads the Live Caption window only (CaptionWindowLocator.CAPTION_PACKAGE),
 * feeds its text to the [CaptionPipeline] and draws the translation in a
 * floating window ([OverlayController]). Never reads text from any other app,
 * including our own overlay. Debug builds also record what it sees through a
 * CaptureSink.
 *
 * Reads are triggered by caption events and by a poll, each tagged in the
 * log; only the poll can tell that the caption window went away. The poll
 * runs every [POLL_MS] while a caption window is present and every
 * [IDLE_POLL_MS] otherwise (a new window announces itself with an event);
 * the stabilizer tick runs only while a window is present or text is
 * pending, so an idle service does not wake the phone. When the
 * window list misses the caption window but its events keep coming (seen
 * after a rotation), the window is read through the event's source
 * ("event-source"), and counts as present for [EVENT_PRESENCE_MS].
 */
class CaptionReaderService : AccessibilityService() {

    companion object {
        @Volatile var connected = false
            private set

        /** The running service, so the on/off switch can turn it off ([disableSelf]). */
        @Volatile var instance: CaptionReaderService? = null
            private set
        private const val POLL_MS = 1000L
        private const val IDLE_POLL_MS = 5000L
        private const val TICK_MS = 100L
        private const val EVENT_PRESENCE_MS = 2000L
        private const val MAX_KNOWN_WINDOWS = 32
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var sink: CaptureSink? = null
    private var pipeline: CaptionPipeline? = null
    private var overlay: OverlayController? = null

    private val windowSignature = HashMap<Int, String>()
    private val dumpedWithText = HashSet<Int>()
    private val lastText = HashMap<Int, String>()
    /**
     * Caption windows kept present by their events, and when the last one
     * came: read through the event source, or a window already known as the
     * caption box that the list (and its nodes) went missing for.
     */
    private val readByEvent = HashMap<Int, Long>()
    /** Window ids confirmed as the caption box (bounded: Live Caption makes a few per session). */
    private val knownCaptionWindows = LinkedHashSet<Int>()
    private val health = CaptureHealth()
    /** A caption window is on screen (poll or a recent event read). */
    private val present = MutableStateFlow(false)

    override fun onServiceConnected() {
        connected = true
        instance = this
        val s = CaptureSinks.create(this)
        sink = s
        s.sessionStart(
            mapOf(
                "manufacturer" to Build.MANUFACTURER,
                "model" to Build.MODEL,
                "release" to Build.VERSION.RELEASE,
                "sdk" to Build.VERSION.SDK_INT.toString(),
                "build" to Build.DISPLAY,
                "captionPackageVersion" to captionPackageVersion(),
                "eventTypes" to (serviceInfo?.eventTypes ?: 0).toString(),
                "flags" to (serviceInfo?.flags ?: 0).toString(),
            )
        )
        val settings = SettingsRepository(this)
        pipeline = CaptionPipeline(scope, settings.settings, s)
        overlay = OverlayController(this, settings, scope, s)
        scope.launch { settings.settings.collect { CaptionWindowLocator.simulateUnknownLayout = it.simulateUnknownLayout } }
        scope.launch {
            while (isActive) {
                scan("poll", onlyWindowId = null)
                delay(if (present.value) POLL_MS else IDLE_POLL_MS)
            }
        }
        // Drives the stabilizer's pause rule; sleeps while nothing is on screen or pending.
        scope.launch {
            while (isActive) {
                if (!present.value && pipeline?.hasPending() != true) present.first { it }
                delay(TICK_MS)
                pipeline?.onTick(SystemClock.elapsedRealtime())
            }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event ?: return
        // Hard rule: anything not from the caption package is dropped unread.
        if (event.packageName?.toString() != CaptionWindowLocator.CAPTION_PACKAGE) return
        val s = sink ?: return
        s.event(
            CaptionEvent(
                wallTimeMs = System.currentTimeMillis(),
                uptimeMs = SystemClock.elapsedRealtime(),
                type = AccessibilityEvent.eventTypeToString(event.eventType),
                contentChangeTypes = event.contentChangeTypes,
                windowId = event.windowId,
                className = event.className?.toString(),
                text = event.text.joinToString(" | "),
            )
        )
        val found = scan("event", onlyWindowId = event.windowId.takeIf { it >= 0 })
        if (found == 0 && event.windowId >= 0) readFromSource(event)
    }

    /**
     * The window list missed the window: read the caption root above the
     * event's source. When even that is refused (phase5-raw.jsonl, 325-332 s:
     * 40 events, no readable node) but the window is one we know as the
     * caption box, it still counts as present: Live Caption is on screen and
     * talking, so the box keeps the last lines instead of blinking out.
     */
    private fun readFromSource(event: AccessibilityEvent) {
        val up = SystemClock.elapsedRealtime()
        val root = event.source?.let(CaptionWindowLocator::captionRootFrom)
        if (root != null) {
            readByEvent[event.windowId] = up
            read(event.windowId, root, root.window, "event-source", up)
            setPresent(true)
        } else if (event.windowId in knownCaptionWindows) {
            readByEvent[event.windowId] = up
            setPresent(true)
        }
    }

    /** Reads caption windows; returns how many were found. */
    private fun scan(trigger: String, onlyWindowId: Int?): Int {
        val s = sink ?: return 0
        val all = try { windows } catch (_: Exception) { return 0 }
        val candidates = if (onlyWindowId != null) all.filter { it.id == onlyWindowId } else all
        val survey = CaptionWindowLocator.survey(candidates)
        val found = survey.found
        val up = SystemClock.elapsedRealtime()
        if (onlyWindowId == null) setHealth(health.onScan(survey.result, up), up)

        for ((w, root) in found) read(w.id, root, w, trigger, up)

        if (found.isNotEmpty()) setPresent(true)
        // Only a full poll can tell that a window went away.
        if (onlyWindowId == null) {
            readByEvent.entries.removeAll { up - it.value > EVENT_PRESENCE_MS }
            setPresent(found.isNotEmpty() || readByEvent.isNotEmpty())
            val present = found.map { it.window.id }.toSet() + readByEvent.keys
            for (id in windowSignature.keys.toList() - present) {
                windowSignature.remove(id)
                lastText.remove(id)
                dumpedWithText.remove(id)
                s.windowGone(id, up)
            }
        }
        return found.size
    }

    private fun setPresent(on: Boolean) {
        present.value = on
        overlay?.setCaptionWindowPresent(on)
    }

    private fun setHealth(state: CaptureState, up: Long) {
        if (Live.state.value.capture == state) return
        Live.mutableState.update { it.copy(capture = state) }
        sink?.health(state.name, up)
    }

    /** Reads one caption window; [w] is null when the window list does not have it. */
    private fun read(windowId: Int, root: AccessibilityNodeInfo, w: AccessibilityWindowInfo?, trigger: String, up: Long) {
        val s = sink ?: return
        if (knownCaptionWindows.add(windowId) && knownCaptionWindows.size > MAX_KNOWN_WINDOWS) {
            knownCaptionWindows.remove(knownCaptionWindows.first())
        }
        val isNew = windowId !in windowSignature
        if (w != null) {
            val info = CaptionWindowLocator.describe(w)
            if (windowSignature[windowId] != info.signature) {
                windowSignature[windowId] = info.signature
                s.window(info, up)
            }
        } else if (isNew) {
            windowSignature[windowId] = "unlisted"
        }
        val nodes = CaptionWindowLocator.textNodes(root)
        if (isNew) {
            s.tree(windowId, "first-seen", CaptionWindowLocator.dumpTree(root), up)
        }
        if (nodes.isNotEmpty() && dumpedWithText.add(windowId) && !isNew) {
            s.tree(windowId, "first-text", CaptionWindowLocator.dumpTree(root), up)
        }
        val lines = CaptionWindowLocator.captionLines(nodes)
        // The description (phrase being spoken) can change without the text.
        val desc = CaptionWindowLocator.captionNode(nodes)?.description
        val key = lines.joinToString("\n") + "\u0000" + desc.orEmpty()
        if (lastText[windowId] != key) {
            lastText[windowId] = key
            val snapshot = CaptionSnapshot(System.currentTimeMillis(), up, windowId, lines, trigger, desc)
            s.snapshot(snapshot, nodes)
            pipeline?.onSnapshot(snapshot)
        }
    }

    private fun captionPackageVersion(): String = try {
        val pi = packageManager.getPackageInfo(CaptionWindowLocator.CAPTION_PACKAGE, 0)
        "${pi.versionName} (${if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else 0})"
    } catch (_: Exception) {
        "unknown"
    }

    override fun onInterrupt() {}

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        overlay?.onConfigurationChanged()
    }

    override fun onDestroy() {
        connected = false
        instance = null
        Live.mutableState.update { it.copy(capture = CaptureState.OK) }
        overlay?.close()
        overlay = null
        pipeline?.close()
        pipeline = null
        scope.cancel()
        sink?.close()
        sink = null
        super.onDestroy()
    }
}
