package net.nilgiri.imclient.data.model

import kotlinx.serialization.Serializable

/**
 * JSON models matching `NilgiriIM/Models.swift` in nilgirian/Nilgiri-IM-Client.
 * Field names are the server's camelCase keys. Optional fields are omitted by
 * older IM server builds and must stay nullable.
 */

@Serializable
data class LoginResponse(
    val token: String,
    val sessionId: String,
    val character: String,
    val lines: List<LineDto>? = null,
    /** True when this login reattached a session that was already open. */
    val resumed: Boolean? = null,
    /** False after a successful reattach; the server clears park on resume. */
    val parked: Boolean? = null,
    /** Epoch milliseconds when the server dropped the session. */
    val disconnectedAt: Long? = null,
    /** True while the character is sitting on the welcome menu. */
    val menu: Boolean? = null,
    /** `menu` or `playing`. The boolean `menu` wins when both are present. */
    val state: String? = null,
    /** Whether this session may receive pushes. Omitted by older servers. */
    val active: Boolean? = null,
    /** False when this call did not store a device token. The session still stands. */
    val deviceBound: Boolean? = null,
    /** Characters already on this device when `deviceBound` is true, else 0. */
    val deviceCount: Int? = null,
    /** Server cap. The iOS app also refuses a seventh character locally. */
    val deviceLimit: Int? = null,
)

/** `GET /v1/sessions/{id}/characters`. Bearers stay on the device. */
@Serializable
data class DeviceCharacterList(
    val limit: Int = 6,
    val count: Int = 0,
    val deviceBound: Boolean = false,
    val characters: List<DeviceCharacter> = emptyList(),
)

@Serializable
data class DeviceCharacter(
    val sessionId: String = "",
    val character: String = "",
    val active: Boolean = false,
)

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
    val localId: String? = null,
) {
    val isServerLine: Boolean get() = localId == null
    val isSeparator: Boolean get() = kind == KIND_SEPARATOR

    companion object {
        const val KIND_SEPARATOR = "separator"
    }
}

@Serializable
data class SinceResponse(
    val closed: Boolean,
    val lines: List<LineDto>,
    val disconnectedAt: Long? = null,
    /** True when a restarted server restored the session but it is not attached yet. */
    val resumed: Boolean? = null,
    val menu: Boolean? = null,
    val state: String? = null,
)

@Serializable
data class ErrorResponse(
    val error: String,
)

/** `POST /v1/sessions/{id}/password` success body. */
@Serializable
data class PasswordChangeResponse(
    val ok: Boolean? = null,
    val error: String? = null,
)

/**
 * Why the IM host could not serve an attempt.
 * `proxy` is the machine in front (unreachable, or Apache 502/503).
 * `server` is the MUD itself (`503` and `{"error":"mud_unavailable"}`).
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
}

data class HmvVitals(
    val hp: Int,
    val mana: Int,
    val moves: Int,
    /** Words inside the prompt after the counts, or null when only the three counts. */
    val condition: String? = null,
) {
    val label: String get() = "${hp}h ${mana}m ${moves}v"
}

/**
 * Long-exit listing parsed from game text, not a server JSON type.
 * Keys are move commands: north, south, east, west, up, down.
 */
data class RoomExitListing(
    val doors: Map<String, Door>,
) {
    enum class Door { Open, Closed, Dark }
}

data class CreateLogSection(
    val lines: List<String>,
    val ansiLines: List<String>? = null,
)

/**
 * One screen in `POST /v1/create`. `info` is either a string of lines or an
 * array of lines. `options` are strings or `{value, label}` objects.
 */
@Serializable
data class CreateStep(
    val kind: String = "",
    val label: String = "",
    val info: List<String> = emptyList(),
    val infoAnsi: List<String>? = null,
    val options: List<CreateOption> = emptyList(),
    val error: String? = null,
    val email: String? = null,
) {
    val normalizedKind: String get() = kind.trim().lowercase()
    val isPassword: Boolean get() = normalizedKind == "password"
    val isText: Boolean get() = normalizedKind == "text"
    val isConfirm: Boolean get() = normalizedKind == "confirm"

    val choices: List<CreateOption>
        get() = if (options.isEmpty() && isConfirm) {
            listOf(CreateOption(value = "yes", label = "yes"), CreateOption(value = "no", label = "no"))
        } else {
            options
        }
}

@Serializable
data class CreateOption(
    val value: String = "",
    val label: String = "",
    /** Some servers send a single `text` field instead of value/label. */
    val text: String? = null,
)

/** Maximum characters bound to one device, matching the iOS client. */
const val DEVICE_CHARACTER_LIMIT = 6
const val DEVICE_LIMIT_ERROR = "device limit"
const val DEVICE_FULL_MESSAGE = "This device already has 6 characters."
