package net.nilgiri.imclient.raid

import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Offline Room 1202 simulation so the 3D viewport can be tested with no Raid Service. */
class RaidSandboxEngine(playerName: String) {
    var world: RaidWorld = RaidWorld.room1202Sandbox(playerName)
    val log = mutableListOf<String>()
    var onLeave: (() -> Unit)? = null

    private var moveX = 0.0
    private var moveZ = 0.0
    private var pendingFacing: Double? = null
    private val lastMeleeAt = mutableMapOf<String, Double>()
    private val nextActionAt = mutableMapOf<String, Double>()
    private val waitNoticeUntil = mutableMapOf<String, Double>()
    private val stunUntil = mutableMapOf<String, Double>()
    private var clockNow = 0.0
    var isEnded = false
        private set

    init {
        append("Room 1202 sandbox. Walk with the D-pad. Tap a mob to target.")
        append("Coin is gettable. Fountain drinks within 3 ft. Leave at the raid entrance.")
    }

    fun setMove(dx: Double, dz: Double) {
        val normalized = RaidMath.normalizeMove(dx, dz)
        moveX = normalized.first
        moveZ = normalized.second
    }

    fun setFacing(facing: Double) {
        pendingFacing = RaidMath.wrapAngle(facing)
    }

    fun setTarget(entityId: String) {
        if (entityId.isEmpty()) {
            world = world.copy(targetedId = null)
            append("Target cleared.")
            return
        }
        val entity = world.entity(entityId)
        if (entity == null) {
            append("No such target.")
            return
        }
        world = world.copy(targetedId = entityId)
        append("Target: ${entity.label}.")
    }

    fun tap(entityId: String, now: Double? = null) {
        val t = resolvedNow(now)
        val entity = world.entity(entityId) ?: return
        when (entity.kind) {
            RaidEntityKind.mob -> setTarget(entityId)
            RaidEntityKind.corpse -> perform("loot", entityId, null, null, null, null, t)
            RaidEntityKind.item -> when {
                entity.isGettable -> perform("pickup", entityId, null, null, null, null, t)
                entity.isInteractive -> perform("use", entityId, null, null, "drink", null, t)
                else -> append("${entity.label} is an obstacle.")
            }
            RaidEntityKind.player, RaidEntityKind.obstacle -> setTarget(entityId)
        }
    }

    fun hotButton(name: String, now: Double? = null) {
        val t = resolvedNow(now)
        when (name.lowercase()) {
            "attack" -> perform("attack", world.targetedId, null, null, null, null, t)
            "kick" -> perform("cast", world.targetedId, "kick", false, null, null, t)
            "heal" -> perform("cast", supportTargetId(), "heal", false, null, null, t)
            "bless" -> perform("cast", supportTargetId(), "bless", false, null, null, t)
            "fireball" -> perform("cast", world.targetedId, "fireball", true, null, null, t)
            "loot", "use", "loot/use" -> performContextUse(t)
            "leave" -> perform("leave", null, null, null, null, null, t)
            else -> append("Unknown action $name.")
        }
    }

    fun command(raw: String, now: Double? = null) {
        val text = raw.trim()
        if (text.isEmpty()) return
        perform("command", null, null, null, null, text, resolvedNow(now))
    }

    fun tick(dt: Double, now: Double) {
        clockNow = now
        if (isEnded) return
        world = world.copy(tick = world.tick + 1).expireAttackFlashes(now)
        expireStun(now)
        moveSelf(dt)
        moveMobs(dt)
        resolveMobMelee(now)
        world.aoeVisual?.let { visual ->
            val remaining = visual.remaining - dt
            world = world.copy(aoeVisual = if (remaining > 0) visual.copy(remaining = remaining) else null)
        }
        world.selfPlayer?.let { player ->
            if (player.animState == RaidAnimState.attack || player.animState == RaidAnimState.cast) {
                val next = if (hypot(moveX, moveZ) > 0.05) RaidAnimState.walk else RaidAnimState.idle
                world = world.replace(player.copy(animState = next))
            }
        }
    }

    private fun perform(
        kind: String,
        targetId: String?,
        spell: String?,
        aoe: Boolean?,
        verb: String?,
        text: String?,
        now: Double,
    ) {
        clockNow = now
        if (isEnded) return
        var player = world.selfPlayer ?: return
        if (player.isDead && kind != "leave") {
            append("You are dead. Leave the raid.")
            return
        }
        if (player.isPetrified) {
            append("You are petrified.")
            return
        }
        if (player.isStunned && kind != "leave") {
            append("You are stunned.")
            return
        }
        when (kind) {
            "attack" -> player = melee(player, targetId, 12.0, stun = false, label = "hit", now = now)
            "cast" -> player = cast(player, targetId, spell ?: "", aoe ?: false, now)
            "loot" -> loot(player, targetId, now)
            "pickup" -> pickup(player, targetId, now)
            "use" -> player = use(player, targetId, verb ?: "drink", now)
            "leave" -> leave(player)
            "command" -> {
                runCommand(text ?: "", player, now)
                return
            }
            else -> append("Unknown action.")
        }
        if (world.entity(player.id) != null) {
            world = world.replace(player)
        }
    }

    private fun performContextUse(now: Double) {
        val player = world.selfPlayer ?: return
        nearest(RaidEntityKind.corpse, player)?.let { corpse ->
            if (inReach(player, corpse)) {
                perform("loot", corpse.id, null, null, null, null, now)
                return
            }
        }
        nearestInteractable(player)?.let { item ->
            if (item.isGettable) {
                perform("pickup", item.id, null, null, null, null, now)
            } else {
                perform("use", item.id, null, null, "drink", null, now)
            }
            return
        }
        if (nearestInReach(player) != null) {
            append("You must face it.")
            return
        }
        append("Nothing to loot or use within 3 ft.")
    }

    private fun melee(
        player: RaidEntity,
        targetId: String?,
        damage: Double,
        stun: Boolean,
        label: String,
        now: Double,
        countsAsMeleeSwing: Boolean = true,
    ): RaidEntity {
        if (countsAsMeleeSwing && rejectIfMeleeCooling(player.id, now)) return player
        if (rejectIfWaiting(player.id, now)) return player
        var target = targetId?.let { world.entity(it) }
        if (target == null || target.kind != RaidEntityKind.mob || target.isDead) {
            append("You have no mob targeted.")
            return player
        }
        if (!RaidMath.circlesInMeleeReach(player.x, player.z, player.radius, target.x, target.z, target.radius)) {
            append("${target.label} is out of reach.")
            return player
        }
        if (!faces(player, target)) {
            append("You must face your target.")
            return player
        }
        var nextPlayer = player.copy(animState = RaidAnimState.attack)
        world = world.noteMelee(player.id)
        val hp = max(0.0, (target.hp ?: 0.0) - damage)
        target = target.copy(hp = hp)
        append("You $label ${target.label} for ${damage.toInt()}.")
        if (stun) {
            target = target.withFlag(RaidFlag.stunned, true).copy(animState = RaidAnimState.stun)
            stunUntil[target.id] = now + RaidMath.kickStunDuration
            append("${target.label} is stunned.")
        }
        if (hp <= 0) {
            killMob(target)
        } else {
            world = world.replace(target)
        }
        if (countsAsMeleeSwing) lastMeleeAt[player.id] = now
        beginCadence(player.id, now, if (stun) RaidMath.kickStunDuration else RaidMath.actionCadenceInterval)
        return nextPlayer
    }

    private fun cast(
        player: RaidEntity,
        targetId: String?,
        spell: String,
        aoe: Boolean,
        now: Double,
    ): RaidEntity {
        if (rejectIfWaiting(player.id, now)) return player
        val manaCost = when (spell) {
            "heal" -> 10.0
            "bless" -> 8.0
            "fireball" -> 15.0
            "kick" -> 0.0
            else -> {
                append("You do not know $spell.")
                return player
            }
        }
        if ((player.mana ?: 0.0) < manaCost) {
            append("You do not have enough mana.")
            return player
        }
        if (spell == "heal" || spell == "bless") {
            return applySupport(player, targetId, spell, manaCost, now)
        }
        if (spell == "kick") {
            return melee(player, targetId, 8.0, stun = true, label = "kick", now = now)
        }
        val target = targetId?.let { world.entity(it) }
        if (target == null || target.kind != RaidEntityKind.mob) {
            append("You have no mob targeted.")
            return player
        }
        if (aoe) {
            if (!RaidMath.inAoERange(player.x, player.z, target.x, target.z)) {
                append("${target.label} is outside the 25 ft blast.")
                return player
            }
            var next = player.copy(mana = (player.mana ?: 0.0) - manaCost, animState = RaidAnimState.cast)
            world = world.noteCast(player.id)
            world = world.copy(
                aoeVisual = RaidAoEVisual(player.id, player.x, player.z, RaidMath.aoeRadius, 1.2),
            )
            val hits = mutableListOf<String>()
            val blocked = mutableListOf<String>()
            for (mob in world.entities) {
                if (mob.kind != RaidEntityKind.mob || mob.isDead) continue
                if (!RaidMath.inAoERange(player.x, player.z, mob.x, mob.z)) continue
                val los = RaidMath.hasLineOfSight(player.x, player.z, mob.x, mob.z, world.losBlockers)
                if (los) hits += mob.id else blocked += mob.id
            }
            append("You cast fireball.")
            for (id in hits) {
                var mob = world.entity(id) ?: continue
                val hp = max(0.0, (mob.hp ?: 0.0) - 25.0)
                mob = mob.copy(hp = hp)
                append("Fireball hits ${mob.label} for 25.")
                if (hp <= 0) killMob(mob) else world = world.replace(mob)
            }
            for (id in blocked) {
                world.entity(id)?.let { append("${it.label} is blocked from the blast.") }
            }
            beginCadence(player.id, now, RaidMath.actionCadenceInterval)
            return next
        }
        if (!RaidMath.circlesInMeleeReach(player.x, player.z, player.radius, target.x, target.z, target.radius)) {
            append("${target.label} is out of reach.")
            return player
        }
        if (!faces(player, target)) {
            append("You must face your target.")
            return player
        }
        if (!RaidMath.hasLineOfSight(player.x, player.z, target.x, target.z, world.losBlockers)) {
            append("Line of sight to ${target.label} is blocked.")
            return player
        }
        val spent = player.copy(mana = (player.mana ?: 0.0) - manaCost)
        return melee(spent, targetId, 18.0, stun = false, label = "blast", now = now, countsAsMeleeSwing = false)
    }

    private fun applySupport(
        player: RaidEntity,
        targetId: String?,
        spell: String,
        manaCost: Double,
        now: Double,
    ): RaidEntity {
        val resolvedId = targetId ?: player.id
        if (resolvedId == player.id) {
            var next = player.copy(mana = (player.mana ?: 0.0) - manaCost, animState = RaidAnimState.cast)
            world = world.noteCast(player.id)
            if (spell == "heal") {
                next = next.copy(hp = min(next.maxHp ?: 100.0, (next.hp ?: 0.0) + 25.0))
                append("You heal yourself.")
            } else {
                append("You bless yourself.")
            }
            beginCadence(player.id, now, RaidMath.actionCadenceInterval)
            return next
        }
        val target = world.entity(resolvedId)
        if (target == null || target.kind != RaidEntityKind.player || target.isDead) {
            append("You have no one to $spell.")
            return player
        }
        if (!RaidMath.inAoERange(player.x, player.z, target.x, target.z, RaidMath.supportRange)) {
            append("${target.label} is out of range.")
            return player
        }
        if (!faces(player, target)) {
            append("You must face your target.")
            return player
        }
        if (!RaidMath.hasLineOfSight(player.x, player.z, target.x, target.z, world.losBlockers)) {
            append("Line of sight to ${target.label} is blocked.")
            return player
        }
        val next = player.copy(mana = (player.mana ?: 0.0) - manaCost, animState = RaidAnimState.cast)
        world = world.noteCast(player.id)
        if (spell == "heal") {
            world = world.replace(target.copy(hp = min(target.maxHp ?: 100.0, (target.hp ?: 0.0) + 25.0)))
            append("You heal ${target.label}.")
        } else {
            append("You bless ${target.label}.")
        }
        beginCadence(player.id, now, RaidMath.actionCadenceInterval)
        return next
    }

    private fun loot(player: RaidEntity, targetId: String?, now: Double) {
        if (rejectIfWaiting(player.id, now)) return
        if (!player.isInitiator && player.id != world.initiatorId) {
            append("Only the raid initiator can loot.")
            return
        }
        val corpse = targetId?.let { world.entity(it) }
        if (corpse == null || corpse.kind != RaidEntityKind.corpse) {
            append("There is no corpse to loot.")
            return
        }
        if (!inReach(player, corpse)) {
            append("The corpse is out of reach.")
            return
        }
        if (!faces(player, corpse)) {
            append("You must face it.")
            return
        }
        if (corpse.isLooted) {
            append("The corpse is already looted.")
            return
        }
        world = world.replace(corpse.withFlag(RaidFlag.looted, true))
        append("You loot the corpse of ${corpse.label}.")
        beginCadence(player.id, now, RaidMath.actionCadenceInterval)
    }

    private fun pickup(player: RaidEntity, targetId: String?, now: Double) {
        if (rejectIfWaiting(player.id, now)) return
        if (!player.isInitiator && player.id != world.initiatorId) {
            append("Only the raid initiator can pick that up.")
            return
        }
        val item = targetId?.let { world.entity(it) }
        if (item == null || item.kind != RaidEntityKind.item) {
            append("There is nothing to pick up.")
            return
        }
        if (!item.isGettable) {
            append("You cannot pick up ${item.label}.")
            return
        }
        if (!inReach(player, item)) {
            append("${item.label} is out of reach.")
            return
        }
        if (!faces(player, item)) {
            append("You must face it.")
            return
        }
        world = world.remove(item.id)
        append("You pick up ${item.label}.")
        beginCadence(player.id, now, RaidMath.actionCadenceInterval)
    }

    private fun use(player: RaidEntity, targetId: String?, verb: String, now: Double): RaidEntity {
        if (rejectIfWaiting(player.id, now)) return player
        val item = targetId?.let { world.entity(it) }
        if (item == null || item.kind != RaidEntityKind.item) {
            append("There is nothing to use.")
            return player
        }
        if (!item.isInteractive) {
            append("You cannot $verb ${item.label}.")
            return player
        }
        if (!inReach(player, item)) {
            append("${item.label} is out of reach.")
            return player
        }
        if (!faces(player, item)) {
            append("You must face it.")
            return player
        }
        append("You $verb ${item.label}.")
        var next = player
        if (verb == "drink") {
            next = next.copy(hp = min(next.maxHp ?: 100.0, (next.hp ?: 0.0) + 5.0))
        }
        beginCadence(player.id, now, RaidMath.actionCadenceInterval)
        return next
    }

    private fun leave(player: RaidEntity) {
        val atEntrance = RaidMath.isTouchingEntrance(
            player.x, player.z, player.radius, world.startX, world.startZ,
        )
        if (player.isDead || !world.bossAlive || atEntrance) {
            isEnded = true
            append("You leave the raid.")
            onLeave?.invoke()
            return
        }
        append("Move to the raid entrance to leave.")
    }

    private fun runCommand(text: String, player: RaidEntity, now: Double) {
        val trimmed = text.trim()
        val lower = trimmed.lowercase()
        val parts = lower.split(Regex("\\s+")).filter { it.isNotEmpty() }
        val verb = parts.firstOrNull().orEmpty()
        val rest = parts.drop(1).joinToString(" ")
        if (verb == "leave") {
            leave(player)
            return
        }
        if (verb == "look") {
            lookAround(player, rest)
            return
        }
        if (verb == "inventory") {
            append("You are empty handed.")
            return
        }
        if (verb == "drink") {
            val fountain = world.entities.firstOrNull { it.kind == RaidEntityKind.item && it.matchesCommandName("fountain") }
            if (fountain != null) {
                val next = use(player, fountain.id, "drink", now)
                world = world.replace(next)
            } else {
                append("There is no fountain here.")
            }
            return
        }
        if (verb == "loot" || verb == "get" || lower.contains("corpse")) {
            if (lower.contains("coin")) {
                world.entities.firstOrNull { it.kind == RaidEntityKind.item && it.matchesCommandName("coin") }?.let {
                    pickup(player, it.id, now)
                    return
                }
            }
            val corpse = nearest(RaidEntityKind.corpse, player)
            if (corpse != null) loot(player, corpse.id, now) else append("There is no corpse here.")
            return
        }
        if (verb == "hit" || verb == "kill" || verb == "attack") {
            attackNamedOrTargeted(rest, player, kick = false, now = now)
            return
        }
        if (verb == "kick") {
            if (rest.isNotEmpty()) {
                attackNamedOrTargeted(rest, player, kick = true, now = now)
            } else {
                val next = cast(player, world.targetedId, "kick", false, now)
                world = world.replace(next)
            }
            return
        }
        if (verb == "heal" || verb == "bless" || verb == "fireball") {
            val next = cast(
                player,
                if (verb == "fireball") world.targetedId else supportTargetId(),
                verb,
                verb == "fireball",
                now,
            )
            world = world.replace(next)
            return
        }
        if (verb == "cast") {
            val aoe = rest.contains("fireball")
            val name = rest.replace("'", "").split(" ").firstOrNull().orEmpty().ifEmpty { rest }
            val targetId = if (name == "heal" || name == "bless") supportTargetId() else world.targetedId
            val next = cast(player, targetId, name, aoe, now)
            world = world.replace(next)
            return
        }
        if (rejectIfWaiting(player.id, now)) return
        append(trimmed)
        beginCadence(player.id, now, RaidMath.actionCadenceInterval)
    }

    private fun attackNamedOrTargeted(name: String, player: RaidEntity, kick: Boolean, now: Double) {
        val mob = if (name.isEmpty()) {
            world.targetedId?.let { world.entity(it) }
        } else {
            world.entities.firstOrNull {
                it.kind == RaidEntityKind.mob && !it.isDead && it.matchesCommandName(name)
            }
        }
        if (mob == null || mob.kind != RaidEntityKind.mob) {
            if (name.isEmpty()) append("You have no mob targeted.") else append("You do not see $name.")
            return
        }
        world = world.copy(targetedId = mob.id)
        val next = if (kick) {
            cast(player, mob.id, "kick", false, now)
        } else {
            melee(player, mob.id, 12.0, stun = false, label = "hit", now = now)
        }
        world = world.replace(next)
    }

    private fun lookAround(player: RaidEntity, rest: String) {
        if (rest.isNotEmpty()) {
            val entity = world.entities.firstOrNull { it.matchesCommandName(rest) }
            if (entity != null) append("You look at ${entity.label}.") else append("You do not see $rest.")
            return
        }
        world.targetedId?.let { id ->
            world.entity(id)?.let {
                append("You look at ${it.label}.")
                return
            }
        }
        val nearby = world.entities
            .filter { it.id != player.id }
            .sortedBy { RaidMath.distance(player.x, player.z, it.x, it.z) }
            .take(3)
            .map { it.label }
        if (nearby.isEmpty()) append("You see the raid hall.") else append("You see ${nearby.joinToString(", ")}.")
    }

    private fun resolvedNow(now: Double?): Double {
        if (now != null) {
            clockNow = now
            return now
        }
        return clockNow
    }

    private fun rejectIfWaiting(playerId: String, now: Double): Boolean {
        val readyAt = nextActionAt[playerId] ?: 0.0
        if (now + 1e-9 >= readyAt) return false
        noteWait(playerId, now, readyAt)
        return true
    }

    private fun rejectIfMeleeCooling(playerId: String, now: Double): Boolean {
        val last = lastMeleeAt[playerId] ?: return false
        val readyAt = last + RaidMath.fightRoundInterval
        if (now + 1e-9 >= readyAt) return false
        noteWait(playerId, now, readyAt)
        return true
    }

    private fun noteWait(playerId: String, now: Double, readyAt: Double) {
        if (now + 1e-9 >= (waitNoticeUntil[playerId] ?: 0.0)) {
            append("Wait a moment.")
            waitNoticeUntil[playerId] = readyAt
        }
    }

    private fun beginCadence(playerId: String, now: Double, lag: Double) {
        nextActionAt[playerId] = now + lag
        waitNoticeUntil[playerId] = 0.0
    }

    private fun moveSelf(dt: Double) {
        var player = world.selfPlayer ?: return
        if (player.movementLocked) {
            val anim = when {
                player.isPetrified -> RaidAnimState.stone
                player.isDead -> RaidAnimState.death
                else -> RaidAnimState.stun
            }
            world = world.replace(player.copy(animState = anim))
            return
        }
        pendingFacing?.let { player = player.copy(facing = it) }
        val speed = RaidMath.walkSpeed * dt
        val stepX = moveX * speed
        val stepZ = moveZ * speed
        if (hypot(stepX, stepZ) < 1e-6) {
            if (player.animState == RaidAnimState.walk) player = player.copy(animState = RaidAnimState.idle)
            world = world.replace(player)
            return
        }
        val next = resolveMovement(player.id, player.x, player.z, stepX, stepZ, player.radius)
        player = player.copy(x = next.first, z = next.second, animState = RaidAnimState.walk)
        player.mv?.let { player = player.copy(mv = max(0.0, it - dt)) }
        world = world.replace(player)
    }

    private fun moveMobs(dt: Double) {
        val player = world.selfPlayer ?: return
        if (player.isDead) return
        for (mob in world.entities.filter { it.kind == RaidEntityKind.mob && !it.isDead }) {
            var nextMob = mob
            if (nextMob.isStunned) {
                world = world.replace(nextMob.copy(animState = RaidAnimState.stun))
                continue
            }
            val dist = RaidMath.distance(mob.x, mob.z, player.x, player.z)
            val aggro = if (mob.isBoss) 80.0 else 50.0
            if (dist > aggro) {
                world = world.replace(nextMob.copy(animState = RaidAnimState.idle))
                continue
            }
            val surface = dist - mob.radius - player.radius
            if (surface <= RaidMath.meleeReach) {
                nextMob = nextMob.copy(
                    facing = RaidMath.facing(player.x - mob.x, player.z - mob.z),
                    animState = RaidAnimState.idle,
                )
                world = world.replace(nextMob)
                continue
            }
            val step = RaidMath.mobWalkSpeed * dt
            val ux = (player.x - mob.x) / max(dist, 1e-6)
            val uz = (player.z - mob.z) / max(dist, 1e-6)
            val moved = resolveMovement(mob.id, mob.x, mob.z, ux * step, uz * step, mob.radius)
            nextMob = nextMob.copy(
                x = moved.first,
                z = moved.second,
                facing = RaidMath.facing(ux, uz),
                animState = RaidAnimState.walk,
            )
            world = world.replace(nextMob)
        }
    }

    private fun resolveMobMelee(now: Double) {
        var player = world.selfPlayer ?: return
        if (player.isDead || player.isPetrified) return
        for (mob in world.entities.filter { it.kind == RaidEntityKind.mob && !it.isDead && !it.isStunned }) {
            if (!RaidMath.circlesInMeleeReach(player.x, player.z, player.radius, mob.x, mob.z, mob.radius)) continue
            if (!RaidMath.isFacing(mob.x, mob.z, mob.facing, player.x, player.z)) continue
            val last = lastMeleeAt[mob.id]
            if (last != null && now - last < RaidMath.fightRoundInterval) continue
            lastMeleeAt[mob.id] = now
            world = world.flashAttacker(mob.id, now)
            world = world.noteMelee(mob.id)
            world = world.replace(mob.copy(animState = RaidAnimState.attack))
            val damage = if (mob.isBoss) 18.0 else 6.0
            val hp = max(0.0, (player.hp ?: 0.0) - damage)
            player = player.copy(hp = hp)
            append("${mob.label} hits you for ${damage.toInt()}.")
            if (hp <= 0) {
                player = player.withFlag(RaidFlag.dead, true).copy(animState = RaidAnimState.death, hp = 0.0)
                append("You die.")
            }
        }
        world = world.replace(player)
    }

    private fun expireStun(now: Double) {
        val expired = stunUntil.filter { now >= it.value }.keys.toList()
        for (id in expired) {
            stunUntil.remove(id)
            val entity = world.entity(id) ?: continue
            var next = entity.withFlag(RaidFlag.stunned, false)
            if (next.animState == RaidAnimState.stun) next = next.copy(animState = RaidAnimState.idle)
            world = world.replace(next)
        }
        val player = world.selfPlayer
        if (player != null && player.isStunned) {
            val until = stunUntil[player.id]
            if (until != null && now >= until) {
                world = world.replace(player.withFlag(RaidFlag.stunned, false))
            }
        }
    }

    private fun resolveMovement(
        moverId: String,
        x: Double,
        z: Double,
        dx: Double,
        dz: Double,
        radius: Double,
    ): Pair<Double, Double> {
        val boxes = mutableListOf<RaidMath.BoxCollider>()
        val circles = mutableListOf<RaidMath.CircleCollider>()
        for (entity in world.entities) {
            if (entity.id == moverId) continue
            when {
                entity.isSolidBox -> boxes += RaidMath.BoxCollider(entity.x, entity.z, entity.radius)
                entity.isSolidCharacter -> circles += RaidMath.CircleCollider(entity.x, entity.z, entity.radius)
            }
        }
        return RaidMath.resolveMovement(
            x, z, dx, dz, radius, boxes, circles, world.map.length, world.map.width,
        )
    }

    private fun killMob(mob: RaidEntity) {
        append("${mob.label} is dead.")
        val corpse = RaidEntity(
            id = "corpse-${mob.vnum ?: 0}",
            kind = RaidEntityKind.corpse,
            label = "corpse",
            x = mob.x,
            y = 0.0,
            z = mob.z,
            facing = mob.facing,
            radius = mob.radius,
            height = mob.height,
            modelId = mob.modelId,
            animState = RaidAnimState.death,
            flags = emptyList(),
            vnum = mob.vnum,
            keyword = mob.keyword,
        )
        world = world.remove(mob.id).replace(corpse)
        if (mob.isBoss) append("The boss is down. You may leave.")
    }

    private fun supportTargetId(): String {
        val id = world.targetedId
        val entity = id?.let { world.entity(it) }
        return if (entity?.kind == RaidEntityKind.player) id else world.selfId
    }

    private fun faces(player: RaidEntity, entity: RaidEntity): Boolean =
        RaidMath.isFacing(player.x, player.z, player.facing, entity.x, entity.z)

    private fun inReach(player: RaidEntity, entity: RaidEntity): Boolean =
        if (entity.isSolidBox) {
            RaidMath.circleInMeleeReachOfBox(player.x, player.z, player.radius, entity.x, entity.z, entity.radius)
        } else {
            RaidMath.circlesInMeleeReach(player.x, player.z, player.radius, entity.x, entity.z, entity.radius)
        }

    private fun nearest(kind: RaidEntityKind, player: RaidEntity): RaidEntity? =
        world.entities.filter { it.kind == kind }.minByOrNull {
            RaidMath.distance(player.x, player.z, it.x, it.z)
        }

    private fun nearestInteractable(player: RaidEntity): RaidEntity? =
        world.entities.filter {
            it.kind == RaidEntityKind.item && (it.isGettable || it.isInteractive) &&
                inReach(player, it) && faces(player, it)
        }.minByOrNull { RaidMath.distance(player.x, player.z, it.x, it.z) }

    private fun nearestInReach(player: RaidEntity): RaidEntity? =
        world.entities.filter { entity ->
            if (entity.kind == RaidEntityKind.corpse) inReach(player, entity)
            else entity.kind == RaidEntityKind.item && (entity.isGettable || entity.isInteractive) && inReach(player, entity)
        }.minByOrNull { RaidMath.distance(player.x, player.z, it.x, it.z) }

    private fun append(line: String) {
        log += line
        if (log.size > 40) {
            repeat(log.size - 40) { log.removeAt(0) }
        }
    }
}
