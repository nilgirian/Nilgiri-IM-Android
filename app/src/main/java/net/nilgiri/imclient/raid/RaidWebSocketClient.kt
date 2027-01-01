package net.nilgiri.imclient.raid

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.TimeUnit

/** Client ↔ Raid Service hop: OkHttp WebSocket, one JSON object per text frame. */
class RaidWebSocketClient(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(10, TimeUnit.SECONDS)
        .build(),
) {
    var onInbound: ((RaidInbound) -> Unit)? = null
    var onStatus: ((String) -> Unit)? = null
    var onClosed: ((String) -> Unit)? = null

    private var socket: WebSocket? = null
    private var authenticated = false
    private var closed = false

    fun connect(url: String, token: String, raidId: String? = null, playerId: String? = null) {
        disconnect(null)
        closed = false
        authenticated = false
        onStatus?.invoke("Connecting to $url…")
        val request = Request.Builder().url(url).build()
        socket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                onStatus?.invoke("Raid socket open. Authenticating…")
                sendAuth(token, raidId, playerId)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                handle(text)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(code, reason)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                fail("Raid socket closed.")
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                fail(t.message ?: "Raid socket failed.")
            }
        })
    }

    fun disconnect(reason: String?) {
        closed = true
        socket?.close(1000, reason)
        socket = null
        authenticated = false
        if (reason != null) onClosed?.invoke(reason)
    }

    fun sendMove(dx: Double, dz: Double, facing: Double?, x: Double? = null, z: Double? = null) {
        send(RaidWire.encode(RaidMoveMessage(dx = dx, dz = dz, facing = facing, x = x, z = z)))
    }

    fun sendTarget(entityId: String) {
        send(RaidWire.encode(RaidTargetMessage(entityId = entityId)))
    }

    fun sendAction(
        kind: String,
        targetId: String? = null,
        spell: String? = null,
        aoe: Boolean? = null,
        verb: String? = null,
        text: String? = null,
    ) {
        send(
            RaidWire.encode(
                RaidActionMessage(kind = kind, targetId = targetId, spell = spell, aoe = aoe, verb = verb, text = text),
            ),
        )
    }

    fun sendPing() {
        send(RaidWire.encode(RaidPingMessage(t = System.currentTimeMillis().toDouble())))
    }

    private fun sendAuth(token: String, raidId: String?, playerId: String?) {
        send(RaidWire.encode(RaidAuthMessage(token = token)), allowBeforeAuth = true)
        if (!raidId.isNullOrBlank() || !playerId.isNullOrBlank()) {
            send(
                RaidWire.encode(RaidJoinMessage(token = token, raidId = raidId, playerId = playerId)),
                allowBeforeAuth = true,
            )
        }
    }

    private fun send(text: String, allowBeforeAuth: Boolean = false) {
        val ws = socket ?: return
        if (!allowBeforeAuth && !authenticated) return
        if (!ws.send(text)) {
            fail("Send failed.")
        }
    }

    private fun handle(text: String) {
        try {
            val inbound = RaidWire.decodeInbound(text)
            if (inbound is RaidInbound.RaidInit) authenticated = true
            onInbound?.invoke(inbound)
        } catch (error: RaidProtocolException) {
            val message = error.message.orEmpty()
            if (message.startsWith("unknown type")) {
                onStatus?.invoke("Unknown raid frame ${message.removePrefix("unknown type ")}.")
            } else {
                onStatus?.invoke("Malformed raid frame.")
            }
        }
    }

    private fun fail(message: String) {
        if (closed) return
        closed = true
        onClosed?.invoke(message)
    }
}
