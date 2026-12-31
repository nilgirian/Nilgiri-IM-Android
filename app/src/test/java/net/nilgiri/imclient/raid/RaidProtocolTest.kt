package net.nilgiri.imclient.raid

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RaidProtocolTest {
    @Test
    fun authRoundTrip() {
        val encoded = RaidWire.encode(RaidAuthMessage(token = "jt_8f3c1a9e2b7d4c60"))
        val decoded = RaidWire.json.decodeFromString<RaidAuthMessage>(encoded)
        assertEquals("auth", decoded.type)
        assertEquals("jt_8f3c1a9e2b7d4c60", decoded.token)
        assertTrue(encoded.contains("auth"))
    }

    @Test
    fun moveTargetAndPingEncodeSnakeCase() {
        val move = RaidWire.encode(RaidMoveMessage(dx = 1.0, dz = 0.0, facing = 0.0))
        assertTrue(move.contains("\"dx\""))
        assertTrue(move.contains("move"))
        val target = RaidWire.encode(RaidTargetMessage(entityId = "mob-16004"))
        assertTrue(target.contains("entity_id"))
        val ping = RaidWire.encode(RaidPingMessage(t = 1_735_030_000_123.0))
        assertTrue(ping.contains("ping"))
    }

    @Test
    fun actionOmitsNilFields() {
        val encoded = RaidWire.encode(
            RaidActionMessage(kind = "cast", targetId = "mob-3062", spell = "fireball", aoe = true),
        )
        assertTrue(encoded.contains("cast"))
        assertTrue(encoded.contains("target_id"))
        assertFalse(encoded.contains("\"verb\""))
        assertFalse(encoded.contains("\"text\""))
    }

    @Test
    fun raidInitDecodesProtocolSample() {
        val json = """
        {
          "type": "raid_init",
          "raid_id": "raid-1202-1",
          "room_id": 1202,
          "self_id": "player-1",
          "initiator_id": "player-1",
          "map": { "length": 1000, "width": 500, "height_cap": 50, "map_id": null },
          "start": { "x": 0, "z": 250 },
          "tick_hz": 25,
          "entities": [
            {
              "id": "player-1",
              "kind": "player",
              "label": "Nilgirian",
              "x": 2.0,
              "y": 0.0,
              "z": 250.0,
              "facing": 0.0,
              "radius": 2.0,
              "height": 6.0,
              "model_id": "player_human",
              "anim_state": "idle",
              "flags": ["initiator"]
            },
            {
              "id": "mob-16004",
              "kind": "mob",
              "label": "the queen spider",
              "keyword": "spider",
              "x": 994.0,
              "y": 0.0,
              "z": 250.0,
              "facing": 3.1416,
              "radius": 6.0,
              "height": 10.0,
              "model_id": "boss_spider",
              "anim_state": "idle",
              "flags": ["boss"],
              "hp": 500,
              "max_hp": 500,
              "vnum": 16004
            }
          ]
        }
        """.trimIndent()
        val inbound = RaidWire.decodeInbound(json) as RaidInbound.RaidInit
        assertEquals("raid-1202-1", inbound.message.raidId)
        assertEquals(1202, inbound.message.roomId)
        assertEquals(50.0, inbound.message.map.heightCap, 0.0)
        assertEquals(2, inbound.message.entities.size)
        assertEquals("the queen spider", inbound.message.entities[1].label)
        assertEquals("spider", inbound.message.entities[1].keyword)
        assertEquals("spider", inbound.message.entities[1].asEntity().commandKeyword)
        assertEquals(6.0, inbound.message.entities[1].asEntity().radius, 0.0)
        val unlabeled = RaidWire.json.decodeFromString<RaidEntityDTO>(
            """{"id":"mob-1","kind":"mob","label":"the beastly fido","x":0,"z":0,"radius":3}""",
        )
        assertEquals(null, unlabeled.keyword)
        assertEquals("fido", unlabeled.asEntity().commandKeyword)
        val item = RaidWire.json.decodeFromString<RaidEntityDTO>(
            """{"id":"item-21","kind":"item","label":"a gold coin","keyword":"coin","x":250,"z":125,"radius":1}""",
        )
        assertEquals("coin", item.keyword)
        assertEquals("coin", item.asEntity().commandKeyword)
        val unlabeledItem = RaidWire.json.decodeFromString<RaidEntityDTO>(
            """{"id":"item-3033","kind":"item","label":"a marble fountain","x":750,"z":375,"radius":1}""",
        )
        assertEquals(null, unlabeledItem.keyword)
        assertEquals("fountain", unlabeledItem.asEntity().commandKeyword)
    }

    @Test
    fun stateTickEventTextEndPongAndCombat() {
        val tick = RaidWire.decodeInbound(
            """{"type":"state_tick","raid_id":"raid-1202-1","tick":42,"t":1735030000123,"entities":[]}""",
        ) as RaidInbound.StateTick
        assertEquals(42, tick.message.tick)

        val event = RaidWire.decodeInbound(
            """{"type":"event","kind":"spell_aoe","source_id":"player-1","spell":"fireball","radius":25.0,"hit_ids":["mob-3062"],"blocked_ids":["mob-16004"]}""",
        ) as RaidInbound.Event
        assertEquals("spell_aoe", event.message.kind)

        val text = RaidWire.decodeInbound(
            """{"type":"text","lines":["You hit Beastly Fido.","Fido bites you."]}""",
        ) as RaidInbound.Text
        assertEquals(2, text.message.lines.size)

        val end = RaidWire.decodeInbound(
            """{"type":"raid_end","reason":"wipe","raid_id":"raid-1202-1","return_room_id":1201}""",
        ) as RaidInbound.RaidEnd
        assertEquals("wipe", end.message.reason)

        val ended = RaidWire.decodeInbound(
            """{"type":"raid_ended","reason":"recalled"}""",
        ) as RaidInbound.RaidEnd
        assertEquals("recalled", ended.message.reason)

        val pong = RaidWire.decodeInbound("""{"type":"pong","t":1735030000123}""") as RaidInbound.Pong
        assertEquals(1_735_030_000_123.0, pong.message.t!!, 0.0)

        val combat = RaidWire.decodeInbound(
            """{"type":"combat_result","raid_id":"raid-1202-1","hits":[{"source_id":"mob-3062","target_id":"player-1","damage":6,"hit":true}]}""",
        ) as RaidInbound.CombatResult
        assertEquals("player-1", combat.message.hits.first().targetId)
    }

    @Test
    fun websocketURL() {
        assertEquals("ws://10.0.0.8:4101", RaidWire.websocketURL("10.0.0.8"))
        assertEquals("ws://raid.local:4101", RaidWire.websocketURL("ws://raid.local:4101"))
    }

    @Test
    fun roomDescriptionLabelPrefersExplicitKeywordAndStripsFallbackPunctuation() {
        val withKeyword = RaidEntity(
            id = "7002",
            kind = RaidEntityKind.mob,
            label = "A beastly fi\ndo is here,\nsniffing the\n streets.",
            x = 500.0,
            y = 0.0,
            z = 250.0,
            facing = 0.0,
            radius = 3.0,
            height = 5.0,
            modelId = "npc_fido",
            animState = RaidAnimState.idle,
            flags = emptyList(),
            keyword = "fido",
        )
        assertEquals("fido", withKeyword.commandKeyword)

        val withoutKeyword = withKeyword.copy(keyword = null)
        assertEquals("streets", withoutKeyword.commandKeyword)
    }
}
