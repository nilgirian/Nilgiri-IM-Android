package net.nilgiri.imclient.data.network

import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources
import java.util.concurrent.TimeUnit

/**
 * HTTP + SSE skeleton for the IM server contract documented in the README
 * and in [ImServer]. Method bodies are intentionally thin: feature PRs will
 * wire login, create, catch-up, park, and the live stream.
 */
class ImClient(
    private val http: OkHttpClient = defaultClient(),
    val json: Json = defaultJson(),
) {
    private val jsonMedia = ImServer.CONTENT_TYPE_JSON.toMediaType()

    fun loginRequest(body: String): Request =
        post(ImServer.url(ImServer.Paths.LOGIN), body, bearer = null)

    fun createRequest(body: String): Request =
        post(ImServer.url(ImServer.Paths.CREATE), body, bearer = null)

    fun createAnswerRequest(cid: String, body: String): Request =
        post(ImServer.url(ImServer.Paths.createAnswer(cid)), body, bearer = null)

    fun deleteCreationRequest(cid: String): Request =
        Request.Builder()
            .url(ImServer.url(ImServer.Paths.createDelete(cid)))
            .delete()
            .build()

    fun sinceRequest(sessionId: String, token: String, seq: Long): Request =
        get(ImServer.sessionUrl(sessionId, ImServer.Paths.since(seq)), token)

    fun streamRequest(sessionId: String, token: String): Request =
        get(ImServer.sessionUrl(sessionId, ImServer.Paths.STREAM), token)

    fun inputRequest(sessionId: String, token: String, body: String): Request =
        post(ImServer.sessionUrl(sessionId, ImServer.Paths.INPUT), body, token)

    fun passwordRequest(sessionId: String, token: String, body: String): Request =
        post(ImServer.sessionUrl(sessionId, ImServer.Paths.PASSWORD), body, token)

    fun parkRequest(sessionId: String, token: String, body: String): Request =
        post(ImServer.sessionUrl(sessionId, ImServer.Paths.PARK), body, token)

    fun deviceRequest(sessionId: String, token: String, body: String): Request =
        post(ImServer.sessionUrl(sessionId, ImServer.Paths.DEVICE), body, token)

    fun closeRequest(sessionId: String, token: String): Request =
        post(ImServer.sessionUrl(sessionId, ImServer.Paths.CLOSE), "{}", token)

    fun badgeResetRequest(sessionId: String, token: String): Request =
        post(ImServer.sessionUrl(sessionId, ImServer.Paths.BADGE_RESET), "{}", token)

    fun activeRequest(sessionId: String, token: String): Request =
        post(ImServer.sessionUrl(sessionId, ImServer.Paths.ACTIVE), "{}", token)

    fun charactersRequest(sessionId: String, token: String): Request =
        get(ImServer.sessionUrl(sessionId, ImServer.Paths.CHARACTERS), token)

    /**
     * Opens the live transcript stream (`GET /v1/sessions/{id}/stream`).
     * The listener should treat `data:` payloads as LineDto JSON and comment
     * lines (`: {...}`) as menu/state flags only — never as game text.
     */
    fun openStream(
        sessionId: String,
        token: String,
        listener: EventSourceListener,
    ): EventSource {
        val factory = EventSources.createFactory(http)
        return factory.newEventSource(streamRequest(sessionId, token), listener)
    }

    private fun get(url: String, bearer: String): Request =
        Request.Builder()
            .url(url)
            .get()
            .header(ImServer.HEADER_AUTHORIZATION, ImServer.bearer(bearer))
            .build()

    private fun post(url: String, body: String, bearer: String?): Request {
        val builder = Request.Builder()
            .url(url)
            .header(ImServer.HEADER_CONTENT_TYPE, ImServer.CONTENT_TYPE_JSON)
            .post(body.toRequestBody(jsonMedia))
        if (bearer != null) {
            builder.header(ImServer.HEADER_AUTHORIZATION, ImServer.bearer(bearer))
        }
        return builder.build()
    }

    companion object {
        fun defaultJson(): Json = Json {
            ignoreUnknownKeys = true
            isLenient = true
            explicitNulls = false
        }

        fun defaultClient(): OkHttpClient =
            OkHttpClient.Builder()
                .connectTimeout(30, TimeUnit.SECONDS)
                .readTimeout(0, TimeUnit.SECONDS) // SSE stays open
                .writeTimeout(30, TimeUnit.SECONDS)
                .pingInterval(30, TimeUnit.SECONDS)
                .build()
    }
}

class HttpFailure(val status: Int, override val message: String) : Exception(message)
