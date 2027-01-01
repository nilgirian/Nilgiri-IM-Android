package net.nilgiri.imclient.data.game

/**
 * Nilgiri-Raid #26. The big YOU ARE DEAD!, +N XP! and LEVEL! banners now play
 * in the 3D raid screen when the line arrives there. The same MUD output also
 * reaches the IM text session, so the text screen must not flash those lines
 * again, whether they arrive while the raid is open, when the player returns
 * to chat, or in a resume catch-up.
 *
 * Raid and IM lines are paired per visible line, in either arrival order:
 * - the raid shows a banner line first: it is owed to the IM copy, which is
 *   suppressed when it arrives;
 * - the IM copy arrives first while the raid screen is open: its banner is
 *   held back and the raid's later copy is not owed.
 * Normal text play is unchanged.
 */
class RaidBannerLedger {
    private val owedByIm = HashMap<String, Int>()
    private val heldByIm = HashMap<String, Int>()

    /** The 3D raid screen is on screen. */
    @Volatile
    var raidPresented: Boolean = false
        private set

    @Synchronized
    fun setRaidPresented(presented: Boolean) {
        raidPresented = presented
        if (!presented) heldByIm.clear()
    }

    /** The raid screen is about to show [line]. Banner words to play, in order. */
    @Synchronized
    fun raidShows(line: String): List<String> {
        val banners = ArrayList<String>()
        for (piece in pieces(line)) {
            val words = ArrayList<String>()
            if (HmvPrompt.announcesDeath(piece)) words.add("YOU ARE DEAD!")
            words.addAll(HmvPrompt.progressBanners(piece))
            if (words.isEmpty()) continue
            banners.addAll(words)
            val key = key(piece)
            val held = heldByIm[key] ?: 0
            if (held > 0) heldByIm[key] = held - 1 else owedByIm[key] = (owedByIm[key] ?: 0) + 1
        }
        return banners
    }

    /** A live IM line announces death. True when the text screen should not flash it. */
    @Synchronized
    fun suppressImDeath(text: String): Boolean {
        var suppress = false
        for (piece in pieces(HmvPrompt.strip(text).text)) {
            if (HmvPrompt.announcesDeath(piece) && imBannerLine(key(piece))) suppress = true
        }
        return suppress
    }

    /** Live IM award banners for [text], minus those the raid already showed or will show. */
    @Synchronized
    fun filterImProgress(text: String): List<String> {
        val kept = ArrayList<String>()
        for (piece in pieces(HmvPrompt.strip(text).text)) {
            val words = HmvPrompt.progressBanners(piece)
            if (words.isEmpty()) continue
            if (!imBannerLine(key(piece))) kept.addAll(words)
        }
        return kept
    }

    /**
     * A live IM prompt says DEAD without the death sentence on this line.
     * Held back while the raid is open or a raid death is still owed to its IM
     * copy. Does not consume the owed death; the sentence does.
     */
    @Synchronized
    fun suppressImPromptDeath(): Boolean {
        if (raidPresented) return true
        return owedByIm.any { (key, count) -> count > 0 && HmvPrompt.announcesDeath(key) }
    }

    private fun imBannerLine(key: String): Boolean {
        val owed = owedByIm[key] ?: 0
        if (owed > 0) {
            owedByIm[key] = owed - 1
            return true
        }
        if (raidPresented) {
            heldByIm[key] = (heldByIm[key] ?: 0) + 1
            return true
        }
        return false
    }

    companion object {
        val shared = RaidBannerLedger()

        /** ANSI and any HMV prompt removed, trimmed, lowercased. */
        fun key(raw: String): String =
            HmvPrompt.strippingAnsi(HmvPrompt.strip(raw).text).first.trim().lowercase()

        fun pieces(raw: String): List<String> =
            raw.replace("\r\n", "\n").replace('\r', '\n').split('\n')
    }
}
