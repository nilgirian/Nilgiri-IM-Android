package net.nilgiri.imclient.raid

class RaidBlueprintException(val line: Int, override val message: String) : Exception("line $line: $message")

data class RaidBlueprintItem(val vnum: Int, val x: Double, val z: Double)

data class RaidBlueprintMob(val vnum: Int, val x: Double, val z: Double)

/** Parsed `RAID` room description. `MAP`, `START`, and exactly one `BOSS` are required. */
data class RaidBlueprint(
    val length: Double,
    val width: Double,
    val mapId: String?,
    val startX: Double,
    val startZ: Double,
    val items: List<RaidBlueprintItem>,
    val boss: RaidBlueprintMob,
    val npcs: List<RaidBlueprintMob>,
) {
    companion object {
        val room1202Text = """
            MAP 1000x500
            START 0,250
            # Gold coin 1/4 from the left, 1/4 up from the bottom
            ITEM VID#21 250,125
            # Fountain 3/4 from the left, 3/4 up from the bottom
            ITEM VID#3033 750,375
            # Queen Spider (boss) at middle of far right side
            BOSS VID#16004 1000,250
            # Beastly Fido at dead center
            NPC VID#3062 500,250
        """.trimIndent()

        val room1202: RaidBlueprint = parse(room1202Text)

        fun parse(text: String): RaidBlueprint {
            var length: Double? = null
            var width: Double? = null
            var mapId: String? = null
            var startX: Double? = null
            var startZ: Double? = null
            val items = mutableListOf<RaidBlueprintItem>()
            var boss: RaidBlueprintMob? = null
            val npcs = mutableListOf<RaidBlueprintMob>()
            var sawMap = false
            var sawStart = false

            val lines = text.split('\n')
            for ((index, raw) in lines.withIndex()) {
                val lineNumber = index + 1
                val trimmed = raw.trim()
                if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
                val parts = trimmed.split(Regex("\\s+"))
                val directive = parts.firstOrNull() ?: continue
                when (directive) {
                    "MAP" -> {
                        if (sawMap) throw RaidBlueprintException(lineNumber, "duplicate MAP")
                        if (parts.size != 2 && parts.size != 3) {
                            throw RaidBlueprintException(lineNumber, "expected MAP <length>x<width> [<map_id>]")
                        }
                        val dims = parts[1].split('x')
                        val parsedLength = dims.getOrNull(0)?.toDoubleOrNull()
                        val parsedWidth = dims.getOrNull(1)?.toDoubleOrNull()
                        if (dims.size != 2 || parsedLength == null || parsedWidth == null ||
                            parsedLength <= 0 || parsedWidth <= 0
                        ) {
                            throw RaidBlueprintException(lineNumber, "expected MAP <length>x<width> [<map_id>]")
                        }
                        if (parts.size == 3) {
                            val id = parts[2]
                            if (!isMapId(id)) {
                                throw RaidBlueprintException(lineNumber, "map_id must match [A-Za-z][A-Za-z0-9_]*")
                            }
                            mapId = id
                        }
                        length = parsedLength
                        width = parsedWidth
                        sawMap = true
                    }
                    "START" -> {
                        if (sawStart) throw RaidBlueprintException(lineNumber, "duplicate START")
                        val point = parts.getOrNull(1)?.let(::parsePoint)
                        if (parts.size != 2 || point == null) {
                            throw RaidBlueprintException(lineNumber, "expected START <x>,<z>")
                        }
                        startX = point.first
                        startZ = point.second
                        sawStart = true
                    }
                    "ITEM" -> {
                        val vnum = parts.getOrNull(1)?.let(::parseVnum)
                        val point = parts.getOrNull(2)?.let(::parsePoint)
                        if (parts.size != 3 || vnum == null || point == null) {
                            throw RaidBlueprintException(lineNumber, "expected ITEM VID#<vnum> <x>,<z>")
                        }
                        items += RaidBlueprintItem(vnum, point.first, point.second)
                    }
                    "BOSS" -> {
                        if (boss != null) throw RaidBlueprintException(lineNumber, "duplicate BOSS")
                        val vnum = parts.getOrNull(1)?.let(::parseVnum)
                        val point = parts.getOrNull(2)?.let(::parsePoint)
                        if (parts.size != 3 || vnum == null || point == null) {
                            throw RaidBlueprintException(lineNumber, "expected BOSS VID#<vnum> <x>,<z>")
                        }
                        boss = RaidBlueprintMob(vnum, point.first, point.second)
                    }
                    "NPC" -> {
                        val vnum = parts.getOrNull(1)?.let(::parseVnum)
                        val point = parts.getOrNull(2)?.let(::parsePoint)
                        if (parts.size != 3 || vnum == null || point == null) {
                            throw RaidBlueprintException(lineNumber, "expected NPC VID#<vnum> <x>,<z>")
                        }
                        npcs += RaidBlueprintMob(vnum, point.first, point.second)
                    }
                    else -> throw RaidBlueprintException(lineNumber, "unknown directive $directive")
                }
            }

            val parsedLength = length ?: throw RaidBlueprintException(0, "MAP is required")
            val parsedWidth = width ?: throw RaidBlueprintException(0, "MAP is required")
            val parsedStartX = startX ?: throw RaidBlueprintException(0, "START is required")
            val parsedStartZ = startZ ?: throw RaidBlueprintException(0, "START is required")
            val parsedBoss = boss ?: throw RaidBlueprintException(0, "BOSS is required")
            return RaidBlueprint(
                length = parsedLength,
                width = parsedWidth,
                mapId = mapId,
                startX = parsedStartX,
                startZ = parsedStartZ,
                items = items,
                boss = parsedBoss,
                npcs = npcs,
            )
        }

        private fun parseVnum(token: String): Int? {
            if (!token.startsWith("VID#")) return null
            return token.drop(4).toIntOrNull()
        }

        private fun parsePoint(token: String): Pair<Double, Double>? {
            val parts = token.split(',')
            if (parts.size != 2) return null
            val x = parts[0].toDoubleOrNull() ?: return null
            val z = parts[1].toDoubleOrNull() ?: return null
            return x to z
        }

        private fun isMapId(value: String): Boolean {
            val first = value.firstOrNull() ?: return false
            if (!first.isLetter()) return false
            return value.all { it.isLetterOrDigit() || it == '_' }
        }
    }
}

/** Phase 1 labels, radii, and flags for Room 1202 VIDs. Unknown VIDs keep generic defaults. */
object RaidCatalog {
    data class ItemInfo(
        val label: String,
        val gettable: Boolean,
        val interactive: Boolean,
        val height: Double,
        val modelId: String,
        val keyword: String,
    )

    data class MobInfo(
        val label: String,
        val radius: Double,
        val height: Double,
        val hp: Double,
        val modelId: String,
        val boss: Boolean,
        val keyword: String,
    )

    fun item(vnum: Int): ItemInfo = when (vnum) {
        21 -> ItemInfo(
            "a gold coin",
            gettable = true,
            interactive = false,
            height = RaidMath.coinHeight,
            modelId = "item_coin",
            keyword = "coin",
        )
        3033 -> ItemInfo(
            "a marble fountain",
            gettable = false,
            interactive = true,
            height = RaidMath.fountainHeight,
            modelId = "item_fountain",
            keyword = "fountain",
        )
        else -> ItemInfo(
            "item",
            gettable = false,
            interactive = false,
            height = 1.0,
            modelId = "item_generic",
            keyword = "item",
        )
    }

    fun mob(vnum: Int, boss: Boolean): MobInfo = when (vnum) {
        3062 -> MobInfo(
            "the beastly fido",
            radius = 3.0,
            height = 5.0,
            hp = 40.0,
            modelId = "npc_fido",
            boss = false,
            keyword = "fido",
        )
        16004 -> MobInfo(
            "the giant spider",
            radius = 6.0,
            height = 10.0,
            hp = 500.0,
            modelId = "boss_spider",
            boss = true,
            keyword = "spider",
        )
        else -> if (boss) {
            MobInfo("boss", RaidMath.bossMinRadius, RaidMath.bossDefaultHeight, 200.0, "boss_generic", true, "boss")
        } else {
            MobInfo("mob", RaidMath.npcDefaultRadius, RaidMath.npcDefaultHeight, 40.0, "npc_generic", false, "mob")
        }
    }
}
