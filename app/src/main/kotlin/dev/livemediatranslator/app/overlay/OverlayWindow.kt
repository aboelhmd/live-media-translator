package dev.livemediatranslator.app.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.style.ForegroundColorSpan
import android.text.style.LineHeightSpan
import android.text.style.RelativeSizeSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.accessibility.CaptioningManager.CaptionStyle
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import dev.livemediatranslator.app.settings.OverlayPosition
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The floating translation box: a TYPE_ACCESSIBILITY_OVERLAY window added
 * through the accessibility service's own WindowManager, so it needs no
 * "display over other apps" permission. Plain Views; main thread only.
 *
 * The text area is a set number of lines high. Each entry starts on a new
 * line with a small gap above it; older entries are faded. Only whole
 * entries are shown: the oldest are dropped until the rest fit, so the box
 * never starts mid-sentence (unless the newest entry alone is too long; then
 * it shows its end). Dragging moves the box; a tap goes to
 * [Listener.onTap]. With the controls open, a bar under the box offers
 * language, text size, pin and the app, and a handle at the bottom of the
 * box resizes it in whole lines, like the Live Caption box.
 */
class OverlayWindow(
    private val context: Context,
    private val listener: Listener,
) {
    interface Listener {
        fun onMoved(landscape: Boolean, pos: OverlayPosition)
        fun onTap()
        fun onControl(control: Control)
        fun onResized(lines: Int)
        /** Any touch on the controls or the handle (keeps them open). */
        fun onInteraction()
    }

    enum class Control { LANGUAGE, SMALLER, LARGER, PIN, APP }

    private val wm = context.getSystemService(WindowManager::class.java)
    private val density = context.resources.displayMetrics.density

    private val text = TextView(context).apply {
        gravity = Gravity.BOTTOM or Gravity.START
        isVerticalScrollBarEnabled = false
        includeFontPadding = false
        // Each paragraph (entry) takes its own direction and aligns to its own
        // start: Arabic right, Russian left.
        textDirection = View.TEXT_DIRECTION_FIRST_STRONG_LTR
        textAlignment = View.TEXT_ALIGNMENT_GRAVITY
    }
    private val background = GradientDrawable().apply { cornerRadius = 10 * density }
    private val pad = (10 * density).roundToInt()
    private val handleHeight = (22 * density).roundToInt()

    /** The resize handle: a short bar at the bottom centre of the box. */
    private val handle = View(context).apply {
        background = GradientDrawable().apply { cornerRadius = 2 * density; setColor(0xB3FFFFFF.toInt()) }
        visibility = View.GONE
    }
    private val handleArea = FrameLayout(context).apply {
        addView(handle, FrameLayout.LayoutParams(dp(40), dp(4), Gravity.CENTER))
        visibility = View.GONE
    }
    private val pinBadge = TextView(context).apply {
        text = "\uD83D\uDCCC" // pushpin
        textSize = 12f
        visibility = View.GONE
    }
    private val box = FrameLayout(context).apply {
        setPadding(pad + pad / 2, pad, pad + pad / 2, pad)
        background = this@OverlayWindow.background
        addView(text, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        addView(handleArea, FrameLayout.LayoutParams(dp(96), handleHeight, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = -pad
        })
        addView(pinBadge, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END).apply {
            topMargin = -pad / 2
            marginEnd = -pad
        })
    }

    private val languageButton = chip("") { listener.onControl(Control.LANGUAGE) }.apply {
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
    }
    private val pinButton = chip("") { listener.onControl(Control.PIN) }
    private val bar = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = GradientDrawable().apply { cornerRadius = 24 * density; setColor(BAR_COLOR) }
        setPadding(dp(6), dp(6), dp(6), dp(6))
        addView(languageButton, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        for (v in listOf(chip("A−") { listener.onControl(Control.SMALLER) }, chip("A+") { listener.onControl(Control.LARGER) }, pinButton, chip("\u2699") { listener.onControl(Control.APP) })) {
            addView(v, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(6) })
        }
        visibility = View.GONE
    }
    private val root = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        addView(box, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        addView(bar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
        alpha = 0f
        visibility = View.INVISIBLE
    }

    private val params = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        BASE_FLAGS or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= 30) {
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        } else {
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        title = "Media Translator overlay"
    }

    private var attached = false
    private var shown = false
    private var shownText: OverlayText? = null
    private var textColor = Color.WHITE
    private var gap = 0
    private var textHeight = 0
    private var position = OverlayPosition(0.5f, 0.1f)
    private var lines = 4
    private var controlsOpen = false
    private var pinned = false

    init {
        sizeText()
        box.setOnTouchListener(DragListener())
        handleArea.setOnTouchListener(ResizeListener())
        box.addOnLayoutChangeListener { _, _, top, _, bottom, _, _, _, oldBottom ->
            if (bottom - top != 0 && bottom != oldBottom) scrollToEnd()
        }
    }

    val isAttached get() = attached

    fun attach() {
        if (attached) return
        sizeAndPlace()
        wm.addView(root, params)
        attached = true
    }

    fun detach() {
        if (!attached) return
        wm.removeViewImmediate(root)
        attached = false
        shown = false
        root.alpha = 0f
        root.visibility = View.INVISIBLE
    }

    /** Box height in text lines (resize handle, settings). */
    fun setLines(n: Int) {
        if (n == lines) return
        lines = n
        sizeText()
        if (attached) relayout()
    }

    fun setPinned(on: Boolean) {
        pinned = on
        updateChrome()
    }

    /** Opens or closes the control bar; [language] is the language button's label. */
    fun setControls(open: Boolean, language: String) {
        languageButton.text = language
        if (open == controlsOpen) return
        controlsOpen = open
        updateChrome()
        if (attached) relayout()
    }

    private fun updateChrome() {
        bar.visibility = if (controlsOpen) View.VISIBLE else View.GONE
        handleArea.visibility = if (controlsOpen) View.VISIBLE else View.GONE
        handle.visibility = handleArea.visibility
        box.setPadding(box.paddingLeft, box.paddingTop, box.paddingRight, if (controlsOpen) pad + handleHeight / 2 else pad)
        pinBadge.visibility = if (pinned && !controlsOpen) View.VISIBLE else View.GONE
        pinButton.text = if (pinned) "\uD83D\uDCCC Pinned" else "\uD83D\uDCCC Pin"
        (pinButton.background as GradientDrawable).setColor(if (pinned) CHIP_ON else CHIP_OFF)
    }

    fun applyStyle(style: OverlayStyle) {
        textColor = style.textColor
        text.setTextColor(style.textColor)
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, style.textSizeSp)
        text.typeface = style.typeface
        val r = 2 * density
        when (style.edgeType) {
            CaptionStyle.EDGE_TYPE_DROP_SHADOW -> text.setShadowLayer(r * 1.5f, r, r, style.edgeColor)
            CaptionStyle.EDGE_TYPE_OUTLINE, CaptionStyle.EDGE_TYPE_RAISED, CaptionStyle.EDGE_TYPE_DEPRESSED ->
                text.setShadowLayer(r, 0f, 0f, style.edgeColor)
            else -> text.setShadowLayer(0f, 0f, 0f, 0)
        }
        background.setColor(style.backgroundColor)
        sizeText()
        if (attached) relayout()
    }

    /** Shows [content] (or hides when null). */
    fun render(content: OverlayText?) {
        if (!attached) return
        if (content != null && content != shownText) {
            shownText = content
            display(content)
        }
        val show = content != null
        if (show == shown) return
        shown = show
        setTouchable(show)
        root.animate().cancel()
        if (show) {
            root.visibility = View.VISIBLE
            root.animate().alpha(1f).setDuration(FADE_MS).start()
        } else {
            root.animate().alpha(0f).setDuration(FADE_MS).withEndAction { if (!shown) root.visibility = View.INVISIBLE }.start()
        }
    }

    /** Places the box at [pos] (screen fractions) for the current orientation. */
    fun moveTo(pos: OverlayPosition) {
        position = pos
        if (attached) relayout()
    }

    /** Screen size or orientation changed. */
    fun onConfigurationChanged() {
        if (attached) relayout()
    }

    fun isLandscape(): Boolean = screen().let { it.width() > it.height() }

    private fun relayout() {
        sizeAndPlace()
        wm.updateViewLayout(root, params)
        shownText?.let(::display)
    }

    /** [lines] lines plus one entry gap; follows the text size. */
    private fun sizeText() {
        gap = (text.lineHeight * GAP_FRACTION).roundToInt()
        textHeight = text.lineHeight * lines + gap
        text.height = textHeight
    }

    /** Drops the oldest entries until the rest fit, then shows the end. */
    private fun display(t: OverlayText) {
        val w = params.width - box.paddingLeft - box.paddingRight - text.totalPaddingLeft - text.totalPaddingRight
        var fit = t
        if (w > 0) {
            while (fit.entries.size > 1 && measure(spans(fit), w) > textHeight) {
                fit = OverlayText(fit.entries.drop(1), maxOf(0, fit.faded - 1))
            }
        }
        text.text = spans(fit)
        text.post { scrollToEnd() }
    }

    private fun measure(cs: CharSequence, width: Int): Int =
        StaticLayout.Builder.obtain(cs, 0, cs.length, text.paint, width)
            .setTextDirection(TextDirectionHeuristics.FIRSTSTRONG_LTR)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setIncludePad(text.includeFontPadding)
            .setLineSpacing(text.lineSpacingExtra, text.lineSpacingMultiplier)
            .setBreakStrategy(text.breakStrategy)
            .setHyphenationFrequency(text.hyphenationFrequency)
            .build().height

    private fun sizeAndPlace() {
        val s = screen()
        params.width = minOf((s.width() * 0.92f).roundToInt(), (MAX_WIDTH_DP * density).roundToInt())
        val h = boxHeight()
        params.x = (position.x * s.width() - params.width / 2f).roundToInt().coerceIn(0, maxOf(0, s.width() - params.width))
        params.y = (position.y * s.height()).roundToInt().coerceIn(0, maxOf(0, s.height() - h))
    }

    private fun boxHeight(): Int =
        if (root.height > 0) root.height else (textHeight + box.paddingTop + box.paddingBottom)

    @Suppress("DEPRECATION")
    private fun screen(): Rect = if (Build.VERSION.SDK_INT >= 30) {
        wm.maximumWindowMetrics.bounds
    } else {
        val m = android.util.DisplayMetrics().also { wm.defaultDisplay.getRealMetrics(it) }
        Rect(0, 0, m.widthPixels, m.heightPixels)
    }

    /**
     * Each entry on its own line with a gap above all but the first; its
     * source, if any, on the next line, smaller and faded. The first
     * [OverlayText.faded] entries are faded as a whole.
     */
    private fun spans(t: OverlayText): CharSequence {
        val faded = Color.argb((Color.alpha(textColor) * FADED_ALPHA).roundToInt(), Color.red(textColor), Color.green(textColor), Color.blue(textColor))
        val b = SpannableStringBuilder()
        t.entries.forEachIndexed { i, e ->
            if (i > 0) b.append('\n')
            val start = b.length
            // A right-to-left mark first, so a leading name or number cannot flip the line.
            if (e.rtl) b.append(RLM)
            b.append(e.text)
            e.source?.takeIf { it.isNotBlank() }?.let { src ->
                b.append('\n')
                val s = b.length
                b.append(src)
                b.setSpan(RelativeSizeSpan(SOURCE_SIZE), s, b.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                if (i >= t.faded) b.setSpan(ForegroundColorSpan(faded), s, b.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            if (i > 0) b.setSpan(GapAbove(gap), start, b.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (i < t.faded) b.setSpan(ForegroundColorSpan(faded), start, b.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return b
    }

    /** Shows the last lines: scrolls the text view so its end sits at the bottom. */
    private fun scrollToEnd() {
        val layout = text.layout ?: return
        val visible = text.height - text.totalPaddingTop - text.totalPaddingBottom
        text.scrollTo(0, maxOf(0, layout.height - visible))
    }

    private fun setTouchable(touchable: Boolean) {
        val flags = if (touchable) BASE_FLAGS else BASE_FLAGS or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        if (params.flags == flags) return
        params.flags = flags
        if (attached) wm.updateViewLayout(root, params)
    }

    private fun dp(v: Int) = (v * density).roundToInt()

    /** A rounded text button for the control bar. */
    private fun chip(label: String, onClick: () -> Unit) = TextView(context).apply {
        text = label
        setTextColor(Color.WHITE)
        textSize = 14f
        gravity = Gravity.CENTER
        setPadding(dp(12), dp(8), dp(12), dp(8))
        background = GradientDrawable().apply { cornerRadius = 18 * density; setColor(CHIP_OFF) }
        setOnClickListener { onClick() }
        setOnTouchListener { _, e -> if (e.actionMasked == MotionEvent.ACTION_DOWN) listener.onInteraction(); false }
    }

    private inner class DragListener : View.OnTouchListener {
        private val slop = ViewConfiguration.get(context).scaledTouchSlop
        private var downX = 0f
        private var downY = 0f
        private var startX = 0
        private var startY = 0
        private var dragging = false

        @SuppressLint("ClickableViewAccessibility") // a tap is reported through Listener.onTap
        override fun onTouch(v: View, e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY
                    startX = params.x; startY = params.y
                    dragging = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (!dragging && (abs(dx) > slop || abs(dy) > slop)) dragging = true
                    if (dragging) {
                        val s = screen()
                        params.x = (startX + dx).roundToInt().coerceIn(0, maxOf(0, s.width() - params.width))
                        params.y = (startY + dy).roundToInt().coerceIn(0, maxOf(0, s.height() - root.height))
                        wm.updateViewLayout(root, params)
                    }
                }
                MotionEvent.ACTION_UP -> if (dragging) {
                    val s = screen()
                    position = OverlayPosition(
                        (params.x + params.width / 2f) / s.width(),
                        params.y.toFloat() / s.height(),
                    )
                    listener.onMoved(isLandscape(), position)
                    dragging = false
                } else if (e.eventTime - e.downTime < TAP_MS) {
                    listener.onTap()
                }
                MotionEvent.ACTION_CANCEL -> dragging = false
            }
            return true
        }
    }

    /** Drags the handle up or down to change the box height in whole lines. */
    private inner class ResizeListener : View.OnTouchListener {
        private var downY = 0f
        private var startLines = 0

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouch(v: View, e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downY = e.rawY
                    startLines = lines
                    listener.onInteraction()
                }
                MotionEvent.ACTION_MOVE -> {
                    val n = (startLines + ((e.rawY - downY) / text.lineHeight).roundToInt()).coerceIn(MIN_LINES, MAX_LINES)
                    setLines(n)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> listener.onResized(lines)
            }
            return true
        }
    }

    /** Adds [gap] px above the first line of the text it spans. */
    private class GapAbove(private val gap: Int) : LineHeightSpan {
        override fun chooseHeight(text: CharSequence, start: Int, end: Int, spanstartv: Int, lineHeight: Int, fm: Paint.FontMetricsInt) {
            if (start == (text as Spanned).getSpanStart(this)) {
                fm.ascent -= gap
                fm.top -= gap
            }
        }
    }

    private companion object {
        const val MIN_LINES = 2
        const val MAX_LINES = 8
        const val TAP_MS = 400L
        const val BAR_COLOR = 0xE6202124.toInt()
        const val CHIP_OFF = 0x33FFFFFF
        const val CHIP_ON = 0xFF3D6FD8.toInt()
        const val GAP_FRACTION = 0.4f
        const val FADED_ALPHA = 0.6f
        const val SOURCE_SIZE = 0.8f
        const val RLM = '\u200F'
        const val MAX_WIDTH_DP = 640
        const val FADE_MS = 150L
        const val BASE_FLAGS = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
    }
}

/**
 * One translation and, when "show original" is on, the caption text it came
 * from. [rtl]: the translation is in a right-to-left language.
 */
data class OverlayEntry(val text: String, val source: String? = null, val rtl: Boolean = false)

/** What the box shows: one entry per line; the first [faded] are already read. */
data class OverlayText(val entries: List<OverlayEntry>, val faded: Int = 0)
