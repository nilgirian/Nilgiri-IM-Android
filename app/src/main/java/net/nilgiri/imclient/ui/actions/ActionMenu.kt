package net.nilgiri.imclient.ui.actions

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import net.nilgiri.imclient.data.local.SessionStore
import java.util.UUID

/**
 * Colour of one shortcut or hot-button plate, port of iOS `ShortcutColor`.
 * Saved as the raw value (`white`, `red`, …); a missing or unknown id is white.
 * The five tints are bright enough to read on the black log and the dark card.
 */
enum class ShortcutColor(val id: String, val spokenName: String, private val rgb: Triple<Float, Float, Float>) {
    White("white", "White", Triple(0.92f, 0.92f, 0.92f)),
    Red("red", "Red", Triple(1.0f, 0.45f, 0.42f)),
    Yellow("yellow", "Yellow", Triple(1.0f, 0.86f, 0.40f)),
    Green("green", "Green", Triple(0.42f, 0.90f, 0.50f)),
    Cyan("cyan", "Cyan", Triple(0.38f, 0.90f, 0.95f)),
    Magenta("magenta", "Magenta", Triple(0.98f, 0.52f, 0.84f)),
    ;

    /** Action label ink. White is the menu's 0.92 text. */
    val label: Color get() = Color(rgb.first, rgb.second, rgb.third)

    /** Hot-button plate in the card. White is the 12 % wash. */
    val menuPlate: Color get() = if (this == White) Color.White.copy(alpha = 0.12f) else label.copy(alpha = 0.55f)

    /**
     * Play-screen plate (iOS PR #195). White is 0.15, a quarter under the
     * compass wash (0.20). A coloured plate is 0.41, a quarter under the
     * 0.55 menu wash. The press flash is unchanged.
     */
    val playPlate: Color get() = if (this == White) Color.White.copy(alpha = 0.15f) else label.copy(alpha = 0.41f)

    /** Press flash. White is the shared 0.42 flash, so a white button lights like a compass letter. */
    val playFlash: Color get() = if (this == White) Color.White.copy(alpha = 0.42f) else label.copy(alpha = 0.85f)

    companion object {
        fun decode(stored: String?): ShortcutColor = entries.firstOrNull { it.id == stored } ?: White
    }
}

/** One right-card action. The text is sent as the player left it. */
data class ActionShortcut(
    val text: String,
    val color: ShortcutColor = ShortcutColor.White,
    val id: String = UUID.randomUUID().toString(),
) {
    companion object {
        /**
         * Tap command (iOS `ActionShortcut.command`): the trimmed text, plus
         * one space and the hilited log word when there is one. Empty text
         * is not a command. The stored text is not edited, and the word is
         * trimmed the same way.
         */
        fun command(text: String, target: String? = null): String? {
            val body = text.trim()
            if (body.isEmpty()) return null
            val name = target?.trim().orEmpty()
            return if (name.isEmpty()) body else "$body $name"
        }
    }
}

/** One play-screen hot button: the action, a 0–2 character glyph, and the plate tint. */
data class HotButton(
    val text: String,
    val icon: String,
    val color: ShortcutColor = ShortcutColor.White,
    val id: String = UUID.randomUUID().toString(),
) {
    companion object {
        /** Newlines are not an icon. Anything past two characters is dropped. */
        fun clampedIcon(raw: String): String {
            val flat = raw.filterNot { it == '\n' || it == '\r' }
            return if (flat.codePointCount(0, flat.length) <= 2) {
                flat
            } else {
                flat.substring(0, flat.offsetByCodePoints(0, 2))
            }
        }

        /** First character, uppercased when it is a letter, so `hit` starts as H. */
        fun defaultIcon(text: String): String {
            val first = text.trim().firstOrNull() ?: return ""
            return if (first.isLetter()) first.uppercase() else first.toString()
        }
    }
}

@Serializable
private data class ShortcutRecord(val text: String, val color: String? = null)

@Serializable
private data class ButtonRecord(val text: String, val icon: String = "", val color: String? = null)

/**
 * Saved lists and sync stamps for every character, shared by the on-screen
 * [ActionMenuStore] and [net.nilgiri.imclient.data.sync.PrefsSync]. Keys are
 * the iOS ones scoped with `.<lowercased name>`:
 *
 *  - `im.actionShortcuts` / `im.hotButtons`: the two lists.
 *  - `im.prefsUpdatedAt`: ms of the last local change to lists or switches
 *    (iOS `CharacterPrefsSync` stamp). 0 means never stamped.
 *  - `im.prefsSeeded`: the lists are still the untouched factory seed, so
 *    they are never uploaded (iOS PR #189: fresh-install defaults stay local).
 */
class ActionListStorage(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)

    /** Null when neither list was ever saved for [name]. */
    fun read(name: String?): Pair<List<HotButton>, List<ActionShortcut>>? {
        val storedShortcuts = prefs.getString(key(SHORTCUTS_KEY, name), null)
        val storedButtons = prefs.getString(key(BUTTONS_KEY, name), null)
        if (storedShortcuts == null && storedButtons == null) return null
        return decodeButtons(storedButtons) to decodeShortcuts(storedShortcuts)
    }

    fun writeShortcuts(name: String?, shortcuts: List<ActionShortcut>) {
        val records = shortcuts.map { ShortcutRecord(it.text, it.color.id) }
        prefs.edit().putString(key(SHORTCUTS_KEY, name), json.encodeToString(ListSerializer(ShortcutRecord.serializer()), records)).apply()
    }

    fun writeButtons(name: String?, buttons: List<HotButton>) {
        val records = buttons.map { ButtonRecord(it.text, HotButton.clampedIcon(it.icon), it.color.id) }
        prefs.edit().putString(key(BUTTONS_KEY, name), json.encodeToString(ListSerializer(ButtonRecord.serializer()), records)).apply()
    }

    /**
     * Whether the lists are still the factory seed. A character saved before
     * sync existed has no flag: lists equal to the seed count as seeded.
     */
    fun isSeeded(name: String?): Boolean {
        val flag = key(SEEDED_KEY, name)
        if (prefs.contains(flag)) return prefs.getBoolean(flag, true)
        val stored = read(name) ?: return true
        val seed = ActionMenuStore.normalized(ActionMenuStore.seedButtons(), ActionMenuStore.seedShortcuts())
        return sameLists(stored, seed)
    }

    fun setSeeded(name: String?, seeded: Boolean) {
        prefs.edit().putBoolean(key(SEEDED_KEY, name), seeded).apply()
    }

    fun updatedAtMs(name: String?): Long = prefs.getLong(key(UPDATED_AT_KEY, name), 0L)

    fun setUpdatedAtMs(name: String?, ms: Long) {
        prefs.edit().putLong(key(UPDATED_AT_KEY, name), ms).apply()
    }

    private fun key(base: String, name: String?) = SessionStore.scoped(base, name)

    /** A present key that does not decode stays empty; the seed is not written over it. */
    private fun decodeShortcuts(stored: String?): List<ActionShortcut> =
        stored?.let { runCatching { json.decodeFromString(ListSerializer(ShortcutRecord.serializer()), it) }.getOrNull() }
            .orEmpty()
            .take(ActionMenuStore.SHORTCUT_LIMIT)
            .map { ActionShortcut(it.text, ShortcutColor.decode(it.color)) }

    private fun decodeButtons(stored: String?): List<HotButton> =
        stored?.let { runCatching { json.decodeFromString(ListSerializer(ButtonRecord.serializer()), it) }.getOrNull() }
            .orEmpty()
            .map { HotButton(it.text, HotButton.clampedIcon(it.icon), ShortcutColor.decode(it.color)) }

    companion object {
        private const val PREFS_FILE = "net.nilgiri.imclient.actions"
        private const val SHORTCUTS_KEY = "im.actionShortcuts"
        private const val BUTTONS_KEY = "im.hotButtons"
        private const val SEEDED_KEY = "im.prefsSeeded"
        private const val UPDATED_AT_KEY = "im.prefsUpdatedAt"
        private val json = Json { ignoreUnknownKeys = true }

        /** Same words, glyphs and tints in the same order; ids are ignored. */
        fun sameLists(
            a: Pair<List<HotButton>, List<ActionShortcut>>,
            b: Pair<List<HotButton>, List<ActionShortcut>>,
        ): Boolean =
            a.first.map { Triple(it.text, it.icon, it.color) } == b.first.map { Triple(it.text, it.icon, it.color) } &&
                a.second.map { it.text to it.color } == b.second.map { it.text to it.color }
    }
}

/**
 * Actions and hot buttons for the character on screen, port of iOS
 * `ActionMenuStore`. An action text lives in one list only: every change
 * goes through [apply], which drops duplicate keys, caps Actions at 30 and
 * Hot Buttons at 6, and takes hot-button keys out of Actions. Saved per
 * character under the iOS keys `im.actionShortcuts.<name>` (`[{text,color}]`)
 * and `im.hotButtons.<name>` (`[{text,icon,color}]`). A character who has
 * never saved either list starts from the factory seed. Lists the player
 * edits are stamped and handed to [onEdited], which uploads them through
 * `/prefs` (iOS PR #189); the untouched seed is never uploaded.
 */
@Stable
class ActionMenuStore(context: Context) {
    private val storage = ActionListStorage(context)

    /** Called with the character name after a player edit was saved and stamped. */
    var onEdited: ((String) -> Unit)? = null

    /** False while loading, so seeding and normalising never count as edits. */
    private var tracksEdits = false

    var shortcuts by mutableStateOf<List<ActionShortcut>>(emptyList())
        private set
    var buttons by mutableStateOf<List<HotButton>>(emptyList())
        private set

    /** Icon last used for a key during this launch. Moving back to Hot Buttons restores it. */
    private val rememberedIcons = HashMap<String, String>()
    private var loadedFor: String? = null
    private var character: String? = null

    val canAdd: Boolean get() = shortcuts.size < SHORTCUT_LIMIT

    /**
     * Loads the lists of [name]. A blank name keeps whoever is loaded.
     * [force] reads storage again for the same character, after sync adopted
     * the server's lists.
     */
    fun reload(name: String?, force: Boolean = false) {
        val trimmed = name?.trim().orEmpty()
        if (trimmed.isEmpty()) return
        val key = trimmed.lowercase()
        if (key == loadedFor && !force) return
        if (key != loadedFor) rememberedIcons.clear()
        loadedFor = key
        character = trimmed
        loadLocal()
    }

    private fun loadLocal() {
        tracksEdits = false
        val stored = storage.read(character)
        shortcuts = emptyList()
        buttons = emptyList()
        if (stored == null) {
            apply(seedButtons(), seedShortcuts())
            storage.setSeeded(character, true)
        } else {
            // Settles a character saved before sync existed (seed or not).
            storage.setSeeded(character, storage.isSeeded(character))
            apply(stored.first, stored.second)
        }
        saveShortcuts()
        saveButtons()
        tracksEdits = true
    }

    /** A blank row at the end of Actions. Null when full, or when a blank row already exists. */
    fun addBlank(): String? {
        if (!canAdd || contains(matchKey(""))) return null
        val item = ActionShortcut("")
        apply(buttons, shortcuts + item)
        return item.id
    }

    fun updateShortcut(id: String, text: String) {
        val index = shortcuts.indexOfFirst { it.id == id }
        if (index < 0 || shortcuts[index].text == text) return
        val key = matchKey(text)
        val taken = shortcuts.any { it.id != id && matchKey(it.text) == key } ||
            buttons.any { matchKey(it.text) == key }
        // One blank only: clearing onto an existing blank drops this row.
        if (taken && key.isEmpty()) {
            removeShortcut(id)
            return
        }
        if (taken) return
        apply(buttons, shortcuts.toMutableList().also { it[index] = it[index].copy(text = text) })
    }

    fun removeShortcut(id: String) {
        if (shortcuts.none { it.id == id }) return
        apply(buttons, shortcuts.filter { it.id != id })
    }

    /** Drop one hot button. The words are not copied into Actions. */
    fun removeButton(id: String) {
        if (buttons.none { it.id == id }) return
        apply(buttons.filter { it.id != id }, shortcuts)
    }

    fun moveShortcut(from: Int, to: Int) {
        if (from !in shortcuts.indices || to !in shortcuts.indices || from == to) return
        apply(buttons, shortcuts.toMutableList().also { it.add(to, it.removeAt(from)) })
    }

    fun moveHotButton(from: Int, to: Int) {
        if (from !in buttons.indices || to !in buttons.indices || from == to) return
        apply(buttons.toMutableList().also { it.add(to, it.removeAt(from)) }, shortcuts)
    }

    fun updateIcon(id: String, icon: String) {
        val index = buttons.indexOfFirst { it.id == id }
        if (index < 0) return
        val clamped = HotButton.clampedIcon(icon)
        if (buttons[index].icon == clamped) return
        rememberedIcons[matchKey(buttons[index].text)] = clamped
        apply(buttons.toMutableList().also { it[index] = it[index].copy(icon = clamped) }, shortcuts)
    }

    fun updateShortcutColor(id: String, color: ShortcutColor) {
        val index = shortcuts.indexOfFirst { it.id == id }
        if (index < 0 || shortcuts[index].color == color) return
        apply(buttons, shortcuts.toMutableList().also { it[index] = it[index].copy(color = color) })
    }

    fun updateButtonColor(id: String, color: ShortcutColor) {
        val index = buttons.indexOfFirst { it.id == id }
        if (index < 0 || buttons[index].color == color) return
        apply(buttons.toMutableList().also { it[index] = it[index].copy(color = color) }, shortcuts)
    }

    /** Rewrites one hot button's words in place; the icon and the slot stay. */
    fun updateButtonText(id: String, text: String) {
        val index = buttons.indexOfFirst { it.id == id }
        if (index < 0 || buttons[index].text == text) return
        val key = matchKey(text)
        val taken = buttons.any { it.id != id && matchKey(it.text) == key } ||
            shortcuts.any { matchKey(it.text) == key }
        if (taken && key.isEmpty()) {
            removeButton(id)
            return
        }
        if (taken) return
        apply(buttons.toMutableList().also { it[index] = it[index].copy(text = text) }, shortcuts)
    }

    /**
     * Moves an Actions row into Hot Buttons. Already there: reposition it.
     * Full and not already there: refuse, and the row stays in Actions.
     */
    fun moveToHotButtons(text: String, at: Int, reposition: Boolean): Boolean {
        val key = matchKey(text)
        val existing = buttons.indexOfFirst { matchKey(it.text) == key }
        if (existing >= 0) {
            val next = buttons.toMutableList()
            val item = next.removeAt(existing)
            val dest = if (reposition) destination(at, existing, buttons.size) else minOf(existing, next.size)
            next.add(dest, item)
            apply(next, shortcuts)
            return true
        }
        if (buttons.size >= HOT_LIMIT) return false
        val source = shortcuts.firstOrNull { matchKey(it.text) == key }
        val stored = source?.text ?: text
        val icon = rememberedIcons[key] ?: HotButton.defaultIcon(stored)
        val next = buttons.toMutableList()
        next.add(at.coerceIn(0, next.size), HotButton(stored, icon, source?.color ?: ShortcutColor.White))
        apply(next, shortcuts)
        return true
    }

    /**
     * Moves a hot button back into Actions. Refused when Actions is full and
     * the words are not already there; the hot button then stays.
     */
    fun moveToActions(id: String, at: Int, reposition: Boolean): Boolean {
        val button = buttons.firstOrNull { it.id == id } ?: return false
        val key = matchKey(button.text)
        val alreadyInActions = shortcuts.any { matchKey(it.text) == key }
        if (!alreadyInActions && shortcuts.size >= SHORTCUT_LIMIT) return false
        rememberedIcons[key] = button.icon
        val nextButtons = buttons.filter { it.id != id }
        val nextShortcuts = shortcuts.toMutableList()
        val existing = nextShortcuts.indexOfFirst { matchKey(it.text) == key }
        if (existing >= 0) {
            val item = nextShortcuts.removeAt(existing)
            val dest = if (reposition) destination(at, existing, shortcuts.size) else minOf(existing, nextShortcuts.size)
            nextShortcuts.add(dest, item)
        } else {
            nextShortcuts.add(at.coerceIn(0, nextShortcuts.size), ActionShortcut(button.text, button.color))
        }
        apply(nextButtons, nextShortcuts)
        return true
    }

    private fun contains(key: String): Boolean =
        shortcuts.any { matchKey(it.text) == key } || buttons.any { matchKey(it.text) == key }

    /**
     * One write of both lists. Hot buttons keep the first of each key, at most
     * six. Actions lose any hot-button key, then their own duplicates, and
     * keep at most thirty. Stored text is never edited.
     */
    private fun apply(proposedButtons: List<HotButton>, proposedShortcuts: List<ActionShortcut>) {
        val (nextButtons, nextShortcuts) = normalized(proposedButtons, proposedShortcuts)
        var changed = false
        if (nextButtons != buttons) {
            buttons = nextButtons
            saveButtons()
            changed = true
        }
        if (nextShortcuts != shortcuts) {
            shortcuts = nextShortcuts
            saveShortcuts()
            changed = true
        }
        val who = character
        if (changed && tracksEdits && loadedFor != null && who != null) {
            storage.setSeeded(who, false)
            storage.setUpdatedAtMs(who, System.currentTimeMillis())
            onEdited?.invoke(who)
        }
    }

    private fun saveShortcuts() {
        if (loadedFor == null) return
        storage.writeShortcuts(character, shortcuts)
    }

    private fun saveButtons() {
        if (loadedFor == null) return
        storage.writeButtons(character, buttons)
    }

    companion object {
        const val SHORTCUT_LIMIT = 30
        const val HOT_LIMIT = 6

        /** Used only when neither list has ever been saved for this character. */
        private val ACTION_SEED = listOf("get all from corpse", "inventory", "drink water", "eat bread", "yibble")
        private val HOT_SEED = listOf("smile" to "S", "hit" to "H", "look" to "L", "flee" to "F")

        fun seedButtons(): List<HotButton> = HOT_SEED.map { HotButton(it.first, it.second) }

        fun seedShortcuts(): List<ActionShortcut> = ACTION_SEED.map { ActionShortcut(it) }

        /**
         * The one-list rule. Hot buttons keep the first of each key, at most
         * six. Actions lose any hot-button key, then their own duplicates,
         * and keep at most thirty. Stored text is never edited.
         */
        fun normalized(
            proposedButtons: List<HotButton>,
            proposedShortcuts: List<ActionShortcut>,
        ): Pair<List<HotButton>, List<ActionShortcut>> {
            val seenButtons = HashSet<String>()
            val nextButtons = proposedButtons.filter { seenButtons.add(matchKey(it.text)) }.take(HOT_LIMIT)
            val hotKeys = nextButtons.mapTo(HashSet()) { matchKey(it.text) }
            val seen = HashSet<String>()
            val nextShortcuts = proposedShortcuts
                .filter { val key = matchKey(it.text); key !in hotKeys && seen.add(key) }
                .take(SHORTCUT_LIMIT)
            return nextButtons to nextShortcuts
        }

        fun matchKey(text: String): String = text.trim()

        /** Index after the row at [removing] is taken out; [count] is the old count. */
        private fun destination(index: Int, removing: Int, count: Int): Int {
            var dest = index
            if (removing < dest) dest -= 1
            return dest.coerceIn(0, maxOf(0, count - 1))
        }
    }
}
