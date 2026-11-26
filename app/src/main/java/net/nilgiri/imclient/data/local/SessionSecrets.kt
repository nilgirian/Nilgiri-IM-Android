package net.nilgiri.imclient.data.local

/**
 * Placeholder for the iOS Keychain store (`SessionSecrets`, service
 * `net.nilgiri.imclient`). Each character has three accounts:
 * `token.<slug>`, `sessionId.<slug>`, and `password.<slug>`.
 *
 * Do not put bearer tokens, session ids, or passwords in plain DataStore or
 * SharedPreferences. A later PR should keep them in the Android Keystore
 * (for example EncryptedSharedPreferences). DataStore Preferences is for
 * non-secret state: roster names, last seq, HMV, keyboard switches.
 */
object SessionSecrets {
    const val SERVICE = "net.nilgiri.imclient"

    object Account {
        const val TOKEN = "token"
        const val SESSION_ID = "sessionId"
        const val PASSWORD = "password"
    }

    fun slot(kind: String, character: String): String {
        val slug = character.trim().lowercase()
        return "$kind.$slug"
    }
}
