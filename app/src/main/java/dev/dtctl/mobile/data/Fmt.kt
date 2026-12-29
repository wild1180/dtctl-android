package dev.dtctl.mobile.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.math.roundToLong

/** String value of a field, or null if missing/null. Grail returns large longs as strings, so both forms work. */
fun JsonObject.s(key: String): String? = when (val v = this[key]) {
    null, JsonNull -> null
    is JsonPrimitive -> v.content
    is JsonArray -> v.joinToString(", ") { (it as? JsonPrimitive)?.content ?: it.toString() }.ifEmpty { null }
    else -> v.toString()
}

fun JsonObject.d(key: String): Double? = s(key)?.toDoubleOrNull()

/** "2026-12-29T00:20:57.402000000Z" -> "2026-12-29 00:20Z". */
fun fmtTime(iso: String?): String =
    if (iso == null) "" else iso.take(16).replace('T', ' ') + "Z"

/** Nanoseconds (as Grail durations are) -> "4.8 s" / "120 ms". */
fun fmtNanos(ns: Double?): String = when {
    ns == null -> "?"
    ns >= 1_000_000_000 -> "%.1f s".format(ns / 1_000_000_000)
    else -> "${(ns / 1_000_000).roundToLong()} ms"
}

fun fmtMs(ms: Double?): String = if (ms == null) "?" else "${ms.roundToLong()} ms"

fun fmtCount(d: Double?): String = if (d == null) "?" else d.roundToLong().toString()

fun fmtPercent(d: Double?): String = if (d == null) "?" else "%.1f%%".format(d)

fun JsonElement.asObject(): JsonObject? = this as? JsonObject
