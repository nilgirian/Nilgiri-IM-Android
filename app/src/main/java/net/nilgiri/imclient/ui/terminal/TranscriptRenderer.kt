package net.nilgiri.imclient.ui.terminal

import androidx.compose.ui.text.AnnotatedString
import net.nilgiri.imclient.data.model.LineDto

/** One transcript row ready to draw. */
sealed interface TranscriptRow {
    val key: String

    data class Mud(override val key: String, val text: AnnotatedString) : TranscriptRow

    /** Local disconnect divider. The stamp is already in the device zone. */
    data class Separator(override val key: String, val stamp: String) : TranscriptRow
}

/**
 * SGR colour carried across transcript rows, plus the built strings. Port of
 * the iOS `ColourCarryCache`: keyed by line id so a 4000-line buffer is not
 * re-parsed on every new line. A row is rebuilt only when its text, its
 * starting colour, or the column count changed. A separator passes the
 * previous colour through.
 *
 * Seqs belong to one session, so create a new renderer when the character
 * on screen changes, and when Matrix Mode flips ([matrix] shades the paint).
 */
class TranscriptRenderer(private val matrix: Boolean = false) {
    private class Entry(
        val signature: Int,
        val start: AnsiState,
        val end: AnsiState,
        val columns: Int,
        val row: TranscriptRow,
    )

    private var entries: Map<String, Entry> = emptyMap()

    fun render(lines: List<LineDto>, columns: Int): List<TranscriptRow> {
        val next = HashMap<String, Entry>(lines.size * 2)
        val rows = ArrayList<TranscriptRow>(lines.size)
        var state = AnsiState.Initial
        for (line in lines) {
            val id = line.id
            if (line.isSeparator) {
                val row = (entries[id]?.row as? TranscriptRow.Separator)
                    ?: TranscriptRow.Separator(id, line.text)
                next[id] = Entry(0, state, state, columns, row)
                rows.add(row)
                continue
            }
            val signature = line.text.hashCode()
            val cached = entries[id]
            val entry = if (
                cached != null &&
                cached.signature == signature &&
                cached.start == state &&
                cached.columns == columns
            ) {
                cached
            } else {
                Entry(
                    signature = signature,
                    start = state,
                    end = Ansi.endingState(line.text, state),
                    columns = columns,
                    row = TranscriptRow.Mud(id, ansiAnnotatedString(line.text, columns, state, matrix)),
                )
            }
            next[id] = entry
            rows.add(entry.row)
            state = entry.end
        }
        entries = next
        return rows
    }
}
