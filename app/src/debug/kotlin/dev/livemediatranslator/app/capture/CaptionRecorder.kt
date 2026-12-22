package dev.livemediatranslator.app.capture

import android.content.Context
import android.os.SystemClock
import android.util.Log
import dev.livemediatranslator.core.CaptionLog
import dev.livemediatranslator.core.CaptionSnapshot
import dev.livemediatranslator.core.LanguageGuess
import dev.livemediatranslator.core.SubtitleLine
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.BufferedWriter
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Debug only. Writes every record to logcat (tag FMT) and to
 * filesDir/captions/session-<time>.jsonl, one JSON object per line.
 * Snapshot lines use the :core CaptionLog format so they can be replayed as
 * test fixtures.
 */
class CaptionRecorder(context: Context) : CaptureSink {

    companion object {
        const val TAG = "FMT"
        const val DIR = "captions"
        private const val LOGCAT_CHUNK = 3000
    }

    private val io = Executors.newSingleThreadExecutor()
    val file: File
    private val writer: BufferedWriter

    init {
        val dir = File(context.filesDir, DIR).apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        file = File(dir, "session-$stamp.jsonl")
        writer = file.bufferedWriter()
    }

    override fun sessionStart(info: Map<String, String>) {
        write(buildJsonObject {
            put("type", "session")
            stamp()
            info.forEach { (k, v) -> put(k, v) }
        })
        log("SESSION file=${file.name} " + info.entries.joinToString(" ") { "${it.key}=${it.value}" })
    }

    override fun window(info: CaptionWindowLocator.WindowInfo, uptimeMs: Long) {
        write(buildJsonObject {
            put("type", "window")
            stamp(uptimeMs)
            put("win", info.windowId)
            put("windowType", info.type)
            put("layer", info.layer)
            put("title", info.title)
            put("bounds", info.bounds)
            put("active", info.active)
            put("focused", info.focused)
            info.displayId?.let { put("display", it) }
        })
        log("WINDOW up=$uptimeMs win=${info.windowId} type=${info.type} layer=${info.layer} " +
            "bounds=${info.bounds} title=${info.title} active=${info.active} focused=${info.focused}")
    }

    override fun windowGone(windowId: Int, uptimeMs: Long) {
        write(buildJsonObject { put("type", "windowGone"); stamp(uptimeMs); put("win", windowId) })
        log("WINDOW_GONE up=$uptimeMs win=$windowId")
    }

    override fun tree(windowId: Int, reason: String, nodes: List<CaptionWindowLocator.NodeDump>, uptimeMs: Long) {
        write(buildJsonObject {
            put("type", "tree")
            stamp(uptimeMs)
            put("win", windowId)
            put("reason", reason)
            put("nodes", JsonArray(nodes.map { n ->
                buildJsonObject {
                    put("depth", n.depth)
                    put("path", n.path)
                    put("class", n.className)
                    put("id", n.viewId)
                    put("text", n.text)
                    put("desc", n.contentDescription)
                    put("pane", n.paneTitle)
                    put("state", n.stateDescription)
                    put("bounds", n.bounds)
                    put("visible", n.visible)
                    put("liveRegion", n.liveRegion)
                    put("children", n.childCount)
                    put("flags", JsonArray(n.flags.map { JsonPrimitive(it) }))
                }
            }))
        })
        log("TREE up=$uptimeMs win=$windowId reason=$reason nodes=${nodes.size}")
        for (n in nodes) {
            log("TREE win=$windowId " + "  ".repeat(n.depth) +
                "[${n.path}] ${n.className} id=${n.viewId} bounds=${n.bounds} vis=${n.visible} " +
                "live=${n.liveRegion} kids=${n.childCount} flags=${n.flags.joinToString(",")}" +
                (n.text?.let { " text=\"${oneLine(it)}\"" } ?: "") +
                (n.contentDescription?.let { " desc=\"${oneLine(it)}\"" } ?: "") +
                (n.paneTitle?.let { " pane=\"$it\"" } ?: ""))
        }
    }

    override fun event(e: CaptionEvent) {
        write(buildJsonObject {
            put("type", "event")
            put("t", e.wallTimeMs)
            put("up", e.uptimeMs)
            put("event", e.type)
            put("cct", e.contentChangeTypes)
            put("win", e.windowId)
            put("class", e.className)
            put("text", e.text)
        })
        log("EVENT up=${e.uptimeMs} ${e.type} cct=${e.contentChangeTypes} win=${e.windowId} " +
            "class=${e.className} text=\"${oneLine(e.text)}\"")
    }

    override fun snapshot(s: CaptionSnapshot, nodes: List<CaptionWindowLocator.TextNode>) {
        // The snapshot line itself stays in the :core format; node details go
        // in a companion "nodes" line right after it.
        writeRaw(CaptionLog.encodeSnapshot(s))
        write(buildJsonObject {
            put("type", "nodes")
            put("up", s.uptimeMs)
            put("win", s.windowId)
            put("nodes", JsonArray(nodes.map { n ->
                buildJsonObject {
                    put("path", n.path)
                    put("class", n.className)
                    put("id", n.viewId)
                    put("bounds", n.bounds)
                    put("text", n.text)
                    put("desc", n.description)
                }
            }))
        })
        val desc = CaptionWindowLocator.captionNode(nodes)?.description
        log("SNAP up=${s.uptimeMs} win=${s.windowId} trigger=${s.trigger} lines=${s.lines.size} " +
            "nodes=${nodes.size} desc=\"${desc?.let(::oneLine)}\" text=\"${oneLine(s.text)}\"")
    }

    override fun language(sample: String, guesses: List<LanguageGuess>, chosen: String?) {
        val top = guesses.sortedByDescending { it.confidence }.take(3)
        write(buildJsonObject {
            put("type", "language")
            stamp()
            put("chosen", chosen)
            put("sample", sample)
            put("guesses", JsonArray(top.map { g -> buildJsonObject { put("tag", g.tag); put("p", g.confidence) } }))
        })
        log("LANG chosen=$chosen " + top.joinToString(" ") { "${it.tag}=${"%.2f".format(it.confidence)}" } +
            " sample=\"${oneLine(sample).take(80)}\"")
    }

    override fun translation(line: SubtitleLine, from: String?, to: String, latencyMs: Long) {
        write(buildJsonObject {
            put("type", "translation")
            stamp()
            put("id", line.id)
            put("from", from)
            put("to", to)
            put("source", line.source)
            put("translation", line.translation)
            put("latencyMs", latencyMs)
        })
        val tr = line.translation
        if (tr == null) {
            log("ERR translation failed id=${line.id} $from>$to source=\"${oneLine(line.source)}\"")
        } else {
            log("TR id=${line.id} $from>$to +${latencyMs}ms \"${oneLine(line.source)}\" => \"${oneLine(tr)}\"")
        }
    }

    override fun close() {
        log("SESSION_END file=${file.name}")
        io.execute { runCatching { writer.close() } }
        io.shutdown()
    }

    override fun overlay(visible: Boolean, reason: String) {
        write(buildJsonObject {
            put("type", "overlay")
            stamp()
            put("visible", visible)
            put("reason", reason)
        })
        log("OVL ${if (visible) "show" else "hide"} reason=$reason")
    }

    override fun health(state: String, uptimeMs: Long) {
        write(buildJsonObject {
            put("type", "health")
            stamp()
            put("state", state)
        })
        log("HEALTH state=$state up=$uptimeMs")
    }

    private fun kotlinx.serialization.json.JsonObjectBuilder.stamp(uptimeMs: Long = SystemClock.elapsedRealtime()) {
        put("t", System.currentTimeMillis())
        put("up", uptimeMs)
    }

    private fun write(obj: JsonObject) = writeRaw(obj.toString())

    private fun writeRaw(line: String) {
        io.execute {
            try {
                writer.write(line)
                writer.newLine()
                writer.flush()
            } catch (e: Exception) {
                Log.e(TAG, "write failed: $e")
            }
        }
    }

    private fun oneLine(s: String) = s.replace("\n", "\\n")

    private fun log(msg: String) {
        if (msg.length <= LOGCAT_CHUNK) {
            Log.i(TAG, msg)
        } else {
            msg.chunked(LOGCAT_CHUNK).forEachIndexed { i, part -> Log.i(TAG, if (i == 0) part else "  …$part") }
        }
    }
}
