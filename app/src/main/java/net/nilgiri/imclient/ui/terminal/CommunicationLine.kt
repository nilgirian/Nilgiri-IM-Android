package net.nilgiri.imclient.ui.terminal

import net.nilgiri.imclient.data.model.LineDto

/**
 * Channel speech, port of iOS `CommunicationLine`. The client does not paint
 * channels itself; it shows the MUD's ANSI. A line is communication when its
 * `kind` already names a channel, or when the visible sentence is one of
 * those channel lines. The test reads a copy with ANSI removed; the stored
 * line is not edited.
 */
object CommunicationLine {
    /** iOS `portraitBoost`: portrait phone communication is 4 points larger. */
    const val PORTRAIT_BOOST = 4f

    val kinds: Set<String> = setOf(
        "say", "says",
        "ask", "asks",
        "exclaim", "exclaims",
        "question", "questions",
        "gossip", "gossips",
        "wizard", "wiz", "wiznet", "wizards", "wiznets",
        "shout", "shouts",
        "tell", "tells",
        "whisper", "whispers",
        "yell", "yells",
        "murmur", "murmurs",
        "pray", "prays",
    )

    /**
     * `You say, "hi"` / `You exclaim, 'Level!'` / `You tell Bob, "hi"` /
     * `Sin gossips, "hi"` / `The bartender says, "hi"` / `Sin whispers to
     * you, "hi"`. The quote closes the line, so a room sentence that only
     * mentions speech stays at the normal size.
     */
    private val expression: Regex = run {
        val simple = "says?|asks?|exclaims?|questions?|gossips?|shouts?|yells?|whispers?|murmurs?|prays?|wiz(?:ards?|nets?)?"
        val speaker = "[A-Z][A-Za-z0-9'._-]{0,40}(?: [A-Za-z0-9'._-]{1,40}){0,5}"
        val directed = "whispers? to [^,'\"]+|tells? [^,'\"]+"
        Regex("^$speaker (?:(?:$directed)|(?:$simple)), [\"'][\\s\\S]*[\"']\\s*$")
    }

    fun isCommunication(line: LineDto): Boolean {
        if (line.isSeparator) return false
        if (line.kind.trim().lowercase() in kinds) return true
        val visible = Ansi.strip(normalizeLineBreaks(line.text))
        if (visible.isEmpty()) return false
        return expression.containsMatchIn(visible)
    }
}

/**
 * How many monospaced columns of [fontSizeDp] fit a transcript slot
 * [widthDp] wide (iOS `transcriptColumns`). The base font is chosen so this
 * is 80; a larger face fits fewer, so its wrap comes from this count.
 */
fun transcriptColumns(fontSizeDp: Float, widthDp: Float): Int {
    val usable = widthDp - 16f
    if (fontSizeDp <= 0f || usable <= 0f) return 80
    val columns = kotlin.math.floor(usable / (fontSizeDp * 0.62f)).toInt()
    return columns.coerceIn(1, 80)
}
