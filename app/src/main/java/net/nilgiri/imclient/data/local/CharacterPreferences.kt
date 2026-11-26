package net.nilgiri.imclient.data.local

import android.content.Context
import android.content.SharedPreferences

/**
 * The left-card switches for one character. Port of iOS
 * `KeyboardHidePreferences` plus `MatrixMode`: a missing key is the
 * fresh-install default, never another character's value.
 */
data class PlaySettings(
    /** Send, or turning the window, drops the keyboard in portrait. */
    val hideKeyboardPortrait: Boolean = false,
    /** Same in landscape. Phones default on, tablets (the Tab M8) off, as on iOS. */
    val hideKeyboardLandscape: Boolean = false,
    /** The glyph on each play-screen hot button and compass letter is hidden; the plate stays. */
    val hideHotButtonLabels: Boolean = false,
    /** Grey placeholder of the last command; Send on an empty field repeats it (PR #181). */
    val keepLastCommand: Boolean = false,
    /** "Double tap to edit" under Actions. Missing key leaves it showing. */
    val showActionHelp: Boolean = true,
    /** Green display palette. Strings are never changed. */
    val matrixMode: Boolean = false,
) {
    fun hidesKeyboard(portrait: Boolean): Boolean =
        if (portrait) hideKeyboardPortrait else hideKeyboardLandscape
}

/** One left-card switch and its iOS key (scoped with `.<lowercased name>`). */
enum class PlaySwitch(val base: String) {
    HideKeyboardPortrait("im.hideKeyboardPortrait"),
    HideKeyboardLandscape("im.hideKeyboardLandscape"),
    HideHotButtonLabels("im.hideHotButtonLabels"),
    KeepLastCommand("im.keepLastCommand"),
    ShowActionHelp("im.showActionHelp"),
    MatrixMode("im.matrixMode"),
}

/**
 * Per-character play switches, like iOS `CharacterPreferenceScope` keys
 * (`<base>.<lowercased name>`, `.unset` before anyone is on screen). Only a
 * switch the player moved is written, so an untouched one keeps following
 * the device default.
 */
class CharacterPreferences(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)

    fun load(character: String?, phone: Boolean): PlaySettings {
        fun read(switch: PlaySwitch, fallback: Boolean): Boolean {
            val key = SessionStore.scoped(switch.base, character)
            return if (prefs.contains(key)) prefs.getBoolean(key, fallback) else fallback
        }
        return PlaySettings(
            hideKeyboardPortrait = read(PlaySwitch.HideKeyboardPortrait, false),
            hideKeyboardLandscape = read(PlaySwitch.HideKeyboardLandscape, phone),
            hideHotButtonLabels = read(PlaySwitch.HideHotButtonLabels, false),
            keepLastCommand = read(PlaySwitch.KeepLastCommand, false),
            showActionHelp = read(PlaySwitch.ShowActionHelp, true),
            matrixMode = read(PlaySwitch.MatrixMode, false),
        )
    }

    /** A switch the player moved. Returns the updated settings. */
    fun set(character: String?, settings: PlaySettings, switch: PlaySwitch, value: Boolean): PlaySettings {
        prefs.edit().putBoolean(SessionStore.scoped(switch.base, character), value).apply()
        return when (switch) {
            PlaySwitch.HideKeyboardPortrait -> settings.copy(hideKeyboardPortrait = value)
            PlaySwitch.HideKeyboardLandscape -> settings.copy(hideKeyboardLandscape = value)
            PlaySwitch.HideHotButtonLabels -> settings.copy(hideHotButtonLabels = value)
            PlaySwitch.KeepLastCommand -> settings.copy(keepLastCommand = value)
            PlaySwitch.ShowActionHelp -> settings.copy(showActionHelp = value)
            PlaySwitch.MatrixMode -> settings.copy(matrixMode = value)
        }
    }

    private companion object {
        const val PREFS_FILE = "net.nilgiri.imclient.preferences"
    }
}
