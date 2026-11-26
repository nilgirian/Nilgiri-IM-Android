package net.nilgiri.imclient.data.game

/**
 * One `EXITS_LONG` room listing. Port of iOS `RoomExitListing`.
 * Keys are the move commands (`north` … `down`); a missing key is a
 * direction the listing did not name. `Obvious exits: none.` marks every
 * direction [Door.Dark].
 */
data class RoomExitListing(val doors: Map<String, Door>) {
    enum class Door {
        Open,

        /** A door: the destination is a keyword in parentheses, e.g. `(portcullis)`. */
        Closed,

        /** Open exit into an unlit room (`(too dark to tell)`), or every direction when none are listed. */
        Dark,
    }

    fun door(command: String): Door? = doors[command]
}

/**
 * Reads long-exit lines out of game text. ANSI is ignored and nothing is
 * written back to the transcript. Port of iOS `RoomExitScan`; a block can
 * span server lines, so the scan keeps state across appends.
 *
 * ```
 * Obvious exits:
 * North  - (portcullis)
 * East   - Ye Olde Reading Room
 * ```
 */
class RoomExitScan {
    /** Last listing committed by an exit line or `Obvious exits: none.`. */
    var listing: RoomExitListing? = null
        private set
    private var collecting = false
    private var doors = LinkedHashMap<String, RoomExitListing.Door>()

    fun reset() {
        listing = null
        collecting = false
        doors = LinkedHashMap()
    }

    fun copy(): RoomExitScan = RoomExitScan().also {
        it.listing = listing
        it.collecting = collecting
        it.doors = LinkedHashMap(doors)
    }

    /** [raw] may hold several server lines. */
    fun consume(raw: String) {
        val plain = HmvPrompt.strippingAnsi(raw).first
        for (piece in plain.split('\n', '\r')) consumeLine(piece.trim())
    }

    private fun consumeLine(line: String) {
        if (line.isEmpty()) return
        if (line.equals("Obvious exits:", ignoreCase = true)) {
            collecting = true
            doors = LinkedHashMap()
            return
        }
        // `Obvious exits: none.` is the whole listing on one line. `None.`
        // commits only while a header is open.
        if (isNone(line) && (collecting || isEmptyExitsLine(line))) {
            noteNoExits()
            return
        }
        if (!collecting) return
        val exit = exitOn(line)
        if (exit != null) {
            doors[exit.first] = exit.second
            listing = RoomExitListing(LinkedHashMap(doors))
            return
        }
        collecting = false
    }

    private fun noteNoExits() {
        collecting = false
        val darkened = LinkedHashMap<String, RoomExitListing.Door>()
        for (command in DIRECTION_COMMANDS) darkened[command] = RoomExitListing.Door.Dark
        doors = darkened
        listing = RoomExitListing(LinkedHashMap(darkened))
    }

    companion object {
        /** Move commands in compass order. */
        val DIRECTION_COMMANDS = listOf("north", "south", "east", "west", "up", "down")
        private const val TOO_DARK_TO_TELL = "(too dark to tell)"

        private fun isEmptyExitsLine(line: String): Boolean =
            line.equals("Obvious exits: none.", ignoreCase = true)

        private fun isNone(line: String): Boolean {
            if (isEmptyExitsLine(line)) return true
            val folded = line.lowercase()
            return folded == "none" || folded == "none."
        }

        /** `North  - (portcullis)` → north/closed. `East - Room` → east/open. */
        private fun exitOn(line: String): Pair<String, RoomExitListing.Door>? {
            val folded = line.lowercase()
            for (command in DIRECTION_COMMANDS) {
                if (!folded.startsWith(command)) continue
                val nameEnd = command.length
                if (nameEnd >= line.length || !line[nameEnd].isWhitespace()) continue
                var rest = line.substring(nameEnd).trimStart()
                if (!rest.startsWith("-")) continue
                rest = rest.substring(1).trimStart()
                val destination = rest.trim()
                if (destination.isEmpty()) continue
                val foldedDestination = destination.lowercase()
                if (foldedDestination.startsWith(TOO_DARK_TO_TELL)) {
                    return command to RoomExitListing.Door.Dark
                }
                val closed = destination.first() == '(' && destination.last() == ')'
                return command to if (closed) RoomExitListing.Door.Closed else RoomExitListing.Door.Open
            }
            return null
        }
    }
}
