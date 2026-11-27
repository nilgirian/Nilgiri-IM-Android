package net.nilgiri.imclient.data.sync

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import net.nilgiri.imclient.data.local.CharacterPreferences
import net.nilgiri.imclient.data.local.PlaySwitch
import net.nilgiri.imclient.data.model.JsonFields
import net.nilgiri.imclient.data.network.ImApiClient
import net.nilgiri.imclient.ui.actions.ActionListStorage
import net.nilgiri.imclient.ui.actions.ActionMenuStore
import net.nilgiri.imclient.ui.actions.ActionShortcut
import net.nilgiri.imclient.ui.actions.HotButton
import net.nilgiri.imclient.ui.actions.ShortcutColor
import java.io.IOException

/**
 * Per-character prefs through `GET`/`PUT /v1/sessions/{id}/prefs` (imserver
 * PR #204), port of the iOS `ActionMenuStore` server sync (Nilgiri-IM-Client
 * PR #189).
 *
 * One document per character: the Actions and Hot Buttons lists plus the
 * left-card switches that were explicitly set. Last write wins on
 * `updatedAt` (epoch ms):
 *
 *  - Pull on every attach (80 ms debounce). A newer server stamp is adopted
 *    locally and not sent back. Local saved prefs that are ahead (or both
 *    sides never stamped) are stamped and uploaded. A tie leaves both alone.
 *  - Edits upload after 400 ms; a character change or the session ending
 *    sends the pending body at once. One PUT at a time, and only when the
 *    local stamp is newer than the server's.
 *  - `saved: false` means the server already has something newer: adopt it.
 *  - The untouched fresh-install seed is never uploaded, and a seeded
 *    character with no explicit switches sends nothing at all.
 *  - 404/405 (an older imserver) switch sync off until the next attach.
 *    Offline and other failures are silent.
 *
 * Main-thread only, like the session manager that owns it.
 */
class PrefsSync(
    context: Context,
    private val api: ImApiClient,
    private val scope: CoroutineScope,
) {
    /** The session prefs travel on: iOS `CharacterPrefsSession.Link`. */
    data class Link(val character: String, val sessionId: String, val token: String) {
        val characterKey: String get() = keyOf(character)
    }

    /** Bumped each time a server document was written into local storage for [characterKey]. */
    data class Applied(val characterKey: String = "", val serial: Int = 0)

    private data class Payload(
        val character: String,
        val updatedAt: Long,
        val saved: Boolean?,
        val lists: Pair<List<HotButton>, List<ActionShortcut>>?,
        val settings: Map<PlaySwitch, Boolean>,
    )

    private data class PendingPush(val link: Link, val body: JsonObject, val localMs: Long)

    private sealed interface Outcome {
        data object Unsupported : Outcome
        data object Failed : Outcome
        data class Document(val payload: Payload) : Outcome
    }

    private val lists = ActionListStorage(context)
    private val switches = CharacterPreferences(context)

    private val _applied = MutableStateFlow(Applied())
    val applied: StateFlow<Applied> = _applied.asStateFlow()

    private var link: Link? = null
    private var prefsUnavailable = false
    private val serverUpdatedAt = HashMap<String, Long>()
    private var pullGeneration = 0
    private var pullJob: Job? = null
    private var pendingPush: PendingPush? = null
    private var pushWait: Job? = null
    private var sendInFlight = false

    /**
     * A session is attached for [character] (login, resume, switch, create).
     * Always pulls again; a different character first sends what was pending.
     */
    fun attach(character: String, sessionId: String, token: String) {
        val next = Link(character.trim(), sessionId, token)
        if (next.characterKey.isEmpty() || sessionId.isEmpty() || token.isEmpty()) {
            detach()
            return
        }
        val previous = link
        if (previous != null && previous.characterKey != next.characterKey) flushNow()
        link = next
        prefsUnavailable = false
        pull()
    }

    /** No bearer or session any more. The pending upload carries its own link and still goes. */
    fun detach() {
        if (link == null) return
        link = null
        pullGeneration += 1
        pullJob?.cancel()
        pullJob = null
        flushNow()
    }

    /** The player changed Actions or Hot Buttons for [character]; the store has already stamped it. */
    fun noteListsEdited(character: String) = schedulePush(keyOf(character))

    /** A left-card switch moved for [character]. Stamps the document and uploads it. */
    fun noteSettingsEdited(character: String?) {
        val key = keyOf(character.orEmpty())
        if (key.isEmpty()) return
        lists.setUpdatedAtMs(key, System.currentTimeMillis())
        schedulePush(key)
    }

    // ---- Pull ------------------------------------------------------------

    private fun pull() {
        pullGeneration += 1
        val generation = pullGeneration
        pullJob?.cancel()
        pullJob = scope.launch {
            delay(PULL_DEBOUNCE_MS)
            val target = link ?: return@launch
            val outcome = request(target, body = null)
            if (generation != pullGeneration || link != target) return@launch
            when (outcome) {
                Outcome.Unsupported -> prefsUnavailable = true
                Outcome.Failed -> Unit
                is Outcome.Document -> {
                    if (characterMatches(outcome.payload.character, target.characterKey)) {
                        applyPulled(outcome.payload, target.characterKey)
                    }
                }
            }
        }
    }

    private fun applyPulled(payload: Payload, key: String) {
        val localMs = lists.updatedAtMs(key)
        if (payload.updatedAt > localMs) {
            adoptServer(payload, key)
            return
        }
        val saved = hasSavedPrefs(key)
        val ahead = saved && (localMs > payload.updatedAt || (localMs == 0L && payload.updatedAt == 0L))
        if (!ahead) {
            serverUpdatedAt[key] = payload.updatedAt
            return
        }
        // Saved before sync existed: give it a stamp so it can win.
        if (localMs <= 0L) lists.setUpdatedAtMs(key, System.currentTimeMillis())
        // Only switches were saved here; the server's lists stay the saved ones.
        if (lists.isSeeded(key)) keepServerLists(payload, key)
        serverUpdatedAt[key] = payload.updatedAt
        schedulePush(key)
    }

    /** Server copy is newer: take it, and do not send it back. */
    private fun adoptServer(payload: Payload, key: String) {
        payload.lists?.let { (buttons, shortcuts) ->
            writeLists(key, buttons, shortcuts)
            lists.setSeeded(key, false)
        }
        switches.storeAll(key, payload.settings)
        lists.setUpdatedAtMs(key, payload.updatedAt)
        serverUpdatedAt[key] = payload.updatedAt
        announce(key)
    }

    /** The local seed gives way to lists the server saved; the local stamp stays. */
    private fun keepServerLists(payload: Payload, key: String) {
        val (buttons, shortcuts) = payload.lists ?: return
        writeLists(key, buttons, shortcuts)
        lists.setSeeded(key, false)
        announce(key)
    }

    private fun writeLists(key: String, buttons: List<HotButton>, shortcuts: List<ActionShortcut>) {
        val (nextButtons, nextShortcuts) = ActionMenuStore.normalized(buttons, shortcuts)
        lists.writeButtons(key, nextButtons)
        lists.writeShortcuts(key, nextShortcuts)
    }

    private fun announce(key: String) {
        _applied.value = Applied(key, _applied.value.serial + 1)
    }

    private fun hasSavedPrefs(key: String): Boolean =
        !lists.isSeeded(key) || switches.stored(key).isNotEmpty()

    // ---- Push ------------------------------------------------------------

    private fun schedulePush(key: String) {
        if (prefsUnavailable || key.isEmpty()) return
        val target = link?.takeIf { it.characterKey == key } ?: return
        val localMs = lists.updatedAtMs(key)
        if (localMs <= (serverUpdatedAt[key] ?: 0L)) return
        val body = pushBody(key, localMs) ?: return
        val next = PendingPush(target, body, localMs)
        val previous = pendingPush
        if (previous != null &&
            (previous.link.characterKey != next.link.characterKey || previous.link.sessionId != next.link.sessionId)
        ) {
            startSend(previous)
        }
        pendingPush = next
        pushWait?.cancel()
        pushWait = scope.launch {
            delay(PUSH_DEBOUNCE_MS)
            pushWait = null
            flushPending()
        }
    }

    private fun flushNow() {
        pushWait?.cancel()
        pushWait = null
        flushPending()
    }

    private fun flushPending() {
        val pending = pendingPush ?: return
        pendingPush = null
        startSend(pending)
    }

    private fun startSend(pending: PendingPush) {
        if (pending.localMs <= (serverUpdatedAt[pending.link.characterKey] ?: 0L)) return
        if (prefsUnavailable) return
        if (sendInFlight) {
            val queued = pendingPush
            if (queued == null || pending.localMs >= queued.localMs) pendingPush = pending
            return
        }
        sendInFlight = true
        scope.launch {
            val outcome = request(pending.link, pending.body)
            finishSend(pending, outcome)
        }
    }

    private fun finishSend(pending: PendingPush, outcome: Outcome) {
        sendInFlight = false
        val key = pending.link.characterKey
        when (outcome) {
            Outcome.Unsupported -> {
                prefsUnavailable = true
                pendingPush = null
            }
            Outcome.Failed -> Unit
            is Outcome.Document -> {
                val payload = outcome.payload
                if (characterMatches(payload.character, key)) {
                    if (payload.saved == false) {
                        // Someone saved a newer copy first: theirs wins.
                        serverUpdatedAt[key] = payload.updatedAt
                        if (payload.updatedAt > lists.updatedAtMs(key)) adoptServer(payload, key)
                    } else {
                        val stamp = if (payload.updatedAt > 0L) payload.updatedAt else pending.localMs
                        serverUpdatedAt[key] = stamp
                        if (lists.updatedAtMs(key) > stamp) schedulePush(key)
                    }
                }
            }
        }
        if (pendingPush != null && !prefsUnavailable) flushPending()
    }

    /**
     * Explicit switches, plus lists only once they are not the seed. Null
     * when there is nothing the player saved.
     */
    private fun pushBody(key: String, localMs: Long): JsonObject? {
        val settings = switches.stored(key)
        val seeded = lists.isSeeded(key)
        if (seeded && settings.isEmpty()) return null
        val saved = if (seeded) null else lists.read(key)
        return buildJsonObject {
            put("updatedAt", localMs)
            put(
                "settings",
                buildJsonObject { for ((switch, value) in settings) put(switch.wireKey, value) },
            )
            if (saved != null) {
                put(
                    "actionShortcuts",
                    buildJsonArray {
                        for (item in saved.second.take(MAX_SHORTCUTS)) {
                            add(
                                buildJsonObject {
                                    put("text", item.text.take(MAX_TEXT))
                                    put("color", item.color.id)
                                },
                            )
                        }
                    },
                )
                put(
                    "hotButtons",
                    buildJsonArray {
                        for (item in saved.first.take(MAX_HOT)) {
                            add(
                                buildJsonObject {
                                    put("text", item.text.take(MAX_TEXT))
                                    put("icon", HotButton.clampedIcon(item.icon))
                                    put("color", item.color.id)
                                },
                            )
                        }
                    },
                )
            }
        }
    }

    // ---- Wire ------------------------------------------------------------

    /** GET when [body] is null, otherwise PUT. */
    private suspend fun request(target: Link, body: JsonObject?): Outcome {
        val result = try {
            if (body == null) {
                api.prefs(target.sessionId, target.token)
            } else {
                api.putPrefs(target.sessionId, target.token, body)
            }
        } catch (_: IOException) {
            return Outcome.Failed
        }
        if (result.status == 404 || result.status == 405) return Outcome.Unsupported
        if (!result.isSuccess) return Outcome.Failed
        return parse(result.body)?.let { Outcome.Document(it) } ?: Outcome.Failed
    }

    private fun parse(text: String): Payload? {
        val obj = JsonFields.parseObject(api.json, text) ?: return null
        val character = (obj["character"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull.orEmpty()
        return Payload(
            character = character,
            updatedAt = millis(obj["updatedAt"]),
            saved = (obj["saved"] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull,
            lists = savedLists(obj),
            settings = settings(obj["settings"]),
        )
    }

    companion object {
        private const val PULL_DEBOUNCE_MS = 80L
        private const val PUSH_DEBOUNCE_MS = 400L
        private const val MAX_SHORTCUTS = 200
        private const val MAX_HOT = 6
        private const val MAX_TEXT = 500

        private fun keyOf(name: String): String = name.trim().lowercase()

        /** The server's name for the document must be the character in scope; empty is accepted. */
        private fun characterMatches(name: String, key: String): Boolean {
            val trimmed = name.trim()
            return trimmed.isEmpty() || trimmed.lowercase() == key
        }

        /** Both list keys present. One side alone is not a saved snapshot. */
        private fun savedLists(obj: JsonObject): Pair<List<HotButton>, List<ActionShortcut>>? {
            val shortcuts = obj["actionShortcuts"] as? JsonArray ?: return null
            val buttons = obj["hotButtons"] as? JsonArray ?: return null
            val nextShortcuts = shortcuts.mapNotNull { element ->
                val row = element as? JsonObject ?: return@mapNotNull null
                val text = string(row["text"]) ?: return@mapNotNull null
                ActionShortcut(text, ShortcutColor.decode(string(row["color"])))
            }
            val nextButtons = buttons.mapNotNull { element ->
                val row = element as? JsonObject ?: return@mapNotNull null
                val text = string(row["text"]) ?: return@mapNotNull null
                HotButton(text, HotButton.clampedIcon(string(row["icon"]).orEmpty()), ShortcutColor.decode(string(row["color"])))
            }.take(MAX_HOT)
            return nextButtons to nextShortcuts
        }

        private fun settings(element: JsonElement?): Map<PlaySwitch, Boolean> {
            val obj = element as? JsonObject ?: return emptyMap()
            val out = LinkedHashMap<PlaySwitch, Boolean>()
            for ((wire, value) in obj) {
                val switch = PlaySwitch.fromWire(wire) ?: continue
                val flag = (value as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull ?: continue
                out[switch] = flag
            }
            return out
        }

        private fun string(element: JsonElement?): String? =
            (element as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

        private fun millis(element: JsonElement?): Long {
            val primitive = element as? JsonPrimitive ?: return 0L
            if (primitive is JsonNull || primitive.isString) return 0L
            primitive.longOrNull?.let { return if (it > 0L) it else 0L }
            val ms = primitive.doubleOrNull ?: return 0L
            return if (ms.isFinite() && ms > 0 && ms < Long.MAX_VALUE.toDouble()) Math.round(ms) else 0L
        }
    }
}
