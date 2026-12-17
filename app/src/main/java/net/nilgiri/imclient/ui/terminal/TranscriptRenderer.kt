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
 * `starts` (iOS PR #224, Android #12) is the SGR at the beginning of each
 * visible server line, walked through raw lines that were not shown (a
 * prompt-only reset). A row with a start uses it instead of the previous
 * row's end, so a colour cannot bleed through a hidden prompt. Line text is
 * not rewritten.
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

    private var entries: HashMap<String, Entry> = HashMap()

    // Last render, for the append fast path (iOS PR #216).
    private var lastLines: List<LineDto> = emptyList()
    private var lastRows: List<TranscriptRow> = emptyList()
    private var lastEnd: AnsiState = AnsiState.Initial
    private var lastLayout: Triple<Int, Boolean, Int>? = null

    fun render(
        lines: List<LineDto>,
        columns: Int,
        enlargeCommunication: Boolean = false,
        communicationColumns: Int = columns,
        starts: Map<String, AnsiState> = emptyMap(),
    ): List<TranscriptRow> {
        val layout = Triple(columns, enlargeCommunication, communicationColumns)
        // iOS PR #216: when the stored rows are the same objects and only new
        // lines were added, render just the tail instead of rebuilding the
        // whole id map for every line that arrives. Starts of rows already
        // shown do not change on an append.
        if (layout == lastLayout && isAppendOf(lines)) {
            val rows = ArrayList<TranscriptRow>(lines.size)
            rows.addAll(lastRows)
            var state = lastEnd
            for (index in lastLines.size until lines.size) {
                state = renderLine(lines[index], resolved(lines[index], state, starts), columns, enlargeCommunication, communicationColumns, entries, rows)
            }
            keepLast(lines, rows, state, layout)
            return rows
        }
        val next = HashMap<String, Entry>(lines.size * 2)
        val rows = ArrayList<TranscriptRow>(lines.size)
        var state = AnsiState.Initial
        for (line in lines) {
            state = renderLine(line, resolved(line, state, starts), columns, enlargeCommunication, communicationColumns, next, rows)
        }
        entries = next
        keepLast(lines, rows, state, layout)
        return rows
    }

    /** A separator passes the chain through; a server line uses its walked start. */
    private fun resolved(line: LineDto, chained: AnsiState, starts: Map<String, AnsiState>): AnsiState =
        if (line.isSeparator) chained else starts[line.id] ?: chained

    private fun keepLast(lines: List<LineDto>, rows: List<TranscriptRow>, end: AnsiState, layout: Triple<Int, Boolean, Int>) {
        lastLines = lines
        lastRows = rows
        lastEnd = end
        lastLayout = layout
    }

    /** Same leading row objects as the last render, plus at least one more. */
    private fun isAppendOf(lines: List<LineDto>): Boolean {
        val stored = lastLines.size
        if (stored == 0 || lines.size <= stored) return false
        for (index in 0 until stored) {
            if (lines[index] !== lastLines[index]) return false
        }
        return true
    }

    /** Builds (or reuses) one row into [rows] and [into]; returns the colour after it. */
    private fun renderLine(
        line: LineDto,
        state: AnsiState,
        columns: Int,
        enlargeCommunication: Boolean,
        communicationColumns: Int,
        into: HashMap<String, Entry>,
        rows: ArrayList<TranscriptRow>,
    ): AnsiState {
        val id = line.id
        if (line.isSeparator) {
            val row = (entries[id]?.row as? TranscriptRow.Separator)
                ?: TranscriptRow.Separator(id, line.text)
            into[id] = Entry(0, state, state, columns, false, row)
            rows.add(row)
            return state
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
        into[id] = entry
        rows.add(entry.row)
        return entry.end
    }
}
