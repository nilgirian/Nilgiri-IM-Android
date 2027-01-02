package net.nilgiri.imclient.raid
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RaidDeathExitTest {
    private val initJson = """{"type":"raid_init","raid_id":"raid-death-1","room_id":1202,"self_id":"player-1","initiator_id":"player-1",
        "map":{"length":1000,"width":500,"height_cap":50},"start":{"x":0,"z":250},"tick_hz":25,
        "entities":[
          {"id":"player-1","kind":"player","label":"Nilgirian","x":10,"y":0,"z":250,"facing":0,"radius":2,"height":6,"model_id":"player_human","anim_state":"idle","flags":["initiator"],"hp":100,"max_hp":100},
          {"id":"player-2","kind":"player","label":"Friend","x":12,"y":0,"z":250,"facing":0,"radius":2,"height":6,"model_id":"player_human","anim_state":"idle","flags":[],"hp":100,"max_hp":100}
        ]}"""

    private fun makeSession(): RaidSession {
        val session = RaidSession("Nilgirian", autoLive = true, logStore = RaidLogStore(), initialRaidId = "raid-death-1")
        session.receiveInboundForTesting(RaidWire.decodeInbound(initJson))
        return session
    }

    private fun send(session: RaidSession, json: String) {
        session.receiveInboundForTesting(RaidWire.decodeInbound(json))
    }

    private fun tick(entities: String) =
        """{"type":"state_tick","raid_id":"raid-death-1","tick":5,"t":1000,"entities":[$entities]}"""

    @Test
    fun delayIsClipDurationPlusOneSecond() {
        assertEquals(4.167, RaidDeathExit.delay(3.167), 1e-9)
        assertEquals(3.567, RaidDeathExit.delay(2.567), 1e-9)
        // Part of the clip already played: only the rest counts.
        assertEquals(3.0, RaidDeathExit.delay(3.0, 1.0), 1e-9)
    }

    @Test
    fun delayFallsBackWhenClipUnknownAndIsCapped() {
        assertEquals(3.5, RaidDeathExit.delay(null), 1e-9)
        assertEquals(3.5, RaidDeathExit.delay(0.0), 1e-9)
        assertEquals(3.5, RaidDeathExit.delay(Double.NaN), 1e-9)
        assertEquals(6.0, RaidDeathExit.delay(20.0), 1e-9)
        assertEquals(6.0, RaidDeathExit.MAXIMUM_DELAY, 1e-9)
    }

    @Test
    fun wipeDeathHoldsRaidThenDismissesAfterClipPlusOneSecond() {
        val session = makeSession()
        var dismissed = 0
        session.onDismiss = { dismissed++ }
        session.deathClipProgressProvider = { RaidDeathClipProgress(0.3, 0.0) }
        send(session, """{"type":"event","kind":"death","entity_id":"player-1"}""")
        send(session, """{"type":"raid_end","reason":"wipe","raid_id":"raid-death-1"}""")
        assertTrue(session.deathExitPending)
        assertEquals(0, dismissed)
        assertEquals(1, session.state.value.deathBannerId)
        assertTrue(session.state.value.world.selfPlayer?.isDead == true)

        Thread.sleep(800)
        assertEquals("still holding before 0.3 + 1.0 s", 0, dismissed)
        Thread.sleep(900)
        assertEquals(1, dismissed)
        assertFalse(session.deathExitPending)
        session.shutdown()
    }

    @Test
    fun deathWhileOthersLiveKeepsLocalBodyAndDismissesAfterFallback() {
        val session = makeSession()
        var dismissed = 0
        session.onDismiss = { dismissed++ }
        send(session, tick("""
            {"id":"player-2","kind":"player","label":"Friend","x":12,"y":0,"z":250,"facing":0,"radius":2,"height":6,"model_id":"player_human","anim_state":"idle","flags":[],"hp":100,"max_hp":100},
            {"id":"corpse-player-1","kind":"corpse","label":"a corpse of Nilgirian","x":10,"y":0,"z":250,"facing":0,"radius":1,"height":1,"model_id":"corpse","anim_state":"death","flags":["dead"],"sex":"male"}
        """))
        send(session, """{"type":"raid_ended","reason":"left","raid_id":"raid-death-1"}""")
        assertTrue(session.deathExitPending)
        val body = session.state.value.world.selfPlayer
        assertNotNull("local model stays in the scene", body)
        assertEquals(RaidAnimState.death, body?.animState)
        assertNull("no duplicate body", session.state.value.world.entity("corpse-player-1"))
        assertEquals(1, session.state.value.deathBannerId)

        Thread.sleep(3000)
        assertEquals("fallback 2.5 + 1.0 s has not passed", 0, dismissed)
        Thread.sleep(900)
        assertEquals(1, dismissed)
        session.shutdown()
    }

    @Test
    fun deathExitIsCappedAtSixSeconds() {
        val session = makeSession()
        var dismissed = 0
        session.onDismiss = { dismissed++ }
        session.deathClipProgressProvider = { RaidDeathClipProgress(60.0, 0.0) }
        send(session, """{"type":"event","kind":"death","entity_id":"player-1"}""")
        send(session, """{"type":"raid_end","reason":"wipe"}""")
        assertTrue(session.deathExitPending)
        Thread.sleep(5300)
        assertEquals(0, dismissed)
        Thread.sleep(1200)
        assertEquals(1, dismissed)
        session.shutdown()
    }

    @Test
    fun closeDuringDeathDelayDismissesImmediately() {
        val session = makeSession()
        var dismissed = 0
        session.onDismiss = { dismissed++ }
        send(session, """{"type":"event","kind":"death","entity_id":"player-1"}""")
        send(session, """{"type":"raid_end","reason":"wipe"}""")
        assertTrue(session.deathExitPending)
        session.dismiss()
        assertEquals(1, dismissed)
        assertFalse(session.deathExitPending)
        Thread.sleep(3800)
        assertEquals("the delayed dismissal does not fire again", 1, dismissed)
        session.shutdown()
    }

    @Test
    fun leavingAliveIsNotDelayed() {
        val session = makeSession()
        var dismissed = 0
        session.onDismiss = { dismissed++ }
        send(session, """{"type":"event","kind":"death","entity_id":"player-2"}""")
        send(session, """{"type":"raid_end","reason":"left"}""")
        assertFalse(session.localPlayerDied)
        assertFalse(session.deathExitPending)
        assertEquals(1, dismissed)
        session.shutdown()
    }

    @Test
    fun downedStunDoesNotCountAsDeath() {
        val session = makeSession()
        var dismissed = 0
        session.onDismiss = { dismissed++ }
        send(session, tick("""
            {"id":"player-1","kind":"player","label":"Nilgirian","x":10,"y":0,"z":250,"facing":0,"radius":2,"height":6,"model_id":"player_human","anim_state":"stun","flags":["stunned"],"hp":-5,"max_hp":100},
            {"id":"player-2","kind":"player","label":"Friend","x":12,"y":0,"z":250,"facing":0,"radius":2,"height":6,"model_id":"player_human","anim_state":"idle","flags":[],"hp":100,"max_hp":100}
        """))
        assertFalse(session.localPlayerDied)
        send(session, """{"type":"raid_end","reason":"terminated"}""")
        assertFalse(session.deathExitPending)
        assertEquals(1, dismissed)
        session.shutdown()
    }

    @Test
    fun deathLineShowsBannerOnlyOnce() {
        val session = makeSession()
        send(session, """{"type":"event","kind":"death","entity_id":"player-1"}""")
        send(session, """{"type":"raid_end","reason":"wipe"}""")
        assertEquals(1, session.state.value.deathBannerId)
        send(session, """{"type":"text","lines":["Sorry, you are dead."]}""")
        assertEquals(1, session.state.value.deathBannerId)
        session.shutdown()
    }

    @Test
    fun deathBannerStaysFullyVisibleUntilDismissal() = kotlinx.coroutines.runBlocking {
        val session = makeSession()
        val opacity = java.util.concurrent.atomic.AtomicReference(0f)
        val fades = java.util.concurrent.atomic.AtomicInteger(0)
        val visibleAtDismissal = java.util.concurrent.atomic.AtomicBoolean(false)
        val dismissed = java.util.concurrent.CountDownLatch(1)
        var stack = net.nilgiri.imclient.ui.screens.AwardStack()
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default)
        var banner: kotlinx.coroutines.Job? = null
        fun play() {
            banner?.cancel()
            val hold = session.state.value.holdsDeathBanner
            stack = stack.beginDeath()
            banner = scope.launch {
                net.nilgiri.imclient.ui.screens.playDeathBanner(
                    hold = hold,
                    show = { opacity.set(1f) },
                    fade = {
                        fades.incrementAndGet()
                        opacity.set(0f)
                    },
                )
                stack = stack.endDeath(0L)
            }
        }
        session.onDismiss = {
            visibleAtDismissal.set(session.state.value.holdsDeathBanner && opacity.get() == 1f)
            banner?.cancel()
            dismissed.countDown()
        }
        try {
            session.deathClipProgressProvider = { RaidDeathClipProgress(3.5, 0.0) }
            // The banner starts with normal timing before the raid ends.
            send(session, """{"type":"text","lines":["Sorry, you are dead."]}""")
            assertFalse(session.state.value.holdsDeathBanner)
            play()
            Thread.sleep(100)
            send(session, """{"type":"raid_end","reason":"wipe"}""")
            assertTrue(session.state.value.holdsDeathBanner)
            play()
            stack = stack.add("+10 XP!", 0L)

            // Past the normal 3 s hold and 0.8 s fade, still before dismissal at 4.5 s.
            repeat(8) {
                Thread.sleep(500)
                assertEquals(1L, dismissed.count)
                assertTrue(session.state.value.holdsDeathBanner)
                assertEquals(1f, opacity.get(), 0f)
                assertEquals(0, fades.get())
                assertTrue(stack.deathActive)
                assertTrue(stack.entries.isEmpty())
                assertEquals(listOf("+10 XP!"), stack.waiting)
            }
            assertTrue(dismissed.await(2, java.util.concurrent.TimeUnit.SECONDS))
            assertTrue("banner is still fully visible when the raid closes", visibleAtDismissal.get())
        } finally {
            scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
            session.shutdown()
        }
    }

    @Test
    fun leavingAliveDoesNotHoldDeathBanner() {
        val session = makeSession()
        send(session, """{"type":"raid_end","reason":"left"}""")
        assertFalse(session.state.value.holdsDeathBanner)
        session.shutdown()
    }
}
