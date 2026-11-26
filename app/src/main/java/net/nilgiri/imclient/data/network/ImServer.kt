package net.nilgiri.imclient.data.network

/**
 * Public IM host and HTTP/SSE contract, taken from `IMSession.swift` on
 * `nilgirian/Nilgiri-IM-Client` `main`.
 *
 * The app does not speak telnet to the MUD. It talks HTTPS to this host,
 * which keeps the game session alive and (on iOS) sends APNs pushes.
 */
object ImServer {
    const val BASE_URL = "https://nilgiri.net/im"

    /** iOS bundle id / Keychain service, and this app's applicationId. */
    const val APPLICATION_ID = "net.nilgiri.imclient"

    const val HEADER_AUTHORIZATION = "Authorization"
    const val HEADER_CONTENT_TYPE = "Content-Type"
    const val CONTENT_TYPE_JSON = "application/json"
    const val BEARER_PREFIX = "Bearer "

    /** SSE `data: ` lines carry a [net.nilgiri.imclient.data.model.LineDto]. */
    const val SSE_DATA_PREFIX = "data: "

    /** SSE comment `: {"menu":true|false}` or `{"state":"menu"|"playing"}`. */
    const val SSE_COMMENT_PREFIX = ":"

    fun bearer(token: String): String = "$BEARER_PREFIX$token"

    fun url(path: String): String = BASE_URL.trimEnd('/') + path

    /**
     * Session-scoped path under `/v1/sessions/{id}{suffix}`.
     * [sessionId] is percent-encoded with unreserved characters kept
     * (alphanumerics plus `-._~`), matching the iOS client.
     */
    fun sessionUrl(sessionId: String, suffix: String): String {
        val escaped = sessionId.encodeUnreserved()
        return url("/v1/sessions/$escaped$suffix")
    }

    object Paths {
        const val LOGIN = "/v1/login"
        const val CREATE = "/v1/create"

        fun createAnswer(cid: String): String = "/v1/create/${cid.encodeUnreserved()}/answer"

        fun createDelete(cid: String): String = "/v1/create/${cid.encodeUnreserved()}"

        fun since(seq: Long): String = "/since/$seq"
        const val STREAM = "/stream"
        const val INPUT = "/input"
        const val PASSWORD = "/password"
        const val PARK = "/park"
        const val DEVICE = "/device"
        const val CLOSE = "/close"
        const val BADGE_RESET = "/badge/reset"
        const val ACTIVE = "/active"
        const val CHARACTERS = "/characters"
    }
}

internal fun String.encodeUnreserved(): String {
    val bytes = this.toByteArray(Charsets.UTF_8)
    val out = StringBuilder(bytes.size)
    for (b in bytes) {
        val c = (b.toInt() and 0xFF).toChar()
        if (c.isLetterOrDigit() || c == '-' || c == '.' || c == '_' || c == '~') {
            out.append(c)
        } else {
            out.append("%%%02X".format(b.toInt() and 0xFF))
        }
    }
    return out.toString()
}
