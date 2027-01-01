package net.nilgiri.imclient.raid

enum class RaidEntityKind { player, mob, item, obstacle, corpse }

enum class RaidAnimState { idle, walk, attack, cast, stun, stone, death }

object RaidFlag {
    const val petrified = "petrified"
    const val dead = "dead"
    const val stunned = "stunned"
    const val gettable = "gettable"
    const val interactive = "interactive"
    const val looted = "looted"
    const val boss = "boss"
    const val initiator = "initiator"
}

/** Logical collider plus presentation metadata. Matches `PROTOCOL.md` Section 1.1. */
data class RaidEntity(
    val id: String,
    val kind: RaidEntityKind,
    val label: String,
    val x: Double,
    val y: Double,
    val z: Double,
    val facing: Double,
    val radius: Double,
    val height: Double,
    val modelId: String,
    val animState: RaidAnimState,
    val flags: List<String>,
    val hp: Double? = null,
    val maxHp: Double? = null,
    val mana: Double? = null,
    val maxMana: Double? = null,
    val mv: Double? = null,
    val maxMv: Double? = null,
    val vnum: Int? = null,
    val keyword: String? = null,
    val sex: String? = null,
) {
    /** Hot-button / command token: explicit [keyword], else the last word of [label]. */
    val commandKeyword: String
        get() {
            val explicit = keyword?.trim().orEmpty()
            if (explicit.isNotEmpty()) return explicit
            val last = label.trim().split(Regex("\\s+")).lastOrNull().orEmpty()
            val cleaned = last.trim { !it.isLetterOrDigit() && it != '-' && it != '_' }
            return cleaned.ifEmpty { last.ifEmpty { label } }
        }

    val isPetrified: Boolean get() = flags.contains(RaidFlag.petrified)
    val isDead: Boolean get() = flags.contains(RaidFlag.dead)
    val isStunned: Boolean get() = flags.contains(RaidFlag.stunned)
    val isGettable: Boolean get() = flags.contains(RaidFlag.gettable)
    val isInteractive: Boolean get() = flags.contains(RaidFlag.interactive)
    val isLooted: Boolean get() = flags.contains(RaidFlag.looted)
    val isBoss: Boolean get() = flags.contains(RaidFlag.boss)
    val isInitiator: Boolean get() = flags.contains(RaidFlag.initiator)
    val isBox: Boolean get() = kind == RaidEntityKind.item || kind == RaidEntityKind.obstacle || kind == RaidEntityKind.corpse
    val isSolidBox: Boolean get() = kind == RaidEntityKind.item || kind == RaidEntityKind.obstacle
    val isSolidCharacter: Boolean
        get() = (kind == RaidEntityKind.player || kind == RaidEntityKind.mob) && !isDead && kind != RaidEntityKind.corpse
    val isFallen: Boolean get() = isDead || kind == RaidEntityKind.corpse
    val isPlayerCorpse: Boolean
        get() = kind == RaidEntityKind.corpse && (id.startsWith("corpse-player") || modelId.contains("player") || sex != null)
    val movementLocked: Boolean get() = isPetrified || isDead || isStunned

    fun matchesCommandName(name: String): Boolean {
        val needle = name.trim().lowercase()
        if (needle.isEmpty()) return false
        return label.lowercase() == needle || commandKeyword.lowercase() == needle
    }

    fun withFlag(flag: String, enabled: Boolean): RaidEntity {
        val next = flags.toMutableList()
        if (enabled) {
            if (!next.contains(flag)) next += flag
        } else {
            next.removeAll { it == flag }
        }
        return copy(flags = next)
    }
}

data class RaidMapInfo(
    val length: Double,
    val width: Double,
    val heightCap: Double,
    val mapId: String?,
)

data class RaidAoEVisual(
    val sourceId: String,
    val x: Double,
    val z: Double,
    val radius: Double,
    val remaining: Double,
)

data class RaidWorld(
    val raidId: String,
    val roomId: Int,
    val selfId: String,
    val initiatorId: String,
    val map: RaidMapInfo,
    val startX: Double,
    val startZ: Double,
    val roomNorthHeading: Double,
    val tickHz: Double,
    val tick: Int,
    val entities: List<RaidEntity>,
    val targetedId: String? = null,
    val aoeVisual: RaidAoEVisual? = null,
    val attackFlashUntil: Map<String, Double> = emptyMap(),
    /** Monotonic count of melee swings per entity, so renderers see swings even if a frame is skipped. */
    val meleeSerial: Map<String, Int> = emptyMap(),
    /** Monotonic count of spell casts per entity. */
    val castSerial: Map<String, Int> = emptyMap(),
    /** Authoritative player movement speed (ft/s), for both walking and strafing. */
    val walkSpeed: Double = RaidMath.walkSpeed,
    /** Authoritative mob movement speed (ft/s), used for the mob animation fallback. */
    val mobWalkSpeed: Double = RaidMath.mobWalkSpeed,
) {
    val predictionTolerance: Double get() = RaidMath.predictionTolerance(walkSpeed, tickHz)

    val selfPlayer: RaidEntity? get() = entities.firstOrNull { it.id == selfId }

    fun isAttackFlashing(id: String, now: Double): Boolean = (attackFlashUntil[id] ?: 0.0) > now

    fun flashAttacker(id: String, now: Double): RaidWorld {
        if (id == selfId) return this
        return copy(attackFlashUntil = attackFlashUntil + (id to now + ATTACK_FLASH_DURATION))
    }

    fun noteMelee(id: String): RaidWorld = copy(meleeSerial = meleeSerial + (id to (meleeSerial[id] ?: 0) + 1))

    fun noteCast(id: String): RaidWorld = copy(castSerial = castSerial + (id to (castSerial[id] ?: 0) + 1))

    fun expireAttackFlashes(now: Double): RaidWorld {
        val next = attackFlashUntil.filter { it.value > now }
        return if (next == attackFlashUntil) this else copy(attackFlashUntil = next)
    }

    val bossAlive: Boolean
        get() = entities.any { it.kind == RaidEntityKind.mob && it.isBoss && !it.isDead }

    val boss: RaidEntity?
        get() = entities.firstOrNull { it.kind == RaidEntityKind.mob && it.isBoss }

    fun entity(id: String): RaidEntity? = entities.firstOrNull { it.id == id }

    fun replace(entity: RaidEntity): RaidWorld {
        val index = entities.indexOfFirst { it.id == entity.id }
        val next = entities.toMutableList()
        if (index >= 0) next[index] = entity else next += entity
        return copy(entities = next)
    }

    fun remove(id: String): RaidWorld = copy(
        entities = entities.filterNot { it.id == id },
        targetedId = if (targetedId == id) null else targetedId,
    )

    val losBlockers: List<RaidMath.BoxCollider>
        get() = entities.mapNotNull { entity ->
            if (!entity.isSolidBox) null else RaidMath.BoxCollider(entity.x, entity.z, entity.radius)
        }

    companion object {
        const val ATTACK_FLASH_DURATION = 0.25

        fun northHeading(startX: Double, startZ: Double, entities: List<RaidEntity>): Double {
            val boss = entities.firstOrNull { it.kind == RaidEntityKind.mob && it.isBoss }
            return RaidMath.roomNorthHeading(startX, startZ, boss?.x, boss?.z)
        }

        fun room1202Sandbox(playerName: String): RaidWorld = spawn(
            blueprint = RaidBlueprint.room1202,
            raidId = "sandbox-1202",
            roomId = 1202,
            playerId = "player-1",
            playerName = playerName,
            initiator = true,
        )

        fun spawn(
            blueprint: RaidBlueprint,
            raidId: String,
            roomId: Int,
            playerId: String,
            playerName: String,
            initiator: Boolean,
        ): RaidWorld {
            val label = firstWord(playerName)
            val playerSpawn = RaidMath.clampSpawn(
                blueprint.startX, blueprint.startZ, RaidMath.playerRadius, blueprint.length, blueprint.width,
            )
            val flags = if (initiator) listOf(RaidFlag.initiator) else emptyList()
            val entities = mutableListOf(
                RaidEntity(
                    id = playerId,
                    kind = RaidEntityKind.player,
                    label = label,
                    x = playerSpawn.first,
                    y = 0.0,
                    z = playerSpawn.second,
                    facing = 0.0,
                    radius = RaidMath.playerRadius,
                    height = RaidMath.playerHeight,
                    modelId = "player_human",
                    animState = RaidAnimState.idle,
                    flags = flags,
                    hp = 100.0,
                    maxHp = 100.0,
                    mana = 50.0,
                    maxMana = 50.0,
                    mv = 80.0,
                    maxMv = 80.0,
                ),
            )
            for (item in blueprint.items) {
                val info = RaidCatalog.item(item.vnum)
                val spawn = RaidMath.clampSpawn(
                    item.x, item.z, RaidMath.itemHalfExtent, blueprint.length, blueprint.width,
                )
                val itemFlags = buildList {
                    if (info.gettable) add(RaidFlag.gettable)
                    if (info.interactive) add(RaidFlag.interactive)
                }
                entities += RaidEntity(
                    id = "item-${item.vnum}",
                    kind = RaidEntityKind.item,
                    label = info.label,
                    x = spawn.first,
                    y = 0.0,
                    z = spawn.second,
                    facing = 0.0,
                    radius = RaidMath.itemHalfExtent,
                    height = info.height,
                    modelId = info.modelId,
                    animState = RaidAnimState.idle,
                    flags = itemFlags,
                    vnum = item.vnum,
                    keyword = info.keyword,
                )
            }
            for (npc in blueprint.npcs) {
                entities += mobEntity(npc, boss = false, length = blueprint.length, width = blueprint.width)
            }
            entities += mobEntity(blueprint.boss, boss = true, length = blueprint.length, width = blueprint.width)
            return RaidWorld(
                raidId = raidId,
                roomId = roomId,
                selfId = playerId,
                initiatorId = if (initiator) playerId else "",
                map = RaidMapInfo(blueprint.length, blueprint.width, RaidMath.heightCap, blueprint.mapId),
                startX = blueprint.startX,
                startZ = blueprint.startZ,
                roomNorthHeading = northHeading(blueprint.startX, blueprint.startZ, entities),
                tickHz = RaidMath.defaultTickHz,
                tick = 0,
                entities = entities,
            )
        }

        private fun mobEntity(
            spawn: RaidBlueprintMob,
            boss: Boolean,
            length: Double,
            width: Double,
        ): RaidEntity {
            val info = RaidCatalog.mob(spawn.vnum, boss)
            val point = RaidMath.clampSpawn(spawn.x, spawn.z, info.radius, length, width)
            val flags = if (info.boss) listOf(RaidFlag.boss) else emptyList()
            return RaidEntity(
                id = "mob-${spawn.vnum}",
                kind = RaidEntityKind.mob,
                label = info.label,
                x = point.first,
                y = 0.0,
                z = point.second,
                facing = Math.PI,
                radius = info.radius,
                height = info.height,
                modelId = info.modelId,
                animState = RaidAnimState.idle,
                flags = flags,
                hp = info.hp,
                maxHp = info.hp,
                vnum = spawn.vnum,
                keyword = info.keyword,
            )
        }

        fun firstWord(name: String): String {
            val trimmed = name.trim()
            if (trimmed.isEmpty()) return "player"
            return trimmed.split(Regex("\\s+")).firstOrNull() ?: "player"
        }
    }
}
