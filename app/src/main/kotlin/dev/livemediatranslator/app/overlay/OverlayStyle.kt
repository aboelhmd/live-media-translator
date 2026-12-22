package dev.livemediatranslator.app.overlay

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.view.accessibility.CaptioningManager
import android.view.accessibility.CaptioningManager.CaptionStyle
import java.util.Locale
import kotlin.math.roundToInt

/** Text style of the overlay, taken from the system caption preferences. */
data class OverlayStyle(
    val textColor: Int,
    val backgroundColor: Int,
    val edgeType: Int,
    val edgeColor: Int,
    val typeface: Typeface?,
    val textSizeSp: Float,
) {
    companion object {
        const val BASE_TEXT_SP = 18f

        /**
         * Reads Settings > Accessibility > caption style: colours, edge,
         * typeface and text size. The background is the caption window colour
         * if the user set one, else the text background colour, at the app's
         * [opacity]; the text size is the system's times [textScale].
         */
        fun read(context: Context, textScale: Float = 1f, opacity: Float = 0.7f): OverlayStyle {
            val cm = context.getSystemService(CaptioningManager::class.java)
            val s: CaptionStyle? = cm?.userStyle
            val fg = if (s?.hasForegroundColor() == true) s.foregroundColor else Color.WHITE
            val window = if (s?.hasWindowColor() == true) s.windowColor else Color.TRANSPARENT
            val behind = if (s?.hasBackgroundColor() == true) s.backgroundColor else Color.BLACK
            val bg = (if (Color.alpha(window) > 0) window else behind).let {
                Color.argb((opacity.coerceIn(0f, 1f) * 255).roundToInt(), Color.red(it), Color.green(it), Color.blue(it))
            }
            return OverlayStyle(
                textColor = fg,
                backgroundColor = bg,
                edgeType = if (s?.hasEdgeType() == true) s.edgeType else CaptionStyle.EDGE_TYPE_NONE,
                edgeColor = if (s?.hasEdgeColor() == true) s.edgeColor else Color.BLACK,
                typeface = s?.typeface,
                textSizeSp = BASE_TEXT_SP * (cm?.fontScale ?: 1f) * textScale,
            )
        }

        /** Calls [onChange] when the user changes the caption style; returns the unregister call. */
        fun watch(context: Context, onChange: () -> Unit): () -> Unit {
            val cm = context.getSystemService(CaptioningManager::class.java) ?: return {}
            val listener = object : CaptioningManager.CaptioningChangeListener() {
                override fun onUserStyleChanged(userStyle: CaptionStyle) = onChange()
                override fun onFontScaleChanged(fontScale: Float) = onChange()
                override fun onLocaleChanged(locale: Locale?) = Unit
            }
            cm.addCaptioningChangeListener(listener)
            return { cm.removeCaptioningChangeListener(listener) }
        }
    }
}
