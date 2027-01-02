package net.nilgiri.imclient.ui.screens

internal data class AwardBanner(
    val id: Int,
    val message: String,
    val lift: Int = 0,
    val fading: Boolean = false,
)

/**
 * Stack of XP and level banners, oldest to newest. Same rules as iOS AwardStack.
 * An award keeps the primary (center) slot for at least [MIN_PRIMARY_MS]; awards
 * that arrive sooner wait in [queued] and are promoted in order.
 * Times are monotonic milliseconds.
 */
internal data class AwardStack(
    val entries: List<AwardBanner> = emptyList(),
    /** Awards waiting behind the death banner. */
    val waiting: List<String> = emptyList(),
    /** Awards that arrived before the primary award had its minimum time. */
    val queued: List<String> = emptyList(),
    val deathActive: Boolean = false,
    /** When the current primary award took the primary slot. */
    val primarySinceMs: Long? = null,
    val nextId: Int = 1,
) {
    /** The primary award, if one is showing in the center slot. */
    val primary: AwardBanner? get() = entries.lastOrNull()?.takeIf { it.lift == 0 }

    /** Adds an award at [nowMs]. It waits if death is showing or the primary award is too new. */
    fun add(message: String, nowMs: Long): AwardStack {
        if (deathActive) return copy(waiting = (waiting + message).takeLast(MAX_VISIBLE))
        if (!canTakePrimary(nowMs) || queued.isNotEmpty()) return copy(queued = queued + message)
        return show(message, nowMs)
    }

    /** Milliseconds until the next queued award may take the primary slot, or null if none is due. */
    fun timeUntilPromotionMs(nowMs: Long): Long? {
        if (deathActive || queued.isEmpty()) return null
        val since = primarySinceMs
        if (primary == null || since == null) return 0L
        return (MIN_PRIMARY_MS - (nowMs - since)).coerceAtLeast(0L)
    }

    /** Promotes the next queued award if the primary award has had its minimum time. */
    fun promoteQueued(nowMs: Long): AwardStack {
        if (deathActive || queued.isEmpty() || !canTakePrimary(nowMs)) return this
        return copy(queued = queued.drop(1)).show(queued.first(), nowMs)
    }

    private fun canTakePrimary(nowMs: Long): Boolean {
        val since = primarySinceMs
        if (primary == null || since == null) return true
        return nowMs - since >= MIN_PRIMARY_MS
    }

    private fun show(message: String, nowMs: Long): AwardStack {
        val moved = entries
            .map { it.copy(lift = it.lift + 1, fading = true) }
            .filter { it.lift < MAX_VISIBLE }
        return copy(
            entries = moved + AwardBanner(nextId, message),
            nextId = nextId + 1,
            primarySinceMs = nowMs,
        )
    }

    fun beginFade(id: Int): AwardStack = copy(
        entries = entries.map { if (it.id == id && it.lift == 0) it.copy(fading = true) else it },
    )

    fun remove(id: Int): AwardStack = copy(entries = entries.filterNot { it.id == id })

    /**
     * Death takes priority. The award currently holding, then any awards queued
     * behind it, are shown again after the death banner.
     */
    fun beginDeath(): AwardStack {
        if (deathActive) return this
        var held = waiting
        primary?.takeIf { !it.fading }?.let { held = (held + it.message).takeLast(MAX_VISIBLE) }
        for (message in queued) held = (held + message).takeLast(MAX_VISIBLE)
        return copy(entries = emptyList(), waiting = held, queued = emptyList(), primarySinceMs = null, deathActive = true)
    }

    /**
     * Releases the awards held during the death banner at [nowMs]. The first
     * takes the primary slot; the rest queue behind it.
     */
    fun endDeath(nowMs: Long): AwardStack {
        var next = copy(waiting = emptyList(), deathActive = false)
        for (message in waiting) next = next.add(message, nowMs)
        return next
    }

    companion object {
        const val MAX_VISIBLE = 3
        const val STACK_MS = 400
        const val MIN_PRIMARY_MS = 800L
    }
}
