package net.nilgiri.imclient.data.game

/**
 * The game's own spelling of a character name, read from
 * `You login <Name> into the game.` / `You reconnect <Name> into the game.`.
 * Port of the iOS `noteCanonicalName` family. The transcript line is never
 * changed; only the name bar and picker use the captured spelling.
 *
 * The IM server can publish a quiet partial as its own line, then the rest.
 * A chunk that is still a prefix of the sentence is held in a carry and the
 * next chunk for the same character can finish it.
 */
class CanonicalNameReader(private val onName: (String) -> Unit) {
    private var carry = ""
    private var carryOwner = ""

    /** Drops any held partial and binds the carry to [owner] (lowercased). */
    fun reset(owner: String) {
        carry = ""
        carryOwner = owner
    }

    fun note(raw: String, owner: String) {
        if (owner != carryOwner) {
            carry = ""
            carryOwner = owner
        }
        if (owner.isEmpty()) return
        val normalized = raw.replace("\r", "")
        val parts = normalized.split('\n').toMutableList()
        val ended = normalized.endsWith("\n")
        if (ended && parts.lastOrNull()?.isEmpty() == true) parts.removeAt(parts.lastIndex)
        if (parts.isEmpty()) {
            carry = ""
            return
        }
        for (index in parts.indices) {
            val open = !ended && index == parts.lastIndex
            acceptPiece(parts[index], open = open, canContinue = index == 0)
        }
    }

    private fun acceptPiece(piece: String, open: Boolean, canContinue: Boolean) {
        val visiblePiece = plainForMatch(piece).trim()
        if (visiblePiece.isEmpty()) {
            carry = ""
            return
        }
        if (canContinue && carry.isNotEmpty()) {
            val combinedRaw = carry + piece
            val combined = plainForMatch(combinedRaw).trim()
            val name = canonicalName(combined)
            if (name != null) {
                onName(name)
                carry = ""
                return
            }
            if (open && isIncomplete(plainForMatch(combinedRaw))) {
                carry = combinedRaw
                return
            }
            carry = ""
        }
        val name = canonicalName(visiblePiece)
        if (name != null) {
            onName(name)
            carry = ""
            return
        }
        if (open && isIncomplete(plainForMatch(piece))) {
            carry = piece
            return
        }
        carry = ""
    }

    companion object {
        private val expression = Regex("""^You (login|reconnect) (\S+) into the game\.$""")
        private const val SUFFIX = " into the game."

        fun canonicalName(line: String): String? =
            expression.find(line)?.groupValues?.get(2)?.takeIf { it.isNotEmpty() }

        /** A shorter prefix is held only once it can no longer be another `You ...` line. */
        fun isIncomplete(plain: String): Boolean {
            val text = plain.trimStart(' ', '\t')
            if (text.isEmpty() || text.contains('\n')) return false
            for (head in listOf("You login ", "You reconnect ")) {
                if (head.startsWith(text)) return text.startsWith(head.take(5))
                if (!text.startsWith(head)) continue
                val rest = text.substring(head.length)
                if (rest.isEmpty()) return true
                val space = rest.indexOfFirst { it == ' ' || it == '\t' }
                if (space >= 0) {
                    if (space == 0) return false
                    val tail = rest.substring(space)
                    return SUFFIX.startsWith(tail) && tail.length < SUFFIX.length
                }
                return rest.none { it.isWhitespace() }
            }
            return false
        }

        /** ANSI/CSI and CR removed; an unfinished trailing sequence is dropped. */
        fun plainForMatch(raw: String): String {
            val out = StringBuilder(raw.length)
            var index = 0
            while (index < raw.length) {
                val c = raw[index]
                if (c == '\r') {
                    index++
                    continue
                }
                if (c == '\u001B' || c == '\u009B') {
                    val end = endOfAnsi(raw, index)
                    if (end != null) {
                        index = end
                        continue
                    }
                }
                out.append(c)
                index++
            }
            return out.toString()
        }

        private fun endOfAnsi(raw: String, start: Int): Int? {
            val introducer = raw[start]
            var index = start + 1
            if (introducer == '\u009B') return endOfCsi(raw, index)
            if (introducer != '\u001B') return null
            if (index >= raw.length) return raw.length
            val kind = raw[index]
            index++
            if (kind == '[') return endOfCsi(raw, index)
            if (kind == ']' || kind == 'P' || kind == '^' || kind == '_' || kind == 'X') {
                return endOfTerminatedString(raw, index)
            }
            if (kind in ' '..'/') {
                while (index < raw.length) {
                    val byte = raw[index]
                    index++
                    if (byte in '0'..'~') return index
                    if (byte < ' ' || byte > '/') return null
                }
                return raw.length
            }
            return index
        }

        private fun endOfCsi(raw: String, start: Int): Int? {
            var index = start
            while (index < raw.length) {
                val byte = raw[index]
                if (byte in '@'..'~') return index + 1
                if (byte in ' '..'?') {
                    index++
                    continue
                }
                return null
            }
            return raw.length
        }

        private fun endOfTerminatedString(raw: String, start: Int): Int? {
            var index = start
            while (index < raw.length) {
                val byte = raw[index]
                val next = index + 1
                if (byte == '\u0007' || byte == '\u009C') return next
                if (byte == '\u001B') {
                    if (next >= raw.length) return raw.length
                    if (raw[next] == '\\') return next + 1
                    return null
                }
                index = next
            }
            return raw.length
        }
    }
}
