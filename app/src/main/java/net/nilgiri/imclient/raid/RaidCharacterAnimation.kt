package net.nilgiri.imclient.raid

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

/** Actions a Mixamo raid character can play. Variants are picked at random per play. */
enum class RaidClipAction(val variants: List<String>, val loop: Boolean, val oneShot: Boolean) {
    idle(listOf("Idle"), loop = true, oneShot = false),
    walk(listOf("Walk"), loop = true, oneShot = false),
    strafeLeft(listOf("Strafe Walk Left"), loop = true, oneShot = false),
    strafeRight(listOf("Strafe Walk Right"), loop = true, oneShot = false),
    melee(listOf("Melee", "Melee - 02"), loop = false, oneShot = true),
    hit(listOf("Hit Reaction", "Hit Reaction - 02"), loop = false, oneShot = true),
    cast(listOf("Spell Cast"), loop = false, oneShot = true),
    death(listOf("Death", "Death - 02", "Death - 03"), loop = false, oneShot = false),
}

/** Which Mixamo model an entity uses, or null to keep the primitive shape. */
/**
 * [heightMeters] and [feetYMeters] are the skinned bind-pose bounds in glTF meters.
 * gltfio's asset bounding box is not used: it applies the mesh node transform, and these
 * skinned meshes sit under an Armature scaled by 0.01, so that box is 100x too small.
 */
enum class RaidCharacterModel(val assetPath: String, val heightMeters: Float, val feetYMeters: Float) {
    paladin("raid/characters/male_paladin.glb", 1.725f, 0f),
    arissa("raid/characters/female_arissa.glb", 1.790f, -0.003f),
    genericNpc("raid/characters/generic_npc.glb", 2.383f, 0f),
}

enum class RaidSex { male, female, unknown }

object RaidCharacterModels {
    /** Reference sizes: one factor for every model keeps their real relative heights. */
    const val PALADIN_HEIGHT_METERS = 1.73f
    const val NORMAL_MOB_HEIGHT = 5.0f
    val unitsPerMeter: Float get() = RaidMath.playerHeight.toFloat() / PALADIN_HEIGHT_METERS

    /** Model-space lowest point (meters) of each generic NPC death clip's final frame. */
    private val genericDeathEndY = mapOf(
        "Death" to -0.440f,
        "Death - 02" to -0.460f,
        "Death - 03" to -0.478f,
    )

    fun parseSex(sex: String?): RaidSex = when (sex?.trim()?.lowercase()) {
        "male" -> RaidSex.male
        "female" -> RaidSex.female
        else -> RaidSex.unknown
    }

    /**
     * Players: male -> Paladin, female -> Arissa, unknown (including the sandbox) -> Paladin.
     * Every NPC/mob, the boss, and mob corpses -> generic NPC. If that GLB is missing from assets,
     * the loader fails for it and the renderer keeps the cone.
     * Player corpses use their player's model.
     */
    fun modelFor(
        entity: RaidEntity,
        world: RaidWorld,
        mode: RaidPlayMode,
        sexOf: (RaidEntity) -> RaidSex = { parseSex(it.sex) },
    ): RaidCharacterModel? {
        val playerLike = entity.kind == RaidEntityKind.player || entity.isPlayerCorpse
        if (playerLike) {
            if (mode == RaidPlayMode.sandbox) return RaidCharacterModel.paladin
            return if (sexOf(entity) == RaidSex.female) RaidCharacterModel.arissa else RaidCharacterModel.paladin
        }
        return when (entity.kind) {
            RaidEntityKind.mob, RaidEntityKind.corpse -> RaidCharacterModel.genericNpc
            else -> null
        }
    }

    /** Bosses keep the relative bigness of their primitive: sandbox boss cone 10 vs. mob cone 5. */
    fun sizeMultiplier(entity: RaidEntity): Float =
        if (entity.kind == RaidEntityKind.mob && entity.isBoss && entity.height > 0.0) {
            (entity.height.toFloat() / NORMAL_MOB_HEIGHT).coerceAtLeast(1f)
        } else if (entity.isBoss) {
            2f
        } else {
            1f
        }

    fun scale(multiplier: Float = 1f): Float = unitsPerMeter * multiplier

    /**
     * Extra upward offset in model meters. The final corpse pose rests on the floor;
     * the correction eases in during the second half of the death animation.
     */
    fun deathLift(model: RaidCharacterModel, pose: RaidClipPose, duration: Float, feetY: Float): Float {
        if (model != RaidCharacterModel.genericNpc || pose.action != RaidClipAction.death) return 0f
        val endY = genericDeathEndY[pose.clip] ?: return 0f
        val full = (-(endY - feetY)).coerceAtLeast(0f)
        if (duration <= 0f) return full
        val t = ((pose.time / duration - 0.5f) / 0.5f).coerceIn(0f, 1f)
        return full * t * t * (3f - 2f * t)
    }
}

/** Locomotion inferred from how an entity moved since the last rendered frame. */
enum class RaidLocomotion { still, walk, strafeLeft, strafeRight }

object RaidLocomotionDetector {
    const val MIN_SPEED = 1.0

    /**
     * [dx], [dz]: world displacement. Forward is (cos facing, sin facing); the left strafe button
     * moves along (sin facing, -cos facing) (see [RaidMath.facingRelativeStrafe] with a negative value).
     */
    fun detect(dx: Double, dz: Double, dt: Double, facing: Double): RaidLocomotion {
        if (dt <= 1e-4) return RaidLocomotion.still
        val dist = hypot(dx, dz)
        if (dist / dt < MIN_SPEED || dist > 60.0) return RaidLocomotion.still
        val forward = dx * cos(facing) + dz * sin(facing)
        val left = dx * sin(facing) - dz * cos(facing)
        if (abs(left) > abs(forward) * 1.2) {
            return if (left > 0) RaidLocomotion.strafeLeft else RaidLocomotion.strafeRight
        }
        return RaidLocomotion.walk
    }
}

/** What the renderer should apply to a Filament animator this frame. */
data class RaidClipPose(
    val clip: String,
    val time: Float,
    val previousClip: String?,
    val previousTime: Float,
    /** 0 = fully previous clip, 1 = fully [clip]. */
    val blend: Float,
    val action: RaidClipAction,
)

/**
 * Per-character animation state machine. Pure Kotlin (no Filament) so it is unit-testable.
 * Priority: death > melee/cast/hit one-shots > locomotion (strafe, walk, idle).
 */
class RaidCharacterAnimator(private val random: Random = Random.Default) {
    var action: RaidClipAction = RaidClipAction.idle
        private set
    var clip: String = RaidClipAction.idle.variants.first()
        private set
    private var time = 0f
    private var previousClip: String? = null
    private var previousTime = 0f
    private var fade = 1f
    private var dead = false
    private var deathHeld = false

    fun play(next: RaidClipAction, restart: Boolean = false) {
        if (next == action && !restart) return
        previousClip = clip
        previousTime = time
        fade = 0f
        action = next
        clip = next.variants[if (next.variants.size == 1) 0 else random.nextInt(next.variants.size)]
        time = 0f
    }

    /** Snap straight to the end of a death clip (pre-existing corpses on initial room load). */
    fun holdDeathEnd(duration: Float) {
        if (!dead) {
            dead = true
            play(RaidClipAction.death)
        }
        time = duration
        deathHeld = true
        fade = 1f
        previousClip = null
    }

    /** Play a random death clip from t = 0 without crossfading from idle (e.g. a corpse that just replaced a dying mob or player). */
    fun startDeathFromBeginning() {
        dead = true
        deathHeld = false
        action = RaidClipAction.death
        clip = RaidClipAction.death.variants[random.nextInt(RaidClipAction.death.variants.size)]
        time = 0f
        fade = 1f
        previousClip = null
    }

    fun setDead(isDead: Boolean) {
        if (isDead && !dead) {
            dead = true
            deathHeld = false
            play(RaidClipAction.death)
        } else if (!isDead && dead) {
            dead = false
            deathHeld = false
            play(RaidClipAction.idle)
        }
    }

    fun triggerMelee() { if (!dead) play(RaidClipAction.melee, restart = true) }
    fun triggerCast() { if (!dead) play(RaidClipAction.cast, restart = true) }
    fun triggerHit() {
        if (dead) return
        // Don't restart a hit reaction that is still playing from the same exchange.
        if (action == RaidClipAction.hit && time < 0.25f) return
        play(RaidClipAction.hit, restart = true)
    }

    /** Smoothed locomotion playback rate; kept across frames so cadence changes don't flicker. */
    var playbackRate: Float = 1f
        private set

    /**
     * Advance by [dt] seconds. [durationOf] gives a clip's length in seconds.
     * [locomotionSpeed] is the smoothed ground speed in ft/s.
     * [naturalWalkSpeed] / [naturalStrafeSpeed] are the ground speeds (ft/s) at which this model's
     * clips, played at 1x, keep the planted foot still.
     */
    fun advance(
        dt: Float,
        locomotion: RaidLocomotion,
        locomotionSpeed: Double,
        naturalWalkSpeed: Double,
        durationOf: (String) -> Float,
        naturalStrafeSpeed: Double = naturalWalkSpeed,
    ): RaidClipPose {
        if (!dead) {
            val oneShotDone = action.oneShot && time >= durationOf(clip)
            if (!action.oneShot || oneShotDone) {
                val loco = when (locomotion) {
                    RaidLocomotion.still -> RaidClipAction.idle
                    RaidLocomotion.walk -> RaidClipAction.walk
                    RaidLocomotion.strafeLeft -> RaidClipAction.strafeLeft
                    RaidLocomotion.strafeRight -> RaidClipAction.strafeRight
                }
                if (action != loco) play(loco)
            }
        }
        val locomoting = action == RaidClipAction.walk || action == RaidClipAction.strafeLeft || action == RaidClipAction.strafeRight
        if (locomoting && !dead) {
            val natural = if (action == RaidClipAction.walk) naturalWalkSpeed else naturalStrafeSpeed
            val target = RaidGait.playbackRate(locomotionSpeed, natural)
            playbackRate = RaidGait.smoothRate(playbackRate, target, dt)
        } else {
            playbackRate = 1f
        }
        if (!(dead && deathHeld)) {
            time += dt * playbackRate
        }
        val duration = durationOf(clip)
        if (action.loop) {
            if (duration > 0f) time %= duration
        } else if (time > duration) {
            time = duration
        }
        if (previousClip != null) {
            previousTime += dt
            val prevDuration = durationOf(previousClip!!)
            if (prevDuration > 0f) previousTime %= prevDuration
            fade += dt / CROSSFADE_SECONDS
            if (fade >= 1f) {
                fade = 1f
                previousClip = null
            }
        }
        return RaidClipPose(clip, time, previousClip, previousTime, fade, action)
    }

    companion object {
        const val CROSSFADE_SECONDS = 0.18f
    }
}


/**
 * Interpolated position and smoothed locomotion sampled at render rate (60 Hz)
 * from discrete authoritative updates (e.g. 25 Hz live server ticks).
 */
data class RaidSmoothedMotion(
    val x: Double,
    val z: Double,
    val locomotion: RaidLocomotion,
    val speed: Double,
)

/**
 * Pure, rendering-free live position interpolator and velocity smoother.
 * Smooths 25 Hz server positions across 60 Hz frames and measures speed over
 * the actual server-sample interval so walk playback stays at normal speed.
 */
class RaidEntityMotionSmoother {
    private data class Entry(
        var prevX: Double,
        var prevZ: Double,
        var targetX: Double,
        var targetZ: Double,
        var segmentStart: Double,
        var duration: Double,
        var lastMoveAt: Double?,
        var speed: Double,
        var locomotion: RaidLocomotion,
        var lastIngestAt: Double,
    )

    private val entries = mutableMapOf<String, Entry>()

    fun remove(id: String) {
        entries.remove(id)
    }

    fun removeAll() {
        entries.clear()
    }

    fun ingest(
        id: String,
        x: Double,
        z: Double,
        facing: Double,
        now: Double,
        tickInterval: Double,
        interpolate: Boolean,
    ) {
        val clampedInterval = tickInterval.coerceAtLeast(0.01)
        val entry = entries[id]
        if (entry == null) {
            entries[id] = Entry(
                prevX = x, prevZ = z,
                targetX = x, targetZ = z,
                segmentStart = now,
                duration = clampedInterval,
                lastMoveAt = null,
                speed = 0.0,
                locomotion = RaidLocomotion.still,
                lastIngestAt = now,
            )
            return
        }

        val dx = x - entry.targetX
        val dz = z - entry.targetZ
        val dist = kotlin.math.hypot(dx, dz)

        if (dist >= 20.0) {
            entry.prevX = x
            entry.prevZ = z
            entry.targetX = x
            entry.targetZ = z
            entry.segmentStart = now
            entry.duration = clampedInterval
            entry.lastMoveAt = null
            entry.speed = 0.0
            entry.locomotion = RaidLocomotion.still
            entry.lastIngestAt = now
            return
        }

        if (!interpolate) {
            val dt = now - entry.lastIngestAt
            if (dt > 1e-4) {
                val loco = RaidLocomotionDetector.detect(dx, dz, dt, facing)
                if (loco != RaidLocomotion.still) {
                    entry.locomotion = loco
                    entry.speed = dist / dt
                    entry.lastMoveAt = now
                } else {
                    entry.locomotion = RaidLocomotion.still
                    entry.speed = 0.0
                }
            }
            entry.prevX = x
            entry.prevZ = z
            entry.targetX = x
            entry.targetZ = z
            entry.segmentStart = now
            entry.duration = clampedInterval
            entry.lastIngestAt = now
            return
        }

        if (dist > 1e-4) {
            val (curX, curZ) = interpolatedPosition(entry, now)
            val lastMove = entry.lastMoveAt
            val sampleDt = if (lastMove != null) {
                (now - lastMove).coerceIn(clampedInterval * 0.5, 0.25)
            } else {
                clampedInterval
            }
            entry.prevX = curX
            entry.prevZ = curZ
            entry.targetX = x
            entry.targetZ = z
            entry.segmentStart = now
            // Slight buffer (> 1 tick) absorbs network arrival jitter without stalling between 25 Hz ticks.
            entry.duration = clampedInterval * 1.25
            entry.speed = dist / sampleDt
            val loco = RaidLocomotionDetector.detect(dx, dz, sampleDt, facing)
            entry.locomotion = if (loco != RaidLocomotion.still) loco else RaidLocomotion.walk
            entry.lastMoveAt = now
        }
        entry.lastIngestAt = now
    }

    fun sample(
        id: String,
        fallbackX: Double,
        fallbackZ: Double,
        animState: RaidAnimState,
        isFallen: Boolean,
        now: Double,
        tickInterval: Double,
        interpolate: Boolean,
        referenceSpeed: Double = RaidMath.walkSpeed,
    ): RaidSmoothedMotion {
        val entry = entries[id] ?: return RaidSmoothedMotion(fallbackX, fallbackZ, RaidLocomotion.still, 0.0)
        val (x, z) = if (interpolate) interpolatedPosition(entry, now) else (entry.targetX to entry.targetZ)
        if (isFallen) {
            return RaidSmoothedMotion(x, z, RaidLocomotion.still, 0.0)
        }
        if (!interpolate) {
            return RaidSmoothedMotion(x, z, entry.locomotion, entry.speed)
        }
        val hold = (tickInterval * 2.5).coerceAtLeast(0.12)
        val lastMove = entry.lastMoveAt
        val withinHold = lastMove != null && (now - lastMove) <= hold
        if (withinHold && entry.speed > 0.5 && entry.locomotion != RaidLocomotion.still) {
            return RaidSmoothedMotion(x, z, entry.locomotion, entry.speed)
        }
        if (animState == RaidAnimState.walk) {
            return RaidSmoothedMotion(x, z, RaidLocomotion.walk, referenceSpeed)
        }
        return RaidSmoothedMotion(x, z, RaidLocomotion.still, 0.0)
    }

    private fun interpolatedPosition(entry: Entry, now: Double): Pair<Double, Double> {
        if (entry.duration <= 1e-6) return entry.targetX to entry.targetZ
        val t = ((now - entry.segmentStart) / entry.duration).coerceIn(0.0, 1.0)
        return (entry.prevX + (entry.targetX - entry.prevX) * t) to
            (entry.prevZ + (entry.targetZ - entry.prevZ) * t)
    }
}

/**
 * Natural ground speeds (ft/s) of each model's in-place Mixamo locomotion clips at playback rate 1x.
 * Measured from the planted foot's backward slide during stance, scaled to game feet
 * (6 ft player / 1.73 m Paladin). Walk clip: 1.10 s cycle.
 */
object RaidGait {
    const val MIN_RATE = 0.6f
    const val MAX_RATE = 2.0f
    /** Time constant (s) of the exponential smoothing applied to the playback rate. */
    const val RATE_SMOOTHING_SECONDS = 0.15f

    fun naturalWalkSpeed(model: RaidCharacterModel, sizeMultiplier: Float = 1f): Double {
        val base = when (model) {
            RaidCharacterModel.paladin -> 4.5
            RaidCharacterModel.arissa -> 4.8
            RaidCharacterModel.genericNpc -> 4.2
        }
        return base * kotlin.math.max(sizeMultiplier, 0.1f).toDouble()
    }

    fun naturalStrafeSpeed(model: RaidCharacterModel, sizeMultiplier: Float = 1f): Double {
        val base = when (model) {
            RaidCharacterModel.paladin -> 3.7
            RaidCharacterModel.arissa -> 3.8
            RaidCharacterModel.genericNpc -> 3.7
        }
        return base * kotlin.math.max(sizeMultiplier, 0.1f).toDouble()
    }

    /** Playback rate that matches foot cadence to ground speed, clamped to a sane range. */
    fun playbackRate(groundSpeed: Double, naturalSpeed: Double): Float {
        if (!groundSpeed.isFinite() || !naturalSpeed.isFinite() || naturalSpeed <= 0.0 || groundSpeed <= 0.0) return 1f
        return (groundSpeed / naturalSpeed).toFloat().coerceIn(MIN_RATE, MAX_RATE)
    }

    /** Exponential approach of [current] toward [target] over [dt] seconds. */
    fun smoothRate(current: Float, target: Float, dt: Float): Float {
        if (dt <= 0f) return current
        val alpha = 1f - kotlin.math.exp(-dt / RATE_SMOOTHING_SECONDS)
        return current + (target - current) * alpha
    }
}
