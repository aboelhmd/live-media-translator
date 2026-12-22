package dev.livemediatranslator.app.capture

import android.graphics.Rect
import android.os.Build
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import dev.livemediatranslator.core.ScanResult

/**
 * The only place that knows how the Live Caption window is laid out.
 *
 * Layout seen on S23 Ultra / One UI 9 / ASI C.9 (docs/caption-window-notes.md):
 * the caption text is one androidx.media3.ui.SubtitleView with view id
 * `captions_text`. Its text is the whole scrollback (up to ~2000 chars, no
 * line breaks); its content description is the phrase being spoken now.
 * Other text nodes in the window (language dropdown, "Download <language>"
 * prompts) are not captions.
 */
object CaptionWindowLocator {

    /** Android System Intelligence, the app that draws Live Caption. */
    const val CAPTION_PACKAGE = "com.google.android.as"

    private const val MAX_NODES = 3000
    private const val MAX_DEPTH = 50
    private const val CAPTION_ROOT_ID = "$CAPTION_PACKAGE:id/captions_caption_layout"
    private const val CAPTION_TEXT_ID = "$CAPTION_PACKAGE:id/captions_text"
    private const val CAPTION_TEXT_CLASS = "androidx.media3.ui.SubtitleView"
    /** Live Caption asks to download a detected language instead of showing text. */
    private const val LANGUAGE_PROMPT_ID = "$CAPTION_PACKAGE:id/download_detected_language_prompt"

    /**
     * Debug switch: treat the real layout as unknown, to test the "can't read
     * Live Caption" notice. No caption window is read while it is on.
     */
    @Volatile var simulateUnknownLayout = false

    data class CaptionWindow(val window: AccessibilityWindowInfo, val root: AccessibilityNodeInfo)

    data class WindowInfo(
        val windowId: Int,
        val type: String,
        val layer: Int,
        val title: String?,
        val bounds: String,
        val active: Boolean,
        val focused: Boolean,
        val displayId: Int?,
    ) {
        /** Changes when the window moves, resizes or changes type. */
        val signature: String get() = "$type|$bounds|$layer"
    }

    data class NodeDump(
        val depth: Int,
        val path: String,
        val className: String?,
        val viewId: String?,
        val text: String?,
        val contentDescription: String?,
        val paneTitle: String?,
        val stateDescription: String?,
        val bounds: String,
        val visible: Boolean,
        val liveRegion: Int,
        val childCount: Int,
        val flags: List<String>,
    )

    data class TextNode(
        val path: String,
        val className: String?,
        val viewId: String?,
        val text: String,
        val description: String?,
        val bounds: String,
    )

    /**
     * Returns the Live Caption box windows. Only the root's package name is
     * read for other apps' windows; nothing else from them. Windows of
     * [CAPTION_PACKAGE] with another root (its Live Caption settings pages)
     * are skipped too.
     */
    fun captionWindows(windows: List<AccessibilityWindowInfo>): List<CaptionWindow> = survey(windows).found

    /** Caption windows found, and what a full scan says about the layout. */
    data class Survey(val found: List<CaptionWindow>, val result: ScanResult)

    /**
     * Finds the Live Caption box windows and judges the layout:
     * - READABLE: a caption root with the caption text view;
     * - PROMPT: a caption root showing the "download language" prompt;
     * - UNRECOGNISED: a caption root with neither, or a system window of
     *   [CAPTION_PACKAGE] whose root id mentions captions but is not the root
     *   we know (the layout changed);
     * - NONE otherwise.
     * Other apps' windows: only the root's package name is read.
     */
    fun survey(windows: List<AccessibilityWindowInfo>): Survey {
        val found = ArrayList<CaptionWindow>()
        var result = ScanResult.NONE
        fun note(r: ScanResult) { if (rank(r) > rank(result)) result = r }
        for (w in windows) {
            val root = w.root ?: continue
            if (root.packageName?.toString() != CAPTION_PACKAGE) continue
            val id = root.viewIdResourceName
            if (id == CAPTION_ROOT_ID && !simulateUnknownLayout) {
                found += CaptionWindow(w, root)
                note(
                    when {
                        root.findAccessibilityNodeInfosByViewId(CAPTION_TEXT_ID).isNotEmpty() -> ScanResult.READABLE
                        root.findAccessibilityNodeInfosByViewId(LANGUAGE_PROMPT_ID).isNotEmpty() -> ScanResult.PROMPT
                        else -> ScanResult.UNRECOGNISED
                    }
                )
            } else if (w.type == AccessibilityWindowInfo.TYPE_SYSTEM && (id == CAPTION_ROOT_ID || id?.contains("caption", ignoreCase = true) == true)) {
                note(ScanResult.UNRECOGNISED)
            }
        }
        return Survey(found, result)
    }

    /** A readable window wins over a prompt, which wins over an unknown one. */
    private fun rank(r: ScanResult) = when (r) {
        ScanResult.NONE -> 0
        ScanResult.UNRECOGNISED -> 1
        ScanResult.PROMPT -> 2
        ScanResult.READABLE -> 3
    }

    /**
     * The caption root above [node], a source of an event from
     * [CAPTION_PACKAGE], or null if that root is not the Live Caption box.
     * For when the window list misses the box while it still sends events
     * (seen after a rotation on One UI 9).
     */
    fun captionRootFrom(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (simulateUnknownLayout) return null
        var n = node
        var depth = 0
        while (depth++ < MAX_DEPTH) n = n.parent ?: break
        if (n.packageName?.toString() != CAPTION_PACKAGE) return null
        return n.takeIf { it.viewIdResourceName == CAPTION_ROOT_ID }
    }

    fun describe(w: AccessibilityWindowInfo): WindowInfo {
        val r = Rect().also { w.getBoundsInScreen(it) }
        return WindowInfo(
            windowId = w.id,
            type = windowTypeName(w.type),
            layer = w.layer,
            title = w.title?.toString(),
            bounds = r.toShortString(),
            active = w.isActive,
            focused = w.isFocused,
            displayId = if (Build.VERSION.SDK_INT >= 30) w.displayId else null,
        )
    }

    /** Depth-first dump of every node under [root], capped at [MAX_NODES]. */
    fun dumpTree(root: AccessibilityNodeInfo): List<NodeDump> {
        val out = ArrayList<NodeDump>()
        fun visit(n: AccessibilityNodeInfo, depth: Int, path: String) {
            if (out.size >= MAX_NODES) return
            val r = Rect().also { n.getBoundsInScreen(it) }
            out += NodeDump(
                depth = depth,
                path = path,
                className = n.className?.toString(),
                viewId = n.viewIdResourceName,
                text = n.text?.toString(),
                contentDescription = n.contentDescription?.toString(),
                paneTitle = n.paneTitle?.toString(),
                stateDescription = if (Build.VERSION.SDK_INT >= 30) n.stateDescription?.toString() else null,
                bounds = r.toShortString(),
                visible = n.isVisibleToUser,
                liveRegion = n.liveRegion,
                childCount = n.childCount,
                flags = buildList {
                    if (n.isClickable) add("clickable")
                    if (n.isLongClickable) add("longClickable")
                    if (n.isScrollable) add("scrollable")
                    if (n.isFocusable) add("focusable")
                    if (n.isEditable) add("editable")
                    if (n.isImportantForAccessibility) add("important")
                    if (n.isMultiLine) add("multiLine")
                },
            )
            for (i in 0 until n.childCount) {
                val c = n.getChild(i) ?: continue
                visit(c, depth + 1, "$path.$i")
            }
        }
        visit(root, 0, "0")
        return out
    }

    /** Every node under [root] with non-blank text, in tree order. */
    fun textNodes(root: AccessibilityNodeInfo): List<TextNode> {
        val out = ArrayList<TextNode>()
        var count = 0
        fun visit(n: AccessibilityNodeInfo, path: String) {
            if (++count > MAX_NODES) return
            val t = n.text?.toString()
            if (!t.isNullOrBlank()) {
                val r = Rect().also { n.getBoundsInScreen(it) }
                out += TextNode(
                    path, n.className?.toString(), n.viewIdResourceName, t,
                    n.contentDescription?.toString(), r.toShortString(),
                )
            }
            for (i in 0 until n.childCount) {
                val c = n.getChild(i) ?: continue
                visit(c, "$path.$i")
            }
        }
        visit(root, "0")
        return out
    }

    /**
     * The caption text node: by view id, else by class. Null when neither is
     * present (e.g. the window shows only a language prompt).
     */
    fun captionNode(nodes: List<TextNode>): TextNode? =
        nodes.firstOrNull { it.viewId == CAPTION_TEXT_ID }
            ?: nodes.firstOrNull { it.className == CAPTION_TEXT_CLASS }

    /** Lines of the caption node, trimmed, blanks dropped. */
    fun captionLines(nodes: List<TextNode>): List<String> =
        captionNode(nodes)?.text.orEmpty().split('\n').map { it.trim() }.filter { it.isNotEmpty() }

    private fun windowTypeName(type: Int): String = when (type) {
        AccessibilityWindowInfo.TYPE_APPLICATION -> "APPLICATION"
        AccessibilityWindowInfo.TYPE_INPUT_METHOD -> "INPUT_METHOD"
        AccessibilityWindowInfo.TYPE_SYSTEM -> "SYSTEM"
        AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY -> "ACCESSIBILITY_OVERLAY"
        AccessibilityWindowInfo.TYPE_SPLIT_SCREEN_DIVIDER -> "SPLIT_SCREEN_DIVIDER"
        AccessibilityWindowInfo.TYPE_MAGNIFICATION_OVERLAY -> "MAGNIFICATION_OVERLAY"
        else -> "TYPE_$type"
    }
}
