package net.nilgiri.imclient.raid

import net.nilgiri.imclient.data.game.RaidBannerLedger
import net.nilgiri.imclient.session.ProgressPulse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import android.os.Handler
import android.os.Looper
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.hypot

enum class RaidPlayMode { sandbox, live }

enum class RaidCameraMode { thirdPerson, firstPerson }

data class RaidCameraState(
    val yaw: Double,
    val pitch: Double,
    val zoom: Double,
) {
    companion object {
        val thirdPersonDefault = RaidCameraState(
            yaw = RaidMath.defaultOrbitYaw,
            pitch = RaidMath.defaultThirdPersonElevation,
            zoom = RaidMath.defaultZoom,
        )
        val firstPersonDefault = RaidCameraState(
            yaw = RaidMath.defaultFirstPersonYaw,
            pitch = RaidMath.defaultFirstPersonPitch,
            zoom = RaidMath.defaultZoom,
        )
    }
}

data class RaidUiState(
    val world: RaidWorld,
    val logLines: List<String> = emptyList(),
    /** Transient connection indicator; never stored in the message backlog. */
    val connectionStatus: String? = null,
    val mode: RaidPlayMode = RaidPlayMode.sandbox,
    val cameraMode: RaidCameraMode = RaidCameraMode.thirdPerson,
    val thirdPersonCamera: RaidCameraState = RaidCameraState.thirdPersonDefault,
    val firstPersonCamera: RaidCameraState = RaidCameraState.firstPersonDefault,
    val cameraOrbitActive: Boolean = false,
    val status: String = "Sandbox",
    val liveHost: String = "ws://127.0.0.1:4101",
    val liveRaidId: String = "",
    val liveToken: String = "",
    val livePlayerId: String = "",
    val showKeyboard: Boolean = false,
    val commandText: String = "",
    val ended: Boolean = false,
    /** Nilgiri-Raid #26: increments when a death line reaches the raid log. */
    val deathBannerId: Int = 0,
    /** Keeps the red death banner fully visible through the deferred exit and closing transition. */
    val holdsDeathBanner: Boolean = false,
    /** Nilgiri-Raid #26: +N XP! / LEVEL! batches from new raid log lines. */
    val progressPulse: ProgressPulse? = null,
)

/** Shared raid session for the landscape viewport. Sandbox runs locally; live mode speaks PROTOCOL.md. */
private const val MAX_LOG_LINES = 50

/** In-memory message backlog retained while the same live raid is parked or its screen is recreated. */
class RaidLogStore {
    private var raidId: String? = null
    private var playerName: String? = null
    private var lines: List<String> = emptyList()
    private var initialized = false
    private var owner: Any? = null

    @Synchronized
    fun attach(raidId: String?, playerName: String, owner: Any): List<String> {
        val same = raidId != null && this.raidId == raidId && this.playerName == playerName
        if (!same) {
            this.raidId = raidId
            this.playerName = playerName
            lines = emptyList()
            initialized = false
        }
        this.owner = owner
        return lines
    }

    @Synchronized
    fun save(lines: List<String>, owner: Any) {
        if (this.owner === owner) this.lines = lines
    }

    /** Marks the raid initialized; returns true only for its first initialization. */
    @Synchronized
    fun markInitialized(owner: Any): Boolean {
        if (this.owner !== owner || initialized) return false
        initialized = true
        return true
    }

    @Synchronized
    fun clear(owner: Any) {
        if (this.owner !== owner) return
        clear()
    }

    @Synchronized
    fun clear() {
        raidId = null
        playerName = null
        lines = emptyList()
        initialized = false
        owner = null
    }

    @Synchronized
    fun isOwner(owner: Any): Boolean = this.owner === owner

    companion object {
        val shared = RaidLogStore()
    }
}

class RaidSession(
    val playerName: String,
    private val autoLive: Boolean = false,
    private val logStore: RaidLogStore = RaidLogStore.shared,
    initialRaidId: String? = null,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(
        RaidUiState(
            world = RaidWorld.room1202Sandbox(playerName),
            mode = if (autoLive) RaidPlayMode.live else RaidPlayMode.sandbox,
            status = if (autoLive) "Connecting…" else "Sandbox",
        ),
    )
    val state: StateFlow<RaidUiState> = _state

    private var sandbox: RaidSandboxEngine? = null
    private var socket: RaidWebSocketClient? = null
    private var loopJob: Job? = null
    private var lastTickNanos = 0L
    private var moveX = 0.0
    private var moveZ = 0.0
    private var padX = 0.0
    private var padY = 0.0
    private var strafe = 0.0
    private var steerFacing = 0.0
    private var lastSentMove = 0.0 to 0.0
    private var lastSentFacing: Double? = null
    private var lastMoveSentAt = 0.0

    val liveMoveX: Double get() = moveX
    val liveMoveZ: Double get() = moveZ
    val liveFacing: Double get() = steerFacing
    var onDismiss: (() -> Unit)? = null
    /** Predicted local-player position, attached to the stop move so the server can settle where the client stopped. */
    var localStopPositionProvider: (() -> Pair<Double, Double>?)? = null
    /** Death clip progress of the local model, read from the loaded clip by the renderer. */
    var deathClipProgressProvider: (() -> RaidDeathClipProgress?)? = null
    /** The local player died in this live raid (death event, dead flag, own corpse, or death line). */
    var localPlayerDied = false
        private set
    /** The raid screen is being held open after the local player's death. */
    var deathExitPending = false
        private set
    private var deathExitFuture: ScheduledFuture<*>? = null
    private var deathExitRecheck: ScheduledFuture<*>? = null
    private var deathExitStartedAt = 0.0
    private var deathExitScheduledDelay = 0.0
    private var lastSelfSnapshot: RaidEntity? = null
    private var deathBannerShownInRaid = false

    private val logOwner = Any()
    private var logRaidId: String? = null
    private var attachedLog = false
    @Volatile private var awaitingRaidInit = false

    init {
        if (!autoLive) startSandbox()
        else {
            if (!initialRaidId.isNullOrBlank()) attachLog(initialRaidId.trim())
            _state.update {
                it.copy(connectionStatus = if (it.logLines.isEmpty()) "Connecting…" else "Reconnecting…")
            }
        }
    }

    fun startSandbox() {
        if (attachedLog) logStore.clear(logOwner)
        attachedLog = false
        logRaidId = null
        awaitingRaidInit = false
        stopLive()
        val engine = RaidSandboxEngine(playerName)
        engine.onLeave = {
            _state.update { it.copy(ended = true) }
            appendLog("You leave the raid.")
            onDismiss?.invoke()
        }
        sandbox = engine
        resetCameraLock()
        padX = 0.0
        padY = 0.0
        strafe = 0.0
        steerFacing = engine.world.selfPlayer?.facing ?: 0.0
        setMove(0.0, 0.0)
        _state.update {
            it.copy(
                world = engine.world,
                logLines = engine.log.takeLast(MAX_LOG_LINES),
                mode = RaidPlayMode.sandbox,
                ended = false,
                holdsDeathBanner = false,
                connectionStatus = null,
                status = "Sandbox · Room 1202",
            )
        }
        startLoop()
    }

    fun connectLive(
        url: String? = null,
        token: String? = null,
        raidId: String? = null,
        playerId: String? = null,
    ) {
        val snapshot = _state.value
        val resolvedUrl = RaidWire.websocketURL(url ?: snapshot.liveHost)
        if (resolvedUrl == null) {
            appendLog("Enter a raid host.")
            if (autoLive) onDismiss?.invoke()
            return
        }
        val resolvedToken = (token ?: snapshot.liveToken).trim()
        if (resolvedToken.isEmpty()) {
            appendLog("Enter a join token.")
            if (autoLive) onDismiss?.invoke()
            return
        }
        val resolvedRaidId = (raidId ?: snapshot.liveRaidId).trim().ifEmpty { null }
        val resolvedPlayerId = (playerId ?: snapshot.livePlayerId).trim().ifEmpty { null }
        sandbox = null
        cancelDeathExit()
        _state.update { it.copy(holdsDeathBanner = false) }
        localPlayerDied = false
        lastSelfSnapshot = null
        deathBannerShownInRaid = false
        attachLog(resolvedRaidId)
        awaitingRaidInit = true
        _state.update {
            it.copy(
                mode = RaidPlayMode.live,
                ended = false,
                status = "Connecting…",
                connectionStatus = if (it.logLines.isEmpty()) "Connecting…" else "Reconnecting…",
                liveHost = resolvedUrl,
                liveRaidId = resolvedRaidId.orEmpty(),
                liveToken = resolvedToken,
                livePlayerId = resolvedPlayerId.orEmpty(),
            )
        }
        val client = RaidWebSocketClient()
        client.onStatus = { line -> receiveSocketStatus(line) }
        client.onClosed = { reason ->
          if (socket === client) {
            awaitingRaidInit = false
            _state.update { it.copy(status = "Disconnected", connectionStatus = null) }
            appendLog(reason)
            if (autoLive && !_state.value.ended) {
                _state.update { it.copy(ended = true) }
                if (localPlayerDied) {
                    beginDeathExit()
                } else {
                    stopLive()
                    onDismiss?.invoke()
                }
            } else if (autoLive && !deathExitPending) {
                stopLive()
                onDismiss?.invoke()
            }
          }
        }
        client.onInbound = { inbound ->
            scope.launch { handle(inbound) }
        }
        socket = client
        resetCameraLock()
        padX = 0.0
        padY = 0.0
        strafe = 0.0
        steerFacing = _state.value.world.selfPlayer?.facing ?: 0.0
        lastSentFacing = null
        setMove(0.0, 0.0)
        client.connect(
            url = resolvedUrl,
            token = resolvedToken,
            raidId = resolvedRaidId,
            playerId = resolvedPlayerId,
        )
        startLoop()
    }

    fun stopLive() {
        socket?.disconnect(null)
        socket = null
    }

    fun shutdown() {
        cancelDeathExit()
        loopJob?.cancel()
        loopJob = null
        stopLive()
        sandbox = null
    }

    fun setPadMove(padX: Double, padY: Double) {
        if (deathExitPending) return
        this.padX = padX
        this.padY = padY
        if (_state.value.cameraOrbitActive || controlsIdle) {
            applyControls(0.0)
        }
    }

    fun setStrafe(strafe: Double) {
        if (deathExitPending) return
        this.strafe = RaidMath.clamp(strafe, -1.0, 1.0)
        applyControls(0.0)
    }

    private val controlsIdle: Boolean
        get() = abs(padX) < 1e-9 && abs(padY) < 1e-9 && abs(strafe) < 1e-9

    fun toggleCameraOrbit() {
        val next = !_state.value.cameraOrbitActive
        _state.update { it.copy(cameraOrbitActive = next) }
        if (next) {
            setMove(0.0, 0.0)
            sandbox?.setFacing(steerFacing)
        } else {
            applyControls(0.0)
        }
    }

    val orbitYaw: Double get() = activeCamera.yaw
    val orbitPitch: Double get() = activeCamera.pitch
    val zoom: Double get() = activeCamera.zoom

    fun resetCamera() {
        _state.update {
            if (it.cameraMode == RaidCameraMode.firstPerson) {
                it.copy(firstPersonCamera = RaidCameraState.firstPersonDefault, cameraOrbitActive = false)
            } else {
                it.copy(thirdPersonCamera = RaidCameraState.thirdPersonDefault, cameraOrbitActive = false)
            }
        }
    }

    fun setZoom(next: Double) {
        val clamped = if (_state.value.cameraMode == RaidCameraMode.firstPerson) {
            RaidMath.clampFirstPersonZoom(next)
        } else {
            RaidMath.clampZoom(next)
        }
        updateActiveCamera { it.copy(zoom = clamped) }
    }

    fun adjustOrbitYaw(by: Double) {
        updateActiveCamera { it.copy(yaw = RaidMath.wrapAngle(it.yaw + by)) }
    }

    fun adjustOrbitPitch(by: Double) {
        val first = _state.value.cameraMode == RaidCameraMode.firstPerson
        updateActiveCamera { it.copy(pitch = RaidMath.clampOrbitPitch(it.pitch + by, first)) }
    }

    fun setMove(dx: Double, dz: Double) {
        val normalized = RaidMath.normalizeMove(dx, dz)
        moveX = normalized.first
        moveZ = normalized.second
        sandbox?.setMove(moveX, moveZ)
        sandbox?.setFacing(steerFacing)
        if (_state.value.mode == RaidPlayMode.live) sendLiveMoveIfNeeded()
    }

    private fun resetCameraLock() {
        _state.update {
            it.copy(
                thirdPersonCamera = RaidCameraState.thirdPersonDefault,
                firstPersonCamera = RaidCameraState.firstPersonDefault,
                cameraOrbitActive = false,
            )
        }
    }

    private val activeCamera: RaidCameraState
        get() = if (_state.value.cameraMode == RaidCameraMode.firstPerson) {
            _state.value.firstPersonCamera
        } else {
            _state.value.thirdPersonCamera
        }

    private fun updateActiveCamera(mutate: (RaidCameraState) -> RaidCameraState) {
        _state.update {
            if (it.cameraMode == RaidCameraMode.firstPerson) {
                it.copy(firstPersonCamera = mutate(it.firstPersonCamera))
            } else {
                it.copy(thirdPersonCamera = mutate(it.thirdPersonCamera))
            }
        }
    }

    private fun applyControls(dt: Double) {
        val snapshot = _state.value
        if (snapshot.cameraOrbitActive) {
            if (dt > 0) {
                val next = RaidMath.applyCameraOrbit(
                    padX, padY, orbitYaw, orbitPitch, dt,
                    firstPerson = snapshot.cameraMode == RaidCameraMode.firstPerson,
                )
                updateActiveCamera { it.copy(yaw = next.first, pitch = next.second) }
            }
            setMove(0.0, 0.0)
            return
        }
        val player = snapshot.world.selfPlayer
        if (player != null && player.movementLocked) {
            setMove(0.0, 0.0)
            return
        }
        if (dt > 0) {
            val steered = RaidMath.applyTankSteerAndStrafe(steerFacing, padX, padY, strafe, dt)
            steerFacing = steered.first
            setMove(steered.second, steered.third)
            if (snapshot.mode == RaidPlayMode.live) {
                snapshot.world.selfPlayer?.let { live ->
                    if (abs(RaidMath.wrapAngle(live.facing - steerFacing)) > 1e-5) {
                        _state.update { it.copy(world = it.world.replace(live.copy(facing = steerFacing))) }
                    }
                }
            }
            return
        }
        val steered = RaidMath.applyTankSteerAndStrafe(steerFacing, 0.0, padY, strafe, 0.0)
        setMove(steered.second, steered.third)
    }

    fun tapEntity(id: String) {
        if (deathExitPending) return
        if (_state.value.mode == RaidPlayMode.sandbox) {
            sandbox?.tap(id, nowSeconds())
            pullSandbox()
            return
        }
        val entity = _state.value.world.entity(id) ?: return
        when (entity.kind) {
            RaidEntityKind.mob -> {
                _state.update { it.copy(world = it.world.copy(targetedId = id)) }
                socket?.sendTarget(id)
            }
            RaidEntityKind.corpse -> socket?.sendAction("loot", targetId = id)
            RaidEntityKind.item -> when {
                entity.isGettable -> socket?.sendAction("pickup", targetId = id)
                entity.isInteractive -> socket?.sendAction("use", targetId = id, verb = "drink")
            }
            RaidEntityKind.player, RaidEntityKind.obstacle -> {
                _state.update { it.copy(world = it.world.copy(targetedId = id)) }
                socket?.sendTarget(id)
            }
        }
    }

    fun command(raw: String) {
        if (deathExitPending) return
        val text = raw.trim()
        if (text.isEmpty()) return
        if (_state.value.mode == RaidPlayMode.sandbox) {
            sandbox?.command(text, nowSeconds())
            pullSandbox()
            if (sandbox?.isEnded == true) {
                _state.update { it.copy(ended = true) }
                onDismiss?.invoke()
            }
            return
        }
        socket?.sendAction("command", text = text)
    }

    fun submitCommand() {
        val text = _state.value.commandText.trim()
        _state.update { it.copy(commandText = "") }
        command(text)
    }

    fun setCommandText(text: String) {
        _state.update { it.copy(commandText = text) }
    }

    fun toggleKeyboard() {
        _state.update { it.copy(showKeyboard = !it.showKeyboard) }
    }

    fun toggleCamera() {
        _state.update {
            it.copy(
                cameraMode = if (it.cameraMode == RaidCameraMode.thirdPerson) {
                    RaidCameraMode.firstPerson
                } else {
                    RaidCameraMode.thirdPerson
                },
            )
        }
    }

    fun updateLiveFields(
        host: String? = null,
        raidId: String? = null,
        token: String? = null,
        playerId: String? = null,
    ) {
        _state.update {
            it.copy(
                liveHost = host ?: it.liveHost,
                liveRaidId = raidId ?: it.liveRaidId,
                liveToken = token ?: it.liveToken,
                livePlayerId = playerId ?: it.livePlayerId,
            )
        }
    }

    fun dismiss() {
        shutdown()
        onDismiss?.invoke()
    }

    // Death exit delay

    /**
     * Holds the raid screen after the local player's death until the death
     * animation has finished plus one second (at most six seconds), then
     * returns to chat. The socket is already closed; only the visuals stay.
     */
    private fun beginDeathExit() {
        if (deathExitPending) return
        deathExitPending = true
        deathExitStartedAt = nowSeconds()
        _state.update { it.copy(ended = true, holdsDeathBanner = true) }
        freezeInputForDeath()
        keepLocalBodyForDeath()
        showDeathBannerIfNeeded()
        stopLive()
        scheduleDeathExit()
        // The model starts its death clip on the next rendered frame; re-time once it is known.
        deathExitRecheck = deathExitScheduler.schedule({
            if (deathExitPending) scheduleDeathExit()
        }, 250, TimeUnit.MILLISECONDS)
    }

    private fun scheduleDeathExit() {
        if (!deathExitPending) return
        val progress = deathClipProgressProvider?.invoke()
        val delaySeconds = RaidDeathExit.delay(progress?.duration, progress?.elapsed ?: 0.0)
        val elapsedSinceDeath = (nowSeconds() - deathExitStartedAt).coerceAtLeast(0.0)
        // Never stay longer than the cap measured from the death itself.
        val target = minOf(elapsedSinceDeath + delaySeconds, RaidDeathExit.MAXIMUM_DELAY)
        if (deathExitFuture != null && target <= deathExitScheduledDelay + 0.05) return
        deathExitFuture?.cancel(false)
        deathExitScheduledDelay = target
        val wait = (target - elapsedSinceDeath).coerceAtLeast(0.0)
        deathExitFuture = deathExitScheduler.schedule({
            runOnMain {
                if (deathExitPending) {
                    deathExitPending = false
                    deathExitFuture = null
                    dismiss()
                }
            }
        }, (wait * 1000).toLong(), TimeUnit.MILLISECONDS)
    }

    /** Runs [block] on the main thread (directly when already there or when no main looper exists, as in unit tests). */
    private fun runOnMain(block: () -> Unit) {
        val main = try {
            Looper.getMainLooper()
        } catch (_: RuntimeException) {
            null
        }
        if (main == null || Looper.myLooper() === main) {
            block()
        } else {
            Handler(main).post(block)
        }
    }

    private fun cancelDeathExit() {
        deathExitFuture?.cancel(false)
        deathExitFuture = null
        deathExitRecheck?.cancel(false)
        deathExitRecheck = null
        deathExitPending = false
        deathExitScheduledDelay = 0.0
    }

    private fun freezeInputForDeath() {
        padX = 0.0
        padY = 0.0
        strafe = 0.0
        setMove(0.0, 0.0)
    }

    /**
     * Puts the local body back in the scene as a dead player when the server
     * already removed it (a death while others still live replaces it with a
     * corpse), so the death animation plays on the local model.
     */
    private fun keepLocalBodyForDeath() {
        val world = _state.value.world
        val selfId = world.selfId
        if (selfId.isEmpty()) return
        val player = world.selfPlayer
        if (player != null) {
            val dead = if (!player.isDead || player.animState != RaidAnimState.death) {
                player.copy(flags = (player.flags + RaidFlag.dead).distinct(), animState = RaidAnimState.death)
            } else {
                player
            }
            lastSelfSnapshot = dead
            if (dead !== player) _state.update { it.copy(world = it.world.replace(dead)) }
            return
        }
        val snapshot = lastSelfSnapshot ?: return
        val body = snapshot.copy(
            flags = (snapshot.flags + RaidFlag.dead).distinct(),
            animState = RaidAnimState.death,
        )
        val corpseId = "corpse-$selfId"
        _state.update {
            val entities = it.world.entities.filter { e -> e.id != corpseId } + body
            it.copy(world = it.world.copy(entities = entities))
        }
        lastSelfSnapshot = body
    }

    private fun noteLocalDeathIfNeeded() {
        if (_state.value.mode != RaidPlayMode.live) return
        val player = _state.value.world.selfPlayer ?: return
        if (player.isDead || player.animState == RaidAnimState.death) localPlayerDied = true
    }

    /** Shows the red banner once for this death, unless the raid log already did. */
    private fun showDeathBannerIfNeeded() {
        if (deathBannerShownInRaid) return
        deathBannerShownInRaid = true
        RaidBannerLedger.shared.raidShows("Sorry, you are dead.")
        _state.update { it.copy(deathBannerId = it.deathBannerId + 1) }
    }

    private fun handle(inbound: RaidInbound) {
        when (inbound) {
            is RaidInbound.RaidInit -> {
                val message = inbound.message
                val entities = message.entities.map { it.asEntity() }
                val world = RaidWorld(
                    raidId = message.raidId,
                    roomId = message.roomId,
                    selfId = message.selfId,
                    initiatorId = message.initiatorId,
                    map = RaidMapInfo(message.map.length, message.map.width, message.map.heightCap, message.map.mapId),
                    startX = message.start.x,
                    startZ = message.start.z,
                    roomNorthHeading = RaidWorld.northHeading(message.start.x, message.start.z, entities),
                    tickHz = message.tickHz,
                    walkSpeed = RaidMath.resolvedWalkSpeed(message.walkSpeed),
                    mobWalkSpeed = RaidMath.resolvedMobWalkSpeed(message.mobWalkSpeed),
                    tick = 0,
                    entities = entities,
                )
                steerFacing = world.selfPlayer?.facing ?: 0.0
                world.selfPlayer?.let { player ->
                    lastSelfSnapshot = player
                    if (player.isDead || player.animState == RaidAnimState.death) localPlayerDied = true
                }
                _state.update { it.copy(world = world, status = "Live · room ${message.roomId}") }
                awaitingRaidInit = false
                _state.update { it.copy(connectionStatus = null) }
                if (!attachedLog || logRaidId != message.raidId) {
                    val unboundLines = if (logRaidId == null && attachedLog) _state.value.logLines else emptyList()
                    attachLog(message.raidId)
                    if (unboundLines.isNotEmpty()) {
                        synchronized(this) {
                            val next = (_state.value.logLines + unboundLines).takeLast(MAX_LOG_LINES)
                            _state.update { it.copy(logLines = next) }
                            logStore.save(next, logOwner)
                        }
                    }
                }
                if (logStore.markInitialized(logOwner)) appendLog("Raid started.")
            }
            is RaidInbound.StateTick -> {
                _state.update { it.copy(world = it.world.copy(tick = inbound.message.tick)) }
                mergeTick(inbound.message.entities.map { it.asEntity() }, nowSeconds())
            }
            is RaidInbound.Event -> {
                val event = inbound.message
                // The raid service names the fallen entity; the local player's death
                // holds the raid screen open when the raid ends right after.
                if (event.kind == "death" && _state.value.mode == RaidPlayMode.live &&
                    event.entityId != null && event.entityId == _state.value.world.selfId
                ) {
                    localPlayerDied = true
                }
                handleEvent(event)
            }
            is RaidInbound.Text -> inbound.message.lines.forEach(::appendLog)
            is RaidInbound.RaidEnd -> {
                _state.update { it.copy(ended = true, status = "Raid ended", connectionStatus = null) }
                appendLog("Raid ended (${inbound.message.reason}).")
                awaitingRaidInit = false
                logStore.clear(logOwner)
                noteLocalDeathIfNeeded()
                if (localPlayerDied && _state.value.mode == RaidPlayMode.live) {
                    beginDeathExit()
                } else {
                    stopLive()
                    onDismiss?.invoke()
                }
            }
            is RaidInbound.Pong -> Unit
            is RaidInbound.CombatResult -> {
                inbound.message.hits.mapNotNull { it.sourceId }.distinct().forEach { source ->
                    _state.update { it.copy(world = it.world.noteMelee(source)) }
                }
                inbound.message.hits.forEach { hit ->
                    val source = hit.sourceId
                    val target = hit.targetId
                    if (source != null && target == _state.value.world.selfId) {
                        _state.update { it.copy(world = it.world.flashAttacker(source, nowSeconds())) }
                    }
                }
                inbound.message.message?.let(::appendLog)
            }
            is RaidInbound.SpellResult -> {
                val source = inbound.message.sourceId
                if (source != null) {
                    _state.update { it.copy(world = it.world.noteCast(source)) }
                }
                if (source != null && inbound.message.targetIds.contains(_state.value.world.selfId)) {
                    _state.update { it.copy(world = it.world.flashAttacker(source, nowSeconds())) }
                }
                inbound.message.message?.let(::appendLog)
            }
            is RaidInbound.CommandResult -> {
                inbound.message.text?.let(::appendLog)
            }
        }
    }

    private fun mergeTick(incoming: List<RaidEntity>, now: Double) {
        val previousWorld = _state.value.world
        val previous = previousWorld.entities.associateBy { it.id }
        val previousSelfHp = previousWorld.selfPlayer?.hp
        val ids = incoming.map { it.id }.toSet()
        val next = previousWorld.entities.filter { ids.contains(it.id) }.toMutableList()
        for (entity in incoming) {
            val index = next.indexOfFirst { it.id == entity.id }
            if (index >= 0) {
                val previousEntity = next[index]
                val withSex = if (entity.sex == null && previousEntity.sex != null) entity.copy(sex = previousEntity.sex) else entity
                next[index] = if (withSex.keyword.isNullOrBlank() && !previousEntity.keyword.isNullOrBlank()) {
                    withSex.copy(keyword = previousEntity.keyword)
                } else {
                    withSex
                }
            } else {
                next += entity
            }
        }
        var world = previousWorld.copy(entities = next)
        if (world.targetedId != null && world.entity(world.targetedId!!) == null) {
            world = world.copy(targetedId = null)
        }
        if (_state.value.mode == RaidPlayMode.live) {
            world.selfPlayer?.let { player ->
                if (!player.movementLocked) {
                    world = world.replace(player.copy(facing = steerFacing))
                }
            }
        }
        world = noteLiveAttacks(world, previous, previousSelfHp, now).expireAttackFlashes(now)
        _state.update { it.copy(world = world) }
        if (_state.value.mode == RaidPlayMode.live) {
            val selfId = world.selfId
            val player = world.selfPlayer
            if (player != null) {
                lastSelfSnapshot = player
                if (player.isDead || player.animState == RaidAnimState.death) localPlayerDied = true
            } else if (world.entities.any { it.id == "corpse-$selfId" }) {
                // A dead player who is removed while others live leaves their own corpse behind.
                localPlayerDied = true
            }
            if (deathExitPending) keepLocalBodyForDeath()
        }
    }

    private fun noteLiveAttacks(
        world: RaidWorld,
        previous: Map<String, RaidEntity>,
        previousSelfHp: Double?,
        now: Double,
    ): RaidWorld {
        val player = world.selfPlayer ?: return world
        var next = world
        val hpDropped = (previousSelfHp ?: player.hp ?: 0.0) > (player.hp ?: 0.0) + 1e-9
        for (entity in world.entities) {
            val prior = previous[entity.id]
            val enteredAttack = entity.animState == RaidAnimState.attack && prior?.animState != RaidAnimState.attack
            val enteredCast = entity.animState == RaidAnimState.cast && prior?.animState != RaidAnimState.cast
            if (!enteredAttack && !enteredCast) continue
            if (entity.id == world.selfId) {
                if (enteredAttack) next = next.noteMelee(entity.id)
                if (enteredCast) next = next.noteCast(entity.id)
                continue
            }
            val facingSelf = RaidMath.isFacing(entity.x, entity.z, entity.facing, player.x, player.z)
            val inMelee = RaidMath.circlesInMeleeReach(
                player.x, player.z, player.radius, entity.x, entity.z, entity.radius,
            )
            if (enteredAttack) next = next.noteMelee(entity.id)
            if (enteredCast) next = next.noteCast(entity.id)
            if (facingSelf || inMelee || hpDropped) {
                next = next.flashAttacker(entity.id, now)
            }
        }
        return next
    }

    private fun handleEvent(event: RaidEventMessage) {
        val now = nowSeconds()
        when (event.kind) {
            "combat_result", "spell_result", "combat_hit" -> {
                noteEventAction(event)
                flashAttackerIfHittingSelf(event, now)
                event.message?.let(::appendLog)
            }
            "spell_aoe" -> {
                event.sourceId?.let { src -> _state.update { it.copy(world = it.world.noteCast(src)) } }
                flashAttackerIfHittingSelf(event, now)
                val sourceId = event.sourceId
                val source = sourceId?.let { _state.value.world.entity(it) }
                if (sourceId != null && source != null) {
                    _state.update {
                        it.copy(
                            world = it.world.copy(
                                aoeVisual = RaidAoEVisual(
                                    sourceId, source.x, source.z, event.radius ?: RaidMath.aoeRadius, 1.2,
                                ),
                            ),
                        )
                    }
                }
                // Neo-Nilgiri relays the real AoE spell message verbatim.
            }
            "action_rejected" -> appendLog(event.message ?: event.code ?: "Action rejected.")
            "petrify" -> appendLog("A player turns to stone.")
            "reconnect" -> appendLog("A player reconnects.")
            "death", "boss_down", "loot", "pickup", "use" -> {
                // Neo-Nilgiri relays the real death, loot, pickup, and use messages verbatim.
            }
            else -> event.message?.let(::appendLog)
        }
    }

    /** Counts live swings/casts from events so a one-tick anim_state pulse is not missed. */
    private fun noteEventAction(event: RaidEventMessage) {
        val source = event.sourceId ?: return
        _state.update {
            val w = it.world
            it.copy(world = if (event.kind == "spell_result" || event.spell != null) w.noteCast(source) else w.noteMelee(source))
        }
    }

    private fun flashAttackerIfHittingSelf(event: RaidEventMessage, now: Double) {
        val sourceId = event.sourceId ?: return
        if (sourceId == _state.value.world.selfId) return
        val hitSelf = event.targetId == _state.value.world.selfId ||
            event.playerId == _state.value.world.selfId ||
            event.hitIds?.contains(_state.value.world.selfId) == true
        if (hitSelf) {
            _state.update { it.copy(world = it.world.flashAttacker(sourceId, now)) }
        }
    }

    private fun sendLiveMoveIfNeeded(now: Double = nowSeconds()) {
        val facing = steerFacing
        val moving = hypot(moveX, moveZ) > 0.05
        val wasMoving = hypot(lastSentMove.first, lastSentMove.second) > 0.05
        val moveChanged = abs(moveX - lastSentMove.first) > 0.01 ||
            abs(moveZ - lastSentMove.second) > 0.01 ||
            (moving != wasMoving)
        val facingChanged = lastSentFacing?.let { abs(RaidMath.wrapAngle(facing - it)) > 0.01 } ?: true
        val elapsed = now - lastMoveSentAt
        if (moveChanged || (facingChanged && elapsed >= 0.033) || (moving && elapsed >= 0.20)) {
            val stop = if (moving || !wasMoving) null else localStopPositionProvider?.invoke()
            socket?.sendMove(moveX, moveZ, facing, stop?.first, stop?.second)
            lastSentMove = moveX to moveZ
            lastSentFacing = facing
            lastMoveSentAt = now
        }
    }

    private fun startLoop() {
        loopJob?.cancel()
        lastTickNanos = 0L
        loopJob = scope.launch {
            while (isActive) {
                val nowNanos = System.nanoTime()
                if (lastTickNanos == 0L) {
                    lastTickNanos = nowNanos
                    delay(16)
                    continue
                }
                val dt = minOf(0.1, (nowNanos - lastTickNanos) / 1_000_000_000.0)
                lastTickNanos = nowNanos
                applyControls(dt)
                val sandboxEngine = sandbox
                if (_state.value.mode == RaidPlayMode.sandbox && sandboxEngine != null) {
                    sandboxEngine.tick(dt, nowSeconds())
                    pullSandbox()
                    sandboxEngine.world.selfPlayer?.facing?.let { steerFacing = it }
                } else {
                    _state.value.world.aoeVisual?.let { visual ->
                        val remaining = visual.remaining - dt
                        _state.update {
                            it.copy(world = it.world.copy(aoeVisual = if (remaining > 0) visual.copy(remaining = remaining) else null))
                        }
                    }
                }
                if (_state.value.mode == RaidPlayMode.live) {
                    val now = nowSeconds()
                    val currentWorld = _state.value.world
                    val expired = currentWorld.expireAttackFlashes(now)
                    if (expired !== currentWorld) {
                        _state.update { it.copy(world = expired) }
                    }
                }
                delay(16)
            }
        }
    }

    private fun pullSandbox() {
        val engine = sandbox ?: return
        _state.update { it.copy(world = engine.world, logLines = engine.log.takeLast(MAX_LOG_LINES)) }
    }

    @Synchronized
    private fun appendLog(line: String) {
        val parts = line.replace("\r\n", "\n")
            .replace('\r', '\n')
            .split('\n')
            .filter { it.isNotBlank() }
        if (parts.isEmpty()) return
        noteBanners(parts)
        _state.update {
            val next = (it.logLines + parts).takeLast(MAX_LOG_LINES)
            it.copy(logLines = next)
        }
        if (attachedLog) logStore.save(_state.value.logLines, logOwner)
    }

    /**
     * Nilgiri-Raid #26: flash death / XP / level banners in the raid screen as
     * the lines arrive, and record them so the IM text screen does not flash
     * the same lines again later. Restored backlog lines do not come here.
     */
    private fun noteBanners(parts: List<String>) {
        val awards = ArrayList<String>()
        var deaths = 0
        for (part in parts) {
            if (_state.value.mode == RaidPlayMode.live && RaidDeathExit.isLocalDeathLine(part)) {
                localPlayerDied = true
            }
            for (banner in RaidBannerLedger.shared.raidShows(part)) {
                if (banner == "YOU ARE DEAD!") {
                    if (deathExitPending && deathBannerShownInRaid) continue
                    deathBannerShownInRaid = true
                    deaths++
                } else {
                    awards.add(banner)
                }
            }
        }
        if (deaths == 0 && awards.isEmpty()) return
        _state.update {
            it.copy(
                deathBannerId = it.deathBannerId + deaths,
                progressPulse = if (awards.isEmpty()) {
                    it.progressPulse
                } else {
                    ProgressPulse.appending((it.progressPulse?.id ?: 0) + 1, awards, it.progressPulse)
                },
            )
        }
    }

    @Synchronized
    private fun attachLog(raidId: String?) {
        val id = raidId?.takeIf { it.isNotEmpty() }
        if (attachedLog && logRaidId == id && !_state.value.ended && logStore.isOwner(logOwner)) {
            logStore.save(_state.value.logLines, logOwner)
            return
        }
        val restored = logStore.attach(id, playerName, logOwner)
        logRaidId = id
        attachedLog = true
        _state.update { it.copy(logLines = restored) }
    }

    internal fun receiveSocketStatus(line: String) {
        if (line.startsWith("Connecting to ") || line == "Raid socket open. Authenticating…") {
            if (awaitingRaidInit) _state.update { it.copy(status = line) }
            return
        }
        _state.update { it.copy(status = line) }
        appendLog(line)
    }

    internal fun receiveInboundForTesting(inbound: RaidInbound) {
        handle(inbound)
    }

    private fun nowSeconds(): Double = System.currentTimeMillis() / 1000.0
}

/** Timer for the post-death hold; independent of the main dispatcher. */
private val deathExitScheduler = Executors.newSingleThreadScheduledExecutor { runnable ->
    Thread(runnable, "raid-death-exit").apply { isDaemon = true }
}
