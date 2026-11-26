package net.nilgiri.imclient.data.local

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import java.nio.ByteBuffer
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Android counterpart of the iOS Keychain store (`SessionSecrets.swift`,
 * service `net.nilgiri.imclient`). Bearer tokens, session ids, and character
 * passwords never go into plain preferences.
 *
 * Each value is sealed with an AES-256/GCM key that lives in the
 * AndroidKeyStore (non-exportable, works on API 23+, so all of 26–35), and
 * the ciphertext is stored Base64-encoded in a private SharedPreferences file.
 * No `security-crypto` / `EncryptedSharedPreferences` dependency is needed.
 *
 * Accounts match iOS: `token.<slug>`, `sessionId.<slug>`, `password.<slug>`,
 * where the slug is the trimmed, lowercased character name.
 *
 * A value that cannot be decrypted (for example after the key was wiped or the
 * file was restored onto another device) is treated as absent and removed.
 */
class SessionSecrets(context: Context) {

    object Account {
        const val TOKEN = "token"
        const val SESSION_ID = "sessionId"
        const val PASSWORD = "password"
    }

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)

    @Volatile
    private var cachedKey: SecretKey? = null

    /** Stores [value] for [account]. Null or empty deletes it, like iOS `set(nil, ...)`. */
    @Synchronized
    fun set(value: String?, account: String) {
        if (value.isNullOrEmpty()) {
            prefs.edit().remove(account).apply()
            return
        }
        val sealed = try {
            seal(value)
        } catch (e: Exception) {
            Log.w(TAG, "Could not seal a secret; it was not stored.", e)
            prefs.edit().remove(account).apply()
            return
        }
        prefs.edit().putString(account, sealed).apply()
    }

    @Synchronized
    fun get(account: String): String? {
        val sealed = prefs.getString(account, null) ?: return null
        return try {
            open(sealed).takeIf { it.isNotEmpty() }
        } catch (e: Exception) {
            Log.w(TAG, "Dropping a secret that could not be opened.", e)
            prefs.edit().remove(account).apply()
            null
        }
    }

    fun token(character: String): String? = get(slot(Account.TOKEN, character))
    fun sessionId(character: String): String? = get(slot(Account.SESSION_ID, character))
    fun password(character: String): String? = get(slot(Account.PASSWORD, character))

    fun setToken(character: String, value: String?) = set(value, slot(Account.TOKEN, character))
    fun setSessionId(character: String, value: String?) = set(value, slot(Account.SESSION_ID, character))
    fun setPassword(character: String, value: String?) = set(value, slot(Account.PASSWORD, character))

    // ---- AES/GCM with an AndroidKeyStore key -------------------------------

    /** `[ivLength:1][iv][ciphertext+tag]`, Base64 without wrapping. */
    private fun seal(plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val iv = cipher.iv
        val encrypted = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        val out = ByteBuffer.allocate(1 + iv.size + encrypted.size)
            .put(iv.size.toByte())
            .put(iv)
            .put(encrypted)
            .array()
        return Base64.encodeToString(out, Base64.NO_WRAP)
    }

    private fun open(sealed: String): String {
        val bytes = Base64.decode(sealed, Base64.NO_WRAP)
        val ivLength = bytes[0].toInt() and 0xFF
        require(ivLength in 12..16 && bytes.size > 1 + ivLength) { "Malformed secret" }
        val iv = bytes.copyOfRange(1, 1 + ivLength)
        val encrypted = bytes.copyOfRange(1 + ivLength, bytes.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(GCM_TAG_BITS, iv))
        return String(cipher.doFinal(encrypted), Charsets.UTF_8)
    }

    private fun key(): SecretKey {
        cachedKey?.let { return it }
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        val key = existing ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            .apply {
                init(
                    KeyGenParameterSpec.Builder(
                        KEY_ALIAS,
                        KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                    )
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .setKeySize(256)
                        .build(),
                )
            }
            .generateKey()
        cachedKey = key
        return key
    }

    companion object {
        /** iOS Keychain service / bundle id. Also this app's applicationId. */
        const val SERVICE = "net.nilgiri.imclient"

        private const val TAG = "SessionSecrets"
        private const val PREFS_FILE = "net.nilgiri.imclient.secrets"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "net.nilgiri.imclient.session"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128

        /** Account name for one character. The character key is the lowercased name. */
        fun slot(kind: String, character: String): String {
            val slug = character.trim().lowercase()
            return "$kind.$slug"
        }
    }
}
