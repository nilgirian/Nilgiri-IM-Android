package net.nilgiri.imclient.data.model

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlin.math.roundToLong

/**
 * Field readers that match the lenient Swift decoders in `Models.swift`
 * (`JSONBool`, `EpochMillis`, `decodeCount`) and `IMSession.boolValue`.
 * One odd value must not fail a whole login or since body.
 */
internal object JsonFields {

    fun parseObject(json: Json, text: String): JsonObject? {
        if (text.isBlank()) return null
        return try {
            json.parseToJsonElement(text) as? JsonObject
        } catch (_: Exception) {
            null
        }
    }

    /** A JSON string, or null for any other shape. */
    fun string(obj: JsonObject, key: String): String? {
        val p = obj[key] as? JsonPrimitive ?: return null
        return if (p.isString) p.content else null
    }

    /** Trimmed non-empty string, like `IMSession.stringField`. */
    fun nonBlankString(obj: JsonObject, key: String): String? =
        string(obj, key)?.trim()?.takeIf { it.isNotEmpty() }

    /**
     * `JSONBool.decodeIfPresent`: a JSON boolean, 1/0, or a
     * "true"/"yes"/"1"/"false"/"no"/"0" string.
     */
    fun lenientBool(obj: JsonObject, key: String): Boolean? {
        val p = obj[key] as? JsonPrimitive ?: return null
        if (!p.isString) {
            p.booleanOrNull?.let { return it }
            when (p.longOrNull) {
                1L -> return true
                0L -> return false
                else -> Unit
            }
            return null
        }
        return when (p.content.trim().lowercase()) {
            "true", "yes", "1" -> true
            "false", "no", "0" -> false
            else -> null
        }
    }

    /**
     * `IMSession.boolValue`: JSON booleans only, plus a "true"/"false" string.
     * A numeric 0 or 1 is not a menu flag.
     */
    fun strictBool(obj: JsonObject, key: String): Boolean? {
        val p = obj[key] as? JsonPrimitive ?: return null
        if (!p.isString) return p.booleanOrNull
        return when (p.content.trim().lowercase()) {
            "true" -> true
            "false" -> false
            else -> null
        }
    }

    /** `EpochMillis.decodeIfPresent`: positive integer or rounded finite double. */
    fun epochMillis(obj: JsonObject, key: String): Long? {
        val p = obj[key] as? JsonPrimitive ?: return null
        if (p.isString) return null
        p.longOrNull?.let { return if (it > 0) it else null }
        val d = p.doubleOrNull ?: return null
        if (!d.isFinite()) return null
        val rounded = Math.rint(d)
        if (rounded <= 0.0 || rounded >= Long.MAX_VALUE.toDouble()) return null
        return rounded.roundToLong()
    }

    /** `LoginResponse.decodeCount`: an integer, or a finite double truncated. */
    fun count(obj: JsonObject, key: String): Int? {
        val p = obj[key] as? JsonPrimitive ?: return null
        if (p.isString) return null
        p.longOrNull?.let { return it.toInt() }
        val d = p.doubleOrNull ?: return null
        return if (d.isFinite()) d.toInt() else null
    }

    /** `[String]` or null when the field is missing or any element is not a string. */
    fun stringList(element: JsonElement?): List<String>? {
        val array = element as? JsonArray ?: return null
        val out = ArrayList<String>(array.size)
        for (item in array) {
            val p = item as? JsonPrimitive ?: return null
            if (!p.isString) return null
            out.add(p.content)
        }
        return out
    }
}
