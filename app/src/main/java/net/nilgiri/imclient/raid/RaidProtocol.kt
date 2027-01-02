package net.nilgiri.imclient.raid

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive

@Serializable
data class RaidMapDTO(
    val length: Double,
    val width: Double,
    @SerialName("height_cap") val heightCap: Double = 50.0,
    @SerialName("map_id") val mapId: String? = null,
)

@Serializable
data class RaidPointDTO(val x: Double, val z: Double)

@Serializable
data class RaidEntityDTO(
    val id: String,
    val kind: String,
    val label: String = "",
    val x: Double,
    val y: Double = 0.0,
    val z: Double,
    val facing: Double = 0.0,
    val radius: Double,
    val height: Double = 1.0,
    @SerialName("model_id") val modelId: String = "",
    @SerialName("anim_state") val animState: String = "idle",
    val flags: List<String> = emptyList(),
    val hp: Double? = null,
    @SerialName("max_hp") val maxHp: Double? = null,
    val mana: Double? = null,
    @SerialName("max_mana") val maxMana: Double? = null,
    val mv: Double? = null,
    @SerialName("max_mv") val maxMv: Double? = null,
    val vnum: Int? = null,
    val keyword: String? = null,
    val sex: String? = null,
) {
    fun asEntity(): RaidEntity = RaidEntity(
        id = id,
        kind = runCatching { RaidEntityKind.valueOf(kind) }.getOrDefault(RaidEntityKind.obstacle),
        label = label,
        x = x,
        y = RaidMath.clampHeight(y),
        z = z,
        facing = facing,
        radius = radius,
        height = RaidMath.clampColliderHeight(height),
        modelId = modelId,
        animState = runCatching { RaidAnimState.valueOf(animState) }.getOrDefault(RaidAnimState.idle),
        flags = flags,
        hp = hp,
        maxHp = maxHp,
        mana = mana,
        maxMana = maxMana,
        mv = mv,
        maxMv = maxMv,
        vnum = vnum,
        keyword = keyword,
        sex = sex,
    )

    companion object {
        fun from(entity: RaidEntity) = RaidEntityDTO(
            id = entity.id,
            kind = entity.kind.name,
            label = entity.label,
            x = entity.x,
            y = entity.y,
            z = entity.z,
            facing = entity.facing,
            radius = entity.radius,
            height = entity.height,
            modelId = entity.modelId,
            animState = entity.animState.name,
            flags = entity.flags,
            hp = entity.hp,
            maxHp = entity.maxHp,
            mana = entity.mana,
            maxMana = entity.maxMana,
            mv = entity.mv,
            maxMv = entity.maxMv,
            vnum = entity.vnum,
            keyword = entity.keyword,
            sex = entity.sex,
        )
    }
}

@Serializable
data class RaidAuthMessage(val type: String = "auth", val token: String)

@Serializable
data class RaidJoinMessage(
    val type: String = "join_raid",
    val token: String,
    @SerialName("raid_id") val raidId: String? = null,
    @SerialName("player_id") val playerId: String? = null,
)

@Serializable
data class RaidMoveMessage(
    val type: String = "move",
    val dx: Double,
    val dz: Double,
    val facing: Double? = null,
    /** Optional client stop position, sent only with a stop (dx = dz = 0). Omitted when null. */
    val x: Double? = null,
    val z: Double? = null,
)

@Serializable
data class RaidMoveInputMessage(
    val type: String = "move_input",
    val dx: Double,
    val dz: Double,
    val facing: Double? = null,
)

@Serializable
data class RaidTargetMessage(
    val type: String = "target",
    @SerialName("entity_id") val entityId: String,
)

@Serializable
data class RaidActionMessage(
    val type: String = "action",
    val kind: String,
    @SerialName("target_id") val targetId: String? = null,
    val spell: String? = null,
    val aoe: Boolean? = null,
    val verb: String? = null,
    val text: String? = null,
)

@Serializable
data class RaidPingMessage(val type: String = "ping", val t: Double? = null)

@Serializable
data class RaidInitMessage(
    val type: String,
    @SerialName("raid_id") val raidId: String,
    @SerialName("room_id") val roomId: Int,
    @SerialName("self_id") val selfId: String,
    @SerialName("initiator_id") val initiatorId: String,
    val map: RaidMapDTO,
    val start: RaidPointDTO,
    @SerialName("tick_hz") val tickHz: Double = 25.0,
    val entities: List<RaidEntityDTO>,
    @SerialName("walk_speed_ft_s") val walkSpeed: Double? = null,
    @SerialName("mob_walk_speed_ft_s") val mobWalkSpeed: Double? = null,
)

@Serializable
data class RaidStateTickMessage(
    val type: String,
    @SerialName("raid_id") val raidId: String,
    val tick: Int,
    val t: Double = 0.0,
    val entities: List<RaidEntityDTO>,
)

@Serializable
data class RaidEventMessage(
    val type: String = "event",
    val kind: String,
    @SerialName("source_id") val sourceId: String? = null,
    @SerialName("target_id") val targetId: String? = null,
    @SerialName("player_id") val playerId: String? = null,
    /** "death" events name the fallen entity here. */
    @SerialName("entity_id") val entityId: String? = null,
    val spell: String? = null,
    val radius: Double? = null,
    @SerialName("hit_ids") val hitIds: List<String>? = null,
    @SerialName("blocked_ids") val blockedIds: List<String>? = null,
    val code: String? = null,
    val message: String? = null,
    @SerialName("grace_ms") val graceMs: Int? = null,
)

@Serializable
data class RaidTextMessage(val type: String, val lines: List<String>)

@Serializable
data class RaidEndMessage(
    val type: String,
    val reason: String,
    @SerialName("raid_id") val raidId: String? = null,
    @SerialName("return_room_id") val returnRoomId: Int? = null,
    val code: String? = null,
)

@Serializable
data class RaidPongMessage(val type: String, val t: Double? = null)

@Serializable
data class RaidCombatResultMessage(
    val type: String = "combat_result",
    @SerialName("raid_id") val raidId: String? = null,
    val hits: List<RaidHitDTO> = emptyList(),
    val hp: List<RaidHpDTO> = emptyList(),
    val deaths: List<String> = emptyList(),
    val message: String? = null,
)

@Serializable
data class RaidHitDTO(
    @SerialName("source_id") val sourceId: String? = null,
    @SerialName("target_id") val targetId: String? = null,
    val damage: Double? = null,
    val hit: Boolean? = null,
)

@Serializable
data class RaidHpDTO(
    val id: String,
    val hp: Double? = null,
    @SerialName("max_hp") val maxHp: Double? = null,
    val mana: Double? = null,
    val mv: Double? = null,
)

@Serializable
data class RaidSpellResultMessage(
    val type: String = "spell_result",
    @SerialName("raid_id") val raidId: String? = null,
    val spell: String? = null,
    @SerialName("source_id") val sourceId: String? = null,
    @SerialName("target_ids") val targetIds: List<String> = emptyList(),
    val message: String? = null,
)

@Serializable
data class RaidCommandResultMessage(
    val type: String = "command_result",
    @SerialName("raid_id") val raidId: String? = null,
    val ok: Boolean? = null,
    val text: String? = null,
    val hp: List<RaidHpDTO> = emptyList(),
)

sealed class RaidInbound {
    data class RaidInit(val message: RaidInitMessage) : RaidInbound()
    data class StateTick(val message: RaidStateTickMessage) : RaidInbound()
    data class Event(val message: RaidEventMessage) : RaidInbound()
    data class Text(val message: RaidTextMessage) : RaidInbound()
    data class RaidEnd(val message: RaidEndMessage) : RaidInbound()
    data class Pong(val message: RaidPongMessage) : RaidInbound()
    data class CombatResult(val message: RaidCombatResultMessage) : RaidInbound()
    data class SpellResult(val message: RaidSpellResultMessage) : RaidInbound()
    data class CommandResult(val message: RaidCommandResultMessage) : RaidInbound()
}

class RaidProtocolException(message: String) : Exception(message)

object RaidWire {
    val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
        isLenient = true
    }

    inline fun <reified T> encode(value: T): String = json.encodeToString(value)

    fun decodeInbound(text: String): RaidInbound {
        val element = try {
            json.parseToJsonElement(text)
        } catch (_: Exception) {
            throw RaidProtocolException("invalid JSON")
        }
        val obj = element as? JsonObject ?: throw RaidProtocolException("invalid JSON")
        val type = obj["type"]?.jsonPrimitive?.content ?: throw RaidProtocolException("missing type")
        return when (type) {
            "raid_init" -> RaidInbound.RaidInit(json.decodeFromString(text))
            "state_tick" -> RaidInbound.StateTick(json.decodeFromString(text))
            "event" -> RaidInbound.Event(json.decodeFromString(text))
            "text" -> RaidInbound.Text(json.decodeFromString(text))
            "raid_end", "raid_ended" -> RaidInbound.RaidEnd(json.decodeFromString(text))
            "pong" -> RaidInbound.Pong(json.decodeFromString(text))
            "combat_result" -> RaidInbound.CombatResult(json.decodeFromString(text))
            "spell_result" -> RaidInbound.SpellResult(json.decodeFromString(text))
            "command_result" -> RaidInbound.CommandResult(json.decodeFromString(text))
            else -> throw RaidProtocolException("unknown type $type")
        }
    }

    fun websocketURL(host: String, port: Int = 4101): String? {
        val trimmed = host.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.startsWith("ws://") || trimmed.startsWith("wss://")) return trimmed
        return "ws://$trimmed:$port"
    }
}
