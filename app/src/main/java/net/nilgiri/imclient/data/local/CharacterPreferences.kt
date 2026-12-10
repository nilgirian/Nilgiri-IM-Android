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
    /** QUICK REFERENCE chip on the log (iOS PR #217). Missing key leaves it showing. */
    val showQuickReference: Boolean = true,
    /** HMV prompts stay in new scrollback lines (iOS PR #215). Off by default. */
    val showHmvInScrollback: Boolean = false,
    /** Say only (iOS PR #213): Send is hidden; Return and Say both send as say. */
    val sayOnly: Boolean = false,
    /** Command-field autocorrect and suggestions (iOS PR #213, Android #4). Off by default. */
    val autocorrect: Boolean = false,
    /** Larger name, HMV counts and alarm in the status line (iOS PR #213, Android #10). */
    val largeStatusLine: Boolean = false,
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
    ShowQuickReference("im.showQuickReference"),
    ShowActionHelp("im.showActionHelp"),
    MatrixMode("im.matrixMode"),
    ShowHmvInScrollback("im.showHMVInScrollback"),
    SayOnly("im.sayOnly"),
    Autocorrect("im.autocorrect"),
    LargeStatusLine("im.largeStatusLine"),
    ;

    /** `/prefs` settings key (imserver PR #204): the local key without `im.`. */
    val wireKey: String get() = base.removePrefix("im.")

    companion object {
        fun fromWire(key: String): PlaySwitch? = entries.firstOrNull { it.wireKey == key }
    }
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

    /** One switch for [character]; a missing key is [fallback] and is not written. */
    fun isOn(character: String?, switch: PlaySwitch, fallback: Boolean = false): Boolean {
        val key = SessionStore.scoped(switch.base, character)
        return if (prefs.contains(key)) prefs.getBoolean(key, fallback) else fallback
    }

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
            showQuickReference = read(PlaySwitch.ShowQuickReference, true),
            showActionHelp = read(PlaySwitch.ShowActionHelp, true),
            matrixMode = read(PlaySwitch.MatrixMode, false),
            showHmvInScrollback = read(PlaySwitch.ShowHmvInScrollback, false),
            sayOnly = read(PlaySwitch.SayOnly, false),
            autocorrect = read(PlaySwitch.Autocorrect, false),
            largeStatusLine = read(PlaySwitch.LargeStatusLine, false),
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
            PlaySwitch.ShowQuickReference -> settings.copy(showQuickReference = value)
            PlaySwitch.ShowActionHelp -> settings.copy(showActionHelp = value)
            PlaySwitch.MatrixMode -> settings.copy(matrixMode = value)
            PlaySwitch.ShowHmvInScrollback -> settings.copy(showHmvInScrollback = value)
            PlaySwitch.SayOnly -> settings.copy(sayOnly = value)
            PlaySwitch.Autocorrect -> settings.copy(autocorrect = value)
            PlaySwitch.LargeStatusLine -> settings.copy(largeStatusLine = value)
        }
    }

    /** Only the switches the player (or a synced device) set for [character]. */
    fun stored(character: String?): Map<PlaySwitch, Boolean> {
        val out = LinkedHashMap<PlaySwitch, Boolean>()
        for (switch in PlaySwitch.entries) {
            val key = SessionStore.scoped(switch.base, character)
            if (prefs.contains(key)) out[switch] = prefs.getBoolean(key, false)
        }
        return out
    }

    /** Writes the switches the server document carries; keys it omits stay as they are. */
    fun storeAll(character: String?, values: Map<PlaySwitch, Boolean>) {
        if (values.isEmpty()) return
        val editor = prefs.edit()
        for ((switch, value) in values) editor.putBoolean(SessionStore.scoped(switch.base, character), value)
        editor.apply()
    }

    private companion object {
        const val PREFS_FILE = "net.nilgiri.imclient.preferences"
    }
}
