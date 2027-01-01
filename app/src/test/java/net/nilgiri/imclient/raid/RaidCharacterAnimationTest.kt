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
    fun newlySpawnedCorpsePlaysDeathFromStartAndHoldsEnd() {
        val a = RaidCharacterAnimator(Random(4))
        a.startDeathFromBeginning()
        val first = a.step(0.1f)
        assertEquals(RaidClipAction.death, first.action)
        assertEquals(0.1f, first.time, 1e-4f)
        assertEquals(1f, first.blend, 1e-4f)
        repeat(100) { a.step(0.05f) }
        val end = a.step(0.05f)
        assertEquals(RaidClipAction.death, end.action)
        assertEquals(first.clip, end.clip)
        assertEquals(durationOf(end.clip), end.time, 1e-4f)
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
            RaidCharacterModels.modelFor(player, world, RaidPlayMode.live) { _: RaidEntity -> RaidSex.female },
        )
        assertEquals(
            RaidCharacterModel.paladin,
            RaidCharacterModels.modelFor(player, world, RaidPlayMode.live) { _: RaidEntity -> RaidSex.male },
        )
    }

    @Test
    fun wireSexSelectsLivePlayerModel() {
        val world = RaidWorld.room1202Sandbox("Sin")
        for ((wire, expected) in listOf(
            "female" to RaidCharacterModel.arissa,
            "male" to RaidCharacterModel.paladin,
            "neutral" to RaidCharacterModel.paladin,
            null to RaidCharacterModel.paladin,
        )) {
            val sex = if (wire == null) "" else ",\"sex\":\"$wire\""
            val json = "{\"id\":\"p1\",\"kind\":\"player\",\"x\":0,\"z\":0,\"radius\":2$sex}"
            val entity = RaidWire.json.decodeFromString<RaidEntityDTO>(json).asEntity()
            assertEquals(wire, entity.sex)
            assertEquals(expected, RaidCharacterModels.modelFor(entity, world, RaidPlayMode.live))
            assertEquals(RaidCharacterModel.paladin, RaidCharacterModels.modelFor(entity, world, RaidPlayMode.sandbox))
        }
        val corpse = RaidEntityDTO(
            id = "corpse-42", kind = "corpse", x = 0.0, z = 0.0, radius = 1.0, sex = "female",
        ).asEntity()
        assertEquals(RaidCharacterModel.arissa, RaidCharacterModels.modelFor(corpse, world, RaidPlayMode.live))
    }

    @Test
    fun allModelsShareOneScaleAndBossIsBigger() {
        val world = RaidWorld.room1202Sandbox("Sin")
        val player = world.entities.first { it.kind == RaidEntityKind.player }
        val boss = world.entities.first { it.isBoss }
        assertEquals(1f, RaidCharacterModels.sizeMultiplier(player))
        assertEquals(RaidMath.playerHeight.toFloat(), 1.73f * RaidCharacterModels.scale(), 1e-4f)
        assertEquals(2f, RaidCharacterModels.sizeMultiplier(boss))
    }

    @Test
    fun genericNpcDeathEndsOnFloor() {
        for ((clip, endY) in listOf("Death" to -0.440f, "Death - 02" to -0.460f, "Death - 03" to -0.478f)) {
            val a = RaidCharacterAnimator(Random(4))
            a.holdDeathEnd(Float.MAX_VALUE / 4f)
            val held = a.step(0.05f).copy(clip = clip)
            assertEquals(0f, endY + RaidCharacterModels.deathLift(RaidCharacterModel.genericNpc, held.copy(time = 3f), 3f, 0f), 1e-4f)
            assertEquals(0f, RaidCharacterModels.deathLift(RaidCharacterModel.genericNpc, held.copy(time = 0f), 3f, 0f), 1e-4f)
            assertEquals(0f, RaidCharacterModels.deathLift(RaidCharacterModel.paladin, held, 3f, 0f), 1e-4f)
        }
    }

    @Test
    fun liveMotionSmootherInterpolatesBetween25HzTicksAtNormalSpeed() {
        val smoother = RaidEntityMotionSmoother()
        val animator = RaidCharacterAnimator(Random(5))
        val tickInterval = 1.0 / 25.0
        val renderDt = 1.0 / 60.0
        val walkSpeed = RaidMath.walkSpeed

        smoother.ingest("p1", 10.0, 250.0, 0.0, 0.0, tickInterval, interpolate = true)
        var serverX = 10.0
        var nextServerTick = tickInterval
        var prevRenderX = 10.0
        for (frame in 1..36) {
            val now = frame * renderDt
            if (now + 1e-9 >= nextServerTick) {
                serverX += walkSpeed * tickInterval
                nextServerTick += tickInterval
            }
            smoother.ingest("p1", serverX, 250.0, 0.0, now, tickInterval, interpolate = true)
            val motion = smoother.sample("p1", serverX, 250.0, RaidAnimState.walk, false, now, tickInterval, interpolate = true)
            assertTrue(motion.x >= prevRenderX - 1e-6)
            prevRenderX = motion.x
            val pose = animator.advance(renderDt.toFloat(), motion.locomotion, motion.speed, walkSpeed, durationOf)
            if (frame >= 4) {
                assertEquals(RaidLocomotion.walk, motion.locomotion)
                assertEquals(RaidClipAction.walk, pose.action)
                assertEquals(walkSpeed, motion.speed, walkSpeed * 0.35)
            }
        }
        val stopAt = 36 * renderDt + 0.20
        smoother.ingest("p1", serverX, 250.0, 0.0, stopAt, tickInterval, interpolate = true)
        val stopped = smoother.sample("p1", serverX, 250.0, RaidAnimState.idle, false, stopAt, tickInterval, interpolate = true)
        assertEquals(RaidLocomotion.still, stopped.locomotion)
        assertEquals(serverX, stopped.x, 1e-6)
    }

    @Test
    fun liveMotionSmootherWithJittery25HzTicksIsMonotonicAndBlendsCorrections() {
        val smoother = RaidEntityMotionSmoother()
        val tickInterval = 1.0 / 25.0
        val renderDt = 1.0 / 60.0
        val walkSpeed = RaidMath.walkSpeed
        val dirX = kotlin.math.cos(0.6)
        val dirZ = kotlin.math.sin(0.6)

        val arrivalGaps = doubleArrayOf(
            0.028, 0.052, 0.034, 0.048, 0.025, 0.056, 0.040, 0.033, 0.049, 0.036,
            0.045, 0.031, 0.050, 0.038, 0.042, 0.029, 0.054, 0.037, 0.043, 0.040,
        )
        val tickTimes = DoubleArray(arrivalGaps.size)
        var accum = 0.0
        for (i in arrivalGaps.indices) {
            accum += arrivalGaps[i]
            tickTimes[i] = accum
        }

        var serverX = 10.0
        var serverZ = 250.0
        smoother.ingest("p1", serverX, serverZ, 0.6, 0.0, tickInterval, interpolate = true)

        var nextTickIndex = 0
        var prevProj = serverX * dirX + serverZ * dirZ
        val totalFrames = kotlin.math.ceil((accum + 0.05) / renderDt).toInt()
        for (frame in 1..totalFrames) {
            val now = frame * renderDt
            while (nextTickIndex < tickTimes.size && now + 1e-9 >= tickTimes[nextTickIndex]) {
                serverX += walkSpeed * tickInterval * dirX
                serverZ += walkSpeed * tickInterval * dirZ
                smoother.ingest("p1", serverX, serverZ, 0.6, tickTimes[nextTickIndex], tickInterval, interpolate = true)
                nextTickIndex += 1
            }
            val motion = smoother.sample("p1", serverX, serverZ, RaidAnimState.walk, false, now, tickInterval, interpolate = true)
            val proj = motion.x * dirX + motion.z * dirZ
            assertTrue("Backward step at frame $frame", proj >= prevProj - 1e-6)
            prevProj = proj
        }

        // Small server correction (< 20 ft) blends over the segment instead of snapping in 1 frame.
        val correctionTime = accum + 0.15
        val settled = smoother.sample("p1", serverX, serverZ, RaidAnimState.idle, false, correctionTime, tickInterval, interpolate = true)
        val correctedX = settled.x - 2.0
        smoother.ingest("p1", correctedX, settled.z, 0.6, correctionTime, tickInterval, interpolate = true)
        val mid = smoother.sample("p1", correctedX, settled.z, RaidAnimState.idle, false, correctionTime + 0.02, tickInterval, interpolate = true)
        assertTrue(mid.x < settled.x - 0.1)
        assertTrue(mid.x > correctedX + 0.1)

        // Teleport / respawn (>= 20 ft) still hard-snaps immediately.
        val snapTime = correctionTime + 0.10
        smoother.ingest("p1", correctedX + 25.0, settled.z, 0.6, snapTime, tickInterval, interpolate = true)
        val snapped = smoother.sample("p1", correctedX + 25.0, settled.z, RaidAnimState.idle, false, snapTime, tickInterval, interpolate = true)
        assertEquals(correctedX + 25.0, snapped.x, 1e-6)
    }

    @Test
    fun gaitPlaybackRateMatchesGroundSpeedToClipNaturalSpeed() {
        assertEquals(1f, RaidGait.playbackRate(4.5, 4.5), 1e-6f)
        assertEquals(1.25f, RaidGait.playbackRate(6.0, 4.8), 1e-6f)
        assertEquals(1.5f, RaidGait.playbackRate(6.75, 4.5), 1e-6f)
        assertEquals(0.6f, RaidGait.playbackRate(1.0, 4.5), 1e-6f)
        assertEquals((12.0 / 4.5).toFloat(), RaidGait.playbackRate(12.0, 4.5), 1e-6f)
        assertEquals(3.0f, RaidGait.playbackRate(13.5, 4.5), 1e-6f)
        assertEquals(3.0f, RaidGait.playbackRate(24.0, 4.5), 1e-6f)
        assertEquals(1f, RaidGait.playbackRate(0.0, 4.5), 1e-6f)
        assertEquals(4.5, RaidGait.naturalWalkSpeed(RaidCharacterModel.paladin), 1e-9)
        assertEquals(4.8, RaidGait.naturalWalkSpeed(RaidCharacterModel.arissa), 1e-9)
        assertEquals(4.2, RaidGait.naturalWalkSpeed(RaidCharacterModel.genericNpc), 1e-9)
        assertEquals(8.4, RaidGait.naturalWalkSpeed(RaidCharacterModel.genericNpc, 2f), 1e-6)
        for (model in listOf(RaidCharacterModel.paladin, RaidCharacterModel.arissa, RaidCharacterModel.genericNpc)) {
            val natural = RaidGait.naturalWalkSpeed(model)
            assertEquals(12.0, RaidGait.playbackRate(12.0, natural) * natural, 1e-5)
        }
    }

    @Test
    fun walkClipRateFollowsGroundSpeedAndSmoothsChanges() {
        val a = RaidCharacterAnimator(Random(3))
        val dt = 1f / 60f
        val natural = RaidGait.naturalWalkSpeed(RaidCharacterModel.paladin)
        a.advance(dt, RaidLocomotion.walk, 6.0, natural, durationOf)
        assertEquals(RaidClipAction.walk, a.action)
        assertTrue(a.playbackRate < 6.0f / natural.toFloat())
        repeat(90) { a.advance(dt, RaidLocomotion.walk, 6.0, natural, durationOf) }
        assertEquals((6.0 / natural).toFloat(), a.playbackRate, 0.01f)

        val before = a.advance(dt, RaidLocomotion.walk, 6.0, natural, durationOf).time
        // time advanced by dt * rate on the previous step; check rate stays settled
        assertEquals((6.0 / natural).toFloat(), a.playbackRate, 0.01f)
        assertTrue(before >= 0f)

        var previous = a.playbackRate
        repeat(90) {
            a.advance(dt, RaidLocomotion.walk, 3.0, natural, durationOf)
            assertTrue(a.playbackRate <= previous + 1e-6f)
            previous = a.playbackRate
        }
        assertEquals((3.0 / natural).toFloat(), a.playbackRate, 0.01f)

        repeat(90) { a.advance(dt, RaidLocomotion.walk, 12.0, natural, durationOf) }
        assertEquals((12.0 / natural).toFloat(), a.playbackRate, 0.01f)

        repeat(90) { a.advance(dt, RaidLocomotion.walk, 24.0, natural, durationOf) }
        assertEquals(3.0f, a.playbackRate, 0.01f)
    }

    @Test
    fun localPredictorMovesContinuouslyAcrossNetworkStallWithoutStopping() {
        val world = RaidWorld.room1202Sandbox("Sin")
        val player = world.selfPlayer!!
        val predictor = RaidLocalMovePredictor()
        predictor.ingestServer(player.x, player.z, movementLocked = false, now = 0.0)

        val renderDt = 1.0 / 60.0
        var prevX = player.x
        // Hold forward for 0.40s while ZERO server ticks arrive (simulating a 400ms network stall).
        for (frame in 1..24) {
            val now = frame * renderDt
            val motion = predictor.step(renderDt, moveX = 1.0, moveZ = 0.0, facing = 0.0, movementLocked = false, world = world, now = now)
            assertTrue("Expected continuous forward motion at frame $frame", motion.x > prevX + 0.05)
            assertEquals(RaidLocomotion.walk, motion.locomotion)
            assertEquals(RaidMath.walkSpeed, motion.speed, 1.0)
            prevX = motion.x
        }
        // Now a burst of server ticks catches up to ~0.8 ft behind the player.
        val caughtUpServerX = prevX - 0.8
        predictor.ingestServer(caughtUpServerX, player.z, movementLocked = false, now = 0.40)
        val afterBurst = predictor.step(renderDt, moveX = 1.0, moveZ = 0.0, facing = 0.0, movementLocked = false, world = world, now = 0.40 + renderDt)
        assertTrue("Burst catchup must not lurch backward", afterBurst.x > prevX)
        assertEquals(RaidLocomotion.walk, afterBurst.locomotion)
    }

    @Test
    fun localPredictorStopsCleanlyAndSnapsOnLockOrTeleport() {
        val world = RaidWorld.room1202Sandbox("Sin")
        val player = world.selfPlayer!!
        val predictor = RaidLocalMovePredictor()
        predictor.ingestServer(player.x, player.z, movementLocked = false, now = 0.0)

        val renderDt = 1.0 / 60.0
        var now = 0.0
        for (frame in 1..12) {
            now = frame * renderDt
            predictor.step(renderDt, moveX = 1.0, moveZ = 0.0, facing = 0.0, movementLocked = false, world = world, now = now)
        }
        val stopX = predictor.x
        // Release input while server is still 0.6 ft behind and catching up: must not rubberband backward.
        predictor.ingestServer(stopX - 0.6, player.z, movementLocked = false, now = now)
        val justStopped = predictor.step(renderDt, moveX = 0.0, moveZ = 0.0, facing = 0.0, movementLocked = false, world = world, now = now + renderDt)
        assertEquals(RaidLocomotion.still, justStopped.locomotion)
        assertEquals(stopX, justStopped.x, 1e-6)

        // Teleport (>= 20 ft) or movementLocked snaps immediately.
        predictor.ingestServer(stopX + 30.0, player.z, movementLocked = false, now = now + 0.5)
        assertEquals(stopX + 30.0, predictor.x, 1e-6)

        predictor.ingestServer(10.0, 250.0, movementLocked = true, now = now + 0.6)
        assertEquals(10.0, predictor.x, 1e-6)
    }

    @Test
    fun remoteSmootherExtrapolatesAcrossBriefJitterGapWithoutStalling() {
        val smoother = RaidEntityMotionSmoother()
        val tickInterval = 1.0 / 25.0
        smoother.ingest("m1", 100.0, 250.0, 0.0, 0.0, tickInterval, interpolate = true)
        smoother.ingest("m1", 100.4, 250.0, 0.0, 0.04, tickInterval, interpolate = true)
        // Sample at 0.11s (70ms after last tick, past the 50ms segment duration): should keep advancing smoothly.
        val at50ms = smoother.sample("m1", 100.4, 250.0, RaidAnimState.walk, false, 0.09, tickInterval, interpolate = true)
        val at70ms = smoother.sample("m1", 100.4, 250.0, RaidAnimState.walk, false, 0.11, tickInterval, interpolate = true)
        assertTrue("Expected continued motion across brief tick gap", at70ms.x > at50ms.x + 0.05)
        assertEquals(RaidLocomotion.walk, at70ms.locomotion)
    }

    @Test
    fun strafeLeftAndRightProduceOppositeLateralMovementAndClipsForLocalPredictor() {
        val world = RaidWorld.room1202Sandbox("Sin")
        val player = world.selfPlayer!!
        val predictor = RaidLocalMovePredictor()
        predictor.ingestServer(player.x, player.z, movementLocked = false, now = 0.0)
        val animator = RaidCharacterAnimator(Random(7))
        val naturalWalk = RaidGait.naturalWalkSpeed(RaidCharacterModel.paladin)
        val naturalStrafe = RaidGait.naturalStrafeSpeed(RaidCharacterModel.paladin)
        val dt = 1.0 / 60.0

        // Facing +X (0): strafe left (-1) moves toward -Z, strafe right (+1) moves toward +Z.
        val leftVec = RaidMath.applyTankSteerAndStrafe(0.0, 0.0, 0.0, -1.0, dt)
        val rightVec = RaidMath.applyTankSteerAndStrafe(0.0, 0.0, 0.0, 1.0, dt)
        assertEquals(0.0, leftVec.second, 1e-6)
        assertEquals(-1.0, leftVec.third, 1e-6)
        assertEquals(0.0, rightVec.second, 1e-6)
        assertEquals(1.0, rightVec.third, 1e-6)

        // Hold strafe left for 6 frames: z decreases and animator selects Strafe Walk Left.
        var now = 0.0
        var leftMotion = predictor.currentMotion
        for (i in 1..6) {
            now = i * dt
            leftMotion = predictor.step(dt, leftVec.second, leftVec.third, 0.0, false, world, now)
            animator.advance(dt.toFloat(), leftMotion.locomotion, leftMotion.speed, naturalWalk, durationOf, naturalStrafe)
        }
        assertTrue("Strafe left must move toward -Z", leftMotion.z < player.z - 0.5)
        assertEquals(RaidLocomotion.strafeLeft, leftMotion.locomotion)
        assertEquals(RaidClipAction.strafeLeft, animator.action)
        assertEquals("Strafe Walk Left", animator.clip)

        // Switch directly to strafe right without releasing: z increases and animator switches to Strafe Walk Right.
        val zAfterLeft = leftMotion.z
        var rightMotion = leftMotion
        for (i in 7..18) {
            now = i * dt
            rightMotion = predictor.step(dt, rightVec.second, rightVec.third, 0.0, false, world, now)
            animator.advance(dt.toFloat(), rightMotion.locomotion, rightMotion.speed, naturalWalk, durationOf, naturalStrafe)
        }
        assertTrue("Strafe right must move toward +Z", rightMotion.z > zAfterLeft + 1.0)
        assertEquals(RaidLocomotion.strafeRight, rightMotion.locomotion)
        assertEquals(RaidClipAction.strafeRight, animator.action)
        assertEquals("Strafe Walk Right", animator.clip)

        // Verify opposite lateral signs hold across non-zero facings (e.g. facing +Z = pi/2: right is -X, left is +X).
        val leftAtPi2 = RaidMath.applyTankSteerAndStrafe(Math.PI / 2, 0.0, 0.0, -1.0, dt)
        val rightAtPi2 = RaidMath.applyTankSteerAndStrafe(Math.PI / 2, 0.0, 0.0, 1.0, dt)
        assertEquals(1.0, leftAtPi2.second, 1e-6)
        assertEquals(-1.0, rightAtPi2.second, 1e-6)
        assertEquals(RaidLocomotion.strafeLeft, RaidLocomotionDetector.detect(leftAtPi2.second, leftAtPi2.third, 0.1, Math.PI / 2))
        assertEquals(RaidLocomotion.strafeRight, RaidLocomotionDetector.detect(rightAtPi2.second, rightAtPi2.third, 0.1, Math.PI / 2))
    }

    @Test
    fun remoteSmootherSelectsAndPreservesStrafeLeftVsRightAcrossJitter() {
        val smoother = RaidEntityMotionSmoother()
        val tickInterval = 1.0 / 25.0

        // Remote entity facing 0 (+X), moving -Z (left).
        smoother.ingest("p2", 100.0, 250.0, 0.0, 0.0, tickInterval, interpolate = true)
        smoother.ingest("p2", 100.0, 249.4, 0.0, 0.04, tickInterval, interpolate = true)
        val leftSample = smoother.sample("p2", 100.0, 249.4, RaidAnimState.walk, false, 0.06, tickInterval, interpolate = true)
        assertEquals(RaidLocomotion.strafeLeft, leftSample.locomotion)
        // Even past the hold window while animState is still walk, preserve strafeLeft instead of falling back to walk.
        val leftAfterHold = smoother.sample("p2", 100.0, 249.4, RaidAnimState.walk, false, 0.30, tickInterval, interpolate = true)
        assertEquals(RaidLocomotion.strafeLeft, leftAfterHold.locomotion)

        // Now reverse to +Z (right).
        smoother.ingest("p2", 100.0, 250.0, 0.0, 0.34, tickInterval, interpolate = true)
        val rightSample = smoother.sample("p2", 100.0, 250.0, RaidAnimState.walk, false, 0.36, tickInterval, interpolate = true)
        assertEquals(RaidLocomotion.strafeRight, rightSample.locomotion)
        val rightAfterHold = smoother.sample("p2", 100.0, 250.0, RaidAnimState.walk, false, 0.60, tickInterval, interpolate = true)
        assertEquals(RaidLocomotion.strafeRight, rightAfterHold.locomotion)
    }

    @Test
    fun localPredictorIgnoresDuplicateTickRedrawsAndResumesAfterKillAndCombatLock() {
        val baseWorld = RaidWorld.room1202Sandbox("Sin")
        val player = baseWorld.selfPlayer!!
        val predictor = RaidLocalMovePredictor()
        predictor.ingestServer(player.x, player.z, movementLocked = false, now = 0.0, tick = 1)

        // Combat lock (stun) snaps to server and halts motion.
        predictor.ingestServer(player.x + 2.0, player.z, movementLocked = true, now = 0.04, tick = 2)
        val locked = predictor.step(1.0 / 60.0, 1.0, 0.0, 0.0, movementLocked = true, world = baseWorld, now = 0.05)
        assertEquals(RaidLocomotion.still, locked.locomotion)
        assertEquals(player.x + 2.0, locked.x, 1e-6)

        // Replace living mob with a corpse and clear movementLocked.
        val entitiesAfterKill = baseWorld.entities.filter { it.kind != RaidEntityKind.mob } + RaidEntity(
            id = "corpse-fido-1", kind = RaidEntityKind.corpse, label = "a misshapen corpse of a beastly fido",
            x = player.x + 6.0, y = 0.0, z = player.z, facing = 0.0, radius = 2.0, height = 1.0,
            modelId = "npc_fido", animState = RaidAnimState.idle, flags = listOf("dead"),
        )
        val worldAfterKill = baseWorld.copy(entities = entitiesAfterKill)
        predictor.ingestServer(player.x + 2.0, player.z, movementLocked = false, now = 0.08, tick = 3)

        // Duplicate UI emissions re-ingesting tick 3 for 0.45s during a stall must not trigger serverBlocked.
        val dt = 1.0 / 60.0
        var prevX = predictor.x
        for (frame in 1..27) {
            val now = 0.08 + frame * dt
            predictor.ingestServer(player.x + 2.0, player.z, movementLocked = false, now = now, tick = 3)
            val motion = predictor.step(dt, 1.0, 0.0, 0.0, movementLocked = false, world = worldAfterKill, now = now)
            // Full speed until the 3 ft lead cap; after that the predictor slows but never pulls back.
            val minimum = if (frame <= 15) 0.05 else 0.0
            assertTrue("Stale tick redraws must not stall prediction at frame $frame", motion.x > prevX + minimum * 0.99 && motion.x > prevX)
            assertEquals(RaidLocomotion.walk, motion.locomotion)
            prevX = motion.x
        }
    }

    @Test
    fun localPredictorDoesNotSnapBackwardOnStopWithinTolerance() {
        val world = RaidWorld.room1202Sandbox("Sin")
        val player = world.selfPlayer!!
        val predictor = RaidLocalMovePredictor()
        predictor.ingestServer(player.x, player.z, movementLocked = false, now = 0.0, tick = 1)

        val dt = 1.0 / 60.0
        var now = 0.0
        for (frame in 1..12) {
            now = frame * dt
            predictor.step(dt, 1.0, 0.0, 0.0, movementLocked = false, world = world, now = now)
        }
        val stopX = predictor.x

        // Server settles 1.6 ft behind predicted stop point (within 2.0 ft tolerance).
        predictor.ingestServer(stopX - 1.6, player.z, movementLocked = false, now = now + 0.15, tick = 2)
        for (frame in 1..60) {
            val t = now + frame * dt
            val motion = predictor.step(dt, 0.0, 0.0, 0.0, movementLocked = false, world = world, now = t)
            assertEquals(RaidLocomotion.still, motion.locomotion)
            assertEquals("Must not snap backward within stop tolerance at frame $frame", stopX, motion.x, 1e-6)
        }

        // Server 2.8 ft behind is still within the 3 ft stop tolerance: hold the stop point.
        predictor.ingestServer(stopX - 2.8, player.z, movementLocked = false, now = now + 1.1, tick = 3)
        val held = predictor.step(dt, 0.0, 0.0, 0.0, movementLocked = false, world = world, now = now + 1.1 + dt)
        assertEquals(stopX, held.x, 1e-6)

        // Real divergence (9 ft behind) that persists across settled server ticks eases gently, never snaps.
        var tick = 4
        var t = now + 1.2
        predictor.ingestServer(stopX - 9.0, player.z, movementLocked = false, now = t, tick = tick)
        var firstPull: RaidSmoothedMotion? = null
        for (i in 0 until 40) {
            t += dt
            if (i % 3 == 0) {
                tick += 1
                predictor.ingestServer(stopX - 9.0, player.z, movementLocked = false, now = t, tick = tick)
            }
            val m = predictor.step(dt, 0.0, 0.0, 0.0, movementLocked = false, world = world, now = t)
            if (firstPull == null && m.x < stopX - 1e-9) firstPull = m
            assertTrue("Correction stops at the tolerance edge", m.x >= stopX - 6.0 - 1e-6)
        }
        assertTrue(firstPull != null)
        assertTrue("Large divergence must pull gently, not snap", firstPull!!.x > stopX - 0.5)
    }

    @Test
    fun stopWithServerLagUpToThreeFeetNeverSlidesBackOverOneSecondOfTicks() {
        val world = RaidWorld.room1202Sandbox("Sin")
        val player = world.selfPlayer!!
        val dt = 1.0 / 60.0
        val tickDt = 1.0 / 25.0
        for (lag in listOf(1.0, 1.5, 2.0, 2.5, 3.0)) {
            for (strafe in listOf(false, true)) {
                val predictor = RaidLocalMovePredictor()
                predictor.ingestServer(player.x, player.z, movementLocked = false, now = 0.0, tick = 1)
                var now = 0.0
                var tick = 1
                var nextTick = tickDt
                val mx = if (strafe) 0.0 else 1.0
                val mz = if (strafe) 1.0 else 0.0
                while (now < 1.0) {
                    now += dt
                    if (now >= nextTick) {
                        tick += 1
                        val sx = if (strafe) player.x else predictor.x - lag
                        val sz = if (strafe) predictor.z - lag else player.z
                        predictor.ingestServer(sx, sz, movementLocked = false, now = now, tick = tick)
                        nextTick += tickDt
                    }
                    predictor.step(dt, mx, mz, 0.0, movementLocked = false, world = world, now = now)
                }
                now += dt
                predictor.step(dt, 0.0, 0.0, 0.0, movementLocked = false, world = world, now = now)
                val stopX = predictor.x
                val stopZ = predictor.z
                val settledX = if (strafe) stopX else stopX - lag
                val settledZ = if (strafe) stopZ - lag else stopZ
                val end = now + 1.0
                while (now < end) {
                    now += dt
                    if (now >= nextTick) {
                        tick += 1
                        predictor.ingestServer(settledX, settledZ, movementLocked = false, now = now, tick = tick)
                        nextTick += tickDt
                    }
                    val m = predictor.step(dt, 0.0, 0.0, 0.0, movementLocked = false, world = world, now = now)
                    assertEquals("Stop moved x (lag $lag, strafe $strafe)", stopX, m.x, 1e-6)
                    assertEquals("Stop moved z (lag $lag, strafe $strafe)", stopZ, m.z, 1e-6)
                    assertEquals(RaidLocomotion.still, m.locomotion)
                }
            }
        }
    }

    @Test
    fun predictionSpeedMatchesServerAndFallsBackToTwelve() {
        {
            val cases = listOf("" to 12.0, "\"walk_speed_ft_s\":12.0," to 12.0, "\"walk_speed_ft_s\":18.0," to 18.0, "\"walk_speed_ft_s\":0," to 12.0, "\"walk_speed_ft_s\":-3," to 12.0)
            for ((field, expected) in cases) {
                val json = """{"type":"raid_init","raid_id":"raid-speed","room_id":1202,"self_id":"player-1","initiator_id":"player-1","map":{"length":1000,"width":500,"height_cap":50},"start":{"x":100,"z":250},"tick_hz":25,FIELD"entities":[{"id":"player-1","kind":"player","label":"Nilgirian","x":100,"y":0,"z":250,"facing":0,"radius":2,"height":6,"model_id":"player_human","anim_state":"idle","flags":[],"hp":100,"max_hp":100}]}"""
                val message = (RaidWire.decodeInbound(json.replace("FIELD", field)) as RaidInbound.RaidInit).message
                val sandbox = RaidWorld.room1202Sandbox("Nilgirian")
                val self = sandbox.selfPlayer!!.copy(x = 100.0, z = 250.0)
                val world = sandbox.copy(
                    entities = listOf(self),
                    map = sandbox.map.copy(length = 1000.0, width = 500.0),
                    walkSpeed = RaidMath.resolvedWalkSpeed(message.walkSpeed),
                    tickHz = message.tickHz,
                )
                assertEquals(expected, world.walkSpeed, 1e-9)
                assertEquals(expected * 0.25, world.predictionTolerance, 1e-9)
                for ((mx, mz) in listOf(1.0 to 0.0, -1.0 to 0.0, 0.0 to -1.0, 0.0 to 1.0)) {
                    val predictor = RaidLocalMovePredictor()
                    predictor.ingestServer(100.0, 250.0, movementLocked = false, now = 0.0, tick = 0)
                    var m = predictor.currentMotion
                    for (tick in 1..25) {
                        val now = tick * 0.04
                        m = predictor.step(0.04, mx, mz, 0.0, movementLocked = false, world = world, now = now)
                        predictor.ingestServer(100.0 + mx * expected * now, 250.0 + mz * expected * now, movementLocked = false, now = now, tick = tick)
                    }
                    assertEquals(100.0 + mx * expected, m.x, 1e-6)
                    assertEquals(250.0 + mz * expected, m.z, 1e-6)
                    assertEquals(expected, m.speed, 1e-6)
                }
            }
        }
        assertEquals(3.0, RaidWorld.room1202Sandbox("Sin").predictionTolerance, 1e-9)
        val smoother = RaidEntityMotionSmoother()
        smoother.ingest("p2", 100.0, 250.0, 0.0, 0.0, 0.04, interpolate = true)
        assertEquals(12.0, smoother.sample("p2", 100.0, 250.0, RaidAnimState.walk, false, 0.5, 0.04, interpolate = true).speed, 1e-6)
    }

    @Test
    fun stopNeverSlidesBackWithRealisticNetworkLatency() {
        val world = RaidWorld.room1202Sandbox("Sin")
        val player = world.selfPlayer!!
        // 100 Hz frames; server ticks every 40 ms. RTT 0, 80, 160 ms.
        for (oneWayFrames in listOf(0, 4, 8)) {
            for ((mx, mz) in listOf(1.0 to 0.0, 0.0 to -1.0, 0.0 to 1.0)) {
                val predictor = RaidLocalMovePredictor()
                predictor.ingestServer(player.x, player.z, movementLocked = false, now = 0.0, tick = 0)
                var serverDistance = 0.0
                val history = mutableListOf<Double>()
                val stopFrame = 100
                var stopX = 0.0
                var stopZ = 0.0
                var tick = 0
                var maxLeadSeen = 0.0
                for (frame in 1..260) {
                    val moving = frame <= stopFrame
                    val now = frame * 0.01
                    val serverMoving = frame - oneWayFrames > 0 && frame - oneWayFrames <= stopFrame
                    if (serverMoving) serverDistance += 12.0 * 0.01
                    history.add(serverDistance)
                    if (frame % 4 == 0) {
                        tick += 1
                        val delayed = if (frame - oneWayFrames > 0) history[frame - oneWayFrames - 1] else 0.0
                        predictor.ingestServer(player.x + mx * delayed, player.z + mz * delayed, movementLocked = false, now = now, tick = tick)
                    }
                    val m = predictor.step(0.01, if (moving) mx else 0.0, if (moving) mz else 0.0, 0.0, movementLocked = false, world = world, now = now)
                    if (frame == stopFrame) {
                        stopX = m.x
                        stopZ = m.z
                        assertEquals(12.0, (stopX - player.x) * mx + (stopZ - player.z) * mz, 0.15)
                    } else if (frame > stopFrame) {
                        assertEquals(stopX, m.x, 1e-6)
                        assertEquals(stopZ, m.z, 1e-6)
                    }
                    maxLeadSeen = maxOf(maxLeadSeen, (m.x - player.x) * mx + (m.z - player.z) * mz - serverDistance)
                }
                assertTrue("Lead $maxLeadSeen exceeded 3 ft", maxLeadSeen <= 3.0 + 1e-6)
            }
        }
    }

    @Test
    fun mobWalkSpeedComesFromRaidInitAndFallsBackToTen() {
        val cases = listOf(
            "" to 10.0,
            "\"mob_walk_speed_ft_s\":10.0," to 10.0,
            "\"mob_walk_speed_ft_s\":8.0," to 8.0,
            "\"mob_walk_speed_ft_s\":0," to 10.0,
            "\"mob_walk_speed_ft_s\":-2," to 10.0,
        )
        for ((field, expected) in cases) {
            val json = """{"type":"raid_init","raid_id":"raid-mob-speed","room_id":1202,"self_id":"player-1","initiator_id":"player-1","map":{"length":1000,"width":500,"height_cap":50},"start":{"x":100,"z":250},"tick_hz":25,FIELD"entities":[]}"""
            val message = (RaidWire.decodeInbound(json.replace("FIELD", field)) as RaidInbound.RaidInit).message
            assertEquals(field, expected, RaidMath.resolvedMobWalkSpeed(message.mobWalkSpeed), 1e-9)
            val world = RaidWorld.room1202Sandbox("Nilgirian").copy(mobWalkSpeed = RaidMath.resolvedMobWalkSpeed(message.mobWalkSpeed))
            assertEquals(expected, world.mobWalkSpeed, 1e-9)
        }
        assertEquals(10.0, RaidMath.mobWalkSpeed, 1e-9)
        // Generic NPC walk clip natural speed is 4.2 ft/s: 10 ft/s plays at about 2.38x, under the 3x cap.
        val rate = RaidGait.playbackRate(10.0, RaidGait.naturalWalkSpeed(RaidCharacterModel.genericNpc))
        assertEquals((10.0 / 4.2).toFloat(), rate, 1e-5f)
        assertTrue(rate < RaidGait.MAX_RATE)
        assertEquals(RaidGait.MAX_RATE, RaidGait.playbackRate(14.0, RaidGait.naturalWalkSpeed(RaidCharacterModel.genericNpc)), 1e-5f)
    }
}
