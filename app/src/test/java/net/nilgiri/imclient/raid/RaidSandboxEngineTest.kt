package net.nilgiri.imclient.raid

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RaidSandboxEngineTest {
    @Test
    fun room1202SpawnsMatchBlueprint() {
        val engine = RaidSandboxEngine("Nilgirian")
        val world = engine.world
        assertEquals(1000.0, world.map.length, 0.0)
        assertEquals(500.0, world.map.width, 0.0)
        assertEquals(2.0, world.selfPlayer!!.x, 1e-9)
        assertEquals(250.0, world.selfPlayer!!.z, 1e-9)
        assertEquals("a gold coin", world.entity("item-21")!!.label)
        assertEquals("coin", world.entity("item-21")!!.keyword)
        assertEquals("coin", world.entity("item-21")!!.commandKeyword)
        assertEquals("a marble fountain", world.entity("item-3033")!!.label)
        assertEquals("fountain", world.entity("item-3033")!!.keyword)
        assertEquals("fountain", world.entity("item-3033")!!.commandKeyword)
        assertEquals("the beastly fido", world.entity("mob-3062")!!.label)
        assertEquals("fido", world.entity("mob-3062")!!.keyword)
        assertEquals("fido", world.entity("mob-3062")!!.commandKeyword)
        assertEquals("the queen spider", world.entity("mob-16004")!!.label)
        assertEquals("spider", world.entity("mob-16004")!!.keyword)
        assertEquals("spider", world.entity("mob-16004")!!.commandKeyword)
        assertEquals(3.0, world.entity("mob-3062")!!.radius, 0.0)
        assertEquals(6.0, world.entity("mob-16004")!!.radius, 0.0)
        assertEquals(994.0, world.entity("mob-16004")!!.x, 1e-9)
    }

    @Test
    fun selfHealAllowedWithoutFacingAndUpdatesMana() {
        val engine = RaidSandboxEngine("Nilgirian")
        engine.setFacing(PI_BACK)
        engine.command("heal", now = 10.0)
        assertEquals(40.0, engine.world.selfPlayer!!.mana!!, 1e-9)
        engine.command("quaff blue", now = 10.0 + RaidMath.actionCadenceInterval)
        assertEquals("quaff blue", engine.log.last())
    }

    @Test
    fun meleeHonorsFightRoundCadence() {
        val engine = RaidSandboxEngine("Nilgirian")
        placeNextToFido(engine)
        engine.setTarget("mob-3062")
        engine.hotButton("attack", now = 20.0)
        val hpAfterFirst = engine.world.entity("mob-3062")!!.hp!!
        engine.hotButton("attack", now = 20.0 + 0.2)
        assertEquals(hpAfterFirst, engine.world.entity("mob-3062")!!.hp!!, 1e-9)
        engine.hotButton("attack", now = 20.0 + RaidMath.fightRoundInterval)
        assertTrue(engine.world.entity("mob-3062")!!.hp!! < hpAfterFirst)
    }

    @Test
    fun fountainDrinkHonorsActionCadence() {
        val engine = RaidSandboxEngine("Nilgirian")
        val player = engine.world.selfPlayer!!
        engine.world = engine.world.replace(player.copy(x = 750.0, z = 372.0, facing = PI_NORTH, hp = 80.0))
        engine.command("drink fountain", now = 5.0)
        assertEquals(85.0, engine.world.selfPlayer!!.hp!!, 1e-9)
        engine.command("drink fountain", now = 5.2)
        assertEquals(85.0, engine.world.selfPlayer!!.hp!!, 1e-9)
        engine.command("drink fountain", now = 5.0 + RaidMath.actionCadenceInterval)
        assertEquals(90.0, engine.world.selfPlayer!!.hp!!, 1e-9)
    }

    @Test
    fun kickAppliesThreeRoundLag() {
        val engine = RaidSandboxEngine("Nilgirian")
        placeNextToFido(engine)
        engine.setTarget("mob-3062")
        engine.hotButton("kick", now = 30.0)
        assertTrue(engine.world.entity("mob-3062")!!.isStunned)
        engine.hotButton("attack", now = 30.0 + RaidMath.fightRoundInterval)
        assertEquals("Wait a moment.", engine.log.last())
        engine.hotButton("attack", now = 30.0 + RaidMath.kickStunDuration)
        assertTrue(engine.log.last().contains("hit") || engine.world.entity("mob-3062") == null)
    }

    @Test
    fun corpsesAreWalkable() {
        val engine = RaidSandboxEngine("Nilgirian")
        val fido = engine.world.entity("mob-3062")!!
        engine.world = engine.world.remove(fido.id).replace(
            fido.copy(id = "corpse-3062", kind = RaidEntityKind.corpse, flags = listOf(RaidFlag.dead)),
        )
        val player = engine.world.selfPlayer!!
        engine.world = engine.world.replace(player.copy(x = fido.x - 4.0, z = fido.z, facing = 0.0))
        engine.setFacing(0.0)
        engine.setMove(1.0, 0.0)
        engine.tick(0.2, 1.0)
        assertTrue(engine.world.selfPlayer!!.x > fido.x - 4.0)
    }

    @Test
    fun playerCannotWalkThroughFidoOrCoin() {
        val engine = RaidSandboxEngine("Nilgirian")
        val fido = engine.world.entity("mob-3062")!!
        val player = engine.world.selfPlayer!!
        engine.world = engine.world.replace(player.copy(x = fido.x - 6.0, z = fido.z, facing = 0.0))
        engine.setFacing(0.0)
        engine.setMove(1.0, 0.0)
        repeat(20) { engine.tick(0.05, 1.0 + it * 0.05) }
        val dist = RaidMath.distance(engine.world.selfPlayer!!.x, engine.world.selfPlayer!!.z, fido.x, fido.z)
        assertTrue(dist + 1e-6 >= player.radius + fido.radius)

        val coin = engine.world.entity("item-21")!!
        engine.world = engine.world.replace(engine.world.selfPlayer!!.copy(x = coin.x - 4.0, z = coin.z, facing = 0.0))
        engine.setMove(1.0, 0.0)
        repeat(20) { engine.tick(0.05, 3.0 + it * 0.05) }
        assertFalse(
            RaidMath.circleOverlapsBox(
                engine.world.selfPlayer!!.x, engine.world.selfPlayer!!.z, 2.0, coin.x, coin.z, 1.0,
            ),
        )
    }

    @Test
    fun attackerNameplateFlashesForQuarterSecond() {
        val engine = RaidSandboxEngine("Nilgirian")
        engine.setFacing(0.0)
        engine.setMove(1.0, 0.0)
        var now = 1000.0
        var flashedAt: Double? = null
        repeat(2000) {
            engine.tick(0.05, now)
            if (engine.world.attackFlashUntil["mob-3062"] != null) {
                flashedAt = now
                return@repeat
            }
            now += 0.05
        }
        assertNotNull("fido should reach melee and attack", flashedAt)
        val attackNow = flashedAt!!
        assertEquals(attackNow + RaidWorld.ATTACK_FLASH_DURATION, engine.world.attackFlashUntil["mob-3062"]!!, 1e-9)
        assertTrue(engine.world.isAttackFlashing("mob-3062", attackNow))
        engine.tick(0.05, attackNow + 0.26)
        assertFalse(engine.world.isAttackFlashing("mob-3062", attackNow + 0.26))
    }

    @Test
    fun leaveTargetAndLookIgnoreCadence() {
        val engine = RaidSandboxEngine("Nilgirian")
        engine.command("heal", now = 1.0)
        engine.setTarget("mob-3062")
        engine.command("look fido", now = 1.1)
        assertEquals("You look at the beastly fido.", engine.log.last())
        engine.command("leave", now = 1.2)
        assertTrue(engine.isEnded)
    }

    @Test
    fun leaveSucceedsWhenTouchingInnerEntranceSemicircle() {
        val engine = RaidSandboxEngine("Nilgirian")
        val player = engine.world.selfPlayer!!
        val startX = engine.world.startX
        val startZ = engine.world.startZ
        engine.world = engine.world.replace(
            player.copy(x = startX + RaidMath.entranceInnerRadius + player.radius, z = startZ),
        )
        assertTrue(
            RaidMath.isTouchingEntrance(
                engine.world.selfPlayer!!.x,
                engine.world.selfPlayer!!.z,
                engine.world.selfPlayer!!.radius,
                startX,
                startZ,
            ),
        )
        engine.command("leave", now = 2.0)
        assertTrue(engine.isEnded)
        assertEquals("You leave the raid.", engine.log.last())
    }

    @Test
    fun leaveRejectedWhenOutsideInnerEntranceSemicircle() {
        val engine = RaidSandboxEngine("Nilgirian")
        val player = engine.world.selfPlayer!!
        engine.world = engine.world.replace(
            player.copy(
                x = engine.world.startX + RaidMath.entranceInnerRadius + player.radius + 0.05,
                z = engine.world.startZ,
            ),
        )
        assertFalse(
            RaidMath.isTouchingEntrance(
                engine.world.selfPlayer!!.x,
                engine.world.selfPlayer!!.z,
                engine.world.selfPlayer!!.radius,
                engine.world.startX,
                engine.world.startZ,
            ),
        )
        engine.command("leave", now = 2.0)
        assertFalse(engine.isEnded)
        assertEquals("Move to the raid entrance to leave.", engine.log.last())
    }

    private fun placeNextToFido(engine: RaidSandboxEngine) {
        val fido = engine.world.entity("mob-3062")!!
        val player = engine.world.selfPlayer!!
        engine.world = engine.world.replace(
            player.copy(x = fido.x - player.radius - fido.radius - 1.0, z = fido.z, facing = 0.0),
        )
        engine.setFacing(0.0)
    }

    companion object {
        private const val PI_BACK = Math.PI
        private const val PI_NORTH = Math.PI / 2
    }

    @Test
    fun lootingCorpseLeavesItOnFloorMarkedLooted() {
        val engine = RaidSandboxEngine("Sin")
        val fido = engine.world.entities.first { it.keyword == "fido" }
        val corpse = fido.copy(
            id = "corpse-3062",
            kind = RaidEntityKind.corpse,
            label = "corpse",
            x = 5.0,
            z = 250.0,
            animState = RaidAnimState.death,
            flags = emptyList(),
        )
        engine.world = engine.world.replace(corpse)
        engine.tap(corpse.id, now = 10.0)
        val remaining = engine.world.entity(corpse.id)
        assertTrue(remaining != null && remaining.isLooted)
        engine.tap(corpse.id, now = 15.0)
        assertTrue(engine.log.last().contains("already looted"))
    }
}
