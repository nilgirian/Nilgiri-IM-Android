package net.nilgiri.imclient.raid

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import net.nilgiri.imclient.data.network.ImServer
import net.nilgiri.imclient.ui.terminal.Ansi
import java.net.URI

/**
 * One `NILGIRI-RAID` transcript line from Neo-Nilgiri. The JSON after the
 * prefix is `type: raid_handoff` with the Raid Service URL and join token.
 */
data class RaidHandoffPayload(
    val raidId: String,
    val roomId: Int,
    val wsUrl: String,
    val joinToken: String,
    val playerId: String? = null,
) {
    /** Dedup key so a replayed SSE / since line cannot launch twice. */
    val launchKey: String get() = "$raidId\u0000$joinToken"

    companion object {
        const val PREFIX = "NILGIRI-RAID "
        const val TYPE = "raid_handoff"

        /**
         * Recognizes a line that starts with `NILGIRI-RAID ` after ANSI
         * stripping and trimming. Also accepts a `kind` of `raid` / `RAID`
         * when the body is the same JSON object. Returns null for any other
         * line, a non-handoff type, or a payload missing required fields.
         */
        fun parse(line: String, kind: String? = null): RaidHandoffPayload? {
            val plain = Ansi.strip(line).trim()
            val jsonText = jsonBody(plain, kind) ?: return null
            val obj = try {
                RaidWire.json.parseToJsonElement(jsonText) as? JsonObject
            } catch (_: Exception) {
                null
            } ?: return null
            val type = stringField(obj, "type") ?: return null
            if (type != TYPE) return null
            val raidId = stringField(obj, "raid_id")?.trim().orEmpty()
            val wsUrl = stringField(obj, "ws_url")?.trim().orEmpty()
            val joinToken = stringField(obj, "join_token")?.trim().orEmpty()
            if (raidId.isEmpty() || wsUrl.isEmpty() || joinToken.isEmpty()) return null
            val roomId = intField(obj, "room_id") ?: intField(obj, "room") ?: return null
            val playerId = stringField(obj, "player_id")?.trim()?.takeIf { it.isNotEmpty() }
            return RaidHandoffPayload(
                raidId = raidId,
                roomId = roomId,
                wsUrl = wsUrl,
                joinToken = joinToken,
                playerId = playerId,
            )
        }

        /** True when this transcript row is a raid handoff and must stay hidden. */
        fun isHandoffLine(line: String, kind: String? = null): Boolean {
            val plain = Ansi.strip(line).trim()
            if (plain.startsWith(PREFIX)) return true
            return kind.equals("raid", ignoreCase = true) && parse(line, kind) != null
        }

        /**
         * If [wsUrl] points at localhost and the IM client is talking to a
         * remote host, swap in that host and keep the raid port and path.
         * An explicit remote `ws_url` is returned unchanged.
         */
        fun resolveWsUrl(wsUrl: String, connectedHost: String = connectedImHost()): String {
            val trimmed = wsUrl.trim()
            if (trimmed.isEmpty()) return trimmed
            val uri = try {
                URI(trimmed)
            } catch (_: Exception) {
                return trimmed
            }
            val raidHost = uri.host ?: return trimmed
            if (!isLoopback(raidHost)) return trimmed
            val imHost = connectedHost.trim().substringBefore('%').trim('[', ']')
            if (imHost.isEmpty() || isLoopback(imHost)) return trimmed
            val scheme = uri.scheme?.takeIf { it.isNotEmpty() } ?: "ws"
            val port = if (uri.port > 0) uri.port else 4101
            val path = uri.rawPath.orEmpty()
            val query = uri.rawQuery?.let { "?$it" }.orEmpty()
            val fragment = uri.rawFragment?.let { "#$it" }.orEmpty()
            val hostPart = if (imHost.contains(':')) "[$imHost]" else imHost
            return "$scheme://$hostPart:$port$path$query$fragment"
        }

        fun connectedImHost(): String =
            try {
                URI(ImServer.BASE_URL).host ?: "nilgiri.net"
            } catch (_: Exception) {
                "nilgiri.net"
            }

        private fun jsonBody(plain: String, kind: String?): String? {
            if (plain.startsWith(PREFIX)) {
                return plain.substring(PREFIX.length).trim().takeIf { it.isNotEmpty() }
            }
            if (kind.equals("raid", ignoreCase = true) && plain.startsWith("{")) return plain
            return null
        }

        private fun stringField(obj: JsonObject, key: String): String? {
            val p = obj[key] as? JsonPrimitive ?: return null
            return if (p.isString) p.content else p.content.takeIf { !p.isString && p.content.isNotEmpty() }
        }

        private fun intField(obj: JsonObject, key: String): Int? {
            val p = obj[key] as? JsonPrimitive ?: return null
            p.intOrNull?.let { return it }
            return p.content.trim().toIntOrNull()
        }

        private fun isLoopback(host: String): Boolean {
            val folded = host.trim().lowercase().trim('[', ']')
            return folded == "localhost" ||
                folded == "127.0.0.1" ||
                folded == "::1" ||
                folded == "0:0:0:0:0:0:0:1"
        }
    }
}

/** Pending auto-launch of [RaidActivity] after a live handoff. */
data class RaidLaunchRequest(
    val wsUrl: String,
    val raidId: String,
    val joinToken: String,
    val roomId: Int,
    val playerName: String,
    val playerId: String? = null,
)
