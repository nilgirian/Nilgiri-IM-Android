package net.nilgiri.imclient.data.game

import net.nilgiri.imclient.ui.terminal.CommunicationLine

/**
 * Outgoing speech and channel commands, by the first typed word (or the
 * `'` / `:` shortcut). Port of iOS `CommunicationCommand`: these do not
 * replace the grey last command.
 */
object CommunicationCommand {
    /** Channel names that already mark a display line as communication. */
    private val lineKinds = CommunicationLine.kinds

    private val verbs: Set<String> =
        lineKinds + setOf("reply", "chat", "auction", "grats", "ooc", "gtell", "gsay", "emote")

    fun isOutgoing(command: String): Boolean {
        val text = command.trim()
        if (text.isEmpty()) return false
        if (text.startsWith("'") || text.startsWith(":")) return true
        val word = text.takeWhile { !it.isWhitespace() }.lowercase()
        if (word in verbs) return true
        val matches = verbs.filter { it.startsWith(word) }
        if (matches.size != 1) return false
        // Two letters are enough when unique, except `go` (movement).
        if (word.length >= 3) return true
        return word.length == 2 && word != "go"
    }
}
