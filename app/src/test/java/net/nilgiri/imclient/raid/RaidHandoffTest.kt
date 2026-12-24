package net.nilgiri.imclient.raid

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RaidHandoffTest {
    private val validJson =
        """{"type":"raid_handoff","raid_id":"raid-1202-1","room_id":1202,"room":1202,"ws_url":"ws://127.0.0.1:4101","join_token":"jt_8f3c1a9e2b7d4c60"}"""

    @Test
    fun parseValidHandoffLine() {
        val payload = RaidHandoffPayload.parse("NILGIRI-RAID $validJson")
        assertNotNull(payload)
        assertEquals("raid-1202-1", payload!!.raidId)
        assertEquals(1202, payload.roomId)
        assertEquals("ws://127.0.0.1:4101", payload.wsUrl)
        assertEquals("jt_8f3c1a9e2b7d4c60", payload.joinToken)
        assertNull(payload.playerId)
    }

    @Test
    fun parseAnsiWrappedHandoff() {
        val wrapped = "\u001B[32mNILGIRI-RAID $validJson\u001B[0m"
        val payload = RaidHandoffPayload.parse(wrapped)
        assertNotNull(payload)
        assertEquals("raid-1202-1", payload!!.raidId)
        assertEquals("jt_8f3c1a9e2b7d4c60", payload.joinToken)
        assertTrue(RaidHandoffPayload.isHandoffLine(wrapped))
    }

    @Test
    fun parseRoomAliasAndPlayerId() {
        val json =
            """{"type":"raid_handoff","raid_id":"raid-9","room":1203,"ws_url":"ws://raid.example:4101/play","join_token":"jt_abc","player_id":"player-2"}"""
        val payload = RaidHandoffPayload.parse("  NILGIRI-RAID $json  ")
        assertNotNull(payload)
        assertEquals(1203, payload!!.roomId)
        assertEquals("player-2", payload.playerId)
        assertEquals("ws://raid.example:4101/play", payload.wsUrl)
    }

    @Test
    fun parseKindRaidWithoutPrefix() {
        val payload = RaidHandoffPayload.parse(validJson, kind = "RAID")
        assertNotNull(payload)
        assertEquals("raid-1202-1", payload!!.raidId)
    }

    @Test
    fun rejectNonHandoffLines() {
        assertNull(RaidHandoffPayload.parse("You walk north."))
        assertNull(RaidHandoffPayload.parse("NILGIRI-RAID not-json"))
        assertNull(RaidHandoffPayload.parse("""NILGIRI-RAID {"type":"raid_init","raid_id":"x"}"""))
        assertNull(RaidHandoffPayload.parse("""{"type":"raid_handoff","raid_id":"x"}"""))
        assertNull(
            RaidHandoffPayload.parse(
                """NILGIRI-RAID {"type":"raid_handoff","raid_id":"x","room_id":1202,"ws_url":"ws://127.0.0.1:4101"}""",
            ),
        )
        assertFalse(RaidHandoffPayload.isHandoffLine("You say 'NILGIRI-RAID hello'"))
    }

    @Test
    fun rewriteLocalhostWsUrlToConnectedHost() {
        assertEquals(
            "ws://nilgiri.net:4101",
            RaidHandoffPayload.resolveWsUrl("ws://127.0.0.1:4101", "nilgiri.net"),
        )
        assertEquals(
            "ws://10.0.0.8:4101/raid",
            RaidHandoffPayload.resolveWsUrl("ws://localhost:4101/raid", "10.0.0.8"),
        )
        assertEquals(
            "ws://nilgiri.net:4101",
            RaidHandoffPayload.resolveWsUrl("ws://127.0.0.1:4101", "nilgiri.net"),
        )
    }

    @Test
    fun preserveExplicitRemoteWsUrl() {
        assertEquals(
            "ws://raid.example:4101/live",
            RaidHandoffPayload.resolveWsUrl("ws://raid.example:4101/live", "nilgiri.net"),
        )
        assertEquals(
            "wss://10.1.2.3:4101",
            RaidHandoffPayload.resolveWsUrl("wss://10.1.2.3:4101", "nilgiri.net"),
        )
    }

    @Test
    fun keepLocalhostWhenClientIsAlsoLocal() {
        assertEquals(
            "ws://127.0.0.1:4101",
            RaidHandoffPayload.resolveWsUrl("ws://127.0.0.1:4101", "127.0.0.1"),
        )
        assertEquals(
            "ws://localhost:4101",
            RaidHandoffPayload.resolveWsUrl("ws://localhost:4101", "localhost"),
        )
    }
}
