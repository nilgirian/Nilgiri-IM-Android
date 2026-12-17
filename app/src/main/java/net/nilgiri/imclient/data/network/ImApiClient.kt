package net.nilgiri.imclient.data.network

import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.nilgiri.imclient.BuildConfig
import net.nilgiri.imclient.data.model.JsonFields
import net.nilgiri.imclient.data.model.LineDto
import net.nilgiri.imclient.data.model.ServerErrors
import net.nilgiri.imclient.data.model.SseEvent
import net.nilgiri.imclient.push.PushRegistration
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Status and raw body of one IM server response. */
data class HttpResult(val status: Int, val body: String) {
    val isSuccess: Boolean get() = status in 200..299
}

/**
 * A non-2xx answer to a session-scoped POST. [message] is the server's
 * `{"error": ...}` string, or `Request failed (<status>)`, as in iOS `post`.
 * Status 0 means there was no session to update.
 */
/** [message] is the JSON `error` (or a generic line); [serverMessage] is the JSON `message`, if any. */
class HttpFailure(
    val status: Int,
    override val message: String,
    val serverMessage: String? = null,
) : Exception(message)

/**
 * HTTPS client for the Nilgiri IM server. Mirrors the requests `IMSession.swift`
 * makes: login and character creation are unauthenticated; everything under
 * `/v1/sessions/{id}` carries `Authorization: Bearer <token>`.
 *
 * Transport failures surface as [IOException] so callers can map them with
 * [net.nilgiri.imclient.data.model.OutageKind] the way iOS maps `URLError`.
 */
class ImApiClient(
    baseClient: OkHttpClient = defaultClient(),
    val json: Json = defaultJson(),
) {
    private val jsonMedia = ImServer.CONTENT_TYPE_JSON.toMediaType()

    /** Ordinary requests: bounded read and overall call time. */
    private val http: OkHttpClient = baseClient.newBuilder()
        .readTimeout(60, TimeUnit.SECONDS)
        .callTimeout(90, TimeUnit.SECONDS)
        .build()

    /** The live stream stays open, so it has no read or call timeout. */
    private val streamHttp: OkHttpClient = baseClient.newBuilder()
        .readTimeout(0, TimeUnit.SECONDS)
        .callTimeout(0, TimeUnit.SECONDS)
        .build()

    // ---- Unauthenticated ---------------------------------------------------

    /** `POST /v1/login`. The caller builds the body (name, password, color, multi, active, since). */
    suspend fun login(body: JsonObject): HttpResult =
        execute(http, post(ImServer.url(ImServer.Paths.LOGIN), body, bearer = null))

    /** `POST /v1/create` with `{name, email, appVersion}` (appVersion: iOS PR #220). */
    suspend fun createStart(name: String, email: String): HttpResult {
        val body = buildJsonObject {
            put("name", name)
            put("email", email)
            put("appVersion", BuildConfig.VERSION_NAME)
            // Neo-Nilgiri PR #330: always name the platform so the MUD
            // connection and the version check read Android.
            put("platform", PushRegistration.PLATFORM)
        }
        return execute(http, post(ImServer.url(ImServer.Paths.CREATE), body, bearer = null))
    }

    /** `POST /v1/create/{cid}/answer` with `{value}`. */
    suspend fun createAnswer(cid: String, value: String): HttpResult {
        val body = buildJsonObject { put("value", value) }
        return execute(http, post(ImServer.url(ImServer.Paths.createAnswer(cid)), body, bearer = null))
    }

    /** `DELETE /v1/create/{cid}`. */
    suspend fun createDelete(cid: String): HttpResult {
        val request = Request.Builder()
            .url(ImServer.url(ImServer.Paths.createDelete(cid)))
            .delete()
            .build()
        return execute(http, request)
    }

    // ---- Session scoped ----------------------------------------------------

    /** `GET /v1/sessions/{id}/since/{seq}`. Status handling is the caller's. */
    suspend fun since(sessionId: String, token: String, seq: Long): HttpResult =
        execute(http, get(ImServer.sessionUrl(sessionId, ImServer.Paths.since(seq)), token))

    /** `GET /v1/sessions/{id}/characters`. Status handling is the caller's. */
    suspend fun characters(sessionId: String, token: String): HttpResult =
        execute(http, get(ImServer.sessionUrl(sessionId, ImServer.Paths.CHARACTERS), token))

    /** `GET /v1/sessions/{id}/prefs` (imserver PR #204). Status handling is the caller's. */
    suspend fun prefs(sessionId: String, token: String): HttpResult =
        execute(http, get(ImServer.sessionUrl(sessionId, ImServer.Paths.PREFS), token))

    /** `PUT /v1/sessions/{id}/prefs` with the whole document. Status handling is the caller's. */
    suspend fun putPrefs(sessionId: String, token: String, body: JsonObject): HttpResult =
        execute(http, put(ImServer.sessionUrl(sessionId, ImServer.Paths.PREFS), body, token))

    /**
     * `POST /v1/sessions/{id}{action}` with a JSON body. Returns the 2xx body.
     * Throws [HttpFailure] for any other status, [IOException] for transport.
     */
    suspend fun sessionPost(
        sessionId: String,
        token: String,
        action: String,
        body: JsonObject = JsonObject(emptyMap()),
    ): String {
        if (sessionId.isEmpty()) throw HttpFailure(0, "No session to update.")
        val result = execute(http, post(ImServer.sessionUrl(sessionId, action), body, token))
        if (!result.isSuccess) {
            val message = ServerErrors.errorField(json, result.body)
                ?: "Request failed (${result.status})"
            throw HttpFailure(result.status, message, ServerErrors.messageField(json, result.body))
        }
        return result.body
    }

    /**
     * `GET /v1/sessions/{id}/stream`, read line by line straight off the
     * response body. `okhttp-sse` is not used because its listener drops
     * comment lines, and this server sends the welcome-menu flag as comments:
     *
     * - `data: {LineDto}` is one transcript line.
     * - `: {"menu":true|false}` or `: {"state":"menu"|"playing"}` is the menu flag.
     *
     * The flow completes when the server closes the stream and fails with
     * [IOException] or [HttpFailure] when it drops or is refused.
     * Cancelling the collector cancels the HTTP call.
     */
    fun stream(sessionId: String, token: String): Flow<SseEvent> = callbackFlow {
        val request = Request.Builder()
            .url(ImServer.sessionUrl(sessionId, ImServer.Paths.STREAM))
            .get()
            .header(ImServer.HEADER_AUTHORIZATION, ImServer.bearer(token))
            .header("Accept", "text/event-stream")
            .header("Cache-Control", "no-cache")
            .build()
        val call = streamHttp.newCall(request)
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                close(e)
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { res ->
                    if (!res.isSuccessful) {
                        val text = try {
                            res.body?.string().orEmpty()
                        } catch (_: IOException) {
                            ""
                        }
                        val message = ServerErrors.errorField(json, text)
                            ?: "Request failed (${res.code})"
                        close(HttpFailure(res.code, message))
                        return
                    }
                    val source = res.body?.source()
                    if (source == null) {
                        close()
                        return
                    }
                    if (trySendBlocking(SseEvent.Opened).isClosed) return
                    try {
                        // `event:` names the next `data:` line; a blank line ends the event.
                        var eventName = ""
                        while (true) {
                            val line = source.readUtf8Line() ?: break
                            val trimmed = line.removeSuffix("\r")
                            if (trimmed.isEmpty()) {
                                eventName = ""
                                continue
                            }
                            if (trimmed.startsWith("event:", ignoreCase = true)) {
                                eventName = trimmed.substring(6).trim().lowercase()
                                continue
                            }
                            val event = SseLineParser.parse(json, trimmed, eventName)
                            if (trimmed.startsWith("data:")) eventName = ""
                            if (event == null) continue
                            if (trySendBlocking(event).isClosed) break
                        }
                        close()
                    } catch (e: IOException) {
                        close(e)
                    }
                }
            }
        })
        awaitClose { call.cancel() }
    }

    // ---- Plumbing ----------------------------------------------------------

    private fun get(url: String, bearer: String): Request =
        Request.Builder()
            .url(url)
            .get()
            .header(ImServer.HEADER_AUTHORIZATION, ImServer.bearer(bearer))
            .build()

    private fun post(url: String, body: JsonObject, bearer: String?): Request {
        val builder = Request.Builder()
            .url(url)
            .header(ImServer.HEADER_CONTENT_TYPE, ImServer.CONTENT_TYPE_JSON)
            .post(body.toString().toRequestBody(jsonMedia))
        if (bearer != null) {
            builder.header(ImServer.HEADER_AUTHORIZATION, ImServer.bearer(bearer))
        }
        return builder.build()
    }

    private fun put(url: String, body: JsonObject, bearer: String): Request =
        Request.Builder()
            .url(url)
            .header(ImServer.HEADER_CONTENT_TYPE, ImServer.CONTENT_TYPE_JSON)
            .header(ImServer.HEADER_AUTHORIZATION, ImServer.bearer(bearer))
            .put(body.toString().toRequestBody(jsonMedia))
            .build()

    private suspend fun execute(client: OkHttpClient, request: Request): HttpResult =
        suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    val result = try {
                        response.use { HttpResult(it.code, it.body?.string().orEmpty()) }
                    } catch (e: IOException) {
                        if (continuation.isActive) continuation.resumeWithException(e)
                        return
                    }
                    if (continuation.isActive) continuation.resume(result)
                }
            })
        }

    companion object {
        fun defaultJson(): Json = Json {
            ignoreUnknownKeys = true
            isLenient = true
            explicitNulls = false
            coerceInputValues = true
        }

        fun defaultClient(): OkHttpClient =
            OkHttpClient.Builder()
                .connectTimeout(30, TimeUnit.SECONDS)
                .writeTimeout(30, TimeUnit.SECONDS)
                .pingInterval(30, TimeUnit.SECONDS)
                .retryOnConnectionFailure(true)
                .build()
    }
}

/**
 * One line of the IM server's event stream. Matches `IMSession.stream()`:
 * `data:` payloads decode as a LineDto; `:` comments carry the menu flag only.
 * `event:`, `id:`, `retry:`, blank lines, and anything unparsable are ignored.
 */
object SseLineParser {
    fun parse(json: Json, raw: String, eventName: String = ""): SseEvent? {
        val line = raw.removeSuffix("\r")
        if (line.startsWith("data:")) {
            val payload = line.substring(5).removePrefix(" ")
            disconnected(json, payload, eventName)?.let { return it }
            val dto = LineDto.decode(json, payload) ?: return null
            return SseEvent.Line(dto)
        }
        if (line.startsWith(":")) {
            val payload = line.substring(1).trimStart(' ', '\t')
            val obj = JsonFields.parseObject(json, payload) ?: return null
            val menu = JsonFields.strictBool(obj, "menu")
            val state = JsonFields.string(obj, "state")
            if (menu == null && state.isNullOrEmpty()) return null
            return SseEvent.MenuFlags(menu, state)
        }
        return null
    }

    /**
     * `event: disconnected`, or an untagged `data:` object that says
     * `connected:false` and has no `seq` (a transcript line always has one).
     */
    private fun disconnected(json: Json, payload: String, eventName: String): SseEvent.Disconnected? {
        val obj = JsonFields.parseObject(json, payload)
        val tagged = eventName == "disconnected"
        if (!tagged) {
            if (obj == null || obj["seq"] != null) return null
            if (JsonFields.lenientBool(obj, "connected") != false) return null
        }
        return SseEvent.Disconnected(
            disconnectedAt = obj?.let { JsonFields.epochMillis(it, "disconnectedAt") }?.takeIf { it > 0 },
            message = obj?.let { JsonFields.string(it, "message") },
        )
    }
}
