package net.nilgiri.imclient.data.local

import android.content.Context
import android.content.SharedPreferences

/**
 * Per-character play-screen switches, like iOS `KeyboardHidePreferences`
 * (`im.keepLastCommand.<lowercased name>`). Milestone 3 adds the rest of the
 * keyboard settings drawer on top of this.
 */
class CharacterPreferences(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)

    /** Grey placeholder of the last command; Return on an empty field sends it. Off by default. */
    fun keepLastCommand(character: String?): Boolean =
        prefs.getBoolean(SessionStore.scoped(KEEP_LAST_COMMAND, character), false)

    fun setKeepLastCommand(character: String?, value: Boolean) =
        prefs.edit().putBoolean(SessionStore.scoped(KEEP_LAST_COMMAND, character), value).apply()

    private companion object {
        const val PREFS_FILE = "net.nilgiri.imclient.preferences"
        const val KEEP_LAST_COMMAND = "im.keepLastCommand"
    }
}
