package dev.livemediatranslator.app.settings

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dev.livemediatranslator.app.translate.Languages
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.settingsStore by preferencesDataStore(name = "settings")

/**
 * Overlay position as fractions of the screen: [x] is the box centre across
 * the width, [y] the box top down the height. Fractions survive rotation and
 * other screen sizes.
 */
data class OverlayPosition(val x: Float, val y: Float)

data class Settings(
    /** Target language tag. */
    val target: String = "en",
    /** Fixed source language tag, or null for automatic detection. */
    val fixedSource: String? = null,
    /** Show the floating translation window. */
    val overlayEnabled: Boolean = true,
    val overlayPortrait: OverlayPosition = DEFAULT_PORTRAIT,
    val overlayLandscape: OverlayPosition = DEFAULT_LANDSCAPE,
    /** Languages the user watches videos in; their models are kept downloaded. */
    val videoLanguages: Set<String> = emptySet(),
    /** False until the user (or the migration) has chosen [videoLanguages]. */
    val videoLanguagesChosen: Boolean = false,
    /** Overlay text size, times the system caption text size. */
    val textScale: Float = 1f,
    /** Overlay background opacity, 0..1. */
    val backgroundOpacity: Float = DEFAULT_OPACITY,
    /** Show the caption text under each translation. */
    val showSource: Boolean = false,
    /** The reader service has seen a Live Caption window (for when its switch cannot be read). */
    val liveCaptionSeen: Boolean = false,
    /** A translation has been shown at least once. */
    val translationShown: Boolean = false,
    /** Pinned: the box stays up through silence until unpinned. */
    val overlayPinned: Boolean = false,
    /** Text lines the box is high (resize handle). */
    val overlayLines: Int = DEFAULT_LINES,
    /** Debug builds: pretend the Live Caption layout is unknown. */
    val simulateUnknownLayout: Boolean = false,
) {
    fun overlayPosition(landscape: Boolean) = if (landscape) overlayLandscape else overlayPortrait

    companion object {
        val DEFAULT_PORTRAIT = OverlayPosition(0.5f, 0.12f)
        val DEFAULT_LANDSCAPE = OverlayPosition(0.5f, 0.05f)
        const val DEFAULT_OPACITY = 0.7f
        const val MIN_TEXT_SCALE = 0.75f
        const val MAX_TEXT_SCALE = 2f
        const val DEFAULT_LINES = 4
        const val MIN_LINES = 2
        const val MAX_LINES = 8
    }
}

class SettingsRepository(context: Context) {
    private val store = context.applicationContext.settingsStore

    val settings: Flow<Settings> = store.data.map { p ->
        Settings(
            target = p[TARGET] ?: Languages.defaultTarget(),
            fixedSource = p[SOURCE]?.takeIf { it != AUTO },
            overlayEnabled = p[OVERLAY_ON] ?: true,
            overlayPortrait = OverlayPosition(
                p[PORTRAIT_X] ?: Settings.DEFAULT_PORTRAIT.x,
                p[PORTRAIT_Y] ?: Settings.DEFAULT_PORTRAIT.y,
            ),
            overlayLandscape = OverlayPosition(
                p[LANDSCAPE_X] ?: Settings.DEFAULT_LANDSCAPE.x,
                p[LANDSCAPE_Y] ?: Settings.DEFAULT_LANDSCAPE.y,
            ),
            videoLanguages = p[VIDEO_LANGUAGES].orEmpty(),
            videoLanguagesChosen = p[VIDEO_LANGUAGES] != null,
            textScale = p[TEXT_SCALE] ?: 1f,
            backgroundOpacity = p[OPACITY] ?: Settings.DEFAULT_OPACITY,
            showSource = p[SHOW_SOURCE] ?: false,
            liveCaptionSeen = p[LIVE_CAPTION_SEEN] ?: false,
            translationShown = p[TRANSLATION_SHOWN] ?: false,
            overlayPinned = p[PINNED] ?: false,
            overlayLines = (p[LINES] ?: Settings.DEFAULT_LINES).coerceIn(Settings.MIN_LINES, Settings.MAX_LINES),
            simulateUnknownLayout = p[SIMULATE_UNKNOWN] ?: false,
        )
    }

    suspend fun setTarget(tag: String) = store.edit { it[TARGET] = tag }
    suspend fun setFixedSource(tag: String?) = store.edit { it[SOURCE] = tag ?: AUTO }
    suspend fun setOverlayEnabled(on: Boolean) = store.edit { it[OVERLAY_ON] = on }

    suspend fun setOverlayPosition(landscape: Boolean, pos: OverlayPosition) = store.edit {
        it[if (landscape) LANDSCAPE_X else PORTRAIT_X] = pos.x.coerceIn(0f, 1f)
        it[if (landscape) LANDSCAPE_Y else PORTRAIT_Y] = pos.y.coerceIn(0f, 1f)
    }

    suspend fun setVideoLanguages(tags: Set<String>) = store.edit { it[VIDEO_LANGUAGES] = tags }
    suspend fun setTextScale(scale: Float) = store.edit {
        it[TEXT_SCALE] = scale.coerceIn(Settings.MIN_TEXT_SCALE, Settings.MAX_TEXT_SCALE)
    }
    suspend fun setBackgroundOpacity(opacity: Float) = store.edit { it[OPACITY] = opacity.coerceIn(0f, 1f) }
    suspend fun setShowSource(on: Boolean) = store.edit { it[SHOW_SOURCE] = on }
    suspend fun setOverlayPinned(on: Boolean) = store.edit { it[PINNED] = on }
    suspend fun setSimulateUnknownLayout(on: Boolean) = store.edit { it[SIMULATE_UNKNOWN] = on }
    suspend fun setOverlayLines(n: Int) = store.edit { it[LINES] = n.coerceIn(Settings.MIN_LINES, Settings.MAX_LINES) }

    /** Records a first-time event once; later calls write nothing. */
    suspend fun markLiveCaptionSeen() = store.edit { if (it[LIVE_CAPTION_SEEN] != true) it[LIVE_CAPTION_SEEN] = true }
    suspend fun markTranslationShown() = store.edit { if (it[TRANSLATION_SHOWN] != true) it[TRANSLATION_SHOWN] = true }

    suspend fun resetOverlayPosition() = store.edit {
        it.remove(PORTRAIT_X); it.remove(PORTRAIT_Y); it.remove(LANDSCAPE_X); it.remove(LANDSCAPE_Y)
    }

    private companion object {
        val TARGET = stringPreferencesKey("target")
        val SOURCE = stringPreferencesKey("source")
        val OVERLAY_ON = booleanPreferencesKey("overlay_enabled")
        val PORTRAIT_X = floatPreferencesKey("overlay_portrait_x")
        val PORTRAIT_Y = floatPreferencesKey("overlay_portrait_y")
        val LANDSCAPE_X = floatPreferencesKey("overlay_landscape_x")
        val LANDSCAPE_Y = floatPreferencesKey("overlay_landscape_y")
        val VIDEO_LANGUAGES = stringSetPreferencesKey("video_languages")
        val TEXT_SCALE = floatPreferencesKey("overlay_text_scale")
        val OPACITY = floatPreferencesKey("overlay_background_opacity")
        val SHOW_SOURCE = booleanPreferencesKey("overlay_show_source")
        val LIVE_CAPTION_SEEN = booleanPreferencesKey("live_caption_seen")
        val TRANSLATION_SHOWN = booleanPreferencesKey("translation_shown")
        val PINNED = booleanPreferencesKey("overlay_pinned")
        val LINES = intPreferencesKey("overlay_lines")
        val SIMULATE_UNKNOWN = booleanPreferencesKey("debug_simulate_unknown_layout")
        const val AUTO = "auto"
    }
}
