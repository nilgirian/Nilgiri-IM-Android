package net.nilgiri.imclient.data.game

import net.nilgiri.imclient.data.model.LineDto
import net.nilgiri.imclient.ui.terminal.Ansi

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

/**
 * A long-exit line under `Obvious exits:` in the scrollback (iOS PR #227,
 * Android #16). The stored MUD text is not edited. Mortal and immortal
 * listings share the same direction prefix. A closed door's destination is
 * the keyword in parentheses, including an immortal suffix such as ` [3131]`
 * or ` (hidden)`. `(too dark to tell)` stays an open exit. The command
 * matches the compass for an open or dark exit (`east`). A closed door sends
 * `open <keyword> <direction>` (e.g. `open door west`, or `open iron north`
 * for `(iron gate)`), matching Neo-Nilgiri's `Move.cmdOpen`, which reads
 * `token[0]` as the door keyword (`Keywords.startsWith`) and `token[1]` as the
 * direction. The compass itself still does not send on a closed door.
 */
object ScrollbackExit {
    private val DIRECTIONS = listOf("north", "south", "east", "west", "up", "down")
    private const val TOO_DARK_TO_TELL = "(too dark to tell)"
    private const val HIDDEN_SUFFIX = " (hidden)"

    private data class Parsed(val command: String, val doorKeyword: String?)

    /**
     * Command for a tap on `lines[index]`, or null when that row is not an
     * exit under an `Obvious exits:` header.
     */
    fun command(lines: List<LineDto>, index: Int): String? {
        if (index !in lines.indices) return null
        val row = lines[index]
        if (row.isSeparator) return null
        val parsed = parse(plainLine(row)) ?: return null
        if (!listingContains(lines, index)) return null
        val door = parsed.doorKeyword
        return if (door != null) "open $door ${parsed.command}" else parsed.command
    }

    /**
     * Walk back over earlier exit lines to the header. A non-exit line
     * before that header means this row is ordinary scrollback.
     */
    private fun listingContains(lines: List<LineDto>, index: Int): Boolean {
        var cursor = index - 1
        while (cursor >= 0) {
            val row = lines[cursor]
            if (row.isSeparator) return false
            val plain = plainLine(row)
            if (plain.isEmpty()) {
                cursor -= 1
                continue
            }
            if (isHeader(plain)) return true
            if (parse(plain) != null) {
                cursor -= 1
                continue
            }
            return false
        }
        return false
    }

    private fun plainLine(line: LineDto): String {
        val stripped = HmvPrompt.strip(line.text).text
        val visible = Ansi.strip(stripped)
        return visible.replace('\n', ' ').replace('\r', ' ').trim()
    }

    private fun isHeader(line: String): Boolean =
        line.equals("Obvious exits:", ignoreCase = true)

    /**
     * Same direction prefix as the compass listing. Closed is decided after
     * immortal suffixes are peeled, so `(door) [3131]` stays a closed door.
     */
    private fun parse(line: String): Parsed? {
        val folded = line.lowercase()
        for (command in DIRECTIONS) {
            if (!folded.startsWith(command)) continue
            val nameEnd = command.length
            if (nameEnd >= line.length || !line[nameEnd].isWhitespace()) continue
            var rest = line.substring(nameEnd).trimStart()
            if (!rest.startsWith("-")) continue
            rest = rest.substring(1).trimStart()
            val destination = rest.trim()
            if (destination.isEmpty()) continue
            return Parsed(command, closedDoorKeyword(destination))
        }
        return null
    }

    /**
     * Extracts the door keyword from a parenthesized closed-door destination
     * after immortal suffixes are peeled (e.g. `(door) [3131]` -> `"door"`,
     * `(iron gate)` -> `"iron"` so `open <keyword> <direction>` passes the
     * direction as `token[1]` to Neo-Nilgiri's `cmdOpen`). Darkness stays an
     * open exit (returns null).
     */
    private fun closedDoorKeyword(destination: String): String? {
        val peeled = peelImmortalSuffixes(destination)
        val folded = peeled.lowercase()
        if (folded == TOO_DARK_TO_TELL || folded.startsWith(TOO_DARK_TO_TELL)) return null
        if (peeled.length < 2 || peeled.first() != '(' || peeled.last() != ')') return null
        val inner = peeled.substring(1, peeled.length - 1).trim()
        if (inner.isEmpty()) return null
        return inner.takeWhile { !it.isWhitespace() }.ifEmpty { null }
    }

    /**
     * Drops trailing ` [70]` and ` (hidden)` so the door keyword is what
     * remains. The displayed line is not changed.
     */
    private fun peelImmortalSuffixes(destination: String): String {
        var text = destination.trim()
        var changed = true
        while (changed) {
            changed = false
            val stripped = stripTrailingBracket(text)
            if (stripped != null) {
                text = stripped
                changed = true
                continue
            }
            if (text.lowercase().endsWith(HIDDEN_SUFFIX)) {
                text = text.dropLast(HIDDEN_SUFFIX.length).trim()
                changed = true
            }
        }
        return text
    }

    /** ` [3131]` at the end. The brackets hold a room number. */
    private fun stripTrailingBracket(text: String): String? {
        if (!text.endsWith("]")) return null
        val open = text.lastIndexOf('[')
        if (open < 0) return null
        val inner = text.substring(open + 1, text.length - 1)
        if (inner.isEmpty() || !inner.all { it.isDigit() }) return null
        val head = text.substring(0, open).trim()
        if (head.isEmpty()) return null
        return head
    }
}
