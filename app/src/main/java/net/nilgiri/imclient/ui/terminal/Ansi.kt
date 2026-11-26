package net.nilgiri.imclient.ui.terminal

import kotlin.math.roundToInt

/**
 * Colour and bold carried from one line to the next, the way a terminal keeps
 * SGR state. Colours are ARGB ints so the parser has no UI dependency.
 */
data class AnsiState(val color: Int, val bold: Boolean) {
    companion object {
        val Initial = AnsiState(Ansi.INK, bold = false)
    }
}

/** One display run: visible characters with one colour, weight, and link. */
data class AnsiRun(
    val text: String,
    val color: Int,
    val bold: Boolean,
    /** `https://…` target when this run is part of a detected link. */
    val link: String?,
)

/**
 * Port of `Ansi.swift` from the iOS client.
 *
 * - CSI sequences (`ESC [ … letter`) are never shown. Only SGR (`…m`) changes
 *   paint: 0/empty reset, 1 bold (and bright), 22 normal, 30–37 the iOS
 *   palette (bright variants while bold), 39 default ink.
 * - Lines are broken for display at [columns] (80 on the transcript),
 *   including inside a word, like a terminal. The MUD string is not rewritten.
 * - `http(s)://` and `www.` links are found on the ANSI-stripped, unwrapped
 *   line, so an inserted column break never splits a URL target.
 */
object Ansi {
    /** Terminal ink, iOS `Color(white: 0.78)`. Also the colour after ESC[0m / ESC[m. */
    val INK: Int = gray(0.78f)

    /** Light blue so a link stays readable on the black transcript. */
    val LINK: Int = rgb(0.55f, 0.82f, 1f)

    private const val ESC = '\u001B'

    fun rgb(r: Float, g: Float, b: Float): Int =
        (0xFF shl 24) or
            ((r * 255f).roundToInt().coerceIn(0, 255) shl 16) or
            ((g * 255f).roundToInt().coerceIn(0, 255) shl 8) or
            (b * 255f).roundToInt().coerceIn(0, 255)

    fun gray(w: Float): Int = rgb(w, w, w)

    /** End state after parsing one raw line. Wrap breaks are not part of the parse. */
    fun endingState(raw: String, starting: AnsiState = AnsiState.Initial): AnsiState {
        var state = starting
        var index = 0
        while (index < raw.length) {
            val csi = readCsi(raw, index)
            if (csi == null) {
                index++
                continue
            }
            csi.sgr?.let { state = applySgr(it, state) }
            index = csi.end
        }
        return state
    }

    /** The visible characters only. */
    fun strip(raw: String): String {
        if (raw.indexOf(ESC) < 0) return raw
        val out = StringBuilder(raw.length)
        var index = 0
        while (index < raw.length) {
            val csi = readCsi(raw, index)
            if (csi != null) {
                index = csi.end
                continue
            }
            out.append(raw[index])
            index++
        }
        return out.toString()
    }

    /**
     * Display runs for one raw line. ANSI is not shown, and a column-cap
     * newline is in the run text but not in a link.
     */
    fun runs(raw: String, columns: Int, initial: AnsiState = AnsiState.Initial): List<AnsiRun> {
        val laid = layoutColumns(raw, columns)
        val spans = linkSpans(raw)
        val wrapped = laid.text
        val produced = ArrayList<AnsiRun>()
        var state = initial
        var offset = 0
        var visibleIndex = 0
        var spanCursor = 0
        val chunk = StringBuilder()
        var chunkColor = state.color
        var chunkBold = state.bold
        var chunkLink: String? = null

        fun flush() {
            if (chunk.isEmpty()) return
            produced.add(AnsiRun(chunk.toString(), chunkColor, chunkBold, chunkLink))
            chunk.setLength(0)
        }

        fun appendPiece(character: Char, link: String?) {
            val breakChunk = chunk.isNotEmpty() && (
                link != chunkLink ||
                    state.bold != chunkBold ||
                    (link == null && state.color != chunkColor)
                )
            if (breakChunk) flush()
            if (chunk.isEmpty()) {
                chunkColor = state.color
                chunkBold = state.bold
                chunkLink = link
            }
            chunk.append(character)
        }

        var index = 0
        while (index < wrapped.length) {
            val csi = readCsi(wrapped, index)
            if (csi != null) {
                offset += csi.end - index
                index = csi.end
                val sgr = csi.sgr
                if (sgr != null) {
                    flush()
                    state = applySgr(sgr, state)
                }
                continue
            }
            val character = wrapped[index]
            if (offset in laid.wrapBreaks) {
                // A column-cap break is not a character of the unwrapped line,
                // and it stays out of the URL.
                appendPiece(character, null)
            } else if (character == '\n') {
                appendPiece('\n', null)
                visibleIndex++
            } else {
                var link: String? = null
                while (spanCursor < spans.size && spans[spanCursor].upper <= visibleIndex) spanCursor++
                if (spanCursor < spans.size) {
                    val span = spans[spanCursor]
                    if (visibleIndex >= span.lower && visibleIndex < span.upper) link = span.url
                }
                appendPiece(character, link)
                visibleIndex++
            }
            offset++
            index++
        }
        flush()
        return produced
    }

    // ---- CSI -------------------------------------------------------------

    private class Csi(val end: Int, val sgr: String?)

    /**
     * Consumes a CSI at [start], or returns null when [start] is not one.
     * `sgr` is set when the sequence ends in `m` (including an empty ESC[m).
     */
    private fun readCsi(raw: String, start: Int): Csi? {
        if (raw[start] != ESC) return null
        val bracket = start + 1
        if (bracket >= raw.length || raw[bracket] != '[') return null
        var cursor = bracket + 1
        val params = StringBuilder()
        var isSgr = false
        while (cursor < raw.length) {
            val character = raw[cursor]
            cursor++
            if (character == 'm') {
                isSgr = true
                break
            }
            if (character in '0'..'9' || character == ';') {
                params.append(character)
            } else {
                break
            }
        }
        return Csi(cursor, if (isSgr) params.toString() else null)
    }

    private fun applySgr(params: String, start: AnsiState): AnsiState {
        if (params.isEmpty() || params == "0") return AnsiState(INK, bold = false)
        var color = start.color
        var bold = start.bold
        var bright = bold
        for (part in params.split(';')) {
            when (part) {
                "0" -> {
                    color = INK
                    bold = false
                    bright = false
                }
                "1" -> {
                    bold = true
                    bright = true
                }
                "22" -> {
                    bold = false
                    bright = false
                }
                "30" -> color = gray(if (bright) 0.45f else 0.35f)
                "31" -> color = if (bright) rgb(1f, 0.35f, 0.35f) else rgb(0.85f, 0.22f, 0.18f)
                "32" -> color = if (bright) rgb(0.45f, 1f, 0.4f) else rgb(0.25f, 0.75f, 0.28f)
                "33" -> color = if (bright) rgb(1f, 1f, 0.4f) else rgb(0.85f, 0.7f, 0.15f)
                "34" -> color = if (bright) rgb(0.5f, 0.7f, 1f) else rgb(0.3f, 0.45f, 0.95f)
                "35" -> color = if (bright) rgb(1f, 0.5f, 1f) else rgb(0.8f, 0.3f, 0.8f)
                "36" -> color = if (bright) rgb(0.4f, 1f, 1f) else rgb(0.25f, 0.75f, 0.8f)
                "37" -> color = if (bright) rgb(1f, 1f, 1f) else INK
                "39" -> color = INK
                else -> Unit
            }
        }
        return AnsiState(color, bold)
    }

    // ---- Column layout ---------------------------------------------------

    private class Laid(val text: String, val wrapBreaks: Set<Int>)

    /**
     * Break at the column, including inside a word. ANSI is copied and takes
     * no column. `wrapBreaks` are output offsets of inserted newlines;
     * newlines already in [raw] are not listed.
     */
    private fun layoutColumns(raw: String, columns: Int): Laid {
        val width = columns.coerceAtLeast(1)
        val out = StringBuilder(raw.length + raw.length / width + 1)
        var wrapBreaks: MutableSet<Int>? = null
        var col = 0
        var index = 0
        while (index < raw.length) {
            val c = raw[index]
            if (c == '\n') {
                out.append('\n')
                col = 0
                index++
                continue
            }
            if (c == ESC && index + 1 < raw.length && raw[index + 1] == '[') {
                out.append(ESC).append('[')
                index += 2
                while (index < raw.length) {
                    val character = raw[index]
                    out.append(character)
                    index++
                    if (character in 'A'..'Z' || character in 'a'..'z') break
                }
                continue
            }
            if (col == width) {
                if (wrapBreaks == null) wrapBreaks = HashSet()
                wrapBreaks.add(out.length)
                out.append('\n')
                col = 0
            }
            out.append(c)
            col++
            index++
        }
        return Laid(out.toString(), wrapBreaks ?: emptySet())
    }

    // ---- Links -----------------------------------------------------------

    private class LinkSpan(val lower: Int, val upper: Int, val url: String)

    private val linkPattern = Regex("""(?i)\b(?:https?://|www\.)[^\s<>"'`]+""")
    private const val TRAILING_PUNCTUATION = ".,;:!?)]}'\""

    /** Links on the ANSI-stripped line, before column breaks are inserted. */
    private fun linkSpans(raw: String): List<LinkSpan> {
        if (raw.indexOf(ESC) < 0 &&
            !raw.contains("http", ignoreCase = true) &&
            !raw.contains("www.", ignoreCase = true)
        ) {
            return emptyList()
        }
        val visible = strip(raw)
        if (!visible.contains("http", ignoreCase = true) && !visible.contains("www.", ignoreCase = true)) {
            return emptyList()
        }
        val spans = ArrayList<LinkSpan>()
        for (match in linkPattern.findAll(visible)) {
            var matched = match.value
            while (matched.isNotEmpty() && matched.last() in TRAILING_PUNCTUATION) {
                matched = matched.dropLast(1)
            }
            if (matched.isEmpty()) continue
            val folded = matched.lowercase()
            val target = when {
                folded.startsWith("https://") || folded.startsWith("http://") -> matched
                folded.startsWith("www.") -> "https://$matched"
                else -> continue
            }
            if (folded == "http://" || folded == "https://" || folded == "www.") continue
            val lower = match.range.first
            spans.add(LinkSpan(lower, lower + matched.length, target))
        }
        return spans
    }
}
