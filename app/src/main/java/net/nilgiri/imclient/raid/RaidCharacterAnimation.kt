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

    /**
     * Advance by [dt] seconds. [durationOf] gives a clip's length in seconds.
     * [locomotionSpeed] is world units per second; walk playback scales with it.
     */
    fun advance(
        dt: Float,
        locomotion: RaidLocomotion,
        locomotionSpeed: Double,
        referenceSpeed: Double,
        durationOf: (String) -> Float,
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
        var rate = 1f
        if ((action == RaidClipAction.walk || action == RaidClipAction.strafeLeft || action == RaidClipAction.strafeRight) &&
            referenceSpeed > 0.0 && locomotionSpeed > 0.0
        ) {
            rate = (locomotionSpeed / referenceSpeed).toFloat().coerceIn(0.6f, 1.6f)
        }
        if (!(dead && deathHeld)) {
            time += dt * rate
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
