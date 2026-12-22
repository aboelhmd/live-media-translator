package dev.livemediatranslator.app.pipeline

import dev.livemediatranslator.app.translate.ModelManager
import dev.livemediatranslator.core.CaptureState
import dev.livemediatranslator.core.SubtitleLine
import dev.livemediatranslator.core.SubtitleState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What the Live debug screen shows. */
data class LiveState(
    val running: Boolean = false,
    val subtitle: SubtitleState = SubtitleState(),
    val source: String? = null,
    val sourceFixed: Boolean = false,
    val target: String = "en",
    /** Recent committed sentences with translations, oldest first. */
    val history: List<SubtitleLine> = emptyList(),
    val calls: Int = 0,
    val avgCallMs: Long = 0,
    val maxCallMs: Long = 0,
    /** Commit -> translation shown, last sentence. */
    val lastSentenceMs: Long = 0,
    /** Whether the reader service can read the Live Caption layout. */
    val capture: CaptureState = CaptureState.OK,
)

/** Process-wide holders shared by the service and the activity. */
object Live {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val models by lazy { ModelManager(appScope) }

    internal val mutableState = MutableStateFlow(LiveState())
    val state: StateFlow<LiveState> = mutableState.asStateFlow()

    /** Languages offered in the debug screen (downloaded on the phone for Live Caption). */
    val LANGUAGES = listOf("ru", "en", "tr")
}
