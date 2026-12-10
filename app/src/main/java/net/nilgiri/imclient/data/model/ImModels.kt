package net.nilgiri.imclient.data.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * JSON models matching `NilgiriIM/Models.swift` in nilgirian/Nilgiri-IM-Client.
 * Field names are the server's camelCase keys. Optional fields are omitted by
 * older IM server builds and stay nullable. Bodies with flexible shapes
 * (booleans sent as 0/1 or strings, epoch millis sent as doubles, create-step
 * `info` as a string or array) are read by hand through [JsonFields], the same
 * way the Swift `init(from:)` decoders do.
 */

@Serializable
data class LineDto(
    val seq: Long,
    /** Epoch milliseconds. */
    val at: Long,
    val kind: String,
    val text: String,
    /**
     * Client-only. Server lines leave this null. Local disconnect separators
     * use a local id so they do not collide with a server seq or move the
     * since cursor. Not a JSON field.
     */
    @Transient val localId: String? = null,
) {
    /** Stable list key. Server lines use their seq. */
    val id: String get() = localId ?: seq.toString()
    val isServerLine: Boolean get() = localId == null
    val isSeparator: Boolean get() = kind == KIND_SEPARATOR

    companion object {
        const val KIND_SEPARATOR = "separator"

        private val listSerializer = ListSerializer(serializer())

        /** Lines array, or null when the field is missing or malformed. */
        fun decodeList(json: Json, element: JsonElement?): List<LineDto>? {
            if (element !is JsonArray) return null
            return try {
                json.decodeFromJsonElement(listSerializer, element)
            } catch (_: Exception) {
                null
            }
        }

        fun decode(json: Json, text: String): LineDto? = try {
            json.decodeFromString(serializer(), text)
        } catch (_: Exception) {
            null
        }
    }
}

/** `POST /v1/login`, and the final body of character creation. */
data class LoginResponse(
    val token: String,
    val sessionId: String,
    val character: String,
    val lines: List<LineDto>?,
    /** True when this login reattached a session that was already open. */
    val resumed: Boolean?,
    /** False after a successful reattach; the server clears park on resume. */
    val parked: Boolean?,
    /** Epoch milliseconds when the server dropped the session. */
    val disconnectedAt: Long?,
    /** True while the character is sitting on the welcome menu. */
    val menu: Boolean?,
    /** `menu` or `playing`. The boolean `menu` wins when both are present. */
    val state: String?,
    /** Whether this session may receive pushes. Omitted by older servers. */
    val active: Boolean?,
    /** False when this call did not store a device token. The session still stands. */
    val deviceBound: Boolean?,
    /** Characters already on this device when `deviceBound` is true, else 0. */
    val deviceCount: Int?,
    /** Server cap. The app also refuses a seventh character locally. */
    val deviceLimit: Int?,
    /**
     * Sentence when this build differs from the published version (imserver
     * PR #298, iOS PR #220). Older servers omit it; a non-string is ignored.
     */
    val updateMessage: String? = null,
) {
    companion object {
        fun parse(json: Json, obj: JsonObject): LoginResponse? {
            val token = JsonFields.string(obj, "token") ?: return null
            val sessionId = JsonFields.string(obj, "sessionId") ?: return null
            val character = JsonFields.string(obj, "character") ?: return null
            val linesElement = obj["lines"]
            val lines = if (linesElement == null || linesElement is JsonPrimitive) {
                null
            } else {
                LineDto.decodeList(json, linesElement) ?: return null
            }
            return LoginResponse(
                token = token,
                sessionId = sessionId,
                character = character,
                lines = lines,
                resumed = JsonFields.strictBool(obj, "resumed"),
                parked = JsonFields.strictBool(obj, "parked"),
                disconnectedAt = JsonFields.epochMillis(obj, "disconnectedAt"),
                menu = JsonFields.lenientBool(obj, "menu"),
                state = JsonFields.string(obj, "state"),
                active = JsonFields.lenientBool(obj, "active"),
                deviceBound = JsonFields.lenientBool(obj, "deviceBound"),
                deviceCount = JsonFields.count(obj, "deviceCount"),
                deviceLimit = JsonFields.count(obj, "deviceLimit"),
                updateMessage = JsonFields.string(obj, "updateMessage"),
            )
        }

        fun parse(json: Json, text: String): LoginResponse? =
            JsonFields.parseObject(json, text)?.let { parse(json, it) }
    }
}

/** `GET /v1/sessions/{id}/since/{seq}`. */
data class SinceResponse(
    val closed: Boolean,
    val lines: List<LineDto>,
    /** Epoch milliseconds when the server dropped the session. Later polls omit it. */
    val disconnectedAt: Long?,
    /** True when a restarted server restored the session but it is not attached yet. */
    val resumed: Boolean?,
    /** Present on every since. True while the welcome menu is up. */
    val menu: Boolean?,
    /** `menu` or `playing` when the server sends it beside `menu`. */
    val state: String?,
    /**
     * imserver PR #203: false when the MUD socket is not attached (a restored
     * session after a restart). Null from servers that do not send it.
     */
    val connected: Boolean? = null,
) {
    companion object {
        fun parse(json: Json, text: String): SinceResponse? {
            val obj = JsonFields.parseObject(json, text) ?: return null
            val closedPrimitive = obj["closed"] as? JsonPrimitive ?: return null
            if (closedPrimitive.isString) return null
            val closed = JsonFields.strictBool(obj, "closed") ?: return null
            val lines = LineDto.decodeList(json, obj["lines"]) ?: return null
            return SinceResponse(
                closed = closed,
                lines = lines,
                disconnectedAt = JsonFields.epochMillis(obj, "disconnectedAt"),
                resumed = JsonFields.strictBool(obj, "resumed"),
                menu = JsonFields.lenientBool(obj, "menu"),
                state = JsonFields.string(obj, "state"),
                connected = JsonFields.lenientBool(obj, "connected"),
            )
        }
    }
}

/**
 * `GET /v1/sessions/{id}/characters`. Names who is already logged in on this
 * device; bearers stay on the device. Port of iOS `DeviceCharacterList`.
 */
data class DeviceCharacterList(
    val limit: Int,
    val count: Int,
    val deviceBound: Boolean,
    val characters: List<DeviceCharacter>,
) {
    data class DeviceCharacter(val sessionId: String, val character: String, val active: Boolean)

    companion object {
        fun parse(json: Json, text: String): DeviceCharacterList? {
            val obj = JsonFields.parseObject(json, text) ?: return null
            val characters = (obj["characters"] as? JsonArray)?.mapNotNull { element ->
                val entry = element as? JsonObject ?: return@mapNotNull null
                DeviceCharacter(
                    sessionId = JsonFields.string(entry, "sessionId").orEmpty(),
                    character = JsonFields.string(entry, "character").orEmpty(),
                    active = JsonFields.lenientBool(entry, "active") ?: false,
                )
            }.orEmpty()
            return DeviceCharacterList(
                limit = JsonFields.count(obj, "limit") ?: DEVICE_CHARACTER_LIMIT,
                count = JsonFields.count(obj, "count") ?: 0,
                deviceBound = JsonFields.lenientBool(obj, "deviceBound") ?: false,
                characters = characters,
            )
        }
    }
}

/**
 * Local disconnect separator text. `Oct 23, 2026 17:14:32` in en_US, 24-hour,
 * always in the device's current zone, matching `DisconnectSeparator.stamp`.
 */
object DisconnectSeparator {
    private const val PATTERN = "MMM d, yyyy HH:mm:ss"

    fun stamp(epochMillis: Long): String =
        DateTimeFormatter.ofPattern(PATTERN, Locale.US)
            .withZone(ZoneId.systemDefault())
            .format(Instant.ofEpochMilli(epochMillis))
}

/**
 * Why the IM host could not serve an attempt.
 * `Proxy` is the machine in front (unreachable, or Apache 502/503).
 * `Server` is the MUD itself (`503` and `{"error":"mud_unavailable"}`).
 * Character creation `busy`, `mud_timeout`, `504`, and a `502` whose error
 * mentions timeout are not this dialog. Those stay on the creation form.
 */
enum class OutageKind {
    Proxy,
    Server,
    ;

    val message: String
        get() = when (this) {
            Proxy -> "Nilgiri proxy is currently unavailable."
            Server -> "Nilgiri server is currently unavailable."
        }

    companion object {
        private data class Body(val error: String?, val message: String?)

        private fun body(json: Json, text: String): Body? {
            val obj = JsonFields.parseObject(json, text) ?: return null
            return Body(JsonFields.string(obj, "error"), JsonFields.string(obj, "message"))
        }

        /**
         * `503` with `mud_unavailable` is the MUD. Any other `502` or `503` is
         * Apache with the IM server down. A `502` that already carries
         * `mud_unavailable` is not relabeled as the proxy.
         */
        fun http(json: Json, status: Int, text: String): OutageKind? {
            val error = body(json, text)?.error
            if (error == "mud_unavailable") {
                return if (status == 503) Server else null
            }
            if (isCreationFormFailure(status, error)) return null
            if (status == 502 || status == 503) return Proxy
            return null
        }

        /** Copy for the creation form. Null when this response is a real outage. */
        fun creationFormMessage(json: Json, status: Int, text: String): String? {
            val parsed = body(json, text)
            val error = parsed?.error ?: ""
            if (!isCreationFormFailure(status, parsed?.error)) return null
            if (status == 503 && error == "busy") {
                return "Character creation is busy. Try again in a moment."
            }
            val serverMessage = parsed?.message?.trim().orEmpty()
            if (serverMessage.isNotEmpty()) return serverMessage
            if (status == 502 && error.contains("timeout", ignoreCase = true) && error != "mud_timeout") {
                return error
            }
            return "Nilgiri did not answer in time."
        }

        private fun isCreationFormFailure(status: Int, error: String?): Boolean {
            val e = error ?: ""
            if (status == 503 && e == "busy") return true
            if (status == 504 || e == "mud_timeout") return true
            if (status == 502 && e.contains("timeout", ignoreCase = true)) return true
            return false
        }
    }
}

/** One copied block of creation step info. The rule between blocks is view chrome. */
data class CreateLogSection(
    val lines: List<String>,
    val ansiLines: List<String>? = null,
)

/**
 * One screen in `POST /v1/create`. `info` is either a string of lines or an
 * array of lines. `options` are strings or `{value, label}` / `{text}` objects.
 * A confirm step with no options is answered with yes/no.
 */
data class CreateStep(
    val kind: String,
    val label: String,
    val info: List<String>,
    /** Raw ANSI for `info`, split the same way. Older servers omit it. */
    val infoAnsi: List<String>?,
    val options: List<CreateOption>,
    val error: String?,
    val email: String?,
) {
    val normalizedKind: String get() = kind.trim().lowercase()
    val isPassword: Boolean get() = normalizedKind == "password"
    val isText: Boolean get() = normalizedKind == "text"
    val isConfirm: Boolean get() = normalizedKind == "confirm"

    /** Radios for this step. Confirm synthesizes yes/no when the server sends none. */
    val choices: List<CreateOption>
        get() = if (options.isEmpty() && isConfirm) {
            listOf(CreateOption("yes", "yes"), CreateOption("no", "no"))
        } else {
            options
        }

    /** Changes when the question changes. An `error` update does not. */
    val signature: String
        get() = listOf(normalizedKind, label, options.joinToString("\u001e") { it.value })
            .joinToString("\u001e")

    /** Dialog title. The address on the step wins; the form's address is the fallback. */
    fun passwordPrompt(fallbackEmail: String): String {
        val fromStep = email?.trim().orEmpty()
        val address = fromStep.ifEmpty { fallbackEmail.trim() }
        return "Please enter the password sent to $address"
    }

    companion object {
        fun parse(element: JsonElement?): CreateStep? {
            val obj = element as? JsonObject ?: return null
            val kind = JsonFields.string(obj, "kind") ?: ""
            if (kind.isBlank()) return null
            return CreateStep(
                kind = kind,
                label = JsonFields.string(obj, "label") ?: "",
                info = decodeInfo(obj["info"]),
                infoAnsi = JsonFields.stringList(obj["infoAnsi"]),
                options = decodeOptions(obj["options"]),
                error = JsonFields.string(obj, "error"),
                email = JsonFields.string(obj, "email"),
            )
        }

        private fun decodeInfo(element: JsonElement?): List<String> {
            JsonFields.stringList(element)?.let { return it }
            val p = element as? JsonPrimitive ?: return emptyList()
            return if (p.isString) splitLines(p.content) else emptyList()
        }

        /** Any option that fails to decode drops the whole list, like `[CreateOption]` in Swift. */
        private fun decodeOptions(element: JsonElement?): List<CreateOption> {
            val array = element as? JsonArray ?: return emptyList()
            val out = ArrayList<CreateOption>(array.size)
            for (item in array) {
                out.add(CreateOption.parse(item) ?: return emptyList())
            }
            return out
        }

        /** Splits on LF or CRLF (or a lone CR) and drops a trailing empty piece. */
        internal fun splitLines(text: String): List<String> {
            val lines = ArrayList<String>()
            val current = StringBuilder()
            var i = 0
            while (i < text.length) {
                val c = text[i]
                if (c == '\r' || c == '\n') {
                    i += if (c == '\r' && i + 1 < text.length && text[i + 1] == '\n') 2 else 1
                    lines.add(current.toString())
                    current.setLength(0)
                    continue
                }
                current.append(c)
                i++
            }
            lines.add(current.toString())
            if (lines.lastOrNull()?.isEmpty() == true) lines.removeAt(lines.lastIndex)
            return lines
        }
    }
}

data class CreateOption(
    val value: String,
    val label: String,
) {
    companion object {
        fun parse(element: JsonElement): CreateOption? {
            if (element is JsonPrimitive) {
                return if (element.isString) CreateOption(element.content, element.content) else null
            }
            val obj = element as? JsonObject ?: return null
            val value = JsonFields.string(obj, "value")
            val label = JsonFields.string(obj, "label")
            val text = JsonFields.string(obj, "text")
            val resolvedValue = value ?: text ?: label ?: ""
            val resolvedLabel = label ?: text ?: value ?: ""
            if (resolvedValue.isEmpty() && resolvedLabel.isEmpty()) return null
            val finalValue = resolvedValue.ifEmpty { resolvedLabel }
            return CreateOption(finalValue, resolvedLabel.ifEmpty { finalValue })
        }
    }
}

/** Live stream events. Comment lines carry only the menu flag, never game text. */
sealed interface SseEvent {
    /** The stream answered 200 and its body is open (iOS PR #216 poll cadence). */
    data object Opened : SseEvent
    data class Line(val line: LineDto) : SseEvent
    data class MenuFlags(val menu: Boolean?, val state: String?) : SseEvent

    /**
     * imserver PR #203: `event: disconnected` (or a `data:` object with
     * `connected:false` and no `seq`) flushed before a dead session's stream
     * closes. [message] is the optional server sentence for the banner.
     */
    data class Disconnected(val disconnectedAt: Long?, val message: String?) : SseEvent
}

/** Maximum characters bound to one device, matching the iOS client. */
const val DEVICE_CHARACTER_LIMIT = 6
const val DEVICE_LIMIT_ERROR = "device limit"
const val DEVICE_FULL_MESSAGE = "This device already has 6 characters."

object ServerErrors {
    fun isDeviceLimit(message: String): Boolean =
        message.trim().equals(DEVICE_LIMIT_ERROR, ignoreCase = true)

    fun isDeviceLimit(json: Json, text: String): Boolean {
        val obj = JsonFields.parseObject(json, text) ?: return false
        val error = JsonFields.string(obj, "error") ?: return false
        return isDeviceLimit(error)
    }

    /** `{"error": "..."}` from a body, or null. */
    fun errorField(json: Json, text: String): String? =
        JsonFields.parseObject(json, text)?.let { JsonFields.string(it, "error") }

    /** The `message` beside `error`, when the server sent one. */
    fun messageField(json: Json, text: String): String? =
        JsonFields.parseObject(json, text)?.let { JsonFields.string(it, "message") }
            ?.trim()?.takeIf { it.isNotEmpty() }

    /**
     * `403 {"error":"wizlocked","message":…}` (imserver PR #203): the server's
     * sentence with ANSI and CR removed, or null for any other body. Never an outage.
     */
    fun wizlockMessage(json: Json, text: String): String? {
        val obj = JsonFields.parseObject(json, text) ?: return null
        val error = JsonFields.string(obj, "error")?.trim().orEmpty()
        if (!error.equals("wizlocked", ignoreCase = true)) return null
        val message = JsonFields.string(obj, "message")?.let { bannerText(it) }
        return message ?: "The game is wizlocked."
    }

    /** Banner copy from a server sentence: ANSI and CR off, trimmed; null when empty. */
    fun bannerText(raw: String?): String? {
        if (raw == null) return null
        val plain = net.nilgiri.imclient.ui.terminal.Ansi.strip(raw.replace("\r\n", "\n").replace("\r", "")).trim()
        return plain.ifEmpty { null }
    }

    private val missingCharacterPhrases = listOf(
        "does not exist",
        "doesn't exist",
        "doesnt exist",
        "no such",
        "unknown character",
        "unknown player",
        "unknown name",
        "no character",
        "no player",
        "character not found",
        "player not found",
        "name not found",
        "not exist",
        "did i get that right",
    )

    /** Login copy that means the name is not a character yet. */
    fun indicatesMissingCharacter(message: String): Boolean {
        val text = message.lowercase()
        return missingCharacterPhrases.any { text.contains(it) }
    }
}
