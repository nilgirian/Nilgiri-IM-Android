package net.nilgiri.imclient.data.local

import android.content.Context
import android.content.SharedPreferences
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * Non-secret state that iOS keeps in `UserDefaults`: the last name typed, the
 * active character, the per-character since cursor, the open creation id,
 * and the disconnect-separator markers. Keys match `IMSession.StoreKey`.
 *
 * Per-character keys are `<base>.<lowercased name>`, like iOS `scopedKey`.
 */
class SessionStore(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)

    var name: String
        get() = prefs.getString(Key.NAME, null).orEmpty()
        set(value) = prefs.edit().putString(Key.NAME, value).apply()

    /** The character on screen. Null when nobody is logged in on this device. */
    var character: String?
        get() = prefs.getString(Key.CHARACTER, null)?.takeIf { it.isNotBlank() }
        set(value) = edit(Key.CHARACTER, value)

    /** Active character selection, like iOS `im.activeCharacter`. */
    var activeCharacter: String?
        get() = prefs.getString(Key.ACTIVE, null)?.takeIf { it.isNotBlank() }
        set(value) = edit(Key.ACTIVE, value)

    /** Open creation draft, so a killed app can resume or DELETE it on the next launch. */
    var createCid: String?
        get() = prefs.getString(Key.CREATE_CID, null)?.takeIf { it.isNotBlank() }
        set(value) = edit(Key.CREATE_CID, value)

    /** Serialized wizard snapshot so backgrounding or a relaunch can resume creation (iOS PR #227, Android #17). */
    var createSnapshot: String?
        get() = prefs.getString(Key.CREATE_SNAPSHOT, null)?.takeIf { it.isNotBlank() }
        set(value) = edit(Key.CREATE_SNAPSHOT, value)

    /**
     * Characters this device still holds a bearer for (iOS `im.roster`), on-screen
     * name first. Null when the key was never written (a pre-roster install).
     */
    var rosterNames: List<String>?
        get() {
            val raw = prefs.getString(Key.ROSTER, null) ?: return null
            val array = runCatching { Json.parseToJsonElement(raw) as? JsonArray }.getOrNull() ?: return emptyList()
            return array.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        }
        set(value) {
            if (value == null) {
                prefs.edit().remove(Key.ROSTER).apply()
            } else {
                prefs.edit().putString(Key.ROSTER, JsonArray(value.map { JsonPrimitive(it) }).toString()).apply()
            }
        }

    /** Canonical spellings learned from the game, keyed by lowercased name (iOS `im.displayNames`). */
    var displayNames: Map<String, String>
        get() {
            val raw = prefs.getString(Key.DISPLAY_NAMES, null) ?: return emptyMap()
            val obj = runCatching { Json.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return emptyMap()
            return obj.mapNotNull { (key, value) ->
                runCatching { value.jsonPrimitive.contentOrNull }.getOrNull()?.let { key to it }
            }.toMap()
        }
        set(value) {
            if (value.isEmpty()) {
                prefs.edit().remove(Key.DISPLAY_NAMES).apply()
            } else {
                val obj = JsonObject(value.mapValues { JsonPrimitive(it.value) })
                prefs.edit().putString(Key.DISPLAY_NAMES, obj.toString()).apply()
            }
        }

    fun lastSeq(character: String?): Long =
        prefs.getString(scoped(Key.LAST_SEQ, character), null)?.toLongOrNull() ?: 0L

    fun setLastSeq(character: String?, seq: Long) =
        prefs.edit().putString(scoped(Key.LAST_SEQ, character), seq.toString()).apply()

    // ---- Header vitals (per character) --------------------------------------

    /** `hp,mana,moves[,condition]` saved for [character], as iOS `im.hmv`. */
    fun hmv(character: String?): String? = prefs.getString(scoped(Key.HMV, character), null)

    /** Who [hmv] belongs to, as iOS `im.hmvName`. */
    fun hmvName(character: String?): String? = prefs.getString(scoped(Key.HMV_NAME, character), null)

    fun setHmv(character: String?, stored: String, owner: String) =
        prefs.edit()
            .putString(scoped(Key.HMV, character), stored)
            .putString(scoped(Key.HMV_NAME, character), owner)
            .apply()

    fun clearHmv(character: String?) =
        prefs.edit().remove(scoped(Key.HMV, character)).remove(scoped(Key.HMV_NAME, character)).apply()

    // ---- Disconnect separator markers (per character) ----------------------

    fun disconnectAtMs(character: String?): Long? =
        prefs.getString(scoped(Key.DISCONNECT_AT, character), null)?.toLongOrNull()

    fun disconnectSeq(character: String?): Long =
        prefs.getString(scoped(Key.DISCONNECT_SEQ, character), null)?.toLongOrNull() ?: 0L

    fun disconnectName(character: String?): String =
        prefs.getString(scoped(Key.DISCONNECT_NAME, character), null).orEmpty()

    fun disconnectServerMs(character: String?): Long? =
        prefs.getString(scoped(Key.DISCONNECT_SERVER_MS, character), null)?.toLongOrNull()?.takeIf { it > 0 }

    fun shownDisconnectMs(character: String?): Long? =
        prefs.getString(scoped(Key.SHOWN_DISCONNECT_MS, character), null)?.toLongOrNull()?.takeIf { it > 0 }

    fun hasDisconnectMarker(character: String?): Boolean =
        prefs.contains(scoped(Key.DISCONNECT_AT, character))

    fun setDisconnectMarker(character: String?, atMs: Long, seq: Long, name: String, serverMs: Long?) {
        val e = prefs.edit()
            .putString(scoped(Key.DISCONNECT_AT, character), atMs.toString())
            .putString(scoped(Key.DISCONNECT_SEQ, character), seq.toString())
            .putString(scoped(Key.DISCONNECT_NAME, character), name)
        if (serverMs != null) {
            e.putString(scoped(Key.DISCONNECT_SERVER_MS, character), serverMs.toString())
        } else {
            e.remove(scoped(Key.DISCONNECT_SERVER_MS, character))
        }
        e.apply()
    }

    fun setDisconnectServerMs(character: String?, ms: Long) =
        prefs.edit().putString(scoped(Key.DISCONNECT_SERVER_MS, character), ms.toString()).apply()

    fun setShownDisconnectMs(character: String?, ms: Long) =
        prefs.edit().putString(scoped(Key.SHOWN_DISCONNECT_MS, character), ms.toString()).apply()

    fun clearDisconnectMarker(character: String?) {
        prefs.edit()
            .remove(scoped(Key.DISCONNECT_AT, character))
            .remove(scoped(Key.DISCONNECT_SEQ, character))
            .remove(scoped(Key.DISCONNECT_NAME, character))
            .remove(scoped(Key.DISCONNECT_SERVER_MS, character))
            .apply()
    }

    fun clearShownDisconnect(character: String?) =
        prefs.edit().remove(scoped(Key.SHOWN_DISCONNECT_MS, character)).apply()

    private fun edit(key: String, value: String?) {
        if (value.isNullOrBlank()) {
            prefs.edit().remove(key).apply()
        } else {
            prefs.edit().putString(key, value).apply()
        }
    }

    private object Key {
        const val NAME = "im.name"
        const val CHARACTER = "im.character"
        const val ACTIVE = "im.activeCharacter"
        const val LAST_SEQ = "im.lastSeq"
        const val DISCONNECT_AT = "im.disconnectAt"
        const val DISCONNECT_SEQ = "im.disconnectSeq"
        const val DISCONNECT_NAME = "im.disconnectName"
        const val DISCONNECT_SERVER_MS = "im.disconnectServerMs"
        const val SHOWN_DISCONNECT_MS = "im.shownDisconnectMs"
        const val CREATE_CID = "createCID"
        const val CREATE_SNAPSHOT = "createSnapshot"
        const val HMV = "im.hmv"
        const val ROSTER = "im.roster"
        const val DISPLAY_NAMES = "im.displayNames"
        const val HMV_NAME = "im.hmvName"
    }

    companion object {
        private const val PREFS_FILE = "net.nilgiri.imclient.session"

        /** iOS `scopedKey`: `<base>.<lowercased name>`, or `<base>.unset`. */
        fun scoped(base: String, character: String?): String {
            val name = character?.trim()?.lowercase().orEmpty()
            return if (name.isEmpty()) "$base.unset" else "$base.$name"
        }
    }
}
