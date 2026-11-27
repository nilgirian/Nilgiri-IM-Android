package net.nilgiri.imclient.session

import net.nilgiri.imclient.data.model.LineDto
import net.nilgiri.imclient.ui.terminal.Ansi

/**
 * Welcome-menu self-delete (Neo-Nilgiri PR #201, menu choice `3`). The game
 * text is matched on plain text with ANSI removed, one display line at a
 * time, so it is found the same way whether it came over the live stream or
 * a `/since` catch-up.
 */
object CharacterDeletion {
    const val MENU_ITEM = "3) Delete this character."
    const val IMMORTAL = "Immortals cannot self-delete."
    const val WARNING =
        "WARNING: Deleting your character is permanent and irreversible. All items, gold, and character data will be lost."
    const val PROMPT_FIRST = "Enter your current password to confirm deletion:"
    const val PROMPT_SECOND = "Re-enter your current password to permanently delete this character:"
    const val INCORRECT = "That password is incorrect."
    const val CANCELLED = "Character deletion cancelled."
    const val DELETED = "Your character has been permanently deleted. Good-bye!"
    const val RETIRED_NAME = "That character can no longer be used."

    /** How far back the menu check looks, in display lines. */
    private const val MENU_SCAN_LIMIT = 400

    private val enterItem = Regex("""^\s*1\)""")

    /**
     * True when the newest welcome menu in [lines] lists `3) Delete this
     * character.` Reads backwards and stops at that menu's `1)` line, so an
     * older menu (or a server without PR #201) never shows the button.
     */
    fun menuOffersDelete(lines: List<LineDto>): Boolean {
        var seen = 0
        for (lineIndex in lines.indices.reversed()) {
            val line = lines[lineIndex]
            if (line.isSeparator) continue
            val parts = plain(line.text).split('\n')
            for (partIndex in parts.indices.reversed()) {
                val part = parts[partIndex].trim()
                if (part.contains(MENU_ITEM)) return true
                if (enterItem.containsMatchIn(part)) return false
                if (++seen >= MENU_SCAN_LIMIT) return false
            }
        }
        return false
    }

    /** Plain display lines of server lines newer than [afterSeq], oldest first. */
    fun plainLinesAfter(lines: List<LineDto>, afterSeq: Long): List<String> =
        lines.asSequence()
            .filter { it.isServerLine && !it.isSeparator && it.seq > afterSeq }
            .flatMap { plain(it.text).split('\n').asSequence() }
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toList()

    /** True when [message] is the game's answer for a deleted (retired) name. */
    fun isRetiredName(message: String): Boolean =
        plain(message).contains(RETIRED_NAME, ignoreCase = true)

    private fun plain(text: String): String =
        Ansi.strip(text.replace("\r\n", "\n").replace("\r", ""))
}
