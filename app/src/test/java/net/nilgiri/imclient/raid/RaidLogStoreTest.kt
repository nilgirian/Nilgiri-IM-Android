package net.nilgiri.imclient.raid

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class RaidLogStoreTest {
    private fun session(store: RaidLogStore, raidId: String) =
        RaidSession("Nilgirian", autoLive = true, logStore = store, initialRaidId = raidId)

    private fun start(session: RaidSession, raidId: String) {
        val json = """{"type":"raid_init","raid_id":"__RAID__","room_id":1202,"self_id":"player-1","initiator_id":"player-1","map":{"length":1000,"width":500,"height_cap":50},"start":{"x":0,"z":250},"tick_hz":25,"entities":[]}"""
        session.receiveInboundForTesting(RaidWire.decodeInbound(json.replace("__RAID__", raidId)))
    }

    private fun text(session: RaidSession, vararg lines: String) {
        session.receiveInboundForTesting(RaidInbound.Text(RaidTextMessage(type = "text", lines = lines.toList())))
    }

    @Test
    fun backlogSurvivesRecreatingSessionForSameRaid() {
        val store = RaidLogStore()
        val first = session(store, "raid-a")
        assertEquals(emptyList<String>(), first.state.value.logLines)
        assertNotNull(first.state.value.connectionStatus)
        first.receiveSocketStatus("Connecting to ws://127.0.0.1:1/raid…")
        first.receiveSocketStatus("Raid socket open. Authenticating…")
        assertEquals(emptyList<String>(), first.state.value.logLines)
        start(first, "raid-a")
        text(first, "You hit Fido.", "Fido misses you.")
        val backlog = listOf("Raid started.", "You hit Fido.", "Fido misses you.")
        assertEquals(backlog, first.state.value.logLines)
        assertNull(first.state.value.connectionStatus)
        first.shutdown()

        val resumed = session(store, "raid-a")
        assertEquals(backlog, resumed.state.value.logLines)
        assertEquals("Reconnecting…", resumed.state.value.connectionStatus)
        resumed.receiveSocketStatus("Connecting to ws://127.0.0.1:1/raid…")
        resumed.receiveSocketStatus("Raid socket open. Authenticating…")
        assertEquals(backlog, resumed.state.value.logLines)

        text(first, "Late old message.")
        start(resumed, "raid-a")
        assertEquals(backlog, resumed.state.value.logLines)
        assertNull(resumed.state.value.connectionStatus)
        resumed.receiveSocketStatus("Raid socket open. Authenticating…")
        assertNull(resumed.state.value.connectionStatus)

        val again = session(store, "raid-a")
        assertEquals(backlog, again.state.value.logLines)
        again.shutdown()
        resumed.shutdown()

        val different = session(store, "raid-b")
        assertEquals(emptyList<String>(), different.state.value.logLines)
        start(different, "raid-b")
        text(different, "Another raid.")
        different.receiveInboundForTesting(RaidInbound.RaidEnd(RaidEndMessage(type = "raid_end", reason = "victory")))
        different.shutdown()

        val afterEnd = session(store, "raid-b")
        assertEquals(emptyList<String>(), afterEnd.state.value.logLines)
        afterEnd.shutdown()
        val previous = session(store, "raid-a")
        assertEquals(emptyList<String>(), previous.state.value.logLines)
        previous.shutdown()
    }
}
