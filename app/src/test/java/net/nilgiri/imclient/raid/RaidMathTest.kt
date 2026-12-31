package net.nilgiri.imclient.raid

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

class RaidMathTest {
    @Test
    fun wrapNameplateBreaksNpcShortDescriptionsAtWordBoundaries() {
        assertEquals(listOf("the beastly fido"), RaidMath.wrapNameplate("the beastly fido"))
        assertEquals(listOf("the queen spider"), RaidMath.wrapNameplate("the queen spider"))
        assertEquals(listOf("a gold coin"), RaidMath.wrapNameplate("a gold coin"))
        assertEquals(listOf("a marble fountain"), RaidMath.wrapNameplate("a marble fountain"))
        assertEquals(listOf("fido"), RaidMath.wrapNameplate("fido"))
        assertEquals(listOf("twelve chars"), RaidMath.wrapNameplate("twelve chars"))
        assertEquals(listOf("the beastly fido"), RaidMath.wrapNameplate("  the   beastly   fido  "))
        assertEquals(listOf("the beastly", "fido"), RaidMath.wrapNameplate("the beastly fido", 12))
        assertEquals(listOf("a marble", "fountain"), RaidMath.wrapNameplate("a marble fountain", 12))
    }

    @Test
    fun wrapNameplateHardBreaksOnlyTokensLongerThanTheLine() {
        val longWord = "abcdefghijklmnopqrstuvwxy"
        assertEquals(25, longWord.length)
        val broken = RaidMath.wrapNameplate(longWord)
        assertEquals(listOf(22, 3), broken.map { it.length })
        assertEquals(longWord, broken.joinToString(""))
        assertEquals(
            listOf("abcdefghijkl", "mnopqrstuvwx", "y"),
            RaidMath.wrapNameplate(longWord, 12),
        )
    }

    @Test
    fun wrapNameplateReflowsServerFixedWidthCoinLabel() {
        // The MUD sends the coin's room description pre-wrapped every 12 characters.
        val serverLabel = "One miserabl\ne gold coin \nis lying her\ne."
        val lines = RaidMath.wrapNameplate(serverLabel)
        assertEquals(listOf("One miserable gold", "coin is lying here."), lines)
        assertEquals("One miserable gold coin is lying here.", lines.joinToString(" "))
        assertTrue(lines.all { it.length <= RaidMath.NAMEPLATE_MAX_LINE_LENGTH })
        // A server newline placed before a space must not double the space.
        assertEquals(listOf("the beastly fido"), RaidMath.wrapNameplate("the beastly\n fido"))
        assertEquals("the dungeon boss", RaidMath.undoFixedWidthWrap("the dungeon \nboss"))
    }

    @Test
    fun wrapNameplateKeepsExactLengthWordsAndTrailingPunctuation() {
        val exact = "a".repeat(22)
        assertEquals(listOf(exact), RaidMath.wrapNameplate(exact))
        assertEquals(listOf(exact, "b"), RaidMath.wrapNameplate("$exact b"))
        assertEquals(listOf("b", exact), RaidMath.wrapNameplate("b $exact"))
        // "Stop, thief!" is 12 characters and fits exactly on a 12-character line.
        assertEquals(listOf("Stop, thief!", "Run."), RaidMath.wrapNameplate("Stop, thief! Run.", 12))
        assertEquals(listOf("\"Hello,\" she", "said."), RaidMath.wrapNameplate("\"Hello,\" she said.", 12))
        assertEquals(listOf("a rusty", "sword lies", "here."), RaidMath.wrapNameplate("a rusty sword lies here.", 12))
    }

    @Test
    fun defaultThirdPersonHeightIsAbout100Feet() {
        assertEquals(PI / 4, RaidMath.defaultOrbitPitch, 1e-9)
        assertEquals(22.0 / sin(PI / 4), RaidMath.defaultThirdPersonRadius, 1e-9)
        val pose = RaidMath.thirdPersonCameraPose(0.0, 0.0, 0.0, 0.0, RaidMath.defaultOrbitPitch, 1.0)
        assertEquals(25.0, pose.y, 1e-9)
        assertEquals(22.0, hypot(pose.x, pose.z), 1e-9)
        assertEquals(20.0 / 3.0, RaidMath.thirdPersonRadius(RaidMath.maxCameraZoom), 1e-9)
        assertEquals(RaidMath.defaultThirdPersonRadius, RaidMath.thirdPersonRadius(RaidMath.minCameraZoom), 1e-9)
        assertEquals(1.0, RaidMath.minCameraZoom, 1e-9)
        val highestPose = RaidMath.thirdPersonCameraPose(0.0, 0.0, 0.0, 0.0, RaidMath.thirdPersonPitchMax, RaidMath.minCameraZoom)
        assertTrue(highestPose.y <= 250.0)
        assertEquals(3.0 + RaidMath.defaultThirdPersonRadius * sin(RaidMath.thirdPersonPitchMax), highestPose.y, 1e-9)
    }

    @Test
    fun levelHorizonTransformHasZeroRoll() {
        val pose = RaidMath.thirdPersonCameraPose(2.0, 250.0, 0.0, 0.0, RaidMath.defaultOrbitPitch, 1.0)
        val transform = RaidMath.makeLevelCameraTransform(
            pose.x.toFloat(), pose.y.toFloat(), pose.z.toFloat(),
            2f, RaidMath.thirdPersonTargetY.toFloat(), 250f,
        )
        assertLevel(transform)
        val first = RaidMath.makeLevelCameraTransform(2f, 5.2f, 250f, 22f, 5.2f, 250f)
        assertLevel(first)
    }

    @Test
    fun independentFirstAndThirdPersonDefaults() {
        assertEquals(0.0, RaidMath.defaultFirstPersonYaw, 1e-9)
        assertEquals(0.0, RaidMath.defaultFirstPersonPitch, 1e-9)
        assertEquals(6.0 * 0.93, RaidMath.firstPersonEyeHeight, 1e-9)
        assertEquals(5.58, RaidMath.firstPersonEyeHeight(null), 1e-9)
        val arissaEye = RaidMath.firstPersonEyeHeight(6.2)
        assertEquals(6.2 * 0.93, arissaEye, 1e-9)
        val look = RaidMath.firstPersonLookTarget(2.0, 250.0, 0.0, 0.0, 0.0)
        assertEquals(RaidMath.firstPersonEyeHeight, look.second, 1e-9)
        val arissaLook = RaidMath.firstPersonLookTarget(2.0, 250.0, 0.0, 0.0, 0.0, eyeHeight = arissaEye)
        assertEquals(arissaEye, arissaLook.second, 1e-9)
        assertEquals(22.0, look.first, 1e-9)
        assertEquals(RaidMath.defaultFirstPersonHorizontalFOV, RaidMath.firstPersonHorizontalFOV(1.0), 1e-9)
        assertEquals(113.82244830326627, RaidMath.defaultFirstPersonHorizontalFOV, 1e-6)
        assertEquals(RaidMath.firstPersonHorizontalFOVMax, RaidMath.firstPersonHorizontalFOV(0.5), 1e-9)
        assertEquals(126.86989764584402, RaidMath.firstPersonHorizontalFOVMax, 1e-6)
        assertEquals(45.0, RaidMath.firstPersonHorizontalFOV(3.0), 1e-9)
    }

    @Test
    fun compassNeedleCardinalHeadings() {
        val north = RaidMath.roomNorthHeading(0.0, 250.0, 1000.0, 250.0)
        assertEquals(0.0, north, 1e-9)
        assertEquals(0.0, RaidMath.compassNeedleAngle(north, north), 1e-9)
        assertEquals(-PI / 2, RaidMath.compassNeedleAngle(north, north + PI / 2), 1e-9)
        assertEquals(PI / 2, RaidMath.compassNeedleAngle(north, north - PI / 2), 1e-9)
        assertEquals(PI, abs(RaidMath.compassNeedleAngle(north, north + PI)), 1e-9)
    }

    @Test
    fun westWallOcclusionAtStart() {
        val behind = RaidMath.thirdPersonCameraPose(2.0, 250.0, 0.0, 0.0, RaidMath.defaultOrbitPitch, 1.0)
        assertTrue(behind.x < 0)
        assertTrue(RaidMath.perimeterWallOccludesPlayer(RaidPerimeterWall.WEST, behind.x, behind.z, 0.0, 250.0))
        assertTrue(RaidMath.perimeterWallOccludesPlayer(RaidPerimeterWall.WEST, -4.0, 250.0, 2.0, 250.0))
        assertFalse(RaidMath.perimeterWallOccludesPlayer(RaidPerimeterWall.WEST, 8.0, 250.0, 2.0, 250.0))
        assertFalse(RaidMath.perimeterWallOccludesPlayer(RaidPerimeterWall.EAST, behind.x, behind.z, 0.0, 250.0))
    }

    @Test
    fun entranceSemicircleArchesInwardFromEachWall() {
        assertEquals(5.0, RaidMath.entranceInnerRadius, 1e-9)
        assertEquals(20.0, RaidMath.entranceOuterRadius, 1e-9)
        assertEquals(0.0, RaidMath.entranceMarkerInwardYaw(0.0, 250.0, 1000.0, 500.0), 1e-9)
        assertEquals(PI, RaidMath.entranceMarkerInwardYaw(1000.0, 250.0, 1000.0, 500.0), 1e-9)
        assertEquals(PI / 2, RaidMath.entranceMarkerInwardYaw(500.0, 0.0, 1000.0, 500.0), 1e-9)
        assertEquals(-PI / 2, RaidMath.entranceMarkerInwardYaw(500.0, 500.0, 1000.0, 500.0), 1e-9)
        val west = RaidMath.entranceMarkerInwardYaw(0.0, 250.0, 1000.0, 500.0)
        val front = RaidMath.filamentFrontDirection(west)
        assertEquals(1.0, front.first, 1e-9)
        assertEquals(0.0, front.second, 1e-9)
        val mesh = net.nilgiri.imclient.raid.filament.RaidMeshes.semicircleDisk(20f, 48)
        assertEquals(50, mesh.vertexCount)
        assertEquals(0f, mesh.positions[0], 0f)
        assertEquals(0f, mesh.positions[1], 0f)
        assertEquals(0f, mesh.positions[2], 0f)
        assertEquals(0.5f, mesh.uvs[0], 0f)
        assertEquals(0.5f, mesh.uvs[1], 0f)
        assertEquals(0f, mesh.positions[3], 1e-5f)
        assertEquals(-20f, mesh.positions[5], 1e-5f)
        assertEquals(20f, mesh.positions[(1 + 24) * 3], 1e-5f)
        assertEquals(0f, mesh.positions[(1 + 24) * 3 + 2], 1e-5f)
        assertEquals(1f, mesh.uvs[(1 + 24) * 2], 1e-5f)
        assertEquals(0.5f, mesh.uvs[(1 + 24) * 2 + 1], 1e-5f)
        assertEquals(0f, mesh.positions[49 * 3], 1e-5f)
        assertEquals(20f, mesh.positions[49 * 3 + 2], 1e-5f)
        for (v in 0 until mesh.vertexCount) {
            assertEquals(0f, mesh.normals[v * 3], 0f)
            assertEquals(1f, mesh.normals[v * 3 + 1], 0f)
            assertEquals(0f, mesh.normals[v * 3 + 2], 0f)
            assertTrue(mesh.positions[v * 3] >= -1e-5f)
            val x = mesh.positions[v * 3]
            val z = mesh.positions[v * 3 + 2]
            assertEquals(0.5f + 0.5f * (x / 20f), mesh.uvs[v * 2], 1e-5f)
            assertEquals(0.5f + 0.5f * (z / 20f), mesh.uvs[v * 2 + 1], 1e-5f)
        }
    }

    @Test
    fun entranceMarkerAlphaFadesFromInnerToOuterRadius() {
        assertEquals(0.50, RaidMath.entranceMarkerAlpha(0.0), 1e-9)
        assertEquals(0.50, RaidMath.entranceMarkerAlpha(2.5), 1e-9)
        assertEquals(0.50, RaidMath.entranceMarkerAlpha(5.0), 1e-9)
        assertEquals(0.30, RaidMath.entranceMarkerAlpha(12.5), 1e-9)
        assertEquals(0.10, RaidMath.entranceMarkerAlpha(20.0), 1e-9)
        assertEquals(0.0, RaidMath.entranceMarkerAlpha(20.01), 1e-9)
        assertEquals(0.0, RaidMath.entranceMarkerAlpha(25.0), 1e-9)
    }

    @Test
    fun touchingInnerEntranceSemicircleAllowsLeave() {
        val radius = RaidMath.playerRadius
        assertTrue(RaidMath.isTouchingEntrance(2.0, 250.0, radius, 0.0, 250.0))
        assertTrue(RaidMath.isTouchingEntrance(7.0, 250.0, radius, 0.0, 250.0))
        assertFalse(RaidMath.isTouchingEntrance(7.01, 250.0, radius, 0.0, 250.0))
        assertFalse(RaidMath.isTouchingEntrance(20.0, 250.0, radius, 0.0, 250.0))
    }

    @Test
    fun hexAndBrickRepeatsKeepWorldTileSizes() {
        assertEquals(6.0, RaidMath.hexFloorWidth, 1e-9)
        assertEquals(6.0 / sqrt(3.0), RaidMath.hexFloorCircumradius, 1e-9)
        assertEquals(6.0, RaidMath.hexFloorTileWorldW, 1e-9)
        assertEquals(sqrt(3.0) * 6.0, RaidMath.hexFloorTileWorldH, 1e-9)
        assertEquals(4.0, RaidMath.brickWidth, 1e-9)
        assertEquals(1.5, RaidMath.brickHeight, 1e-9)
        assertEquals(4.0, RaidMath.brickTileWorldW, 1e-9)
        assertEquals(3.0, RaidMath.brickTileWorldH, 1e-9)
        val hex = RaidMath.hexFloorRepeat(1000.0, 500.0)
        assertEquals(1000.0 / 6.0, hex.first, 1e-9)
        assertEquals(500.0 / (sqrt(3.0) * 6.0), hex.second, 1e-9)
        val brick = RaidMath.brickWallRepeat(1000.0, RaidMath.perimeterWallHeight)
        assertEquals(1000.0 / 4.0, brick.first, 1e-9)
        assertEquals(5.0, brick.second, 1e-9)
    }

    @Test
    fun strafeDoesNotTurn() {
        val right = RaidMath.facingRelativeStrafe(1.0, 0.0)
        assertEquals(0.0, right.first, 1e-9)
        assertEquals(1.0, right.second, 1e-9)
        val left = RaidMath.facingRelativeStrafe(-1.0, 0.0)
        assertEquals(0.0, left.first, 1e-9)
        assertEquals(-1.0, left.second, 1e-9)
        val held = RaidMath.applyTankSteerAndStrafe(0.0, 0.0, 0.0, 1.0, 0.2)
        assertEquals(0.0, held.first, 1e-9)
        assertEquals(0.0, held.second, 1e-9)
        assertEquals(1.0, held.third, 1e-9)
    }

    @Test
    fun solidCollisionAndWalkableCorpsesConcept() {
        val intoMob = RaidMath.resolveMovement(
            10.0, 20.0, 4.0, 0.0, 2.0,
            boxes = emptyList(),
            circles = listOf(RaidMath.CircleCollider(16.0, 20.0, 3.0)),
            length = 1000.0, width = 500.0,
        )
        assertTrue(RaidMath.distance(intoMob.first, intoMob.second, 16.0, 20.0) >= 5.0 - 1e-9)
        val intoItem = RaidMath.resolveMovement(
            10.0, 20.0, 4.0, 0.0, 2.0,
            boxes = listOf(RaidMath.BoxCollider(14.0, 20.0, 1.0)),
            circles = emptyList(),
            length = 1000.0, width = 500.0,
        )
        assertFalse(RaidMath.circleOverlapsBox(intoItem.first, intoItem.second, 2.0, 14.0, 20.0, 1.0))
    }

    @Test
    fun billboardBasisFacesCameraAndKeepsTextUpright() {
        val camera = RaidMath.makeLevelCameraTransform(0f, 5.2f, 0f, 0f, 5.2f, 10f)
        val billboard = RaidMath.makeBillboardMatrix(camera)
        // Local +X is camera-right, +Y is camera-up, +Z is -camForward so the
        // textured front faces the camera instead of showing a mirrored back.
        assertEquals(camera[0], billboard[0], 1e-5f)
        assertEquals(camera[1], billboard[1], 1e-5f)
        assertEquals(camera[2], billboard[2], 1e-5f)
        assertEquals(camera[4], billboard[4], 1e-5f)
        assertEquals(camera[5], billboard[5], 1e-5f)
        assertEquals(camera[6], billboard[6], 1e-5f)
        assertEquals(camera[8], billboard[8], 1e-5f)
        assertEquals(camera[9], billboard[9], 1e-5f)
        assertEquals(camera[10], billboard[10], 1e-5f)
        assertTrue("billboard up must keep a positive world-up component", billboard[5] > 0f)

        // Unit 1×1 quad. V stays flipped for upright text; U is flipped so
        // labels read left-to-right: BL=(0,0), BR=(1,0), TR=(1,1), TL=(0,1).
        val mesh = net.nilgiri.imclient.raid.filament.RaidMeshes.billboard(1f, 1f)
        assertEquals(-0.5f, mesh.positions[0], 0f)
        assertEquals(-0.5f, mesh.positions[1], 0f)
        assertEquals(0f, mesh.uvs[0], 0f) // BL u
        assertEquals(0f, mesh.uvs[1], 0f) // BL v
        assertEquals(0.5f, mesh.positions[3], 0f)
        assertEquals(-0.5f, mesh.positions[4], 0f)
        assertEquals(1f, mesh.uvs[2], 0f) // BR u
        assertEquals(0f, mesh.uvs[3], 0f) // BR v
        assertEquals(0.5f, mesh.positions[6], 0f)
        assertEquals(0.5f, mesh.positions[7], 0f)
        assertEquals(1f, mesh.uvs[4], 0f) // TR u
        assertEquals(1f, mesh.uvs[5], 0f) // TR v
        assertEquals(-0.5f, mesh.positions[9], 0f)
        assertEquals(0.5f, mesh.positions[10], 0f)
        assertEquals(0f, mesh.uvs[6], 0f) // TL u
        assertEquals(1f, mesh.uvs[7], 0f) // TL v
    }

    @Test
    fun rotationYNegatedFacingMapsLocalXToWorldFacing() {
        val headings = listOf(0.0, PI / 2, PI, -PI / 2)
        for (facing in headings) {
            val yaw = RaidMath.filamentYaw(facing)
            // rotationY column 0: (cos(yaw), 0, -sin(yaw))
            val worldX = cos(yaw)
            val worldZ = -sin(yaw)
            assertEquals(cos(facing), worldX, 1e-9)
            assertEquals(sin(facing), worldZ, 1e-9)
            val front = RaidMath.filamentFrontDirection(facing)
            assertEquals(cos(facing), front.first, 1e-9)
            assertEquals(sin(facing), front.second, 1e-9)
        }
    }

    @Test
    fun frontalLosAndSelfHealFacing() {
        assertTrue(RaidMath.isFacing(0.0, 0.0, 0.0, 10.0, 0.0))
        assertFalse(RaidMath.isFacing(0.0, 0.0, 0.0, -10.0, 0.0))
        assertTrue(RaidMath.isFacing(4.0, 9.0, 1.3, 4.0, 9.0))
        assertFalse(
            RaidMath.hasLineOfSight(0.0, 0.0, 10.0, 0.0, listOf(RaidMath.BoxCollider(5.0, 0.0, 1.0))),
        )
    }

    private fun assertLevel(transform: FloatArray) {
        val rx = transform[0]; val ry = transform[1]; val rz = transform[2]
        val ux = transform[4]; val uy = transform[5]; val uz = transform[6]
        val fx = -transform[8]; val fy = -transform[9]; val fz = -transform[10]
        assertEquals(0f, rx * ux + ry * uy + rz * uz, 1e-4f)
        assertEquals(0f, rx * fx + ry * fy + rz * fz, 1e-4f)
        assertTrue("camera up must keep a positive world-up component", uy > 0f)
        assertEquals(0f, ry, 1e-4f)
    }

    @Test
    fun perimeterWallsAre15FeetAndCameraCanSeeOverThem() {
        assertEquals(15.0, RaidMath.perimeterWallHeight, 1e-9)
        assertEquals(50.0, RaidMath.heightCap, 1e-9)

        fun occludes(wall: RaidPerimeterWall, near: Boolean): Boolean {
            val inside = if (near) 2.0 else 40.0
            var cx = 500.0
            var cz = 250.0
            var px = 500.0
            var pz = 250.0
            when (wall) {
                RaidPerimeterWall.WEST -> { cx = -10.0; px = inside }
                RaidPerimeterWall.EAST -> { cx = 1010.0; px = 1000.0 - inside }
                RaidPerimeterWall.SOUTH -> { cz = -10.0; pz = inside }
                RaidPerimeterWall.NORTH -> { cz = 510.0; pz = 500.0 - inside }
            }
            return RaidMath.perimeterWallOccludesPlayer(wall, cx, cz, px, pz, cameraY = 50.0)
        }
        for (wall in RaidPerimeterWall.entries) {
            assertTrue(wall.name, occludes(wall, true))
            assertFalse(wall.name, occludes(wall, false))
        }
        // Crossing at 20 ft: above the 15 ft wall, below the old 50 ft wall.
        assertFalse(RaidMath.perimeterWallOccludesPlayer(RaidPerimeterWall.WEST, -30.0, 250.0, 20.0, 250.0, cameraY = 50.0))
        assertTrue(RaidMath.perimeterWallOccludesPlayer(RaidPerimeterWall.WEST, -30.0, 250.0, 20.0, 250.0, cameraY = 50.0, wallHeight = 50.0))
        assertFalse(RaidMath.perimeterWallOccludesPlayer(RaidPerimeterWall.WEST, 8.0, 250.0, 20.0, 250.0, cameraY = 5.0))
    }

    @Test
    fun thirdPersonCameraZoomLimitsRemainAbsolute() {
        assertEquals(RaidMath.defaultThirdPersonRadius, RaidMath.thirdPersonRadius(RaidMath.clampZoom(0.0001)), 1e-9)
        assertEquals(20.0 / 3.0, RaidMath.thirdPersonRadius(RaidMath.clampZoom(1000.0)), 1e-9)
        val pose = RaidMath.thirdPersonCameraPose(0.0, 0.0, 0.0, 0.0, RaidMath.defaultOrbitPitch, RaidMath.defaultZoom)
        assertEquals(25.0, pose.y, 1e-9)
        assertEquals(PI / 4, kotlin.math.atan2(pose.y - 3.0, hypot(pose.x, pose.z)), 1e-9)
    }

    @Test
    fun closeThirdPersonCameraStaysAboveFloorAndOutsidePlayer() {
        for (zoom in listOf(RaidMath.maxCameraZoom, 2.0, RaidMath.minCameraZoom)) {
            for (step in 0..20) {
                val lo = RaidMath.thirdPersonPitchMin
                val hi = RaidMath.thirdPersonPitchMax
                val elevation = lo + (hi - lo) * step / 20.0
                val pose = RaidMath.thirdPersonCameraPose(0.0, 0.0, 0.0, 0.0, elevation, zoom)
                assertTrue(pose.y >= 1.0)
                assertTrue(
                    "camera is inside the player at zoom $zoom, elevation $elevation",
                    hypot(pose.x, pose.z) > RaidMath.playerRadius || pose.y > 6.5,
                )
            }
        }
        assertEquals(RaidMath.defaultZoom, RaidMath.clampZoom(Double.NaN), 1e-9)
    }

    @Test
    fun firstPersonZoomKeepsItsOwnFieldOfViewRange() {
        assertEquals(RaidMath.firstPersonHorizontalFOVMax, RaidMath.firstPersonHorizontalFOV(RaidMath.clampFirstPersonZoom(0.1)), 1e-9)
        assertEquals(45.0, RaidMath.firstPersonHorizontalFOV(RaidMath.clampFirstPersonZoom(100.0)), 1e-9)
        assertEquals(1.0, RaidMath.clampZoom(0.1), 1e-9)
    }
}
