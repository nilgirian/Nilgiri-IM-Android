package net.nilgiri.imclient.ui.screens

internal data class AwardBanner(
    val id: Int,
    val message: String,
    val lift: Int = 0,
    val fading: Boolean = false,
)

/** Stack of XP and level banners, oldest to newest. Same rules as iOS AwardStack. */
internal data class AwardStack(
    val entries: List<AwardBanner> = emptyList(),
    val waiting: List<String> = emptyList(),
    val deathActive: Boolean = false,
    val nextId: Int = 1,
) {
    fun add(message: String): AwardStack {
        if (deathActive) return copy(waiting = (waiting + message).takeLast(MAX_VISIBLE))
        val moved = entries
            .map { it.copy(lift = it.lift + 1, fading = true) }
            .filter { it.lift < MAX_VISIBLE }
        return copy(entries = moved + AwardBanner(nextId, message), nextId = nextId + 1)
    }

    fun beginFade(id: Int): AwardStack = copy(
        entries = entries.map { if (it.id == id && it.lift == 0) it.copy(fading = true) else it },
    )

    fun remove(id: Int): AwardStack = copy(entries = entries.filterNot { it.id == id })

    /** Death takes priority. The award currently holding is shown again after the death banner. */
    fun beginDeath(): AwardStack {
        if (deathActive) return this
        val current = entries.lastOrNull()?.takeIf { it.lift == 0 && !it.fading }
        val held = if (current != null) (waiting + current.message).takeLast(MAX_VISIBLE) else waiting
        return copy(entries = emptyList(), waiting = held, deathActive = true)
    }

    fun endDeath(): AwardStack {
        var next = copy(waiting = emptyList(), deathActive = false)
        for (message in waiting) next = next.add(message)
        return next
    }

    companion object {
        const val MAX_VISIBLE = 3
        const val STACK_MS = 400
    }
}
