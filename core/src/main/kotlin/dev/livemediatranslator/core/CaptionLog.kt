package dev.livemediatranslator.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put

/**
 * JSONL caption log format shared by the debug recorder (writer) and the
 * fixture-based tests (reader). One JSON object per line, field "type" tells
 * the record kind. Only "snapshot" records carry caption text the stabilizer
 * consumes; other record kinds ("session", "window", "tree", "event", ...)
 * are diagnostics and ignored by [readSnapshots].
 */
object CaptionLog {
    const val TYPE_SNAPSHOT = "snapshot"

    private val json = Json { ignoreUnknownKeys = true }

    fun encodeSnapshot(s: CaptionSnapshot): String = buildJsonObject {
        put("type", TYPE_SNAPSHOT)
        put("t", s.wallTimeMs)
        put("up", s.uptimeMs)
        put("win", s.windowId)
        put("trigger", s.trigger)
        put("lines", JsonArray(s.lines.map { JsonPrimitive(it) }))
        s.liveSegment?.let { put("desc", it) }
    }.toString()

    /** Returns the snapshot on a "snapshot" line, null for any other record. */
    fun decodeSnapshot(line: String): CaptionSnapshot? {
        if (line.isBlank()) return null
        val obj: JsonObject = json.parseToJsonElement(line).jsonObject
        if (obj["type"]?.jsonPrimitive?.content != TYPE_SNAPSHOT) return null
        return CaptionSnapshot(
            wallTimeMs = obj.getValue("t").jsonPrimitive.long,
            uptimeMs = obj.getValue("up").jsonPrimitive.long,
            windowId = obj.getValue("win").jsonPrimitive.int,
            lines = obj.getValue("lines").jsonArray.map { it.jsonPrimitive.content },
            trigger = obj["trigger"]?.jsonPrimitive?.content ?: "",
            liveSegment = obj["desc"]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content,
        )
    }

    fun readSnapshots(lines: Sequence<String>): List<CaptionSnapshot> =
        lines.mapNotNull(::decodeSnapshot).toList()
}
