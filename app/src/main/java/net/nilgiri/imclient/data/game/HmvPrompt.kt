package net.nilgiri.imclient.data.game

/**
 * The game's HMV prompt (`<30h 100m 97v>`), death sentences, and award
 * lines. Port of iOS `HMVPrompt` (Models.swift). Nothing here rewrites the
 * MUD text except [strip], which removes the prompt itself so the header can
 * show it instead.
 */
object HmvPrompt {

    data class Vitals(
        val hp: Int,
        val mana: Int,
        val moves: Int,
        /**
         * Words inside the prompt after the counts (`fighting`, `STUNNED`,
         * `MORTALLY WOUNDED`). Null when the prompt is only the three counts.
         */
        val condition: String? = null,
    ) {
        val label: String get() = "${hp}h ${mana}m ${moves}v"

        /** `hp,mana,moves`, plus the condition when the prompt had one. */
        val stored: String
            get() = if (condition.isNullOrEmpty()) "$hp,$mana,$moves" else "$hp,$mana,$moves,$condition"

        /**
         * Stunned, incapacitated, mortally wounded, dead, and the same kind of
         * flag, in the prompt's own spelling. Fighting and resting are not.
         */
        val alarm: String?
            get() {
                val text = condition ?: return null
                val folded = text.lowercase()
                return if (ALARM_MARKERS.any { folded.contains(it) }) text else null
            }

        /**
         * Resting, sitting, or sleeping from this prompt, for the grey
         * caption beside the counts (iOS PR #224, Android #13). A short
         * `on …` furniture phrase is kept when it is only words. Standing,
         * fighting, and a downed alarm return null so the red alarm can take
         * this spot. The prompt text in the transcript is not rewritten.
         */
        val position: String?
            get() {
                if (alarm != null) return null
                val text = condition?.trim().orEmpty()
                if (text.isEmpty()) return null
                val folded = text.lowercase()
                for (word in POSITIONS) {
                    val match = Regex("""\b$word\b""").find(folded) ?: continue
                    val tail = folded.substring(match.range.last + 1).trim()
                    if (tail.isEmpty()) return word
                    val clean = tail.length <= 32 &&
                        tail.startsWith("on ") &&
                        tail.all { it.isLetter() || it.isWhitespace() || it == '\'' || it == '-' }
                    return if (clean) "$word $tail" else word
                }
                return null
            }

        /** The prompt itself says the character is dead. "Mortally wounded" is not. */
        val isDead: Boolean
            get() = condition?.let { DEAD_WORD.containsMatchIn(it) } ?: false

        /** `INCAPACITATED` or `STUNNED`, held across a bare prompt. */
        val heldDownedLabel: String?
            get() {
                val folded = condition?.lowercase() ?: return null
                return when {
                    folded.contains("incap") -> "INCAPACITATED"
                    folded.contains("stun") -> "STUNNED"
                    else -> null
                }
            }

        companion object {
            private val ALARM_MARKERS = listOf(
                "dead", "stun", "incap", "mortal", "dying",
                "unconscious", "paralys", "paralyz", "bleed",
            )
            private val DEAD_WORD = Regex("""(?i)\bdead\b""")

            /** Checked in this order, as whole words, like iOS. */
            private val POSITIONS = listOf("sleeping", "sitting", "resting")

            /** Reads [stored]. Older saves are the three counts alone. */
            fun parse(raw: String): Vitals? {
                val parts = raw.split(',')
                if (parts.size < 3) return null
                val hp = parts[0].toIntOrNull() ?: return null
                val mana = parts[1].toIntOrNull() ?: return null
                val moves = parts[2].toIntOrNull() ?: return null
                val tail = parts.drop(3).joinToString(",").trim()
                return Vitals(hp, mana, moves, tail.ifEmpty { null })
            }
        }
    }

    /** Text left after removing every prompt, and the last prompt's counts. */
    data class Stripped(val text: String, val vitals: Vitals?)

    /**
     * `<30h 100m 97v>` or `<-9h 102m 113v MORTALLY WOUNDED>`. Spaces optional
     * around the brackets. Words before `>` are the condition.
     */
    private val promptExpression = Regex("""<\s*(-?\d+)h\s+(-?\d+)m\s+(-?\d+)v([^<>]*)>""")

    private val experienceExpression = Regex("""(?i)^you gain (\d+) experience points?[!.]*$""")
    private val levelExpression = Regex("""(?i)^you raise a level!""")

    /**
     * Removes every prompt from [raw], including a negative count. The last
     * one supplies the vitals. Spaces and tabs after the prompt go with it;
     * ANSI next to the `>` stays so a reset still applies. Everything else is
     * kept byte for byte. An empty result means the line was only a prompt.
     */
    fun strip(raw: String): Stripped {
        val (plain, map) = strippingAnsi(raw)
        val matches = promptExpression.findAll(plain).toList()
        if (matches.isEmpty()) return Stripped(raw, null)
        var vitals: Vitals? = null
        val removals = ArrayList<IntRange>()
        for (match in matches) {
            val hp = match.groupValues[1].toIntOrNull() ?: continue
            val mana = match.groupValues[2].toIntOrNull() ?: continue
            val moves = match.groupValues[3].toIntOrNull() ?: continue
            val start = match.range.first
            val end = match.range.last + 1
            if (end <= start || end > map.size) continue
            val lower = map[start]
            val upper = map[end - 1] + 1
            vitals = Vitals(hp, mana, moves, match.groupValues[4].trim().ifEmpty { null })
            removals.add(lower until upper)
            removals.addAll(trailingSeparators(upper, raw))
        }
        if (removals.isEmpty()) return Stripped(raw, vitals)
        val out = StringBuilder(raw.length)
        var cursor = 0
        for (hole in merged(removals)) {
            if (cursor < hole.first) out.append(raw, cursor, hole.first)
            cursor = maxOf(cursor, hole.last + 1)
        }
        if (cursor < raw.length) out.append(raw, cursor, raw.length)
        val text = out.toString()
        if (text.isEmpty()) return Stripped("", vitals)
        val remainder = strippingAnsi(text).first
        val visible = remainder.any { it != '\n' && it != '\r' && it != ' ' && it != '\t' }
        if (visible) return Stripped(text, vitals)
        // Prompt plus its separator, or only a colour code. A newline is a blank line.
        if (remainder.any { it == '\n' || it == '\r' }) return Stripped(text, vitals)
        return Stripped("", vitals)
    }

    /**
     * Show HMV in scrollback (iOS PR #215): the line with each prompt left in
     * place, and a newline after a prompt that shares its line with more
     * text. A prompt at the end of the line, or already followed by a
     * newline, gets no second break. Spaces, tabs, a bare CR and colour codes
     * between `>` and that text stay where they were.
     */
    fun keepingPrompt(raw: String): String {
        val (plain, map) = strippingAnsi(raw)
        if (plain.isEmpty()) return raw
        val breaks = ArrayList<Int>()
        for (match in promptExpression.findAll(plain)) {
            val end = match.range.last + 1
            if (end <= 0 || end > plain.length) continue
            val breakAt = followingTextStart(map[end - 1] + 1, raw) ?: continue
            breaks.add(breakAt)
        }
        if (breaks.isEmpty()) return raw
        val out = StringBuilder(raw.length + breaks.size)
        var cursor = 0
        for (point in breaks) {
            if (point < cursor || point > raw.length) continue
            out.append(raw, cursor, point).append('\n')
            cursor = point
        }
        if (cursor < raw.length) out.append(raw, cursor, raw.length)
        return out.toString()
    }

    /** Where text after a prompt starts on the prompt's own line, else null. */
    private fun followingTextStart(start: Int, raw: String): Int? {
        var index = start
        while (index < raw.length) {
            val c = raw[index]
            if (c == ' ' || c == '\t' || c == '\r') {
                index++
                continue
            }
            if (c == '\u001B' && index + 1 < raw.length && raw[index + 1] == '[') {
                var cursor = index + 2
                while (cursor < raw.length) {
                    val k = raw[cursor]
                    cursor++
                    if (k.isLetter()) break
                }
                index = cursor
                continue
            }
            if (c == '\n') return null
            return index
        }
        return null
    }

    /** `Sorry, you are dead.` and `You are DEAD!!`, as the whole line. */
    fun announcesDeath(raw: String): Boolean {
        var folded = strippingAnsi(raw).first.trim().lowercase()
        folded = folded.trimEnd('.', '!').trim()
        return folded == "sorry, you are dead" || folded == "you are dead"
    }

    /**
     * Overlay words for awards, in order: `+87 XP!` for
     * `You gain 87 experience points!` and `LEVEL!` for a line starting
     * `You raise a level!`. The MUD text is not changed.
     */
    fun progressBanners(raw: String): List<String> {
        val plain = strippingAnsi(raw).first
        val banners = ArrayList<String>()
        for (piece in plain.split('\n', '\r')) {
            val visible = piece.trim()
            if (visible.isEmpty()) continue
            if (levelExpression.containsMatchIn(visible)) {
                banners.add("LEVEL!")
                continue
            }
            experienceExpression.find(visible)?.groupValues?.get(1)?.toIntOrNull()?.let {
                banners.add("+$it XP!")
            }
        }
        return banners
    }

    /**
     * `INCAPACITATED` or `STUNNED` from the game's downed sentence when the
     * prompt did not carry it. The last matching line wins.
     */
    fun announcedAlarm(raw: String): String? {
        val plain = strippingAnsi(strip(raw).text).first
        var label: String? = null
        for (line in plain.split('\n', '\r')) {
            if (line.isEmpty()) continue
            downedSentence(line)?.let { label = it }
        }
        return label
    }

    private fun downedSentence(raw: String): String? {
        val folded = raw.trim().lowercase().trimEnd('.', '!').trim()
        val collapsed = folded.replace(",", "").split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")
        return when (collapsed) {
            "you are incapacitated and will slowly die if not aided" -> "INCAPACITATED"
            "you are stunned but will probably regain consciousness again" -> "STUNNED"
            else -> null
        }
    }

    /** Spaces and tabs after the prompt. Colour codes are skipped, not removed; a newline stops. */
    private fun trailingSeparators(start: Int, raw: String): List<IntRange> {
        val ranges = ArrayList<IntRange>()
        var index = start
        while (index < raw.length) {
            val c = raw[index]
            if (c == ' ' || c == '\t') {
                val begin = index
                while (index < raw.length && (raw[index] == ' ' || raw[index] == '\t')) index++
                ranges.add(begin until index)
                continue
            }
            val afterCode = endOfCsi(raw, index) ?: break
            index = afterCode
        }
        return ranges
    }

    private fun endOfCsi(raw: String, index: Int): Int? {
        if (raw[index] != '\u001B') return null
        val bracket = index + 1
        if (bracket >= raw.length || raw[bracket] != '[') return null
        var cursor = bracket + 1
        while (cursor < raw.length) {
            val c = raw[cursor]
            cursor++
            if (c.isLetter()) return cursor
        }
        return cursor
    }

    private fun merged(ranges: List<IntRange>): List<IntRange> {
        val ordered = ranges.sortedBy { it.first }
        val result = ArrayList<IntRange>()
        for (range in ordered) {
            val last = result.lastOrNull()
            if (last != null && last.last + 1 >= range.first) {
                result[result.size - 1] = last.first..maxOf(last.last, range.last)
            } else {
                result.add(range)
            }
        }
        return result
    }

    /** Visible text plus, for each visible char, its index in [raw]. */
    internal fun strippingAnsi(raw: String): Pair<String, IntArray> {
        val plain = StringBuilder(raw.length)
        val map = IntArray(raw.length)
        var count = 0
        var index = 0
        while (index < raw.length) {
            if (raw[index] == '\u001B' && index + 1 < raw.length && raw[index + 1] == '[') {
                var cursor = index + 2
                while (cursor < raw.length) {
                    val c = raw[cursor]
                    cursor++
                    if (c.isLetter()) break
                }
                index = cursor
                continue
            }
            plain.append(raw[index])
            map[count++] = index
            index++
        }
        return plain.toString() to map.copyOf(count)
    }
}
