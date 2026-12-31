package net.nilgiri.imclient.raid

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.random.Random

class RaidCharacterAnimationTest {
    private val durations = mapOf(
        "Idle" to 3.2f, "Walk" to 1.1f, "Strafe Walk Left" to 1.3f, "Strafe Walk Right" to 1.13f,
        "Melee" to 1.0f, "Melee - 02" to 2.67f, "Hit Reaction" to 0.77f, "Hit Reaction - 02" to 2.0f,
        "Spell Cast" to 3.37f, "Death" to 2.57f, "Death - 02" to 3.17f, "Death - 03" to 2.97f,
    )
    private val durationOf: (String) -> Float = { durations.getValue(it) }

    private fun RaidCharacterAnimator.step(seconds: Float, loco: RaidLocomotion = RaidLocomotion.still, speed: Double = 0.0) =
        advance(seconds, loco, speed, 24.0, durationOf)

    @Test
    fun locomotionFollowsMovement() {
        val a = RaidCharacterAnimator(Random(1))
        assertEquals(RaidClipAction.idle, a.step(0.016f).action)
        assertEquals("Walk", a.step(0.016f, RaidLocomotion.walk, 24.0).clip)
        assertEquals("Strafe Walk Left", a.step(0.016f, RaidLocomotion.strafeLeft, 24.0).clip)
        assertEquals("Strafe Walk Right", a.step(0.016f, RaidLocomotion.strafeRight, 24.0).clip)
        assertEquals("Idle", a.step(0.016f).clip)
    }

    @Test
    fun crossfadeBlendsOverTime() {
        val a = RaidCharacterAnimator(Random(1))
        a.step(0.016f)
        val start = a.step(0.016f, RaidLocomotion.walk, 24.0)
        assertEquals("Idle", start.previousClip)
        assertTrue(start.blend < 0.2f)
        val end = a.step(0.2f, RaidLocomotion.walk, 24.0)
        assertEquals(null, end.previousClip)
        assertEquals(1f, end.blend)
    }

    @Test
    fun meleeIsOneShotThenReturnsToLocomotion() {
        val a = RaidCharacterAnimator(Random(2))
        a.triggerMelee()
        val pose = a.step(0.016f, RaidLocomotion.walk, 24.0)
        assertEquals(RaidClipAction.melee, pose.action)
        assertTrue(pose.clip.startsWith("Melee"))
        var t = 0f
        while (t < 3f && a.action == RaidClipAction.melee) {
            a.step(0.05f, RaidLocomotion.walk, 24.0)
            t += 0.05f
        }
        assertEquals(RaidClipAction.walk, a.action)
    }

    @Test
    fun deathPlaysOnceAndHoldsLastFrame() {
        val a = RaidCharacterAnimator(Random(3))
        a.setDead(true)
        assertEquals(RaidClipAction.death, a.action)
        repeat(200) { a.step(0.05f, RaidLocomotion.walk, 24.0) }
        val pose = a.step(0.05f)
        assertEquals(RaidClipAction.death, pose.action)
        assertEquals(durationOf(pose.clip), pose.time)
        a.triggerMelee()
        assertEquals(RaidClipAction.death, a.action)
    }

    @Test
    fun corpseStartsAtEndOfDeath() {
        val a = RaidCharacterAnimator(Random(4))
        a.holdDeathEnd(Float.MAX_VALUE / 4f)
        val pose = a.step(0.05f)
        assertEquals(RaidClipAction.death, pose.action)
        assertEquals(durationOf(pose.clip), pose.time)
    }

    @Test
    fun variantsAreAllUsed() {
        val seen = mutableSetOf<String>()
        val a = RaidCharacterAnimator(Random(5))
        repeat(60) {
            a.triggerMelee()
            seen += a.clip
        }
        assertEquals(setOf("Melee", "Melee - 02"), seen)
    }

    @Test
    fun strafeDetectionUsesFacing() {
        // Facing +X: left strafe moves toward -Z.
        assertEquals(RaidLocomotion.strafeLeft, RaidLocomotionDetector.detect(0.0, -0.4, 0.016, 0.0))
        assertEquals(RaidLocomotion.strafeRight, RaidLocomotionDetector.detect(0.0, 0.4, 0.016, 0.0))
        assertEquals(RaidLocomotion.walk, RaidLocomotionDetector.detect(0.4, 0.0, 0.016, 0.0))
        assertEquals(RaidLocomotion.walk, RaidLocomotionDetector.detect(-0.4, 0.0, 0.016, 0.0))
        // Facing +Z: forward is +Z, left is +X.
        assertEquals(RaidLocomotion.strafeLeft, RaidLocomotionDetector.detect(0.4, 0.0, 0.016, PI / 2))
        assertEquals(RaidLocomotion.still, RaidLocomotionDetector.detect(0.0, 0.0, 0.016, 0.0))
        assertNotEquals(RaidLocomotion.still, RaidLocomotionDetector.detect(0.3, 0.1, 0.016, 0.0))
    }

    @Test
    fun modelChoice() {
        val world = RaidWorld.room1202Sandbox("Sin")
        val player = world.entities.first { it.kind == RaidEntityKind.player }
        val fido = world.entities.first { it.kind == RaidEntityKind.mob && !it.isBoss }
        val boss = world.entities.first { it.isBoss }
        for (mode in listOf(RaidPlayMode.sandbox, RaidPlayMode.live)) {
            assertEquals(RaidCharacterModel.paladin, RaidCharacterModels.modelFor(player, world, mode))
            assertEquals(RaidCharacterModel.genericNpc, RaidCharacterModels.modelFor(fido, world, mode))
            assertEquals(RaidCharacterModel.genericNpc, RaidCharacterModels.modelFor(boss, world, mode))
        }
        assertEquals(
            RaidCharacterModel.arissa,
            RaidCharacterModels.modelFor(player, world, RaidPlayMode.live) { RaidSex.female },
        )
        assertEquals(
            RaidCharacterModel.paladin,
            RaidCharacterModels.modelFor(player, world, RaidPlayMode.live) { RaidSex.male },
        )
    }
}
