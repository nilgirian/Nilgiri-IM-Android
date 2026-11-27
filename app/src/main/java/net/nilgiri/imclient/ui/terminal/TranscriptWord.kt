package net.nilgiri.imclient.ui.terminal

import kotlin.math.abs

/**
 * A word in a drawn transcript row, port of iOS `TranscriptWord`. The stored
 * line is not edited: these are characters already drawn. A word is a
 * whitespace-delimited token with punctuation and symbols peeled off both
 * ends, and it must hold at least one letter or digit, so "guard," and
 * "2.guard" hilite `guard` and `2.guard`.
 */
object TranscriptWord {
    data class Hit(val start: Int, val end: Int, val word: String)

    /** The word covering [index], or null on whitespace or a token with no letter or digit. */
    fun span(text: CharSequence, index: Int): Hit? {
        if (index < 0 || index >= text.length) return null
        if (isBreak(text[index])) return null
        var start = index
        var end = index + 1
        while (start > 0 && !isBreak(text[start - 1])) start--
        while (end < text.length && !isBreak(text[end])) end++
        while (start < end && isTrimmed(text[start])) start++
        while (end > start && isTrimmed(text[end - 1])) end--
        if (start >= end) return null
        val word = text.substring(start, end)
        if (word.none { it.isLetterOrDigit() || isMark(it) }) return null
        return Hit(start, end, word)
    }

    /**
     * [word] inside [text] as a whole word, preferring the occurrence nearest
     * [near]. A hit inside a longer token does not count.
     */
    fun find(word: String, text: CharSequence, near: Int): Hit? {
        if (word.isEmpty() || text.isEmpty()) return null
        val string = text.toString()
        var search = 0
        var best: Hit? = null
        var bestDistance = Int.MAX_VALUE
        while (search < string.length) {
            val found = string.indexOf(word, search)
            if (found < 0) break
            val hit = span(string, found)
            if (hit != null && hit.word == word && hit.start == found && hit.end == found + word.length) {
                val distance = abs(found - near)
                if (distance < bestDistance) {
                    bestDistance = distance
                    best = hit
                }
            }
            search = found + maxOf(word.length, 1)
        }
        return best
    }

    private fun isBreak(c: Char): Boolean = c.isWhitespace()

    private fun isMark(c: Char): Boolean = when (Character.getType(c).toByte()) {
        Character.NON_SPACING_MARK, Character.COMBINING_SPACING_MARK, Character.ENCLOSING_MARK -> true
        else -> false
    }

    /** Foundation's punctuation and symbol sets. */
    private fun isTrimmed(c: Char): Boolean = when (Character.getType(c).toByte()) {
        Character.CONNECTOR_PUNCTUATION,
        Character.DASH_PUNCTUATION,
        Character.START_PUNCTUATION,
        Character.END_PUNCTUATION,
        Character.INITIAL_QUOTE_PUNCTUATION,
        Character.FINAL_QUOTE_PUNCTUATION,
        Character.OTHER_PUNCTUATION,
        Character.MATH_SYMBOL,
        Character.CURRENCY_SYMBOL,
        Character.MODIFIER_SYMBOL,
        Character.OTHER_SYMBOL,
        -> true
        else -> false
    }
}
