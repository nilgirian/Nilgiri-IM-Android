package net.nilgiri.imclient.raid

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/** Perimeter walls of the raid room. Used to fade a wall that sits between camera and player. */
enum class RaidPerimeterWall { WEST, EAST, SOUTH, NORTH }

/**
 * Phase 1 raid constants and 2D floor-plane math from `DESIGN.md` and `PROTOCOL.md`.
 * Distances are feet. Angles are radians (`0` faces `+x`, `π/2` faces `+z`).
 */
object RaidMath {
    const val playerRadius = 2.0
    const val playerHeight = 6.0
    const val itemHalfExtent = 1.0
    const val itemSize = 2.0
    const val meleeReach = 3.0
    const val aoeRadius = 25.0
    const val heightCap = 50.0
    /** Visual height of the four perimeter walls, feet. Independent of the map height cap. */
    const val perimeterWallHeight = 15.0
    const val defaultMapLength = 1000.0
    const val defaultMapWidth = 500.0
    const val defaultTickHz = 25.0
    /** Default player speed (ft/s), matching the raid service. Walking and strafing use the same speed. */
    const val walkSpeed = 12.0
    /** Default mob chase speed (ft/s), matching the raid service. */
    const val mobWalkSpeed = 10.0

    /** Mob speed advertised by the server in raid_init, or the default for older servers or invalid values. */
    fun resolvedMobWalkSpeed(advertised: Double?): Double =
        if (advertised != null && advertised.isFinite() && advertised > 0.0) advertised else mobWalkSpeed

    /** Speed advertised by the server in raid_init, or the default for older servers or invalid values. */
    fun resolvedWalkSpeed(advertised: Double?): Double =
        if (advertised != null && advertised.isFinite() && advertised > 0.0) advertised else walkSpeed

    /** Allowed prediction lead: speed x (about 170 ms RTT + two ticks). 3 ft at 12 ft/s and 25 Hz. */
    fun predictionTolerance(speed: Double, tickHz: Double): Double {
        val hz = if (tickHz.isFinite() && tickHz > 0.0) tickHz else defaultTickHz
        return speed * (0.17 + 2.0 / hz)
    }
    /** Neo-Nilgiri `FightEvent.PULSE`: one fight round is `1,753 ms`. */
    const val fightRoundInterval = 1.753
    const val actionCadenceInterval = 1.753
    /** Kick wait / stun: three fight rounds (`5.259s`). */
    const val kickStunDuration = 1.753 * 3.0
    const val meleeRoundSeconds = fightRoundInterval
    const val bossMinRadius = 6.0
    const val npcDefaultRadius = 3.0
    const val npcDefaultHeight = 5.0
    const val bossDefaultHeight = 10.0
    const val coinHeight = 1.0
    const val fountainHeight = 3.0
    /** ±60° (120° total) forward wedge used for attacks, targeted skills, and object use. */
    const val facingHalfAngle = PI / 3
    /** Front quarter-slice (`[-π/4, +π/4]`) painted yellow on cylinders and cones. */
    const val frontQuarterHalfAngle = PI / 4
    const val supportRange = 25.0
    const val turnRate = 2.2
    const val orbitYawRate = 2.2
    const val orbitPitchRate = 1.6
    const val defaultOrbitYaw = 0.0
    const val defaultOrbitPitch = PI / 4
    const val defaultThirdPersonElevation = defaultOrbitPitch
    const val defaultFirstPersonYaw = 0.0
    const val defaultFirstPersonPitch = 0.0
    /** Eye height as a fraction of the player model's standing height (~5.6 ft for the 6 ft Paladin). */
    const val firstPersonEyeHeightRatio = 0.93
    const val firstPersonEyeHeight = playerHeight * firstPersonEyeHeightRatio
    const val thirdPersonPitchMin = 0.14
    const val thirdPersonPitchMax = 1.48
    const val firstPersonPitchMin = -0.65
    const val firstPersonPitchMax = 0.65
    const val thirdPersonTargetY = 3.0
    /** Default hemisphere radius at `zoom = 1`. `R = 22 / sin(π/4) ≈ 31.1127 ft`, 25 ft high and 22 ft back. */
    val defaultThirdPersonRadius = (25.0 - thirdPersonTargetY) / sin(PI / 4)
    val thirdPersonHemisphereRadius = defaultThirdPersonRadius
    /** Closest 3rd-person view is 3x closer than the former 20 ft minimum. */
    const val thirdPersonRadiusMin = 20.0 / 3.0
    /** The default view is also the farthest 3rd-person view. */
    val thirdPersonRadiusMax = defaultThirdPersonRadius
    const val thirdPersonCameraHeightMin = 1.0
    const val thirdPersonCameraHeightMax = 250.0
    const val defaultZoom = 1.0
    /** 3rd-person radius = default radius / zoom. Zoom above 1 moves closer. */
    const val minCameraZoom = defaultZoom
    val maxCameraZoom = thirdPersonHemisphereRadius / thirdPersonRadiusMin
    const val wallOcclusionMargin = 0.5
    const val occludingWallOpacity = 0.25
    /** Default 1st-person horizontal FOV: 2x the former 75 deg view width (~113.82 deg). */
    val defaultFirstPersonHorizontalFOV = 2.0 * atan(2.0 * tan(Math.toRadians(37.5))) * 180.0 / PI
    const val firstPersonHorizontalFOVMin = 45.0
    /** Widest 1st-person horizontal FOV: 2x the former 90 deg view width (~126.87 deg). */
    val firstPersonHorizontalFOVMax = 2.0 * atan(2.0 * tan(Math.toRadians(45.0))) * 180.0 / PI
    const val defaultThirdPersonHorizontalFOV = 75.0
    const val hexFloorWidth = 6.0
    val hexFloorCircumradius = hexFloorWidth / sqrt(3.0)
    const val hexFloorTileWorldW = hexFloorWidth
    val hexFloorTileWorldH = 3.0 * hexFloorCircumradius
    const val brickWidth = 4.0
    const val brickHeight = 1.5
    const val brickTileWorldW = brickWidth
    const val brickTileWorldH = brickHeight * 2
    /** Inner 5 ft-radius semicircle: solid 50% white, and the `leave` touch zone. */
    const val entranceInnerRadius = 5.0
    /** Outer 20 ft-radius semicircle concentric with [entranceInnerRadius]. */
    const val entranceOuterRadius = 20.0
    const val entranceMarkerY = 0.04
    const val entranceInnerOpacity = 0.50
    const val entranceOuterOpacity = 0.10
    const val entranceWallMargin = 0.5

    fun clamp(value: Double, lo: Double, hi: Double): Double = min(max(value, lo), hi)

    fun hexFloorRepeat(mapLength: Double, mapWidth: Double): Pair<Double, Double> =
        mapLength / hexFloorTileWorldW to mapWidth / hexFloorTileWorldH

    fun brickWallRepeat(wallLength: Double, wallHeight: Double): Pair<Double, Double> =
        wallLength / brickTileWorldW to wallHeight / brickTileWorldH

    /**
     * Heading of the entrance semicircle's bulge. `0` faces `+X`. The flat edge
     * sits on the wall that [startX]/[startZ] touches so the arc stays inside the room.
     */
    fun entranceMarkerInwardYaw(
        startX: Double,
        startZ: Double,
        mapLength: Double,
        mapWidth: Double,
        wallMargin: Double = entranceWallMargin,
    ): Double {
        if (startX <= wallMargin) return 0.0
        if (startX >= mapLength - wallMargin) return PI
        if (startZ <= wallMargin) return PI / 2
        if (startZ >= mapWidth - wallMargin) return -PI / 2
        val west = startX
        val east = mapLength - startX
        val south = startZ
        val north = mapWidth - startZ
        val nearest = min(min(west, east), min(south, north))
        return when (nearest) {
            west -> 0.0
            east -> PI
            south -> PI / 2
            else -> -PI / 2
        }
    }

    /**
     * White entrance-beacon opacity at [distance] feet from START.
     * Solid 50% through the inner 5 ft, then a linear fade to 10% at 20 ft,
     * and fully transparent beyond the outer semicircle.
     */
    fun entranceMarkerAlpha(distance: Double): Double {
        if (distance <= entranceInnerRadius) return entranceInnerOpacity
        if (distance > entranceOuterRadius) return 0.0
        val t = (distance - entranceInnerRadius) / (entranceOuterRadius - entranceInnerRadius)
        return entranceInnerOpacity + t * (entranceOuterOpacity - entranceInnerOpacity)
    }

    /**
     * True when the player's circle overlaps the inner 5 ft entrance semicircle:
     * `distance(player, START) <= 5.0 + playerRadius`.
     */
    fun isTouchingEntrance(
        playerX: Double,
        playerZ: Double,
        playerRadius: Double,
        startX: Double,
        startZ: Double,
    ): Boolean = distance(playerX, playerZ, startX, startZ) <= entranceInnerRadius + playerRadius

    fun clampSpawn(
        x: Double,
        z: Double,
        radius: Double,
        length: Double,
        width: Double,
    ): Pair<Double, Double> {
        val r = max(radius, 0.0)
        return clamp(x, r, length - r) to clamp(z, r, width - r)
    }

    fun clampHeight(y: Double): Double = clamp(y, 0.0, heightCap)

    fun clampColliderHeight(height: Double): Double = clamp(height, 0.1, heightCap)

    fun distance(x1: Double, z1: Double, x2: Double, z2: Double): Double = hypot(x2 - x1, z2 - z1)

    fun circleSurfaceDistance(
        x1: Double, z1: Double, r1: Double,
        x2: Double, z2: Double, r2: Double,
    ): Double = distance(x1, z1, x2, z2) - r1 - r2

    fun circlesInMeleeReach(
        x1: Double, z1: Double, r1: Double,
        x2: Double, z2: Double, r2: Double,
    ): Boolean = circleSurfaceDistance(x1, z1, r1, x2, z2, r2) <= meleeReach

    data class BoxBounds(val minX: Double, val maxX: Double, val minZ: Double, val maxZ: Double)

    fun boxBounds(x: Double, z: Double, halfExtent: Double = itemHalfExtent): BoxBounds =
        BoxBounds(x - halfExtent, x + halfExtent, z - halfExtent, z + halfExtent)

    fun pointToBoxDistance(
        px: Double,
        pz: Double,
        boxX: Double,
        boxZ: Double,
        halfExtent: Double = itemHalfExtent,
    ): Double {
        val bounds = boxBounds(boxX, boxZ, halfExtent)
        val cx = clamp(px, bounds.minX, bounds.maxX)
        val cz = clamp(pz, bounds.minZ, bounds.maxZ)
        return distance(px, pz, cx, cz)
    }

    fun circleToBoxSurfaceDistance(
        px: Double,
        pz: Double,
        playerRadius: Double,
        boxX: Double,
        boxZ: Double,
        halfExtent: Double = itemHalfExtent,
    ): Double = pointToBoxDistance(px, pz, boxX, boxZ, halfExtent) - playerRadius

    fun circleInMeleeReachOfBox(
        px: Double,
        pz: Double,
        playerRadius: Double,
        boxX: Double,
        boxZ: Double,
        halfExtent: Double = itemHalfExtent,
    ): Boolean = circleToBoxSurfaceDistance(px, pz, playerRadius, boxX, boxZ, halfExtent) <= meleeReach

    fun circleOverlapsBox(
        px: Double,
        pz: Double,
        radius: Double,
        boxX: Double,
        boxZ: Double,
        halfExtent: Double = itemHalfExtent,
    ): Boolean = pointToBoxDistance(px, pz, boxX, boxZ, halfExtent) < radius

    fun resolveCircleBox(
        px: Double,
        pz: Double,
        radius: Double,
        boxX: Double,
        boxZ: Double,
        halfExtent: Double = itemHalfExtent,
        length: Double,
        width: Double,
    ): Pair<Double, Double> {
        val bounds = boxBounds(boxX, boxZ, halfExtent)
        val closestX = clamp(px, bounds.minX, bounds.maxX)
        val closestZ = clamp(pz, bounds.minZ, bounds.maxZ)
        val dx = px - closestX
        val dz = pz - closestZ
        val dist = hypot(dx, dz)
        if (dist >= radius) {
            return clampSpawn(px, pz, radius, length, width)
        }
        if (dist > 1e-9) {
            val push = (radius - dist) / dist
            val pushed = clampSpawn(px + dx * push, pz + dz * push, radius, length, width)
            if (!circleOverlapsBox(pushed.first, pushed.second, radius, boxX, boxZ, halfExtent)) {
                return pushed
            }
        }
        val exits = listOf(
            bounds.minX - radius to pz,
            bounds.maxX + radius to pz,
            px to bounds.minZ - radius,
            px to bounds.maxZ + radius,
        )
        var best: Pair<Double, Double>? = null
        var bestDistance = Double.POSITIVE_INFINITY
        for (exit in exits) {
            val clamped = clampSpawn(exit.first, exit.second, radius, length, width)
            if (circleOverlapsBox(clamped.first, clamped.second, radius, boxX, boxZ, halfExtent)) continue
            val moved = distance(px, pz, clamped.first, clamped.second)
            if (moved < bestDistance) {
                bestDistance = moved
                best = clamped
            }
        }
        return best ?: clampSpawn(px, pz, radius, length, width)
    }

    fun resolveCircleCircle(
        px: Double,
        pz: Double,
        radius: Double,
        otherX: Double,
        otherZ: Double,
        otherRadius: Double,
        length: Double,
        width: Double,
    ): Pair<Double, Double> {
        val minDist = max(radius, 0.0) + max(otherRadius, 0.0)
        val dx = px - otherX
        val dz = pz - otherZ
        val dist = hypot(dx, dz)
        if (dist >= minDist) {
            return clampSpawn(px, pz, radius, length, width)
        }
        if (dist > 1e-9) {
            val push = (minDist - dist) / dist
            val pushed = clampSpawn(px + dx * push, pz + dz * push, radius, length, width)
            val pushedDist = distance(pushed.first, pushed.second, otherX, otherZ)
            if (pushedDist + 1e-9 >= minDist) return pushed
        }
        val exits = listOf(
            otherX + minDist to pz,
            otherX - minDist to pz,
            px to otherZ + minDist,
            px to otherZ - minDist,
        )
        var best: Pair<Double, Double>? = null
        var bestDistance = Double.POSITIVE_INFINITY
        for (exit in exits) {
            val clamped = clampSpawn(exit.first, exit.second, radius, length, width)
            val cleared = distance(clamped.first, clamped.second, otherX, otherZ)
            if (cleared + 1e-9 < minDist) continue
            val moved = distance(px, pz, clamped.first, clamped.second)
            if (moved < bestDistance) {
                bestDistance = moved
                best = clamped
            }
        }
        return best ?: clampSpawn(px, pz, radius, length, width)
    }

    data class BoxCollider(val x: Double, val z: Double, val halfExtent: Double)
    data class CircleCollider(val x: Double, val z: Double, val radius: Double)

    fun resolveMovement(
        x: Double,
        z: Double,
        dx: Double,
        dz: Double,
        radius: Double,
        boxes: List<BoxCollider>,
        circles: List<CircleCollider>,
        length: Double,
        width: Double,
        passes: Int = 3,
    ): Pair<Double, Double> {
        var next = moveWithBounds(x, z, dx, dz, radius, length, width)
        val iterations = max(passes, 1)
        repeat(iterations) {
            for (box in boxes) {
                next = resolveCircleBox(
                    next.first, next.second, radius,
                    box.x, box.z, box.halfExtent, length, width,
                )
            }
            for (circle in circles) {
                next = resolveCircleCircle(
                    next.first, next.second, radius,
                    circle.x, circle.z, circle.radius, length, width,
                )
            }
            next = clampSpawn(next.first, next.second, radius, length, width)
        }
        return next
    }

    fun moveWithBounds(
        x: Double,
        z: Double,
        dx: Double,
        dz: Double,
        radius: Double,
        length: Double,
        width: Double,
    ): Pair<Double, Double> = clampSpawn(x + dx, z + dz, radius, length, width)

    fun facing(dx: Double, dz: Double): Double = atan2(dz, dx)

    fun cameraForward(yaw: Double): Pair<Double, Double> = cos(yaw) to sin(yaw)

    fun cameraRight(yaw: Double): Pair<Double, Double> {
        val forward = cameraForward(yaw)
        return -forward.second to forward.first
    }

    fun cameraRelativeMove(padX: Double, padY: Double, cameraYaw: Double): Pair<Double, Double> {
        val forward = cameraForward(cameraYaw)
        val right = cameraRight(cameraYaw)
        return (padY * forward.first + padX * right.first) to (padY * forward.second + padX * right.second)
    }

    fun facingRelativeMove(padY: Double, facing: Double): Pair<Double, Double> {
        val throttle = clamp(padY, -1.0, 1.0)
        return throttle * cos(facing) to throttle * sin(facing)
    }

    fun steerFacing(
        facing: Double,
        padX: Double,
        dt: Double,
        turnRate: Double = this.turnRate,
    ): Double = wrapAngle(facing + turnRate * clamp(padX, -1.0, 1.0) * dt)

    fun applyTankSteer(
        facing: Double,
        padX: Double,
        padY: Double,
        dt: Double,
        turnRate: Double = this.turnRate,
    ): Triple<Double, Double, Double> = applyTankSteerAndStrafe(facing, padX, padY, 0.0, dt, turnRate)

    /** Lateral step without turning. `strafe > 0` is Right. Right is `(-sin, cos)`. */
    fun facingRelativeStrafe(strafe: Double, facing: Double): Pair<Double, Double> {
        val amount = clamp(strafe, -1.0, 1.0)
        return amount * -sin(facing) to amount * cos(facing)
    }

    fun applyTankSteerAndStrafe(
        facing: Double,
        padX: Double,
        padY: Double,
        strafe: Double,
        dt: Double,
        turnRate: Double = this.turnRate,
    ): Triple<Double, Double, Double> {
        val nextFacing = steerFacing(facing, padX, dt, turnRate)
        val walk = facingRelativeMove(padY, nextFacing)
        val side = facingRelativeStrafe(strafe, nextFacing)
        val combined = normalizeMove(walk.first + side.first, walk.second + side.second)
        return Triple(nextFacing, combined.first, combined.second)
    }

    fun lockedCameraLookYaw(playerFacing: Double, orbitYaw: Double): Double =
        wrapAngle(playerFacing + orbitYaw)

    fun roomNorthHeading(
        startX: Double,
        startZ: Double,
        bossX: Double?,
        bossZ: Double?,
    ): Double {
        if (bossX == null || bossZ == null) return 0.0
        val dx = bossX - startX
        val dz = bossZ - startZ
        if (hypot(dx, dz) < 1e-9) return 0.0
        return atan2(dz, dx)
    }

    fun compassNeedleAngle(northHeading: Double, cameraLookYaw: Double): Double =
        wrapAngle(northHeading - cameraLookYaw)

    fun lockedCameraPositionYaw(playerFacing: Double, orbitYaw: Double): Double =
        wrapAngle(playerFacing + PI + orbitYaw)

    fun thirdPersonCameraOffset(
        playerFacing: Double,
        orbitYaw: Double,
        distance: Double,
    ): Pair<Double, Double> {
        val yaw = lockedCameraPositionYaw(playerFacing, orbitYaw)
        return cos(yaw) * distance to sin(yaw) * distance
    }

    fun clampZoom(zoom: Double): Double {
        if (!zoom.isFinite()) return if (zoom == Double.POSITIVE_INFINITY) maxCameraZoom else defaultZoom
        return clamp(zoom, minCameraZoom, maxCameraZoom)
    }

    /** 1st-person pinch controls FOV independently of the 3rd-person orbit distance. */
    fun clampFirstPersonZoom(zoom: Double): Double {
        if (!zoom.isFinite()) return defaultZoom
        return clamp(
            zoom,
            defaultFirstPersonHorizontalFOV / firstPersonHorizontalFOVMax,
            defaultFirstPersonHorizontalFOV / firstPersonHorizontalFOVMin,
        )
    }

    fun thirdPersonRadius(zoom: Double): Double = thirdPersonHemisphereRadius / clampZoom(zoom)

    fun defaultThirdPersonCameraHeight(): Double = thirdPersonCameraPose(
        playerX = 0.0,
        playerZ = 0.0,
        playerFacing = 0.0,
        orbitYaw = defaultOrbitYaw,
        elevation = defaultOrbitPitch,
        zoom = defaultZoom,
    ).y

    /** 1st-person eye height for the local player's actual standing model height, feet above the floor. */
    fun firstPersonEyeHeight(modelHeight: Double?): Double =
        if (modelHeight != null && modelHeight.isFinite() && modelHeight > 0.0) {
            modelHeight * firstPersonEyeHeightRatio
        } else {
            firstPersonEyeHeight
        }

    fun firstPersonLookTarget(
        playerX: Double,
        playerZ: Double,
        playerFacing: Double,
        orbitYaw: Double,
        pitch: Double,
        lookDistance: Double = 20.0,
        eyeHeight: Double = firstPersonEyeHeight,
    ): Triple<Double, Double, Double> {
        val lookYaw = lockedCameraLookYaw(playerFacing, orbitYaw)
        val clamped = clampOrbitPitch(pitch, firstPerson = true)
        return Triple(
            playerX + cos(lookYaw) * lookDistance,
            eyeHeight + tan(clamped) * lookDistance,
            playerZ + sin(lookYaw) * lookDistance,
        )
    }

    data class CameraPose(val x: Double, val y: Double, val z: Double)

    fun thirdPersonCameraPose(
        playerX: Double,
        playerZ: Double,
        playerFacing: Double,
        orbitYaw: Double,
        elevation: Double,
        zoom: Double,
    ): CameraPose {
        val radius = thirdPersonRadius(zoom)
        val elev = clampOrbitPitch(elevation, firstPerson = false)
        val horizontal = radius * cos(elev)
        val y = (thirdPersonTargetY + radius * sin(elev)).coerceIn(thirdPersonCameraHeightMin, thirdPersonCameraHeightMax)
        val yaw = lockedCameraPositionYaw(playerFacing, orbitYaw)
        return CameraPose(
            playerX + cos(yaw) * horizontal,
            y,
            playerZ + sin(yaw) * horizontal,
        )
    }

    fun perimeterWallOccludesPlayer(
        wall: RaidPerimeterWall,
        cameraX: Double,
        cameraZ: Double,
        playerX: Double,
        playerZ: Double,
        mapLength: Double = defaultMapLength,
        mapWidth: Double = defaultMapWidth,
        margin: Double = wallOcclusionMargin,
        cameraY: Double? = null,
        wallHeight: Double = perimeterWallHeight,
    ): Boolean {
        val crosses = when (wall) {
            RaidPerimeterWall.WEST -> cameraX < margin && playerX >= 0
            RaidPerimeterWall.EAST -> cameraX > mapLength - margin && playerX <= mapLength
            RaidPerimeterWall.SOUTH -> cameraZ < margin && playerZ >= 0
            RaidPerimeterWall.NORTH -> cameraZ > mapWidth - margin && playerZ <= mapWidth
        }
        if (!crosses) return false
        if (cameraY == null || !cameraY.isFinite()) return true
        val cameraOut = when (wall) {
            RaidPerimeterWall.WEST -> -cameraX
            RaidPerimeterWall.EAST -> cameraX - mapLength
            RaidPerimeterWall.SOUTH -> -cameraZ
            RaidPerimeterWall.NORTH -> cameraZ - mapWidth
        }
        val playerOut = when (wall) {
            RaidPerimeterWall.WEST -> -playerX
            RaidPerimeterWall.EAST -> playerX - mapLength
            RaidPerimeterWall.SOUTH -> -playerZ
            RaidPerimeterWall.NORTH -> playerZ - mapWidth
        }
        val span = cameraOut - playerOut
        if (span <= 1e-9) return cameraY <= wallHeight
        // Check the lowest sight line, from the camera to the player's feet.
        val t = (-playerOut / span).coerceIn(0.0, 1.0)
        return cameraY * t <= wallHeight
    }

    fun firstPersonHorizontalFOV(zoom: Double): Double = clamp(
        defaultFirstPersonHorizontalFOV / max(zoom, 1e-6),
        firstPersonHorizontalFOVMin,
        firstPersonHorizontalFOVMax,
    )

    fun clampOrbitPitch(pitch: Double, firstPerson: Boolean): Double =
        if (firstPerson) clamp(pitch, firstPersonPitchMin, firstPersonPitchMax)
        else clamp(pitch, thirdPersonPitchMin, thirdPersonPitchMax)

    fun applyCameraOrbit(
        padX: Double,
        padY: Double,
        orbitYaw: Double,
        orbitPitch: Double,
        dt: Double,
        firstPerson: Boolean,
        yawRate: Double = orbitYawRate,
        pitchRate: Double = orbitPitchRate,
    ): Pair<Double, Double> {
        val nextYaw = wrapAngle(orbitYaw + yawRate * clamp(padX, -1.0, 1.0) * dt)
        val nextPitch = clampOrbitPitch(
            orbitPitch + pitchRate * clamp(padY, -1.0, 1.0) * dt,
            firstPerson,
        )
        return nextYaw to nextPitch
    }

    /**
     * Zero-roll camera transform. Cameras look down local `-Z`, so column 2 is `-forward`.
     * Right-handed: `right × up = -forward`, det `+1`. Column-major 4×4.
     */
    fun makeLevelCameraTransform(
        fromX: Float, fromY: Float, fromZ: Float,
        toX: Float, toY: Float, toZ: Float,
    ): FloatArray {
        var fx = toX - fromX
        var fy = toY - fromY
        var fz = toZ - fromZ
        val forwardLength = sqrt(fx * fx + fy * fy + fz * fz)
        if (forwardLength < 1e-8f) {
            fx = 0f; fy = 0f; fz = -1f
        } else {
            fx /= forwardLength; fy /= forwardLength; fz /= forwardLength
        }
        // right = forward × worldUp(0,1,0) = (fz, 0, -fx)? Wait:
        // a × b = (ay*bz - az*by, az*bx - ax*bz, ax*by - ay*bx)
        // forward × (0,1,0) = (fy*0 - fz*1, fz*0 - fx*0, fx*1 - fy*0) = (-fz, 0, fx)
        var rx = -fz
        var ry = 0f
        var rz = fx
        val rightLenSq = rx * rx + ry * ry + rz * rz
        if (rightLenSq < 1e-10f) {
            // fallback: forward × (0,0,1)
            rx = fy * 1f - fz * 0f
            ry = fz * 0f - fx * 1f
            rz = fx * 0f - fy * 0f
            val fallbackSq = rx * rx + ry * ry + rz * rz
            if (fallbackSq < 1e-10f) {
                rx = 1f; ry = 0f; rz = 0f
            }
        }
        val rightLen = sqrt(rx * rx + ry * ry + rz * rz)
        rx /= rightLen; ry /= rightLen; rz /= rightLen
        // up = right × forward
        val ux = ry * fz - rz * fy
        val uy = rz * fx - rx * fz
        val uz = rx * fy - ry * fx
        return floatArrayOf(
            rx, ry, rz, 0f,
            ux, uy, uz, 0f,
            -fx, -fy, -fz, 0f,
            fromX, fromY, fromZ, 1f,
        )
    }

    /**
     * Billboard basis facing the camera: local `+X` is camera-right, local `+Y` is
     * camera-up, local `+Z` is `-camForward`. [cameraTransform] is the Filament
     * camera model matrix whose columns are `(right, up, -forward, position)`.
     */
    fun makeBillboardMatrix(cameraTransform: FloatArray): FloatArray = floatArrayOf(
        cameraTransform[0], cameraTransform[1], cameraTransform[2], 0f,
        cameraTransform[4], cameraTransform[5], cameraTransform[6], 0f,
        cameraTransform[8], cameraTransform[9], cameraTransform[10], 0f,
        0f, 0f, 0f, 1f,
    )

    /**
     * Filament Y rotation used by the raid viewport. Column 0 is
     * `(cos(yaw), 0, -sin(yaw))`, so aligning local `+X` with world facing
     * `(cos(facing), 0, +sin(facing))` requires `yaw = -facing`.
     */
    fun filamentYaw(facing: Double): Double = -facing

    /** World direction of local `+X` after [filamentYaw] / `rotationY(-facing)`. */
    fun filamentFrontDirection(facing: Double): Pair<Double, Double> {
        val yaw = filamentYaw(facing)
        return cos(yaw) to -sin(yaw)
    }

    fun wrapAngle(radians: Double): Double {
        var angle = radians
        while (angle > PI) angle -= 2 * PI
        while (angle < -PI) angle += 2 * PI
        return angle
    }

    /** Default maximum nameplate line length, in characters. */
    const val NAMEPLATE_MAX_LINE_LENGTH = 22

    /**
     * Undo the MUD's fixed-width nameplate wrap (`RaidMessages.wrapEvery`, a newline
     * inserted after every 12th character, even mid-word). Those newlines are removed
     * outright, because they were inserted rather than replacing a space, so a split
     * word is rejoined and a newline placed before a space leaves that single space.
     */
    fun undoFixedWidthWrap(text: String): String =
        text.replace("\r\n", "").replace("\n", "").replace("\r", "")

    /**
     * Wrap a nameplate string into lines of at most [maxLineLength] characters.
     * Server-inserted fixed-width newlines are removed first, then lines break only at
     * word boundaries. A single token longer than [maxLineLength] is hard-broken.
     */
    fun wrapNameplate(text: String, maxLineLength: Int = NAMEPLATE_MAX_LINE_LENGTH): List<String> {
        val limit = max(maxLineLength, 1)
        val trimmed = undoFixedWidthWrap(text).trim()
        if (trimmed.isEmpty()) return listOf("")
        val words = trimmed.split(Regex("\\s+")).filter { it.isNotEmpty() }
        val lines = mutableListOf<String>()
        val current = StringBuilder()

        fun flush() {
            if (current.isNotEmpty()) {
                lines += current.toString()
                current.clear()
            }
        }

        fun appendToken(token: String) {
            if (token.length > limit) {
                flush()
                var remaining = token
                while (remaining.length > limit) {
                    lines += remaining.take(limit)
                    remaining = remaining.drop(limit)
                }
                if (remaining.isNotEmpty()) current.append(remaining)
                return
            }
            if (current.isEmpty()) {
                current.append(token)
                return
            }
            if (current.length + 1 + token.length <= limit) {
                current.append(' ').append(token)
            } else {
                flush()
                current.append(token)
            }
        }

        for (word in words) appendToken(word)
        flush()
        return lines.ifEmpty { listOf("") }
    }

    fun isFacing(
        fromX: Double,
        fromZ: Double,
        facing: Double,
        targetX: Double,
        targetZ: Double,
        halfAngleRadians: Double = facingHalfAngle,
    ): Boolean {
        val dx = targetX - fromX
        val dz = targetZ - fromZ
        if (hypot(dx, dz) < 1e-9) return true
        val delta = wrapAngle(atan2(dz, dx) - facing)
        return abs(delta) <= halfAngleRadians + 1e-9
    }

    fun normalizeMove(dx: Double, dz: Double): Pair<Double, Double> {
        val clampedX = clamp(dx, -1.0, 1.0)
        val clampedZ = clamp(dz, -1.0, 1.0)
        val length = hypot(clampedX, clampedZ)
        return if (length > 1) clampedX / length to clampedZ / length else clampedX to clampedZ
    }

    fun inAoERange(
        x1: Double, z1: Double,
        x2: Double, z2: Double,
        radius: Double = aoeRadius,
    ): Boolean = distance(x1, z1, x2, z2) <= radius

    fun segmentIntersectsBox(
        x1: Double, z1: Double,
        x2: Double, z2: Double,
        boxX: Double, boxZ: Double,
        halfExtent: Double = itemHalfExtent,
    ): Boolean {
        val bounds = boxBounds(boxX, boxZ, halfExtent)
        var t0 = 0.0
        var t1 = 1.0
        val dx = x2 - x1
        val dz = z2 - z1

        fun clip(p: Double, q: Double): Boolean {
            if (abs(p) < 1e-12) return q >= 0
            val r = q / p
            if (p < 0) {
                if (r > t1) return false
                if (r > t0) t0 = r
            } else {
                if (r < t0) return false
                if (r < t1) t1 = r
            }
            return true
        }

        if (!clip(-dx, x1 - bounds.minX)) return false
        if (!clip(dx, bounds.maxX - x1)) return false
        if (!clip(-dz, z1 - bounds.minZ)) return false
        if (!clip(dz, bounds.maxZ - z1)) return false
        return t0 <= t1
    }

    fun hasLineOfSight(
        fromX: Double,
        fromZ: Double,
        toX: Double,
        toZ: Double,
        blockers: List<BoxCollider>,
    ): Boolean {
        for (blocker in blockers) {
            val hits = segmentIntersectsBox(fromX, fromZ, toX, toZ, blocker.x, blocker.z, blocker.halfExtent)
            if (!hits) continue
            val fromInside = pointToBoxDistance(fromX, fromZ, blocker.x, blocker.z, blocker.halfExtent) <= 1e-9
            val toInside = pointToBoxDistance(toX, toZ, blocker.x, blocker.z, blocker.halfExtent) <= 1e-9
            if (fromInside || toInside) continue
            val inset = 0.02
            val dist = distance(fromX, fromZ, toX, toZ)
            if (dist < 1e-9) return true
            val ux = (toX - fromX) / dist
            val uz = (toZ - fromZ) / dist
            val openHit = segmentIntersectsBox(
                fromX + ux * inset, fromZ + uz * inset,
                toX - ux * inset, toZ - uz * inset,
                blocker.x, blocker.z, blocker.halfExtent,
            )
            if (openHit) return false
        }
        return true
    }
}
