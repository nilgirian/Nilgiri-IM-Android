package net.nilgiri.imclient.ui.terminal

import androidx.compose.ui.text.AnnotatedString
import net.nilgiri.imclient.data.model.LineDto

/** One transcript row ready to draw. */
sealed interface TranscriptRow {
    val key: String

    /** [enlarged]: a portrait-phone communication line, drawn at the boosted size. */
    data class Mud(
        override val key: String,
        val text: AnnotatedString,
        val enlarged: Boolean = false,
    ) : TranscriptRow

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
 * Communication lines use the iOS communication wrap. With
 * `enlargeCommunication` (portrait phone) they are drawn 4 points larger and
 * wrapped at `communicationColumns`, the columns that larger face fits; a
 * change of either rebuilds only those rows.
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
        val communication: Boolean,
        val row: TranscriptRow,
    )

    private var entries: Map<String, Entry> = emptyMap()

    fun render(
        lines: List<LineDto>,
        columns: Int,
        enlargeCommunication: Boolean = false,
        communicationColumns: Int = columns,
    ): List<TranscriptRow> {
        val next = HashMap<String, Entry>(lines.size * 2)
        val rows = ArrayList<TranscriptRow>(lines.size)
        var state = AnsiState.Initial
        for (line in lines) {
            val id = line.id
            if (line.isSeparator) {
                val row = (entries[id]?.row as? TranscriptRow.Separator)
                    ?: TranscriptRow.Separator(id, line.text)
                next[id] = Entry(0, state, state, columns, false, row)
                rows.add(row)
                continue
            }
            val signature = line.text.hashCode()
            val cached = entries[id]?.takeIf { it.signature == signature }
            // The regex runs once per line text, not on every render.
            val communication = cached?.communication ?: CommunicationLine.isCommunication(line)
            val enlarged = communication && enlargeCommunication
            val lineColumns = if (enlarged) communicationColumns else columns
            val entry = if (
                cached != null &&
                cached.start == state &&
                cached.columns == lineColumns &&
                (cached.row as? TranscriptRow.Mud)?.enlarged == enlarged
            ) {
                cached
            } else {
                val wrap = if (communication) Ansi.Wrap.Communication else Ansi.Wrap.Columns
                Entry(
                    signature = signature,
                    start = state,
                    end = Ansi.endingState(line.text, state),
                    columns = lineColumns,
                    communication = communication,
                    row = TranscriptRow.Mud(
                        key = id,
                        text = ansiAnnotatedString(line.text, lineColumns, state, matrix, wrap),
                        enlarged = enlarged,
                    ),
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
