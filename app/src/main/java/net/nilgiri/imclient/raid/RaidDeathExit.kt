package net.nilgiri.imclient.raid

import net.nilgiri.imclient.data.game.HmvPrompt

/**
 * Keeps the 3D raid on screen after the local player dies, so the death
 * animation can finish and the red "YOU ARE DEAD!" banner can be seen
 * before the view returns to chat.
 *
 * The raid service ends a dead player's raid right away: a lone death (or the
 * last living player dying) ends it with "wipe", and a death while others
 * still live removes the player and ends it with "left". The MUD's death
 * text is not relayed to the raid socket after that, so the client detects
 * the death itself and shows the banner.
 */
object RaidDeathExit {
    /** Seconds the raid stays visible after the death animation finishes. */
    const val HOLD_AFTER_ANIMATION = 1.0
    /** Used when the death clip's length is not known yet. */
    const val FALLBACK_CLIP_DURATION = 2.5
    /** Longest the raid may stay up after the death, so a broken clip cannot trap the player. */
    const val MAXIMUM_DELAY = 6.0

    /**
     * Delay from the death until the raid view closes: the rest of the death
     * clip plus [HOLD_AFTER_ANIMATION], capped at [MAXIMUM_DELAY].
     * [clipDuration] is the loaded clip's length (null or <= 0 when unknown);
     * [elapsed] is how far into the clip the animation already is.
     */
    fun delay(clipDuration: Double?, elapsed: Double = 0.0): Double {
        val duration = if (clipDuration != null && clipDuration.isFinite() && clipDuration > 0.0) {
            clipDuration
        } else {
            FALLBACK_CLIP_DURATION
        }
        val played = if (elapsed.isFinite()) elapsed.coerceIn(0.0, duration) else 0.0
        return minOf(MAXIMUM_DELAY, duration - played + HOLD_AFTER_ANIMATION)
    }

    /** True for the local player's own death sentences. */
    fun isLocalDeathLine(line: String): Boolean = HmvPrompt.announcesDeath(line)
}

/** Death clip progress of the local model, read from the loaded clip. */
data class RaidDeathClipProgress(val duration: Double, val elapsed: Double)
