package net.nilgiri.imclient.session

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.nilgiri.imclient.BuildConfig
import net.nilgiri.imclient.data.game.CanonicalNameReader
import net.nilgiri.imclient.data.game.CommunicationCommand
import net.nilgiri.imclient.data.game.HmvPrompt
import net.nilgiri.imclient.data.game.RaidBannerLedger
import net.nilgiri.imclient.data.game.RoomExitListing
import net.nilgiri.imclient.data.game.RoomExitScan
import net.nilgiri.imclient.data.local.CharacterPreferences
import net.nilgiri.imclient.data.local.NetworkMonitor
import net.nilgiri.imclient.data.local.PlaySwitch
import net.nilgiri.imclient.data.local.SessionSecrets
import net.nilgiri.imclient.data.local.SessionStore
import net.nilgiri.imclient.data.model.CreateLogSection
import net.nilgiri.imclient.data.model.CreateStep
import net.nilgiri.imclient.data.model.DEVICE_FULL_MESSAGE
import net.nilgiri.imclient.data.model.DeviceCharacterList
import net.nilgiri.imclient.data.model.DisconnectSeparator
import net.nilgiri.imclient.data.model.JsonFields
import net.nilgiri.imclient.data.model.LineDto
import net.nilgiri.imclient.data.model.LoginResponse
import net.nilgiri.imclient.data.model.OutageKind
import net.nilgiri.imclient.data.model.ServerErrors
import net.nilgiri.imclient.data.model.SinceResponse
import net.nilgiri.imclient.data.model.SseEvent
import net.nilgiri.imclient.data.network.HttpFailure
import net.nilgiri.imclient.data.network.HttpResult
import net.nilgiri.imclient.data.network.ImApiClient
import net.nilgiri.imclient.data.network.ImServer
import net.nilgiri.imclient.data.sync.PrefsSync
import net.nilgiri.imclient.push.PushRegistration
import net.nilgiri.imclient.raid.RaidHandoffPayload
import net.nilgiri.imclient.raid.RaidLaunchRequest
import net.nilgiri.imclient.ui.terminal.Ansi
import net.nilgiri.imclient.ui.terminal.AnsiState
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/**
 * Port of `IMSession.swift`: login, launch resume through `GET /since`,
 * re-login with the stored password when the bearer is refused, park and
 * unpark, the 2-second since poll, the welcome menu, password change, and
 * logout/close.
 *
 * All state lives on the main thread ([Dispatchers.Main.immediate]), the same
 * way `IMSession` is `@MainActor`. The UI reads [state] and calls the public
 * functions, which launch onto [scope].
 */
class ImSessionManager(
    context: Context,
    private val api: ImApiClient = ImApiClient(),
    private val secrets: SessionSecrets = SessionSecrets(context),
    private val store: SessionStore = SessionStore(context),
    private val network: NetworkMonitor = NetworkMonitor(context),
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** Per-character `/prefs` sync (iOS PR #189). The UI reloads on [PrefsSync.applied]. */
    val prefsSync = PrefsSync(context, api, scope)
    private val playSwitches = CharacterPreferences(context)

    private val _state = MutableStateFlow(SessionUiState())
    val state: StateFlow<SessionUiState> = _state.asStateFlow()

    private inline fun ui(transform: SessionUiState.() -> SessionUiState) {
        _state.update(transform)
    }

    private val current: SessionUiState get() = _state.value

    // ---- Session fields (iOS @Published that the UI does not read directly) ----

    private var token: String? = null
        set(value) {
            field = value
            ui { copy(signedIn = value != null) }
            // No bearer: prefs stop syncing (iOS `notePrefsSession` clear).
            if (value == null) {
                prefsSync.detach()
                launchedRaidKeys.clear()
                if (current.pendingRaidLaunch != null) ui { copy(pendingRaidLaunch = null) }
            }
        }
    private var sessionId: String? = null
    private var lastSeq: Long = 0

    private var character: String?
        get() = current.character
        set(value) = ui { copy(character = value) }

    private var name: String
        get() = current.name
        set(value) = ui { copy(name = value) }

    private var password: String
        get() = current.password
        set(value) = ui { copy(password = value) }

    private var status: String
        get() = current.status
        set(value) = ui { copy(status = value) }

    private var atMenu: Boolean
        get() = current.atMenu
        set(value) = ui { copy(atMenu = value) }

    private var lines: List<LineDto>
        get() = current.lines
        set(value) = ui { copy(lines = value) }

    /** Name whose stored password is in the form, so editing the name drops it. */
    private var passwordOwner: String? = null

    // ---- Control flags (IMSession private vars) ----

    private var outageLatched = false
    private var suppressOutageDismiss = false
    private var outageFollowUp: OutageFollowUp = OutageFollowUp.Login
    private var menuExit = false

    /** Set once the second delete password went out, until the outcome is known. */
    private var deletingCharacter: String? = null
    private var completingDeletion = false
    private var didRestore = false
    private var didAutoLogin = false

    /** `(raid_id, join_token)` pairs already launched, so replayed lines stay quiet. */
    private val launchedRaidKeys = HashSet<String>()

    /** One detached re-login at a time; a poll tick during it does not post another. */
    private var reconnectInFlight = false

    /** After a failed re-login the poll waits until this wall-clock instant (ms). */
    private var reconnectNotBeforeMs = 0L
    private var reconnectAttempt = 0

    /**
     * Bumped whenever the on-screen character changes (install, unlink,
     * forget), so a login started for someone else cannot paint over them.
     */
    private var screenGeneration = 0

    private val isDetached: Boolean
        get() = current.detached
    private var desiredParked = false
    private var parkApplying = false
    private var lastParkOK = true
    private var pendingUnpark = false
    private val parkWaiters = mutableListOf<CompletableDeferred<Unit>>()

    /**
     * Bumped in [stopLive]. A since or stream that started earlier belongs to
     * the character who was on screen then. Applying it after a switch writes
     * that character's prompt onto the new one (iOS PR #182).
     */
    private var liveEpoch = 0

    // ---- Header vitals, death, awards, exits (iOS IMSession) ----

    private var vitals: HmvPrompt.Vitals?
        get() = current.vitals
        set(value) = ui { copy(vitals = value) }

    /** Prompt parsed from the batch being applied. Committed once per batch. */
    private var pendingVitals: HmvPrompt.Vitals? = null

    /**
     * Seq of the line that last changed the header. Catch-up can hand the
     * death lines over again after `<2h 100m 94v>` already arrived; an older
     * seq must not put those counts, or DEAD, back. Seqs belong to one
     * session, so another character's seq never stays here.
     */
    private var headerSeq = 0L

    /** When the death overlay last started (elapsed ms), so one death does not flash twice. */
    private var deathBannerAtMs: Long? = null

    /** This live batch had a death sentence or a dead prompt. Cleared on commit. */
    private var liveDeathInBatch = false

    /** Login, resume, or creation is applying its backlog. Depth covers an overlapping poll. */
    private var reentryDepth = 0
    private var reentrySawLiveDeath = false

    /** Bumps when a live line adopts DEAD. */
    private var liveDeathEpoch = 0

    /** [liveDeathEpoch] when the welcome menu was entered. */
    private var menuDeathEpoch = 0

    /** False until the first login or since body in this process is applied. */
    private var didApplyEntryBacklog = false

    /** `+87 XP!` / `LEVEL!` from this live batch. Cleared on commit. */
    private val liveProgress = mutableListOf<String>()
    private var progressSerial = 0

    /** Long-exit lines seen so far. A block can span server lines. */
    private var exitScan = RoomExitScan()

    // ---- Roster (iOS `held`) ----

    /**
     * One logged-in character that is not necessarily on screen. The live
     * fields of this manager mirror whoever is on screen; switching copies
     * them in and out. Seqs, vitals, and the header seq gate belong to that
     * character's own session.
     */
    private data class HeldCharacter(
        val name: String,
        val password: String,
        val token: String,
        val sessionId: String,
        val lines: List<LineDto>,
        val lastSeq: Long,
        val vitals: HmvPrompt.Vitals?,
        val headerSeq: Long,
        val atMenu: Boolean,
        val parked: Boolean,
        val roomExits: RoomExitListing?,
        val exitScan: RoomExitScan,
        val commandHistory: List<String>,
        val didApplyEntryBacklog: Boolean,
        val menuExit: Boolean,
        val liveDeathEpoch: Int,
        val menuDeathEpoch: Int,
        /** Scrollback kept, MUD not attached. The command bar stays down. */
        val detached: Boolean = false,
        val detachReason: String? = null,
        /** SGR walk for [lines], including prompt-only lines that were not stored. */
        val colourCarry: AnsiState = AnsiState.Initial,
        val lineColourStarts: Map<String, AnsiState> = emptyMap(),
    )

    /** SGR after the last raw line walked, including lines that were not shown. */
    private var colourCarry: AnsiState = AnsiState.Initial

    /** Working copy of [SessionUiState.colourStarts]; published with the lines. */
    private val colourStarts = HashMap<String, AnsiState>()
    private var colourStartsDirty = false

    /** Keyed by lowercased name. */
    private val held = HashMap<String, HeldCharacter>()

    /** Reads `You login|reconnect <Name> into the game.` for the name bar spelling. */
    private val canonicalReader = CanonicalNameReader { learnDisplayName(it) }
    private var pollJob: Job? = null
    private var streamJob: Job? = null
    /**
     * iOS PR #216: true while the SSE body is open. The since poll then runs
     * on the 30 s heartbeat instead of every 2 s; it still clears the push
     * badge and notices a closed session. Each flip bumps the generation,
     * which wakes the poll for one catch-up.
     */
    private var streamAttached = false
    private val streamGeneration = MutableStateFlow(0)

    /**
     * Process is in the foreground. Driven by [onForeground] / [onBackground]
     * from the process lifecycle observer. Starts true, like an iOS launch.
     */
    var inForeground: Boolean = true
        private set

    // ---- Character creation (not published) ----

    /** Open creation. Also stored as `createCID` so the next launch can drop a draft. */
    private var createCid: String? = null

    /** The password just submitted. Stored only after the login body arrives. */
    private var createPassword: String? = null

    /** Bumped on cancel and on an ended creation so a late response is ignored. */
    private var createGeneration = 0

    /** Info lines of the last step copied into the log. An error re-send is not copied again. */
    private var createLogBlock: List<String>? = null

    private enum class CreatePhase { Start, Answer }

    /** What Retry repeats. Creation retries the form, the last answer, or the abort DELETE. */
    private sealed interface OutageFollowUp {
        data object Login : OutageFollowUp
        data object Create : OutageFollowUp
        data class Answer(val value: String) : OutageFollowUp
        data class Delete(val cid: String) : OutageFollowUp
    }

    private sealed interface ResumeOutcome {
        data object Ready : ResumeOutcome
        data object Rejected : ResumeOutcome
        data object Closed : ResumeOutcome
        data object Offline : ResumeOutcome
        data class Outage(val kind: OutageKind) : ResumeOutcome

        /** Since applied a restored session that is not attached yet (`closed` + `resumed`). */
        data object Detached : ResumeOutcome

        /** The on-screen session changed while the request was in flight. */
        data object Superseded : ResumeOutcome
    }

    private enum class MenuWhenAbsent { Menu, Playing, Keep }

    init {
        val storedName = store.name
        val storedCharacter = store.character.orEmpty()
        // A pre-roster install held one character. Adopt it as the roster.
        val migrationName = storedCharacter.ifEmpty { storedName }
        if (store.rosterNames == null && migrationName.isNotEmpty() &&
            secrets.token(migrationName) != null && secrets.sessionId(migrationName) != null
        ) {
            store.rosterNames = listOf(migrationName)
            store.activeCharacter = migrationName
        }
        loadRoster()
        val activeName = resolvedActiveName(fallback = storedCharacter.ifEmpty { storedName })
        when {
            activeName.isNotEmpty() -> ui { copy(name = activeName, savedName = activeName, character = activeName) }
            storedName.isNotEmpty() -> ui { copy(name = storedName, savedName = storedName) }
        }
        val owner = character ?: storedName.ifEmpty { null }
        if (owner != null) {
            secrets.password(owner)?.let {
                password = it
                passwordOwner = owner
            }
        }
        val who = character
        if (!who.isNullOrEmpty()) {
            token = secrets.token(who)
            sessionId = secrets.sessionId(who)
            lastSeq = store.lastSeq(who)
            restoreVitals()
        }
        if (token == null || sessionId == null) {
            token = null
            sessionId = null
        }
        ui { copy(savedTokenAvailable = token != null && sessionId != null) }
    }

    // =====================================================================
    // Public API (called from the UI)
    // =====================================================================

    fun updateName(value: String) {
        if (value == name) return
        name = value
        val owner = passwordOwner
        if (owner != null && token == null && !value.trim().equals(owner.trim(), ignoreCase = true)) {
            password = ""
            passwordOwner = null
        }
    }

    fun updatePassword(value: String) {
        password = value
        passwordOwner = null
    }

    /** Launch restore. Runs once per process. */
    fun restoreOnLaunch() {
        if (didRestore) return
        didRestore = true
        restoreJob = scope.launch { restoreOnLaunchInternal() }
    }

    /** The launch restore, so a notification tap at cold start waits for it. */
    private var restoreJob: Job? = null

    fun login() {
        if (current.busy) return
        scope.launch { loginInternal() }
    }

    /** OK on the version notice. The session is already open; this does not log out. */
    fun acknowledgeUpdateMessage() = ui { copy(updateMessage = null) }

    /** One notice per successful login or creation. Blank or missing hides it. */
    private fun noteUpdateMessage(message: String?) {
        val trimmed = message?.trim().orEmpty()
        ui { copy(updateMessage = trimmed.ifEmpty { null }) }
    }

    /** OK on the outage alert. The token and session id stay so a later retry can resume. */
    fun acknowledgeOutage() {
        if (suppressOutageDismiss) {
            suppressOutageDismiss = false
            return
        }
        ui { copy(outage = null) }
    }

    /** Retry repeats the request that failed. */
    fun retryOutage() {
        scope.launch {
            suppressOutageDismiss = true
            val followUp = outageFollowUp
            ui { copy(outage = null) }
            outageLatched = false
            runFollowUp(followUp)
            if (current.outage == null) suppressOutageDismiss = false
        }
    }

    /**
     * Posts a line from the command bar. A line with `;` is split the TinTin++
     * way (`n;;  ;n ;` is `n` then `n`), each piece posted in order. A line of
     * only separators posts nothing. The welcome menu ignores typed lines.
     */
    fun submitCommand(typed: String, recordHistory: Boolean = true) {
        val text = typed.trim()
        if (text.isEmpty() || atMenu) return
        if (recordHistory) rememberCommand(text)
        val pieces = commandPieces(text)
        if (pieces.isEmpty()) return
        scope.launch {
            for (piece in pieces) {
                if (atMenu) return@launch
                sendLine(piece)
            }
        }
    }

    /**
     * Say button (iOS `sendSay`): posts the field as `say <text>`, or as
     * typed when it already starts with `say`. Sent whole, never split on
     * `;`, and the grey last command stays as it was. It goes into the
     * ↑/↓ recall like any typed line. [onResult] gets false when the post
     * failed (the status line then says why), so the bar can put the
     * draft back.
     */
    fun submitSay(typed: String, onResult: (Boolean) -> Unit) {
        val text = typed.trim()
        if (text.isEmpty() || atMenu) return
        val outgoing = sayLine(text)
        rememberCommand(outgoing)
        scope.launch { onResult(sendLine(outgoing)) }
    }

    /**
     * One command posted whole: compass directions and hot buttons. No `;`
     * splitting, and the command history and grey last command stay as they were.
     */
    fun sendDirect(command: String) {
        scope.launch { sendLine(command) }
    }

    /**
     * Remembers a typed line as this character's grey last command, unless
     * it is speech or a channel (iOS PR #181). The whole line is stored once,
     * `;` and all. Another character's line is left as it was.
     */
    fun rememberLastCommand(text: String) {
        if (CommunicationCommand.isOutgoing(text)) return
        val key = character?.let { characterKey(it) }.orEmpty()
        if (key.isEmpty()) return
        ui { copy(lastCommands = lastCommands + (key to text)) }
    }

    /** Welcome-menu choice. `1` enters the game. `0` quits and unlinks. */
    fun chooseMenu(choice: String) {
        scope.launch { chooseMenuInternal(choice) }
    }

    /**
     * `POST /password` with `{current, new}` while the menu is up.
     * [onResult] gets null when the password was stored, else a message to show.
     */
    fun changePassword(current: String, new: String, onResult: (String?) -> Unit) {
        scope.launch { onResult(changePasswordInternal(current, new)) }
    }

    /**
     * Welcome-menu self-delete (Neo-Nilgiri PR #201): chooses `3`, then
     * answers the game's two password prompts with [password] and
     * [confirmPassword]. [onResult] gets null once the character is deleted
     * (it is then unlinked from this device and [SessionUiState.notice]
     * confirms it), else the game's message to show; the character then
     * stays linked on the menu. The passwords are posted as answers only:
     * they never enter the command history or the grey last command.
     */
    fun deleteCharacter(password: String, confirmPassword: String, onResult: (String?) -> Unit) {
        scope.launch { onResult(deleteCharacterInternal(password, confirmPassword)) }
    }

    /**
     * Reconnect button on the detached banner (iOS PR #224, IM-Client #222).
     * Stops polling and opens the login screen so any character can be
     * chosen. The stored bearer stays, and the scrollback stays in memory for
     * the next login. This does not enter the game.
     */
    fun reconnect() {
        val keepName = (character ?: name).trim()
        val keepPassword = resolvedPassword(keepName)
        stopLive()
        screenGeneration += 1
        reconnectInFlight = false
        ui { copy(reconnecting = false) }
        if (keepName.isNotEmpty()) {
            name = keepName
            ui { copy(savedName = keepName) }
        }
        if (keepPassword.isNotEmpty()) {
            password = keepPassword
            passwordOwner = keepName
        }
        // Write the bearer before clearing the in-memory copy. A later Log in
        // can resume this scrollback. Other characters' tokens are not dropped.
        persistAccount()
        token = null
        sessionId = null
        menuExit = false
        ui {
            copy(
                choosingCharacter = false,
                characterPickerPresented = false,
                characterPickerLocked = false,
                addingCharacter = false,
                atMenu = false,
                menuBusy = false,
            )
        }
        clearDetached()
        val saved = keepName.isNotEmpty() &&
            secrets.token(keepName) != null &&
            secrets.sessionId(keepName) != null
        ui { copy(savedTokenAvailable = saved) }
        notePrefsSession()
        status = "Log in to reconnect."
    }

    /** Hides [SessionUiState.notice]. */
    fun dismissNotice() {
        ui { copy(notice = null) }
    }

    /**
     * `closeMud = true` sends `POST /close` and unlinks this character.
     * `false` parks and returns to the login screen, keeping the stored bearer
     * so "Resume parked session" reattaches.
     */
    fun logout(closeMud: Boolean) {
        scope.launch { logoutInternal(closeMud) }
    }

    /**
     * The app left the screen (ProcessLifecycleOwner ON_STOP). Parks the
     * session so the server can notify; on the welcome menu this unlinks.
     * Character creation stays open and its snapshot is saved (iOS PR #227,
     * Android #17) so returning resumes the same step. Port of
     * `sceneWentBackground` and RootView.
     */
    fun onBackground() {
        if (!inForeground) return
        inForeground = false
        noteCreationBackgrounded()
        scope.launch { sceneWentBackground() }
    }

    /**
     * The app is back on screen (ON_START): unpark, catch up through
     * `/since`, reopen the stream, and zero the server badge. The first
     * ON_START of a launch is skipped; [restoreOnLaunch] handles that one.
     */
    fun onForeground() {
        if (inForeground) return
        inForeground = true
        noteCreationForegrounded()
        scope.launch {
            sceneBecameActive()
            resetServerBadge()
        }
    }

    // =====================================================================
    // Login and resume
    // =====================================================================

    private suspend fun restoreOnLaunchInternal() {
        if (restorePersistedCreation()) {
            // Init may have loaded a parked character's bearer. Leave that
            // stored pair in place, but keep it off screen so the wizard is
            // what the root screen shows (iOS PR #227, Android #17).
            token = null
            sessionId = null
            return
        }
        discardOrphanedCreation()
        if (token == null || sessionId == null) return
        ui { copy(busy = true) }
        status = "Resuming parked session…"
        try {
            outageLatched = false
            when (val outcome = resumeDirect()) {
                ResumeOutcome.Ready -> Unit
                ResumeOutcome.Offline -> {
                    pendingUnpark = true
                    status = "Could not reach the IM server. The parked session is still saved."
                    startLive()
                }
                is ResumeOutcome.Outage -> holdSessionThroughOutage(outcome.kind)
                ResumeOutcome.Closed -> handleClosedSession()
                // The since already put up the divider and the latest scrollback.
                // Stay there. Reconnect opens the login screen; it does not enter the game.
                ResumeOutcome.Detached -> stopLive()
                ResumeOutcome.Rejected -> handleRejectedSession(thenLogin = true)
                ResumeOutcome.Superseded -> Unit
            }
        } finally {
            ui { copy(busy = false) }
        }
    }

    private suspend fun loginInternal() {
        menuExit = false
        ui { copy(busy = true, characterMissing = false) }
        try {
            outageLatched = false
            outageFollowUp = OutageFollowUp.Login
            if (current.offersResume) {
                hydrateSavedSession()
                when (val outcome = resumeDirect()) {
                    ResumeOutcome.Ready -> return
                    ResumeOutcome.Offline -> {
                        pendingUnpark = true
                        status = "Could not reach the IM server. The parked session is still saved."
                        startLive()
                        return
                    }
                    is ResumeOutcome.Outage -> {
                        holdSessionThroughOutage(outcome.kind)
                        return
                    }
                    ResumeOutcome.Closed -> {
                        handleClosedSession()
                        return
                    }
                    ResumeOutcome.Detached -> {
                        autoPasswordLogin(bypassBackoff = true)
                        return
                    }
                    ResumeOutcome.Rejected -> if (handleRejectedSession(thenLogin = false)) return
                    ResumeOutcome.Superseded -> return
                }
            }
            passwordLogin()
        } finally {
            ui { copy(busy = false) }
        }
    }

    private suspend fun runFollowUp(followUp: OutageFollowUp) {
        when (followUp) {
            OutageFollowUp.Login -> loginInternal()
            OutageFollowUp.Create -> startCreationInternal()
            is OutageFollowUp.Answer -> answerCreationInternal(followUp.value)
            is OutageFollowUp.Delete -> performDeleteCreation(followUp.cid)
        }
    }

    /**
     * The game refused the name as deleted. Show its sentence, do not offer
     * to create it (the name is blocked there too), and forget the stored
     * password so no resume or auto-login tries it again.
     */
    private suspend fun retiredNameLogin() {
        val who = name
        ui { copy(characterMissing = false) }
        if (!current.addingCharacter && !character.isNullOrEmpty() && character.equals(who, ignoreCase = true)) {
            // The character on screen was deleted elsewhere: unlink it like a deletion here.
            retireActiveCharacter(CharacterDeletion.RETIRED_NAME)
        } else if (!current.addingCharacter) {
            atMenu = false
            ui { copy(menuBusy = false) }
            stopLive()
            token = null
            clearDetached()
        }
        if (who.isNotEmpty()) forgetDeletedCharacter(who)
        status = CharacterDeletion.RETIRED_NAME
    }

    private suspend fun passwordLogin() {
        ui { copy(characterMissing = false) }
        if (name.isEmpty()) return
        if (password.isEmpty()) {
            if (!current.addingCharacter) token = null
            status = if (isDetached) {
                "Enter the password to reconnect."
            } else {
                "Enter the password to reattach the parked character."
            }
            if (isDetached) clearDetached()
            return
        }
        // Block the catch-up poller from firing another login while this one is in flight.
        didAutoLogin = true
        val sameCharacter = nameMatchesHeld()
        val includeSince = sameCharacter && lines.isNotEmpty() && lastSeq > 0
        val body = buildJsonObject {
            put("name", name)
            put("password", password)
            put("color", true)
            put("multi", true)
            put("active", true)
            // iOS PR #220: the server may answer with an updateMessage.
            put("appVersion", BuildConfig.VERSION_NAME)
            // Always name the platform, even before an FCM token exists, so the
            // MUD connection and the version check read Android (Neo-Nilgiri
            // PR #330). Login only accepts "apns" or "fcm" here.
            put("platform", PushRegistration.PLATFORM)
            // FCM token already known: bind it at login (imserver PR #204).
            PushRegistration.currentToken()?.let { device -> put("deviceToken", device) }
            if (includeSince) put("since", lastSeq)
        }
        beginReentry()
        val screen = screenGeneration
        val result = try {
            api.login(body)
        } catch (e: IOException) {
            cancelReentry()
            // Someone else is on screen now. This answer is not theirs.
            if (screen != screenGeneration) return
            val kind = transportOutage(e)
            if (kind != null) {
                didAutoLogin = false
                if (isDetached) markDetached(kind.message)
                reportOutage(kind)
                return
            }
            if (isDetached && !current.addingCharacter) {
                markDetached(failureMessage(e))
                return
            }
            status = failureMessage(e)
            return
        }
        if (screen != screenGeneration) {
            cancelReentry()
            return
        }
        // Wizlock is a closed gate, not the MUD-down alert (imserver PR #203).
        // Keep the scrollback and the bearer so Reconnect can try again later.
        if (result.status == 403) {
            val wizlock = ServerErrors.wizlockMessage(api.json, result.body)
            if (wizlock != null) {
                didAutoLogin = false
                cancelReentry()
                if (!current.addingCharacter && token != null) {
                    markDetached(wizlock)
                    return
                }
                status = wizlock
                return
            }
        }
        OutageKind.http(api.json, result.status, result.body)?.let { kind ->
            // Leave the stored pair in place. Retry resumes it.
            didAutoLogin = false
            if (isDetached) markDetached(kind.message)
            reportOutage(kind)
            cancelReentry()
            return
        }
        if (result.status == 409 && ServerErrors.isDeviceLimit(api.json, result.body)) {
            // No session was created. Do not /close, and do not drop whoever is on screen.
            status = DEVICE_FULL_MESSAGE
            cancelReentry()
            if (isDetached && !current.addingCharacter) markDetached(DEVICE_FULL_MESSAGE)
            return
        }
        if (result.status != 200) cancelReentry()
        if (result.status == 401) {
            // Wrong password leaves the parked session alone. Do not close it.
            val message = ServerErrors.errorField(api.json, result.body) ?: "Login failed (401)"
            if (CharacterDeletion.isRetiredName(message)) {
                retiredNameLogin()
                return
            }
            status = message
            ui { copy(characterMissing = ServerErrors.indicatesMissingCharacter(message)) }
            // Another character's login failed. The one on screen stays connected.
            if (current.addingCharacter) return
            atMenu = false
            ui { copy(menuBusy = false) }
            stopLive()
            token = null
            clearDetached()
            return
        }
        if (result.status != 200) {
            val message = ServerErrors.errorField(api.json, result.body) ?: "Login failed (${result.status})"
            if (CharacterDeletion.isRetiredName(message)) {
                retiredNameLogin()
                return
            }
            status = message
            ui {
                copy(
                    characterMissing = ServerErrors.indicatesMissingCharacter(message) || result.status == 404,
                )
            }
            if (current.addingCharacter) return
            // A dead restore stays on its scrollback for anything except a
            // missing session. A boot failure must not dump the reader to Unlink.
            if (isDetached && result.status != 404) {
                markDetached(loginFailureBanner(result.body, message))
                return
            }
            ui { copy(menuBusy = false) }
            atMenu = false
            token = null
            clearDetached()
            return
        }
        val login = LoginResponse.parse(api.json, result.body)
        if (login == null) {
            cancelReentry()
            status = "Login failed."
            return
        }
        val previous = character
        val switching = previous != null && !previous.equals(login.character, ignoreCase = true)
        if (switching) {
            snapshotActive()
            stopLive()
        }
        noteDeviceCounts(login.deviceBound, login.deviceCount, login.deviceLimit)
        ui {
            copy(
                addingCharacter = false,
                choosingCharacter = false,
                characterPickerPresented = false,
                characterPickerLocked = false,
            )
        }
        adoptCharacter(login.character)
        token = login.token
        sessionId = login.sessionId
        ui { copy(parked = login.parked ?: false, savedName = name) }
        val serverDisconnectedAt = if (login.resumed == false) null else login.disconnectedAt
        val wasDetached = isDetached
        if (login.resumed == false) {
            store.clearDisconnectMarker(character)
            store.clearShownDisconnect(character)
            cancelResumeReveal()
        }
        if (!switching && login.resumed == true && includeSince) {
            append(login.lines.orEmpty(), serverDisconnectedAt, adoptDeath = false, animatedScroll = true)
        } else {
            replaceTranscript(
                login.lines.orEmpty(),
                serverDisconnectedAt,
                trustCursor = !switching && login.resumed != false && nameMatchesHeld(),
                animatedScroll = true,
            )
            if (includeSince && lines.isEmpty()) {
                lastSeq = 0
                persistCursor()
            }
        }
        // `resumed` only means the saved buffer was reused (imserver PR #203).
        // Explicit menu and state win. When both are absent, the lines this
        // login returned decide; a detached reconnect with nothing to read
        // lands on the welcome menu, which is where a combined restart is.
        applyArrivedMenu(
            login.menu,
            login.state,
            menuFallback(login.lines.orEmpty(), wasDetached, login.resumed),
        )
        clearDetached()
        // Before the next suspension, so a replayed DEAD is gone before the bar paints.
        endReentry()
        persistAccount()
        if (switching) resetServerBadge()
        noteUpdateMessage(login.updateMessage)
        settleAfterResume(arrivalAnnouncement(login.character, login.resumed))
        flushPushRegistration()
    }

    /**
     * The bearer never expires. Prefer GET since, then unpark, before logging in again.
     * A detached restore has already placed the divider; the caller logs in next.
     */
    private suspend fun resumeDirect(): ResumeOutcome {
        beginReentry()
        val outcome = fetchSince(adoptDeath = false)
        when (outcome) {
            // The since body is history. DEAD in it is not a new death.
            ResumeOutcome.Ready, ResumeOutcome.Detached, ResumeOutcome.Closed -> endReentry()
            ResumeOutcome.Superseded -> {
                cancelReentry()
                return ResumeOutcome.Superseded
            }
            else -> cancelReentry()
        }
        if (outcome != ResumeOutcome.Ready) return outcome
        // Linkdead resume is already in the game. A session left on the menu
        // shows the panel and does not send 1.
        val who = character
        val announcement = when {
            atMenu && !who.isNullOrEmpty() -> "At the menu as $who."
            who != null -> "Resumed $who."
            else -> "Resumed parked session."
        }
        settleAfterResume(announcement)
        return ResumeOutcome.Ready
    }

    /**
     * `adoptDeath` is false for the login and launch backlog. The steady
     * poll keeps the default, so a death that arrives while playing still
     * updates the header when the stream is down.
     */
    private suspend fun fetchSince(adoptDeath: Boolean = true, animatedScroll: Boolean = true): ResumeOutcome {
        val bearer = token
        val owner = sessionId
        if (bearer == null || owner.isNullOrEmpty()) return ResumeOutcome.Rejected
        val epoch = liveEpoch
        val seq = if (lines.isEmpty()) 0L else lastSeq
        val result = try {
            api.since(owner, bearer, seq)
        } catch (e: IOException) {
            if (liveEpoch != epoch || sessionId != owner) return ResumeOutcome.Superseded
            transportOutage(e)?.let { return ResumeOutcome.Outage(it) }
            return ResumeOutcome.Offline
        }
        // A switch stops the old poll. Its body is the previous character's.
        if (liveEpoch != epoch || sessionId != owner) return ResumeOutcome.Superseded
        // Menu unlink clears the token. A late since must not log in again.
        if (token == null) return ResumeOutcome.Offline
        return when (result.status) {
            200 -> {
                val since = SinceResponse.parse(api.json, result.body) ?: return ResumeOutcome.Offline
                // Apply lines and disconnectedAt before looking at closed: a
                // restored session's first since is closed + resumed, and that
                // response is what places the divider.
                if (lines.isEmpty()) {
                    replaceTranscript(since.lines, since.disconnectedAt, animatedScroll = animatedScroll)
                } else {
                    append(since.lines, since.disconnectedAt, adoptDeath, animatedScroll)
                }
                applyArrivedMenu(since.menu, since.state, MenuWhenAbsent.Keep)
                // A restored session is closed and resumed with the MUD gone.
                // `connected:false` says the same (imserver PR #203), with or
                // without `resumed`. The lines above stay on screen.
                val dead = since.connected == false ||
                    (since.closed && since.resumed == true) ||
                    isDeadState(since.state)
                when {
                    dead -> {
                        markDetached(null)
                        ResumeOutcome.Detached
                    }
                    since.closed -> {
                        clearDetached()
                        ResumeOutcome.Closed
                    }
                    else -> {
                        clearDetached()
                        ResumeOutcome.Ready
                    }
                }
            }
            403 -> {
                val wizlock = ServerErrors.wizlockMessage(api.json, result.body)
                if (wizlock != null) {
                    markDetached(wizlock)
                    ResumeOutcome.Detached
                } else {
                    ResumeOutcome.Rejected
                }
            }
            // Gone: the MUD session ended. Keep the scrollback and log in again.
            410 -> {
                markDetached(null)
                ResumeOutcome.Detached
            }
            401, 404 -> ResumeOutcome.Rejected
            else -> OutageKind.http(api.json, result.status, result.body)
                ?.let { ResumeOutcome.Outage(it) }
                ?: ResumeOutcome.Offline
        }
    }

    /** The steady 2-second poll and the foreground catch-up. */
    private suspend fun catchUp() {
        if (token == null || sessionId == null) return
        val epoch = liveEpoch
        val owner = sessionId
        // Launch resume can fail before any line is applied. The next poll
        // is still that backlog: a death in it must not stick on the bar.
        val staleBacklog = !didApplyEntryBacklog
        if (staleBacklog) beginReentry()
        val outcome = fetchSince(adoptDeath = !staleBacklog)
        if (epoch != liveEpoch || sessionId != owner) {
            if (staleBacklog) cancelReentry()
            return
        }
        if (staleBacklog) {
            when (outcome) {
                ResumeOutcome.Ready, ResumeOutcome.Detached, ResumeOutcome.Closed -> endReentry()
                else -> cancelReentry()
            }
        }
        when (outcome) {
            ResumeOutcome.Ready -> {
                didAutoLogin = false
                outageLatched = false
                ui { copy(outage = null) }
                if (pendingUnpark && inForeground && !desiredParked) {
                    setParked(false)
                    if (lastParkOK && !desiredParked) pendingUnpark = false
                }
            }
            ResumeOutcome.Offline -> Unit
            is ResumeOutcome.Outage -> {
                // The repeating poll must not raise the dialog again.
                if (!outageLatched) reportOutage(outcome.kind)
            }
            // These replace the session. stopLive() cancels the poll that is
            // running this, so the follow-up runs in its own coroutine.
            ResumeOutcome.Closed -> {
                stopLive()
                scope.launch { handleClosedSession() }
            }
            ResumeOutcome.Detached -> {
                // Scrollback stays. Stop the poll so a downed game is not retried
                // in the background. Reconnect opens the login screen.
                stopLive()
            }
            ResumeOutcome.Rejected -> {
                stopLive()
                scope.launch { handleRejectedSession(thenLogin = true) }
            }
            ResumeOutcome.Superseded -> Unit
        }
    }

    /** Shows the outage alert once for this attempt and does not drop the bearer. */
    private fun holdSessionThroughOutage(kind: OutageKind) {
        reportOutage(kind)
        pendingUnpark = true
        startLive()
    }

    private fun reportOutage(kind: OutageKind, retry: OutageFollowUp = OutageFollowUp.Login) {
        outageLatched = true
        status = kind.message
        if (current.outage != null) return
        outageFollowUp = retry
        ui { copy(outage = kind) }
    }

    /**
     * Login reattach and a successful token resume both clear park. In the
     * background that has to be put back; in front, go live.
     */
    private suspend fun settleAfterResume(announcement: String) {
        outageLatched = false
        ui { copy(outage = null) }
        persistAccount()
        notePrefsSession(refresh = true)
        claimActive()
        val foreground = inForeground
        pendingUnpark = !foreground
        setParked(!foreground)
        if (desiredParked) return
        if (lastParkOK) {
            status = announcement
            pendingUnpark = false
        } else {
            pendingUnpark = true
        }
        startLive()
    }

    /**
     * Entering a detached session after the player taps Log in. Launch,
     * return to the app, the poll and the stream do not call this.
     */
    private suspend fun autoPasswordLogin(bypassBackoff: Boolean = false) {
        // A detached session keeps its bearer; this is the one explicit re-login.
        if (isDetached) {
            reconnectDetached(bypassBackoff)
            return
        }
        if (didAutoLogin) {
            token = null
            showRemainingOrLogin("Could not reattach the parked session.")
            return
        }
        passwordLogin()
        if (token == null && current.rosterNames.isNotEmpty()) showRemainingOrLogin(status)
    }

    /** Keeps the last park request aligned with the latest foreground or background. */
    private suspend fun setParked(value: Boolean) {
        desiredParked = value
        if (parkApplying) {
            val waiter = CompletableDeferred<Unit>()
            parkWaiters.add(waiter)
            waiter.await()
            return
        }
        parkApplying = true
        try {
            while (token != null && sessionId != null) {
                val target = desiredParked
                lastParkOK = park(target)
                if (desiredParked == target) break
            }
        } finally {
            parkApplying = false
            val waiters = parkWaiters.toList()
            parkWaiters.clear()
            waiters.forEach { it.complete(Unit) }
        }
    }

    private suspend fun park(value: Boolean): Boolean {
        // Post to the session this was asked for, even if a switch lands first.
        val screen = screenGeneration
        val owner = sessionId
        val bearer = token
        val closingMenu = value && atMenu
        ui { copy(parked = value) }
        if (value && !closingMenu) noteDisconnect()
        // A menu park is about to drop the session. Leave the stored token
        // unset so a kill during the request cannot resume it.
        if (token != null && sessionId != null && !closingMenu) persistAccount()
        return try {
            if (owner == null || bearer == null) return false
            val data = api.sessionPost(owner, bearer, ImServer.Paths.PARK, buildJsonObject { put("parked", value) })
            // A switch, unlink, or quit during this request owns the screen now (Android #14).
            if (screen != screenGeneration || sessionId != owner || token == null) return true
            // Parking on the menu sends choice 0 and answers {"closed":true}.
            if (responseClosed(data)) {
                finishMenuUnlink()
                return true
            }
            if (closingMenu) menuExit = false
            noteMenuFlag(data)
            status = if (value) {
                "Parked. Tells, death, combat start, idle, and link loss can notify."
            } else {
                LIVE_STATUS
            }
            true
        } catch (e: Exception) {
            if (e !is IOException && e !is HttpFailure) throw e
            if (screen != screenGeneration || sessionId != owner) return true
            if (token == null) return true
            if (closingMenu) menuExit = false
            if (e is HttpFailure && noteNotConnected(e)) {
                // Unpark on a dead MUD only fails. Keep the scrollback and the
                // banner; Reconnect opens the login screen.
                stopLive()
                return false
            }
            status = failureMessage(e)
            false
        }
    }

    // =====================================================================
    // Prefs sync and push (iOS PR #189, imserver PR #204)
    // =====================================================================

    /**
     * Publishes the on-screen character's session to [prefsSync], iOS
     * `notePrefsSession`. Called where character, session id and bearer
     * agree (resume, login, create, switch). A missing piece detaches.
     */
    private fun notePrefsSession(refresh: Boolean = false) {
        val who = character?.trim().orEmpty()
        val id = sessionId
        val bearer = token
        if (who.isEmpty() || id.isNullOrEmpty() || bearer.isNullOrEmpty()) {
            prefsSync.detach()
            return
        }
        if (refresh) prefsSync.attach(who, id, bearer)
    }

    /** A new or refreshed FCM token. Binds every held character when signed in. */
    fun onPushToken(device: String) {
        if (device.isEmpty()) return
        PushRegistration.remember(device)
        scope.launch { flushPushRegistration() }
    }

    /** Whether a push for [who] would only repeat what is on screen right now. */
    fun isShowing(who: String?): Boolean {
        val name = who?.trim().orEmpty()
        if (!inForeground || token == null || name.isEmpty()) return false
        return character?.trim()?.equals(name, ignoreCase = true) == true
    }

    /**
     * A notification was tapped: bring [who] on screen when this device
     * holds them. The current character or an unknown name changes nothing.
     */
    fun openFromNotification(who: String?) {
        val name = who?.trim().orEmpty()
        if (name.isEmpty()) return
        scope.launch {
            // Cold start from a tap: let the launch resume settle first.
            restoreJob?.join()
            if (character?.trim()?.equals(name, ignoreCase = true) == true) return@launch
            if (!held.containsKey(characterKey(name))) return@launch
            switchToCharacterInternal(name)
        }
    }

    /** iOS `PushRegistration.flush`: register when a bearer and a token are both known. */
    private suspend fun flushPushRegistration() {
        if (token == null) return
        val device = PushRegistration.currentToken() ?: return
        registerDevice(device)
    }

    /**
     * Binds every logged-in character to this device's FCM token, iOS
     * `registerDevice`: `POST /device {token, platform:"fcm", multi, active}`.
     * The one on screen is `active: true`; `multi` keeps the others bound.
     * Nothing is cleared on unlink or park, as on iOS: `/close` drops the
     * binding server-side, and a parked character should still be notified.
     */
    private suspend fun registerDevice(device: String) {
        val activeId = sessionId
        val pending = ArrayList<Triple<String, String, Boolean>>()
        for (slot in held.values) {
            if (slot.sessionId == activeId || slot.sessionId.isEmpty() || slot.token.isEmpty()) continue
            pending.add(Triple(slot.sessionId, slot.token, false))
        }
        val activeToken = token
        if (activeId != null && activeToken != null) pending.add(Triple(activeId, activeToken, true))
        for ((id, bearer, active) in pending) {
            val body = buildJsonObject {
                put("token", device)
                put("platform", PushRegistration.PLATFORM)
                put("multi", true)
                put("active", active)
            }
            try {
                api.sessionPost(id, bearer, ImServer.Paths.DEVICE, body)
            } catch (e: HttpFailure) {
                if (!active) continue
                status = if (e.status == 409 && ServerErrors.isDeviceLimit(e.message)) DEVICE_FULL_MESSAGE else e.message
            } catch (_: IOException) {
                // Offline: the next login or token refresh registers again.
            }
        }
        if (token != null && sessionId != null) claimActive()
    }

    /** `POST /active`. A 409 before a device token exists is ignored. */
    private suspend fun claimActive() {
        try {
            post(ImServer.Paths.ACTIVE, JsonObject(emptyMap()))
        } catch (_: HttpFailure) {
        } catch (_: IOException) {
        }
    }

    // =====================================================================
    // Closed, rejected, logout
    // =====================================================================

    private suspend fun dropClosedSession() {
        val keepName = character ?: name
        val keepPassword = resolvedPassword(keepName)
        forgetActiveToken()
        name = keepName
        password = keepPassword
        if (keepPassword.isNotEmpty() && keepName.isNotEmpty()) {
            passwordLogin()
            if (token != null) return
        }
        showRemainingOrLogin("MUD session closed (idle, unlink, or logout).")
    }

    /** Playing sessions still reattach. A close while the menu is up stays on login. */
    private suspend fun handleClosedSession() {
        if (atMenu || menuExit) {
            finishMenuUnlink()
            return
        }
        dropClosedSession()
    }

    /** True when the caller must stop. Menu rejects do not log in again. */
    private suspend fun handleRejectedSession(thenLogin: Boolean): Boolean {
        if (atMenu || menuExit) {
            finishMenuUnlink()
            return true
        }
        forgetActiveToken()
        if (thenLogin) {
            // Launch and the poll stop here (iOS PR #224, Android #14). Do not
            // log in, and do not open whoever else is still saved.
            showRemainingOrLogin("That character's session ended.")
            return true
        }
        // Explicit Log in falls through to a password login. The picker stays down.
        return false
    }

    /**
     * Menu quit, or park while the menu is up (`{"closed":true}`). Only this
     * character is logged out; anyone else stays connected. Quit always
     * returns to the name and password screen (Android #15, iOS PR #224).
     */
    private suspend fun finishMenuUnlink() {
        menuExit = false
        // The close after the last delete password is the game's Good-bye.
        val deleting = deletingCharacter
        if (deleting != null) {
            completeCharacterDeletion(deleting)
            return
        }
        retireActiveCharacter("Unlinked. The MUD session is closed.", toLoginScreen = true)
    }

    private suspend fun logoutInternal(closeMud: Boolean) {
        if (closeMud) {
            stopLive()
            try {
                post(ImServer.Paths.CLOSE, JsonObject(emptyMap()))
            } catch (e: Exception) {
                if (e !is IOException && e !is HttpFailure) throw e
                // The MUD is already gone. Dropping the local bearer is the unlink.
                if (e is HttpFailure && (notConnectedFailure(e) || e.status == 404 || e.status == 410)) {
                    retireActiveCharacter("Unlinked. The MUD session is closed.")
                    return
                }
                status = failureMessage(e)
                if (token != null) startLive()
                return
            }
            retireActiveCharacter("Unlinked. The MUD session is closed.")
            return
        }
        persistAccount()
        setParked(true)
        stopLive()
        // Leave the stored pair in place so the next enter can resume.
        token = null
        status = "Parked. Resume keeps this character where they are."
    }

    /** Drops the on-screen bearer and its roster entry. The password stays. */
    private fun forgetActiveToken() {
        screenGeneration += 1
        cancelResumeReveal()
        clearDetached()
        val retiring = character
        stopLive()
        if (!retiring.isNullOrEmpty()) {
            secrets.setToken(retiring, null)
            secrets.setSessionId(retiring, null)
            dropFromRoster(retiring)
        }
        clearSessionSecrets()
        token = null
        sessionId = null
        ui { copy(savedTokenAvailable = false) }
    }

    /**
     * The on-screen character's MUD session is closed. Anyone else stays
     * logged in, but nobody is put on screen by this (iOS PR #224, Android
     * #14): the locked picker opens with nobody selected, even when only one
     * character is left. [toLoginScreen] (menu Quit) or nobody left returns
     * to the name and password screen.
     */
    private suspend fun retireActiveCharacter(statusMessage: String, toLoginScreen: Boolean = false) {
        screenGeneration += 1
        val screen = screenGeneration
        cancelResumeReveal()
        clearDetached()
        val retiring = character
        val retiringPassword = resolvedPassword(retiring ?: name)
        ui { copy(reportedDeviceCount = null) }
        stopLive()
        if (!retiring.isNullOrEmpty()) {
            if (retiringPassword.isNotEmpty()) secrets.setPassword(retiring, retiringPassword)
            secrets.setToken(retiring, null)
            secrets.setSessionId(retiring, null)
            dropFromRoster(retiring)
        }
        lines = emptyList()
        resetColourCarry()
        forgetRoomExits()
        lastSeq = 0
        menuExit = false
        pendingVitals = null
        vitals = null
        headerSeq = 0
        ui {
            copy(
                atMenu = false,
                menuBusy = false,
                parked = false,
                commandHistory = emptyList(),
                progressPulse = null,
            )
        }
        val remaining = current.rosterNames
        token = null
        sessionId = null
        if (toLoginScreen || remaining.isEmpty()) {
            if (!retiring.isNullOrEmpty()) {
                name = retiring
                if (retiringPassword.isNotEmpty()) {
                    password = retiringPassword
                    passwordOwner = retiring
                }
            }
            character = null
            ui {
                copy(
                    choosingCharacter = false,
                    characterPickerPresented = false,
                    characterPickerLocked = false,
                    addingCharacter = false,
                    savedTokenAvailable = false,
                )
            }
            store.character = null
            store.activeCharacter = null
            notePrefsSession()
            status = statusMessage
            return
        }
        // Picker with nobody selected. Do not install the one character left.
        character = null
        ui {
            copy(
                choosingCharacter = true,
                savedTokenAvailable = true,
                characterPickerLocked = true,
                characterPickerPresented = true,
            )
        }
        notePrefsSession()
        status = "Choose a character."
        if (screen != screenGeneration) return
        refreshDeviceCharacters()
    }

    /**
     * After a session loss: the locked picker with nobody selected (even when
     * one character is left), or login when nobody is. Never switches by
     * itself (iOS PR #224, Android #14).
     */
    private suspend fun showRemainingOrLogin(statusMessage: String) {
        val screen = screenGeneration
        val remaining = current.rosterNames
        if (remaining.isEmpty()) {
            val who = character
            if (!who.isNullOrEmpty()) name = who
            character = null
            token = null
            sessionId = null
            ui { copy(choosingCharacter = false, characterPickerPresented = false, characterPickerLocked = false) }
            store.character = null
            store.activeCharacter = null
            status = statusMessage
            return
        }
        // Nobody is selected, including when only one character is still saved.
        character = null
        token = null
        sessionId = null
        ui { copy(choosingCharacter = true, characterPickerLocked = true, characterPickerPresented = true) }
        status = "Choose a character."
        if (screen != screenGeneration) return
        refreshDeviceCharacters()
    }

    // =====================================================================
    // Input, menu, password
    // =====================================================================

    /** Posts one line to `/input`. False when nothing went out or the post failed. */
    private suspend fun sendLine(text: String): Boolean {
        val line = text.trim()
        if (line.isEmpty() || atMenu || isDetached) return false
        menuExit = false
        return try {
            val data = postInput(line) ?: return false
            if (responseClosed(data)) {
                // The game side closed under a playing session: keep the
                // scrollback and show Reconnect rather than drop the line silently.
                markDetached(null)
                stopLive()
                return false
            }
            noteMenuFlag(data)
            if (isDetached) stopLive()
            true
        } catch (e: Exception) {
            if (e !is IOException && e !is HttpFailure) throw e
            status = failureMessage(e)
            false
        }
    }

    private suspend fun chooseMenuInternal(choice: String) {
        if (!atMenu || current.menuBusy || isDetached) return
        if (choice != "0" && choice != "1") return
        ui { copy(menuBusy = true) }
        menuExit = choice == "0"
        try {
            val data = postInput(choice)
            if (data == null) {
                // Not connected (or gone): Quit still leaves for the login screen.
                if (choice == "0" && token != null) finishMenuUnlink()
                return
            }
            // A since poll may have already dropped this menu session.
            if (token == null) return
            // Quit always leaves for the name and password screen (Android #15).
            // A closed body does the same for a menu park.
            if (responseClosed(data) || choice == "0") {
                finishMenuUnlink()
                return
            }
            noteMenuFlag(data)
        } catch (e: Exception) {
            if (e !is IOException && e !is HttpFailure) throw e
            if (choice == "0" && token != null) {
                finishMenuUnlink()
                return
            }
            if (token != null) status = failureMessage(e)
        } finally {
            ui { copy(menuBusy = false) }
        }
    }

    /**
     * Drives menu choice `3`. Each step waits (up to [DELETE_STEP_TIMEOUT_MS])
     * for the game's next line after the input that was just posted, so a
     * password is only ever sent in answer to its own prompt. Any other
     * answer ends the flow and nothing further is sent.
     */
    private suspend fun deleteCharacterInternal(first: String, second: String): String? {
        if (first.isEmpty() || second.isEmpty()) return "Enter your current password twice."
        if (first != second) return "The passwords do not match."
        val who = character
        if (who.isNullOrEmpty() || token == null) return "No character is signed in."
        if (isDetached) return NOT_CONNECTED_COPY
        if (!atMenu || current.menuBusy) return "Deleting is only available on the welcome menu."
        ui { copy(menuBusy = true) }
        try {
            when (deleteStep("3", CharacterDeletion.PROMPT_FIRST, CharacterDeletion.IMMORTAL)) {
                CharacterDeletion.PROMPT_FIRST -> Unit
                CharacterDeletion.IMMORTAL -> return CharacterDeletion.IMMORTAL
                DELETE_STEP_CLOSED -> return deletionClosedEarly()
                else -> return if (isDetached) NOT_CONNECTED_COPY else "The game did not ask for your password. Nothing was deleted."
            }
            when (
                deleteStep(first, CharacterDeletion.PROMPT_SECOND, CharacterDeletion.INCORRECT, CharacterDeletion.CANCELLED)
            ) {
                CharacterDeletion.PROMPT_SECOND -> Unit
                CharacterDeletion.INCORRECT, CharacterDeletion.CANCELLED -> return deletionRefused()
                DELETE_STEP_CLOSED -> return deletionClosedEarly()
                else -> return if (isDetached) NOT_CONNECTED_COPY else "The game did not answer. ${CharacterDeletion.CANCELLED}"
            }
            // From here a closed session means the deletion went through, so
            // a close seen by the stream or a poll first is not a plain unlink.
            deletingCharacter = who
            menuExit = true
            return when (
                deleteStep(second, CharacterDeletion.DELETED, CharacterDeletion.INCORRECT, CharacterDeletion.CANCELLED)
            ) {
                CharacterDeletion.DELETED, DELETE_STEP_CLOSED -> {
                    completeCharacterDeletion(who)
                    null
                }
                CharacterDeletion.INCORRECT, CharacterDeletion.CANCELLED -> {
                    deletingCharacter = null
                    menuExit = false
                    deletionRefused()
                }
                else -> {
                    deletingCharacter = null
                    menuExit = false
                    "The game did not confirm the deletion. Check the transcript before trying again."
                }
            }
        } finally {
            ui { copy(menuBusy = false) }
        }
    }

    /**
     * Posts [input] to the menu and waits for the first newer game line that
     * contains one of [answers]. Returns that answer, [DELETE_STEP_CLOSED]
     * when the session closed, or null on a failed post or a timeout.
     */
    private suspend fun deleteStep(input: String, vararg answers: String): String? {
        val mark = current.lines.lastOrNull { it.isServerLine }?.seq ?: 0L
        val data = try {
            // Before the last password, a dead MUD goes to the Reconnect banner.
            // After it, any refusal is the game closing on a deleted character.
            if (deletingCharacter != null) {
                post(ImServer.Paths.INPUT, buildJsonObject { put("text", input) })
            } else {
                postInput(input) ?: return null
            }
        } catch (e: Exception) {
            if (e !is IOException && e !is HttpFailure) throw e
            return if (deletingCharacter != null) DELETE_STEP_CLOSED else null
        }
        if (responseClosed(data)) return DELETE_STEP_CLOSED
        fun answerIn(lines: List<LineDto>): String? {
            for (text in CharacterDeletion.plainLinesAfter(lines, mark)) {
                answers.firstOrNull { text.contains(it, ignoreCase = true) }?.let { return it }
            }
            return null
        }
        return withTimeoutOrNull(DELETE_STEP_TIMEOUT_MS) {
            val reached = state.first { st ->
                st.character == null || !st.character.equals(character, ignoreCase = true) || answerIn(st.lines) != null
            }
            answerIn(reached.lines) ?: DELETE_STEP_CLOSED
        }
    }

    /** Wrong password or abort. The game cancels; the character stays linked. */
    private fun deletionRefused(): String =
        "${CharacterDeletion.INCORRECT} ${CharacterDeletion.CANCELLED}"

    private fun deletionClosedEarly(): String =
        "The session closed before the game confirmed. Nothing was deleted."

    /**
     * The game deleted [who]. Same cleanup as an unlink (best-effort `POST
     * /close`, the bearer, the roster entry, then the next character or
     * login), and the stored password goes too: the name cannot log in again.
     */
    private suspend fun completeCharacterDeletion(who: String) {
        // The Good-bye line and the stream's close can both land here.
        if (completingDeletion) return
        completingDeletion = true
        try {
            menuExit = false
            if (character.equals(who, ignoreCase = true)) {
                stopLive()
                if (token != null) {
                    try {
                        post(ImServer.Paths.CLOSE, JsonObject(emptyMap()))
                    } catch (e: Exception) {
                        if (e !is IOException && e !is HttpFailure) throw e
                    }
                }
                retireActiveCharacter(CharacterDeletion.DELETED)
            }
            forgetDeletedCharacter(who)
            ui { copy(notice = "$who has been permanently deleted and removed from this device.") }
        } finally {
            deletingCharacter = null
            completingDeletion = false
        }
    }

    /** Drops every local trace of a name the game will no longer accept. */
    private fun forgetDeletedCharacter(who: String) {
        secrets.setPassword(who, null)
        secrets.setToken(who, null)
        secrets.setSessionId(who, null)
        dropFromRoster(who)
        val key = characterKey(who)
        held.remove(key)
        ui { copy(lastCommands = lastCommands - key) }
        if (characterKey(name) == key) {
            name = ""
            password = ""
            passwordOwner = null
        }
    }

    private suspend fun changePasswordInternal(currentPassword: String, newPassword: String): String? {
        if (currentPassword.isEmpty() || newPassword.isEmpty()) {
            return "Enter the current and new password."
        }
        return try {
            val data = post(
                ImServer.Paths.PASSWORD,
                buildJsonObject {
                    put("current", currentPassword)
                    put("new", newPassword)
                },
            )
            val obj = JsonFields.parseObject(api.json, data) ?: JsonObject(emptyMap())
            if (JsonFields.strictBool(obj, "ok") == true) {
                password = newPassword
                passwordOwner = null
                val owner = character ?: name
                if (owner.isNotEmpty()) {
                    secrets.setPassword(owner, newPassword)
                    val key = characterKey(owner)
                    held[key]?.let { held[key] = it.copy(password = newPassword) }
                }
                status = "Password changed."
                return null
            }
            JsonFields.string(obj, "error")?.takeIf { it.isNotEmpty() }
                ?: "Could not change the password."
        } catch (e: HttpFailure) {
            passwordFailureMessage(e.status, e.message)
        } catch (_: IOException) {
            "Could not change the password."
        }
    }

    /** 400, 409, 502, and 504 stay short. The game's own sentence arrives as 200 `error`. */
    private fun passwordFailureMessage(status: Int, serverMessage: String): String = when (status) {
        400 -> "Enter the current and new password."
        409 -> if (serverMessage.equals("busy", ignoreCase = true)) "Busy. Try again." else "Not at the menu."
        502 -> "The game connection dropped."
        504 -> "The game did not answer."
        else -> "Could not change the password."
    }

    private fun rememberCommand(text: String) {
        ui {
            val history = commandHistory.toMutableList()
            if (history.lastOrNull() != text) history.add(text)
            while (history.size > COMMAND_HISTORY_LIMIT) history.removeAt(0)
            copy(commandHistory = history)
        }
    }

    // =====================================================================
    // Character creation (port of the creation half of IMSession.swift)
    // =====================================================================

    /** Opens the name and email form. The saved character is not copied in. */
    fun openCharacterCreation() {
        createGeneration += 1
        setCreateCid(null)
        createPassword = null
        resetCreateLog()
        ui {
            copy(
                createGreeting = null,
                createStep = null,
                createError = null,
                createBusy = false,
                createName = "",
                createEmail = "",
                characterMissing = false,
                creating = true,
            )
        }
        persistCreationSnapshot()
    }

    fun updateCreateName(value: String) = ui { copy(createName = value) }

    fun updateCreateEmail(value: String) = ui { copy(createEmail = value) }

    /** Clear on the name field drops both name and email, like iOS. */
    fun clearCreateForm() = ui { copy(createName = "", createEmail = "") }

    /** `POST /v1/create` with the trimmed name and email. */
    fun startCharacterCreation() {
        scope.launch { startCreationInternal() }
    }

    /** `POST /v1/create/{cid}/answer` with the chosen value or typed text. */
    fun answerCharacterCreation(value: String) {
        scope.launch { answerCreationInternal(value) }
    }

    /**
     * Cancel, or leaving creation while the app is in front. DELETE is
     * fire-and-forget. Backgrounding does not call this (iOS PR #227, Android
     * #17): the open creation stays so the same step is there on return.
     */
    fun cancelCharacterCreation(becauseAppBackgrounded: Boolean = false) {
        val cid = createCid
        createGeneration += 1
        clearCreationMemory()
        status = if (becauseAppBackgrounded) {
            "Character creation was cancelled because you left the app. No character was created. " +
                "Tap Create new character to start again."
        } else {
            "Character creation cancelled. No character was created."
        }
        if (cid != null) deleteCreation(cid)
    }

    /**
     * App went to the background during creation. Keep the draft alive and
     * write the snapshot so a later launch can put the same step back.
     */
    fun noteCreationBackgrounded() {
        if (!current.creating) return
        persistCreationSnapshot()
    }

    /**
     * App returned to the foreground. The in-memory wizard is still open;
     * a killed process is restored in [restoreOnLaunchInternal].
     */
    fun noteCreationForegrounded() {
        if (!current.creating) return
        persistCreationSnapshot()
    }

    private suspend fun startCreationInternal() {
        val trimmedName = current.createName.trim()
        val trimmedEmail = current.createEmail.trim()
        if (trimmedName.isEmpty() || trimmedEmail.isEmpty() || current.createBusy) return
        val generation = createGeneration
        ui { copy(createBusy = true, createError = null) }
        try {
            val http = try {
                api.createStart(trimmedName, trimmedEmail)
            } catch (e: IOException) {
                if (generation != createGeneration) return
                val kind = transportOutage(e)
                if (kind != null) {
                    reportOutage(kind, OutageFollowUp.Create)
                    return
                }
                presentCreateFailure(failureMessage(e), CreatePhase.Start)
                return
            }
            if (generation != createGeneration) {
                abortLateCreation(http.body)
                return
            }
            OutageKind.creationFormMessage(api.json, http.status, http.body)?.let {
                presentCreationInlineError(it, CreatePhase.Start)
                return
            }
            OutageKind.http(api.json, http.status, http.body)?.let {
                reportOutage(it, OutageFollowUp.Create)
                return
            }
            handleCreateHttp(http, CreatePhase.Start, generation)
        } finally {
            ui { copy(createBusy = false) }
        }
    }

    private suspend fun answerCreationInternal(value: String) {
        val cid = createCid ?: return
        if (current.createBusy || value.isEmpty()) return
        if (current.createStep?.isPassword == true) createPassword = value
        val generation = createGeneration
        ui { copy(createBusy = true) }
        try {
            val http = try {
                api.createAnswer(cid, value)
            } catch (e: IOException) {
                if (generation != createGeneration) return
                val kind = transportOutage(e)
                if (kind != null) {
                    reportOutage(kind, OutageFollowUp.Answer(value))
                    return
                }
                presentCreateFailure(failureMessage(e), CreatePhase.Answer)
                return
            }
            if (generation != createGeneration) {
                abortLateCreation(http.body)
                return
            }
            OutageKind.creationFormMessage(api.json, http.status, http.body)?.let {
                presentCreationInlineError(it, CreatePhase.Answer)
                return
            }
            OutageKind.http(api.json, http.status, http.body)?.let {
                reportOutage(it, OutageFollowUp.Answer(value))
                return
            }
            handleCreateHttp(http, CreatePhase.Answer, generation)
        } finally {
            ui { copy(createBusy = false) }
        }
    }

    /**
     * A body with `token` is the login body and starts the normal session.
     * Answer 404/410, or a status of aborted/closed, returns to login with the
     * message. Other errors stay on the form or on the current step.
     */
    private suspend fun handleCreateHttp(http: HttpResult, phase: CreatePhase, generation: Int) {
        if (generation != createGeneration) return
        if (ServerErrors.isDeviceLimit(api.json, http.body)) {
            presentCreateFailure(DEVICE_FULL_MESSAGE, phase)
            return
        }
        val obj = JsonFields.parseObject(api.json, http.body) ?: JsonObject(emptyMap())
        if (phase == CreatePhase.Answer && (http.status == 404 || http.status == 410)) {
            returnToLogin(errorText(obj, http.status))
            return
        }
        // A login body wins over an ended flag. Final success is the normal session.
        if (JsonFields.string(obj, "token") != null) {
            val login = LoginResponse.parse(api.json, obj)
            if (login != null) {
                enterCreatedSession(login)
                return
            }
        }
        if (phase == CreatePhase.Answer) {
            creationEndedMessage(obj)?.let {
                returnToLogin(it)
                return
            }
        }
        val step = CreateStep.parse(obj["step"]) ?: CreateStep.parse(obj)
        if (step != null) {
            if (phase == CreatePhase.Start) {
                val cid = JsonFields.nonBlankString(obj, "cid")
                if (cid == null) {
                    ui {
                        copy(
                            createError = if (http.isSuccess) {
                                "Character creation returned an unexpected response."
                            } else {
                                errorText(obj, http.status)
                            },
                        )
                    }
                    persistCreationSnapshot()
                    return
                }
                setCreateCid(cid)
                val greeting = greetingText(obj["greeting"]) ?: ""
                ui { copy(createGreeting = greeting) }
                publishCreateStep(step, obj)
                ui { copy(createError = null) }
                return
            }
            JsonFields.nonBlankString(obj, "cid")?.let { setCreateCid(it) }
            greetingText(obj["greeting"])?.let { g -> ui { copy(createGreeting = g) } }
            publishCreateStep(step, obj)
            return
        }
        val message = errorText(obj, http.status)
        // Abort is the raw code; the sentence may already be the server's message.
        if (phase == CreatePhase.Answer && isAbortError(JsonFields.string(obj, "error").orEmpty())) {
            returnToLogin(message)
            return
        }
        presentCreateFailure(message, phase)
    }

    /** Same session start as a successful login. Finished creation stops on the menu. */
    private suspend fun enterCreatedSession(login: LoginResponse) {
        val keptPassword = createPassword
        val keptName = current.createName.trim()
        // Clear the id before the wizard leaves, so its disappear hook does not DELETE.
        setCreateCid(null)
        val nextCharacter = login.character.ifEmpty { keptName }
        val previous = character
        val switching = previous != null && !previous.equals(nextCharacter, ignoreCase = true)
        if (switching) {
            snapshotActive()
            stopLive()
            lastSeq = 0
            lines = emptyList()
        }
        resetCreateLog()
        createPassword = null
        ui {
            copy(
                creating = false,
                createGreeting = null,
                createStep = null,
                createError = null,
                createBusy = false,
                characterMissing = false,
            )
        }
        clearCreationSnapshot()
        name = nextCharacter
        if (!keptPassword.isNullOrEmpty()) {
            password = keptPassword
            passwordOwner = null
        }
        didAutoLogin = true
        clearDetached()
        cancelResumeReveal()
        noteDeviceCounts(login.deviceBound, login.deviceCount, login.deviceLimit)
        ui {
            copy(
                addingCharacter = false,
                choosingCharacter = false,
                characterPickerPresented = false,
                characterPickerLocked = false,
            )
        }
        adoptCharacter(nextCharacter)
        token = login.token
        sessionId = login.sessionId
        ui { copy(parked = login.parked ?: false, savedName = nextCharacter) }
        applyArrivedMenu(login.menu, login.state, MenuWhenAbsent.Menu)
        store.clearDisconnectMarker(character)
        store.clearShownDisconnect(character)
        beginReentry()
        replaceTranscript(login.lines.orEmpty(), serverDisconnectedAt = null, trustCursor = false)
        endReentry()
        persistAccount()
        if (switching) resetServerBadge()
        noteUpdateMessage(login.updateMessage)
        settleAfterResume(arrivalAnnouncement(nextCharacter, login.resumed))
        flushPushRegistration()
    }

    private fun returnToLogin(message: String) {
        createGeneration += 1
        clearCreationMemory()
        status = message
    }

    private fun clearCreationMemory() {
        setCreateCid(null)
        resetCreateLog()
        createPassword = null
        ui {
            copy(
                creating = false,
                createGreeting = null,
                createStep = null,
                createError = null,
                createBusy = false,
                characterMissing = false,
            )
        }
        clearCreationSnapshot()
    }

    /**
     * Copies a step's info onto the creation log, including a password step.
     * An error re-send of the same info is not copied twice. A reroll is.
     */
    private fun appendCreateLog(step: CreateStep) {
        val block = step.info
        val failed = !step.error.isNullOrEmpty()
        if (createLogBlock != null && block == createLogBlock && failed) return
        createLogBlock = block
        val ansiLines = step.infoAnsi?.takeIf { it.isNotEmpty() }
        if (block.isEmpty() && ansiLines == null) return
        ui { copy(createLog = createLog + CreateLogSection(block, ansiLines)) }
    }

    private fun resetCreateLog() {
        createLogBlock = null
        ui { copy(createLog = emptyList()) }
    }

    /**
     * Every decoded step, including a reroll. A step error that is an IM
     * server code is replaced for display; a non-empty `message` beside it
     * (on the step, else the body) is shown unchanged instead.
     */
    private fun publishCreateStep(step: CreateStep, obj: JsonObject) {
        val source = obj["step"] as? JsonObject ?: obj
        val shown = step.error?.takeIf { it.isNotEmpty() }?.let {
            step.copy(error = creationFailureText(source) ?: creationErrorCopy(it))
        } ?: step
        ui { copy(createStep = shown, createStepSerial = createStepSerial + 1) }
        appendCreateLog(shown)
        persistCreationSnapshot()
    }

    private fun setCreateCid(cid: String?) {
        createCid = cid
        store.createCid = cid?.takeIf { it.isNotEmpty() }
        persistCreationSnapshot()
    }

    /**
     * Writes the open wizard so backgrounding or a relaunch can resume it
     * (iOS PR #227, Android #17). The password the player typed is not stored.
     */
    private fun persistCreationSnapshot() {
        val snap = current
        if (!snap.creating) {
            clearCreationSnapshot()
            return
        }
        val json = buildJsonObject {
            put("name", snap.createName)
            put("email", snap.createEmail)
            put(
                "log",
                JsonArray(
                    snap.createLog.map { section ->
                        buildJsonObject {
                            put("lines", JsonArray(section.lines.map { JsonPrimitive(it) }))
                            section.ansiLines?.let { ansi ->
                                put("ansiLines", JsonArray(ansi.map { JsonPrimitive(it) }))
                            }
                        }
                    },
                ),
            )
            createCid?.takeIf { it.isNotEmpty() }?.let { put("cid", it) }
            snap.createGreeting?.let { put("greeting", it) }
            snap.createError?.takeIf { it.isNotEmpty() }?.let { put("createError", it) }
            snap.createStep?.let { step ->
                put(
                    "step",
                    buildJsonObject {
                        put("kind", step.kind)
                        put("label", step.label)
                        put("info", JsonArray(step.info.map { JsonPrimitive(it) }))
                        put(
                            "options",
                            JsonArray(
                                step.options.map { option ->
                                    buildJsonObject {
                                        put("value", option.value)
                                        put("label", option.label)
                                    }
                                },
                            ),
                        )
                        step.infoAnsi?.let { ansi ->
                            put("infoAnsi", JsonArray(ansi.map { JsonPrimitive(it) }))
                        }
                        step.error?.let { put("error", it) }
                        step.email?.let { put("email", it) }
                    },
                )
            }
            createLogBlock?.let { block ->
                put("logBlock", JsonArray(block.map { JsonPrimitive(it) }))
            }
        }
        store.createSnapshot = json.toString()
    }

    /**
     * Puts back a creation that was still open. True when the wizard or the
     * name form should stay on screen. The server draft is left in place.
     */
    private fun restorePersistedCreation(): Boolean {
        val raw = store.createSnapshot ?: return false
        val snap = JsonFields.parseObject(api.json, raw) ?: return false
        createPassword = null
        val restoredCid = JsonFields.nonBlankString(snap, "cid")
        if (restoredCid != null) {
            createCid = restoredCid
            store.createCid = restoredCid
        }
        val restoredStep = CreateStep.parse(snap["step"])
        val restoredLog = (snap["log"] as? JsonArray)?.mapNotNull { element ->
            val row = element as? JsonObject ?: return@mapNotNull null
            CreateLogSection(
                lines = JsonFields.stringList(row["lines"]).orEmpty(),
                ansiLines = JsonFields.stringList(row["ansiLines"]),
            )
        }.orEmpty()
        createLogBlock = JsonFields.stringList(snap["logBlock"])
        ui {
            copy(
                creating = true,
                createName = JsonFields.string(snap, "name").orEmpty(),
                createEmail = JsonFields.string(snap, "email").orEmpty(),
                createGreeting = JsonFields.string(snap, "greeting"),
                createError = JsonFields.string(snap, "createError"),
                createBusy = false,
                createStep = restoredStep,
                createStepSerial = if (restoredStep != null) createStepSerial + 1 else createStepSerial,
                createLog = restoredLog,
            )
        }
        persistCreationSnapshot()
        return current.creating
    }

    private fun clearCreationSnapshot() {
        store.createSnapshot = null
    }

    /**
     * A creation left open when the app died and no snapshot could restore it.
     * Cleared, then DELETE without waiting.
     */
    private fun discardOrphanedCreation() {
        val cid = store.createCid ?: return
        store.createCid = null
        deleteCreation(cid)
    }

    /** A response that arrived after Cancel. Abort that creation and do not log in. */
    private fun abortLateCreation(body: String) {
        val obj = JsonFields.parseObject(api.json, body) ?: return
        val cid = JsonFields.nonBlankString(obj, "cid") ?: return
        deleteCreation(cid)
    }

    /** Busy and MUD-timeout responses stay on the form and on the current step. */
    private fun presentCreationInlineError(message: String, phase: CreatePhase) {
        ui { copy(createError = message) }
        presentCreateFailure(message, phase)
    }

    private fun presentCreateFailure(message: String, phase: CreatePhase) {
        val step = current.createStep
        if (phase == CreatePhase.Start || step == null) {
            ui { copy(createError = message) }
            persistCreationSnapshot()
            return
        }
        ui { copy(createStep = step.copy(error = message)) }
        persistCreationSnapshot()
    }

    private fun creationEndedMessage(obj: JsonObject): String? {
        val raw = JsonFields.string(obj, "status") ?: JsonFields.string(obj, "state") ?: ""
        val statusKey = raw.trim().lowercase()
        val aborted = statusKey == "aborted" || JsonFields.strictBool(obj, "aborted") == true
        val closed = statusKey == "closed" || JsonFields.strictBool(obj, "closed") == true
        if (!aborted && !closed) return null
        creationFailureText(obj)?.let { return it }
        return creationErrorCopy(if (aborted) "aborted" else "closed")
    }

    private fun isAbortError(error: String): Boolean {
        val key = error.trim().lowercase()
        return key == "aborted" || key == "closed"
    }

    /** A greeting is one string, or an array of strings joined with newlines. */
    private fun greetingText(value: JsonElement?): String? {
        if (value is JsonPrimitive) return if (value.isString) value.content else null
        if (value is JsonArray) return JsonFields.stringList(value)?.joinToString("\n")
        return null
    }

    private fun errorText(obj: JsonObject, status: Int): String {
        creationFailureText(obj)?.let { return it }
        if (status in 200..299) return "Character creation returned an unexpected response."
        return "Creation failed ($status)"
    }

    /** A non-empty server `message` unchanged; otherwise the `error` code as a sentence. */
    private fun creationFailureText(obj: JsonObject): String? {
        JsonFields.string(obj, "message")?.takeIf { it.isNotBlank() }?.let { return it }
        val error = JsonFields.string(obj, "error")?.takeIf { it.isNotEmpty() } ?: return null
        return creationErrorCopy(error)
    }

    /**
     * IM server creation codes as sentences (iOS PR #214, Android #7). Any
     * other string, including a MUD sentence, is shown unchanged.
     */
    private fun creationErrorCopy(error: String): String = when (error.trim().lowercase()) {
        "short" -> "That name is too short."
        "long" -> "That name is too long."
        "nonalpha" -> "Names can only use letters."
        "registered" -> "That name is being registered. Try another."
        "banned", "locked" -> "That name can't be used right now."
        "name" -> "That name was not accepted."
        "email" -> "That email address is invalid."
        "exists" -> "That name has already been taken"
        "aborted" -> "Creation was cancelled."
        "closed" -> "The game closed the connection."
        else -> creationErrorFallback(error)
    }

    private fun creationErrorFallback(error: String): String = when {
        // A deleted name is blocked at QNAME.
        CharacterDeletion.isRetiredName(error) -> CharacterDeletion.RETIRED_NAME
        else -> error
    }

    private fun deleteCreation(cid: String) {
        scope.launch { performDeleteCreation(cid) }
    }

    /** 404 and 410 mean the creation is already gone, so those stay quiet. */
    private suspend fun performDeleteCreation(cid: String) {
        val http = try {
            api.createDelete(cid)
        } catch (e: IOException) {
            transportOutage(e)?.let { reportOutage(it, OutageFollowUp.Delete(cid)) }
            return
        }
        if (http.status == 404 || http.status == 410) return
        OutageKind.http(api.json, http.status, http.body)?.let {
            reportOutage(it, OutageFollowUp.Delete(cid))
        }
    }

    // =====================================================================
    // Multi-character roster (port of the IMSession roster section)
    // =====================================================================

    /** Opens the name-bar list and refreshes the device count when a bearer is available. */
    fun openCharacterPicker() {
        ui {
            copy(
                characterPickerLocked = choosingCharacter && !signedIn,
                characterPickerPresented = true,
            )
        }
        scope.launch { refreshDeviceCharacters() }
    }

    /** Done on the picker. A locked picker (Unlink left several characters) stays up. */
    fun dismissCharacterPicker() {
        if (current.characterPickerLocked) return
        ui { copy(characterPickerPresented = false) }
    }

    /** Puts [name] on screen, catches its transcript up with `GET /since`, and claims pushes. */
    fun switchToCharacter(name: String) {
        scope.launch { switchToCharacterInternal(name) }
    }

    /** Login cover for another character. The character on screen stays connected. */
    fun beginAddingCharacter() {
        snapshotActive()
        passwordOwner = null
        ui {
            copy(
                addingCharacter = true,
                characterPickerPresented = false,
                name = "",
                password = "",
                characterMissing = false,
                status = "Log in another character.",
            )
        }
    }

    /** Leaves the login cover and restores the on-screen character's name and password. */
    fun cancelAddingCharacter() {
        if (current.creating) cancelCharacterCreation()
        ui { copy(addingCharacter = false, characterMissing = false) }
        val who = character
        if (!who.isNullOrEmpty()) {
            name = who
            password = resolvedPassword(who)
            passwordOwner = who
        }
        if (current.choosingCharacter) {
            ui { copy(characterPickerLocked = true, characterPickerPresented = true) }
        }
    }

    private suspend fun switchToCharacterInternal(target: String) {
        val key = characterKey(target)
        val onScreen = character
        if (token != null && onScreen != null && onScreen.equals(target, ignoreCase = true)) {
            ui { copy(characterPickerPresented = false, characterPickerLocked = false, choosingCharacter = false) }
            claimActive()
            return
        }
        if (token != null) {
            snapshotActive()
            stopLive()
        }
        val slot = held[key] ?: return
        ui {
            copy(
                choosingCharacter = false,
                characterPickerLocked = false,
                characterPickerPresented = false,
                addingCharacter = false,
            )
        }
        install(slot)
        val screen = screenGeneration
        beginReentry()
        // The new character opens at the bottom; its separator stays but is
        // not eased to (iOS `absorbNewSessionReveal`).
        val outcome = fetchSince(adoptDeath = false, animatedScroll = false)
        // A newer switch, unlink, or quit owns the screen (Android #14). Do not
        // retire them or unpark the character this call already left.
        if (screen != screenGeneration) {
            cancelReentry()
            return
        }
        when (outcome) {
            ResumeOutcome.Superseded -> {
                // Another switch or a background stop owns the screen now.
                cancelReentry()
                return
            }
            ResumeOutcome.Ready, ResumeOutcome.Detached, ResumeOutcome.Closed -> endReentry()
            else -> cancelReentry()
        }
        when (outcome) {
            ResumeOutcome.Superseded -> return
            ResumeOutcome.Closed -> {
                retireActiveCharacter("MUD session closed (idle, unlink, or logout).")
                return
            }
            ResumeOutcome.Rejected -> {
                forgetActiveToken()
                showRemainingOrLogin("That character's session ended.")
                return
            }
            ResumeOutcome.Detached -> {
                // Their scrollback stays up, with Reconnect. Do not enter the game.
                stopLive()
                return
            }
            is ResumeOutcome.Outage -> reportOutage(outcome.kind)
            ResumeOutcome.Ready, ResumeOutcome.Offline -> Unit
        }
        if (isDetached) {
            stopLive()
            return
        }
        if (token == null || screen != screenGeneration) return
        persistAccount()
        claimActive()
        if (screen != screenGeneration) return
        val foreground = inForeground
        setParked(!foreground)
        if (token == null || screen != screenGeneration) return
        if (foreground && !desiredParked) startLive()
        val who = character
        if (who != null) status = if (atMenu) "At the menu as $who." else "Playing as $who"
        flushPushRegistration()
    }

    private fun loadRoster() {
        val names = ArrayList<String>()
        for (entry in store.rosterNames.orEmpty()) {
            val trimmed = entry.trim()
            if (trimmed.isEmpty()) continue
            if (names.any { it.equals(trimmed, ignoreCase = true) }) continue
            val savedToken = secrets.token(trimmed) ?: continue
            val savedSession = secrets.sessionId(trimmed) ?: continue
            names.add(trimmed)
            held[characterKey(trimmed)] = HeldCharacter(
                name = trimmed,
                password = secrets.password(trimmed).orEmpty(),
                token = savedToken,
                sessionId = savedSession,
                lines = emptyList(),
                lastSeq = store.lastSeq(trimmed),
                vitals = savedVitals(trimmed),
                headerSeq = 0,
                atMenu = false,
                parked = true,
                roomExits = null,
                exitScan = RoomExitScan(),
                commandHistory = emptyList(),
                didApplyEntryBacklog = false,
                menuExit = false,
                liveDeathEpoch = 0,
                menuDeathEpoch = 0,
            )
        }
        ui { copy(rosterNames = names, displayNames = loadDisplayNames()) }
    }

    private fun resolvedActiveName(fallback: String): String {
        val roster = current.rosterNames
        val saved = store.activeCharacter.orEmpty()
        if (saved.isNotEmpty()) roster.firstOrNull { it.equals(saved, ignoreCase = true) }?.let { return it }
        if (fallback.isNotEmpty()) roster.firstOrNull { it.equals(fallback, ignoreCase = true) }?.let { return it }
        return roster.firstOrNull().orEmpty()
    }

    /** Adds or re-spells [name] in the roster: on-screen first, then alphabetical. */
    private fun rememberCharacter(name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        val roster = current.rosterNames.toMutableList()
        val index = roster.indexOfFirst { it.equals(trimmed, ignoreCase = true) }
        if (index >= 0) roster[index] = trimmed else roster.add(trimmed)
        val onScreen = character
        val sorted = roster.sortedWith(
            compareBy<String> { onScreen?.equals(it, ignoreCase = true) != true }
                .thenBy(String.CASE_INSENSITIVE_ORDER) { it },
        )
        ui { copy(rosterNames = sorted) }
        store.rosterNames = sorted
        if (!onScreen.isNullOrEmpty()) store.activeCharacter = onScreen
    }

    private fun dropFromRoster(name: String) {
        held.remove(characterKey(name))
        val remaining = current.rosterNames.filterNot { it.equals(name, ignoreCase = true) }
        ui { copy(rosterNames = remaining) }
        store.rosterNames = remaining
    }

    /** Copies the on-screen character into the roster without closing their MUD session. */
    private fun snapshotActive() {
        val bearer = token?.takeIf { it.isNotEmpty() } ?: return
        val sid = sessionId?.takeIf { it.isNotEmpty() } ?: return
        val who = character?.takeIf { it.isNotEmpty() } ?: return
        persistCursor()
        val savedPassword = resolvedPassword(who)
        if (savedPassword.isNotEmpty()) secrets.setPassword(who, savedPassword)
        secrets.setToken(who, bearer)
        secrets.setSessionId(who, sid)
        val now = current
        held[characterKey(who)] = HeldCharacter(
            name = who,
            password = savedPassword,
            token = bearer,
            sessionId = sid,
            lines = now.lines,
            lastSeq = lastSeq,
            vitals = now.vitals,
            headerSeq = headerSeq,
            atMenu = now.atMenu,
            parked = now.parked,
            roomExits = now.roomExits,
            exitScan = exitScan.copy(),
            commandHistory = now.commandHistory,
            didApplyEntryBacklog = didApplyEntryBacklog,
            menuExit = menuExit,
            liveDeathEpoch = liveDeathEpoch,
            menuDeathEpoch = menuDeathEpoch,
            detached = now.detached,
            detachReason = now.detachReason,
            colourCarry = colourCarry,
            lineColourStarts = HashMap(colourStarts),
        )
        rememberCharacter(who)
    }

    /** Puts a held character's session, transcript, and header on screen. */
    private fun install(slot: HeldCharacter) {
        screenGeneration += 1
        cancelResumeReveal()
        canonicalReader.reset(characterKey(slot.name))
        val slotPassword = slot.password.ifEmpty { resolvedPassword(slot.name) }
        passwordOwner = slot.name
        token = slot.token
        sessionId = slot.sessionId
        lastSeq = slot.lastSeq
        // Null vitals means this character has no prompt yet. Do not keep the
        // seq gate from a previous visit, or their next prompt is ignored (iOS PR #182).
        val slotVitals: HmvPrompt.Vitals?
        if (slot.vitals != null) {
            slotVitals = slot.vitals
            headerSeq = slot.headerSeq
        } else {
            slotVitals = savedVitals(slot.name)
            headerSeq = 0
        }
        exitScan = slot.exitScan.copy()
        didApplyEntryBacklog = slot.didApplyEntryBacklog
        menuExit = false
        liveDeathEpoch = slot.liveDeathEpoch
        menuDeathEpoch = slot.menuDeathEpoch
        pendingVitals = null
        liveDeathInBatch = false
        liveProgress.clear()
        colourCarry = slot.colourCarry
        colourStarts.clear()
        colourStarts.putAll(slot.lineColourStarts)
        colourStartsDirty = false
        ui {
            copy(
                name = slot.name,
                savedName = slot.name,
                password = slotPassword,
                character = slot.name,
                lines = slot.lines,
                colourStarts = slot.lineColourStarts,
                vitals = slotVitals,
                atMenu = slot.atMenu,
                parked = slot.parked,
                roomExits = slot.roomExits,
                commandHistory = slot.commandHistory,
                menuBusy = false,
                progressPulse = null,
                savedTokenAvailable = true,
                detached = slot.detached,
                detachReason = if (slot.detached) {
                    slot.detachReason?.takeIf { it.isNotBlank() } ?: DETACHED_REASON
                } else {
                    null
                },
                reconnecting = false,
            )
        }
        store.character = slot.name
        store.name = slot.name
        store.activeCharacter = slot.name
        rememberCharacter(slot.name)
        notePrefsSession(refresh = true)
    }

    /** `GET /characters` with the on-screen bearer, or any held one. */
    private suspend fun refreshDeviceCharacters() {
        val bearer: String
        val id: String
        val ownToken = token
        val ownSession = sessionId
        if (ownToken != null && ownSession != null) {
            bearer = ownToken
            id = ownSession
        } else {
            val slot = held.values.firstOrNull { it.token.isNotEmpty() && it.sessionId.isNotEmpty() } ?: return
            bearer = slot.token
            id = slot.sessionId
        }
        val result = try {
            api.characters(id, bearer)
        } catch (_: IOException) {
            return
        }
        if (result.status != 200) return
        val list = DeviceCharacterList.parse(api.json, result.body) ?: return
        ui {
            copy(
                reportedDeviceCount = list.count,
                reportedDeviceLimit = if (list.limit > 0) list.limit else reportedDeviceLimit,
            )
        }
    }

    private fun noteDeviceCounts(bound: Boolean?, count: Int?, limit: Int?) {
        ui {
            copy(
                reportedDeviceLimit = if (limit != null && limit > 0) limit else reportedDeviceLimit,
                reportedDeviceCount = if (bound == true && count != null) count else reportedDeviceCount,
            )
        }
    }

    /** Takes the game's spelling when it is this session's character, ignoring case. */
    private fun learnDisplayName(captured: String) {
        val owner = character?.takeIf { it.isNotEmpty() } ?: return
        if (!owner.equals(captured, ignoreCase = true)) return
        val key = characterKey(owner)
        if (current.displayNames[key] == captured) return
        val next = current.displayNames + (key to captured)
        ui { copy(displayNames = next) }
        store.displayNames = next
    }

    private fun loadDisplayNames(): Map<String, String> =
        store.displayNames.mapNotNull { (key, value) ->
            val slug = characterKey(key)
            val trimmed = value.trim()
            if (slug.isEmpty() || trimmed.isEmpty() || !slug.equals(trimmed, ignoreCase = true)) {
                null
            } else {
                slug to trimmed
            }
        }.toMap()

    private fun canonicalOwner(): String = character?.let { characterKey(it) }.orEmpty()

    private fun characterKey(name: String): String = name.trim().lowercase()

    // =====================================================================
    // Foreground / background
    // =====================================================================

    private suspend fun sceneWentBackground() {
        val closingMenu = atMenu
        if (!closingMenu) noteDisconnect()
        persistAccount()
        if (closingMenu) {
            menuExit = true
            clearSessionSecrets()
        }
        stopLive()
        if (token == null || sessionId == null) return
        setParked(true)
    }

    private suspend fun sceneBecameActive() {
        if (token == null || sessionId == null) return
        // Returning to the app refreshes the scrollback. It does not log in.
        outageLatched = false
        if (isDetached) {
            catchUp()
            // Still detached: the banner stays and polling stays stopped.
            // A since that found the MUD attached again falls through and goes live.
            if (isDetached || token == null || sessionId == null) {
                notePrefsSession()
                return
            }
        }
        setParked(false)
        // A menu park may have closed the session while this was waiting.
        if (token == null || sessionId == null) return
        if (!desiredParked) {
            if (lastParkOK) pendingUnpark = false
            startLive()
        }
    }

    /** Fire-and-forget `POST /badge/reset`. Older servers answer 404. */
    private suspend fun resetServerBadge() {
        if (token == null || sessionId == null) return
        try {
            post(ImServer.Paths.BADGE_RESET, JsonObject(emptyMap()))
        } catch (_: HttpFailure) {
        } catch (_: IOException) {
        }
    }

    // =====================================================================
    // Live updates (SSE stream plus the 2-second since poll)
    // =====================================================================

    /**
     * Opens `GET /stream` and starts the since poll beside it, as iOS does.
     * The poll is the safety net: lines the stream missed arrive there, and
     * [append] drops any seq already shown.
     */
    private fun startLive() {
        stopLive()
        streamJob = scope.launch { streamLoop() }
        pollJob = scope.launch { pollLive() }
    }

    /**
     * iOS PR #216. Every 2 s while the stream is down; about every 30 s while
     * it is open. When the stream attaches, one extra catch-up covers lines
     * that landed between the last since and the open body (the stream does
     * not replay). When it drops, the poll wakes at once and goes back to 2 s.
     */
    private suspend fun pollLive() {
        while (currentCoroutineContext().isActive) {
            val generation = streamGeneration.value
            catchUp()
            if (streamAttached && streamGeneration.value != generation) catchUp()
            // A detached session keeps the 2 s cadence: its re-login backoff runs from this poll.
            val interval = if (streamAttached && !isDetached) LIVE_HEARTBEAT_MS else POLL_INTERVAL_MS
            val waitingOn = streamGeneration.value
            withTimeoutOrNull(interval) { streamGeneration.first { it != waitingOn } }
        }
    }

    private fun noteStreamAttached(attached: Boolean) {
        if (streamAttached == attached) return
        streamAttached = attached
        streamGeneration.value += 1
    }

    private fun stopLive() {
        // Bump before cancel so a response that already arrived still sees it.
        liveEpoch += 1
        noteStreamAttached(false)
        streamJob?.cancel()
        pollJob?.cancel()
        streamJob = null
        pollJob = null
    }

    /**
     * Reads the SSE stream until [stopLive]. `data:` lines are transcript
     * lines; `: {"menu":…}` / `: {"state":…}` comments carry the menu flag.
     * A drop is marked for the disconnect separator, and the stream is
     * reopened with backoff (1 s doubling to 30 s, reset once events flow)
     * while the poll keeps the transcript current.
     */
    private suspend fun streamLoop() {
        val epoch = liveEpoch
        val owner = sessionId ?: return
        var backoff = STREAM_RETRY_MIN_MS
        var attempt = 0
        while (currentCoroutineContext().isActive && epoch == liveEpoch && sessionId == owner) {
            val bearer = token ?: return
            var receivedAny = false
            var sawDisconnect = false
            var refused: Int? = null
            try {
                api.stream(owner, bearer).collect { event ->
                    if (epoch != liveEpoch || sessionId != owner || token == null) return@collect
                    if (event is SseEvent.Opened) {
                        noteStreamAttached(true)
                        return@collect
                    }
                    if (!receivedAny) {
                        receivedAny = true
                        backoff = STREAM_RETRY_MIN_MS
                        if (status == STREAM_DROPPED_STATUS) status = LIVE_STATUS
                    }
                    when (event) {
                        is SseEvent.Line -> {
                            // A game line means this stream is attached. Don't clear
                            // the banner under a re-login that is already posting.
                            if (!reconnectInFlight) clearDetached()
                            append(listOf(event.line))
                        }
                        is SseEvent.MenuFlags -> {
                            val live = applyArrivedMenu(event.menu, event.state, MenuWhenAbsent.Keep)
                            if (live && !reconnectInFlight) clearDetached()
                        }
                        is SseEvent.Disconnected -> {
                            sawDisconnect = true
                            noteStreamDisconnected(event)
                        }
                        SseEvent.Opened -> Unit
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e !is IOException && e !is HttpFailure) throw e
                if (e is HttpFailure) refused = e.status
            } finally {
                if (epoch == liveEpoch) noteStreamAttached(false)
            }
            if (epoch != liveEpoch || sessionId != owner || token == null) return
            // The server said the MUD is gone. The poll and the re-login take
            // it from here; a good login restarts the stream.
            if (sawDisconnect) return
            when (refused) {
                // Gone: keep the scrollback and show Reconnect.
                410 -> {
                    markDetached(null)
                    stopLive()
                    return
                }
                // Not this bearer any more. The since poll routes the rejection.
                401, 403, 404 -> return
            }
            // A refused reconnect is not a second gap in the transcript.
            if (attempt == 0 || receivedAny) {
                noteDisconnect()
                status = STREAM_DROPPED_STATUS
            }
            attempt++
            delay(backoff)
            backoff = (backoff * 2).coerceAtMost(STREAM_RETRY_MAX_MS)
        }
    }

    // =====================================================================
    // Transcript buffer
    // =====================================================================

    private fun replaceTranscript(
        incoming: List<LineDto>,
        serverDisconnectedAt: Long?,
        trustCursor: Boolean = true,
        animatedScroll: Boolean = false,
    ) {
        // Another character's saved cursor is not a gap in this transcript.
        val seenSeq = if (trustCursor) lastSeq else 0L
        exitScan.reset()
        // A replaced buffer is not the tail of a live partial line.
        canonicalReader.reset(canonicalOwner())
        resetColourCarry()
        val shown = ArrayList<LineDto>(incoming.size)
        var maxSeq = 0L
        for (line in incoming) {
            canonicalReader.note(line.text, canonicalOwner())
            if (line.seq > maxSeq) maxSeq = line.seq
            val shownLine = presentable(line, live = false, adoptDeath = false)
            absorbColour(line, shownLine)
            if (shownLine == null) continue
            exitScan.consume(textForExitScan(line, shownLine))
            shown.add(shownLine)
        }
        noteRoomExits()
        commitVitals()
        lastSeq = maxSeq
        val window = if (shown.size > MAX_LINES) shown.subList(shown.size - MAX_LINES, shown.size) else shown
        publishLines(trimmed(applyingDisconnectSeparator(window, seenSeq, serverDisconnectedAt)), animatedScroll)
        persistCursor()
    }

    private fun append(
        incoming: List<LineDto>,
        serverDisconnectedAt: Long? = null,
        adoptDeath: Boolean = true,
        animatedScroll: Boolean = false,
    ) {
        val seenSeq = lastSeq
        // iOS PR #216: collect only the new rows; the scrollback is copied
        // once, and not at all when nothing new arrived.
        val added = ArrayList<LineDto>(incoming.size)
        for (line in incoming) {
            // A prompt-only update can reuse a seq the scroll already showed,
            // or a later poll can repeat the death lines. Header changes still
            // run; the scroll does not gain a second copy.
            val fresh = line.seq > lastSeq
            val shownLine = presentable(line, live = fresh, adoptDeath = fresh && adoptDeath)
            if (fresh) {
                // A repeated seq is not the next chunk of a split line.
                canonicalReader.note(line.text, canonicalOwner())
                lastSeq = line.seq
                // Colour is walked on the raw line, including a prompt-only
                // line that `presentable` does not show (Android #12).
                absorbColour(line, shownLine)
            }
            if (shownLine == null) continue
            if (fresh) {
                exitScan.consume(textForExitScan(line, shownLine))
                added.add(shownLine)
            }
        }
        noteRoomExits()
        commitVitals()
        // A gap row is the only edit that is not "new rows on the end".
        val gapPending = serverDisconnectedAt != null || store.hasDisconnectMarker(character)
        if (added.isEmpty() && !gapPending) {
            persistCursor()
            return
        }
        val next = ArrayList<LineDto>(lines.size + added.size)
        next.addAll(lines)
        next.addAll(added)
        if (gapPending) {
            publishLines(trimmed(applyingDisconnectSeparator(next, seenSeq, serverDisconnectedAt)), animatedScroll)
        } else {
            val published = trimmed(next)
            // New rows on the end (or a chunk trim) are a change; skip the
            // element-by-element compare of the whole scrollback.
            val grew = published.size != lines.size || published.lastOrNull()?.id != lines.lastOrNull()?.id
            publishLines(published, animatedScroll, knownChanged = grew)
        }
        persistCursor()
    }

    /**
     * iOS `publishLines`: one assignment, with the separator already in
     * place. When a login or since batch brings a new disconnect separator
     * (or new lines after one not yet revealed), the reveal is armed in the
     * same update, so the transcript does not snap to the bottom first.
     */
    private fun publishLines(next: List<LineDto>, animatedScroll: Boolean, knownChanged: Boolean = false) {
        pruneColourStarts(next)
        val starts: Map<String, AnsiState> = if (colourStartsDirty) {
            colourStartsDirty = false
            HashMap(colourStarts)
        } else {
            current.colourStarts
        }
        if (!knownChanged && next == lines && starts === current.colourStarts) return
        val separatorId = if (animatedScroll) revealSeparatorId(lines, next) else null
        if (separatorId != null && separatorId != current.resumeSeparatorId) {
            ui { copy(lines = next, colourStarts = starts, resumeSeparatorId = separatorId, pendingResumeReveal = true) }
        } else {
            ui { copy(lines = next, colourStarts = starts) }
        }
    }

    /** Drops the carried SGR. The next replace walks every raw line again. */
    private fun resetColourCarry() {
        colourCarry = AnsiState.Initial
        if (colourStarts.isNotEmpty()) {
            colourStarts.clear()
            colourStartsDirty = true
        }
        if (current.colourStarts.isNotEmpty()) ui { copy(colourStarts = emptyMap()) }
    }

    /**
     * Advances through [raw] even when that line is not shown. A visible row
     * records the SGR at the start of its text. The stored text is not changed.
     */
    private fun absorbColour(raw: LineDto, shown: LineDto?) {
        val start = colourCarry
        colourCarry = Ansi.endingState(raw.text, start)
        if (shown == null || !shown.isServerLine) return
        colourStarts[shown.id] = start
        colourStartsDirty = true
    }

    /**
     * Forgets starts for rows the cap dropped. Surviving rows keep the start
     * they were given, which already includes prompts that were not shown.
     */
    private fun pruneColourStarts(next: List<LineDto>) {
        if (colourStarts.isEmpty()) return
        val used = HashSet<String>(next.size * 2)
        for (line in next) if (line.isServerLine) used.add(line.id)
        if (used.size == colourStarts.size) return
        if (colourStarts.keys.retainAll(used)) colourStartsDirty = true
    }

    /**
     * Separator that splits lines the reader had seen from lines this update
     * added. One already revealed is returned too; [publishLines] skips it by
     * id, so later catch-up does not replay the ease.
     */
    private fun revealSeparatorId(previous: List<LineDto>, next: List<LineDto>): String? {
        val previousIds = previous.mapTo(HashSet(previous.size)) { it.id }
        next.lastOrNull { it.isSeparator && it.id !in previousIds }?.let { return it.id }
        val index = next.indexOfLast { it.isSeparator }
        if (index < 0) return null
        val addedAfter = (index + 1 until next.size).any { next[it].isServerLine && next[it].id !in previousIds }
        return if (addedAfter) next[index].id else null
    }

    /** The transcript calls this once the ease to the bottom has finished (or was skipped). */
    fun finishResumeReveal(separatorId: String) {
        if (current.resumeSeparatorId != separatorId) return
        if (current.pendingResumeReveal) ui { copy(pendingResumeReveal = false) }
    }

    private fun cancelResumeReveal() {
        if (current.pendingResumeReveal) ui { copy(pendingResumeReveal = false) }
    }

    private fun shouldShow(line: LineDto): Boolean = !line.text.contains("Do you want text color")

    /** Publishes the listing the scanner committed, if it changed. */
    private fun noteRoomExits() {
        val scanned = exitScan.listing
        if (scanned != current.roomExits) ui { copy(roomExits = scanned) }
    }

    /** Drops a listing with the transcript it came from. */
    private fun forgetRoomExits() {
        exitScan.reset()
        if (current.roomExits != null) ui { copy(roomExits = null) }
    }

    // =====================================================================
    // HMV header, death, awards (port of IMSession `presentable` and friends)
    // =====================================================================

    /**
     * Drops the colour question and a line that is only an HMV prompt. A
     * prompt fused with other text keeps that text. The newest prompt in the
     * batch is remembered for the header. `live` is false while replacing a
     * buffer, so an old death or award does not flash. `adoptDeath` is false
     * for a login, resume, or full-buffer replay.
     */
    private fun presentable(line: LineDto, live: Boolean, adoptDeath: Boolean = true): LineDto? {
        if (!shouldShow(line)) return null
        if (RaidHandoffPayload.isHandoffLine(line.text, line.kind)) {
            noteRaidHandoff(line, live)
            return null
        }
        val stripped = HmvPrompt.strip(line.text)
        val announced = HmvPrompt.announcedAlarm(line.text)
        if (line.seq >= headerSeq) {
            val found = stripped.vitals
            if (found != null) {
                // Stun and incapacitated merge onto the prompt first. A dead
                // prompt from a backlog is dropped, and a living prompt
                // replaces every count, including an old DEAD.
                val merged = mergingDowned(found, announced)
                val header = adoptingHeaderPrompt(merged, adoptDeath)
                acceptHeader(line, header)
                if (header?.isDead == true) noteLiveDeathAdopted()
            } else if (announced != null) {
                val base = pendingVitals ?: vitals
                if (base != null && !base.isDead) acceptHeader(line, base.copy(condition = announced))
            }
        }
        noteDeath(line, live, stripped.vitals, adoptDeath)
        noteProgress(stripped.text, live)
        // iOS PR #215: with Show HMV in scrollback on, the prompt stays, with a
        // break after it when more text shares the line. Off drops it.
        if (stripped.vitals != null && showsHmvInScrollback()) {
            if (stripped.text.isEmpty()) return line
            val kept = HmvPrompt.keepingPrompt(line.text)
            return if (kept == line.text) line else line.copy(text = kept)
        }
        if (stripped.text.isEmpty()) return null
        if (stripped.text == line.text) return line
        return line.copy(text = stripped.text)
    }

    /** Off by default; a missing key is off and is not written. */
    private fun showsHmvInScrollback(): Boolean =
        playSwitches.isOn(character, PlaySwitch.ShowHmvInScrollback)

    /**
     * A live handoff (or a login/since replay still inside the join-token
     * window) opens landscape raid mode. Duplicate `(raid_id, join_token)`
     * pairs are ignored.
     */
    private fun noteRaidHandoff(line: LineDto, live: Boolean) {
        if (!current.signedIn) return
        val payload = RaidHandoffPayload.parse(line.text, line.kind) ?: return
        if (!live) {
            val age = System.currentTimeMillis() - line.at
            if (line.at <= 0L || age > RAID_HANDOFF_LAUNCH_WINDOW_MS) return
        }
        if (!launchedRaidKeys.add(payload.launchKey)) return
        val player = character?.trim().orEmpty().ifEmpty { name.trim() }.ifEmpty { "player" }
        val wsUrl = RaidHandoffPayload.resolveWsUrl(payload.wsUrl)
        ui {
            copy(
                pendingRaidLaunch = RaidLaunchRequest(
                    wsUrl = wsUrl,
                    raidId = payload.raidId,
                    joinToken = payload.joinToken,
                    roomId = payload.roomId,
                    playerName = player,
                    playerId = payload.playerId,
                ),
            )
        }
    }

    /** The root view calls this after it starts [net.nilgiri.imclient.raid.RaidActivity]. */
    fun consumePendingRaidLaunch() {
        if (current.pendingRaidLaunch != null) ui { copy(pendingRaidLaunch = null) }
    }

    /** Exits are read with the prompt removed, whether or not the log keeps it. */
    private fun textForExitScan(line: LineDto, shown: LineDto): String =
        if (showsHmvInScrollback()) HmvPrompt.strip(line.text).text else shown.text

    /** A dead prompt is current only for a live batch. A living one replaces the header. */
    private fun adoptingHeaderPrompt(found: HmvPrompt.Vitals, adoptDeath: Boolean): HmvPrompt.Vitals? {
        if (found.isDead) return if (adoptDeath) found else null
        return HmvPrompt.Vitals(found.hp, found.mana, found.moves, found.condition)
    }

    /**
     * The sequence gate (iOS PR #182): takes this line as the header only
     * when it is not older than the prompt already showing. Null clears a
     * backlog death only when that sentence is strictly newer.
     */
    private fun acceptHeader(line: LineDto, next: HmvPrompt.Vitals?) {
        if (next == null) {
            if (line.seq <= headerSeq) return
        } else {
            if (line.seq < headerSeq) return
        }
        headerSeq = line.seq
        pendingVitals = next
    }

    /**
     * Death is a header flag. The overlay waits until the batch commits. A
     * backlog does not set the flag or start the overlay. A sentence older
     * than the current prompt does not touch the header.
     */
    private fun noteDeath(line: LineDto, live: Boolean, prompt: HmvPrompt.Vitals?, adoptDeath: Boolean) {
        if (HmvPrompt.announcesDeath(line.text)) {
            if (line.seq < headerSeq) return
            if (adoptDeath) {
                val base = pendingVitals ?: vitals
                if (base != null && !base.isDead) {
                    acceptHeader(line, base.copy(condition = "DEAD"))
                } else {
                    headerSeq = line.seq
                }
                noteLiveDeathAdopted()
                // Nilgiri-Raid #26: already flashed in the 3D raid screen.
                if (live && !RaidBannerLedger.shared.suppressImDeath(line.text)) liveDeathInBatch = true
            } else {
                // The counts sitting with this sentence are the old death.
                acceptHeader(line, null)
            }
            return
        }
        if (live && adoptDeath && prompt?.isDead == true &&
            !RaidBannerLedger.shared.suppressImPromptDeath()
        ) {
            liveDeathInBatch = true
        }
    }

    private fun noteLiveDeathAdopted() {
        liveDeathEpoch += 1
        if (reentryDepth > 0) reentrySawLiveDeath = true
    }

    private fun noteProgress(text: String, live: Boolean) {
        if (!live) return
        // Nilgiri-Raid #26: skip awards already flashed in the 3D raid screen.
        liveProgress.addAll(RaidBannerLedger.shared.filterImProgress(text))
    }

    private fun commitProgress() {
        if (liveProgress.isEmpty()) return
        val notices = liveProgress.toList()
        liveProgress.clear()
        progressSerial += 1
        ui { copy(progressPulse = ProgressPulse.appending(progressSerial, notices, progressPulse)) }
    }

    /**
     * A stun or incapacitated sentence is not in the prompt. Keep that label
     * on the latest counts until the prompt names another downed state, or
     * hit points come back above zero.
     */
    private fun mergingDowned(prompt: HmvPrompt.Vitals, announced: String?): HmvPrompt.Vitals {
        if (prompt.isDead || prompt.alarm != null) return prompt
        val prior = pendingVitals ?: vitals
        val label = announced ?: prior?.heldDownedLabel ?: return prompt
        if (announced == null && prior != null && prompt.hp > prior.hp && prompt.hp > 0) return prompt
        return prompt.copy(condition = label)
    }

    private fun pulseDeathBanner() {
        val now = System.nanoTime() / 1_000_000
        val last = deathBannerAtMs
        if (last != null && now - last < DEATH_BANNER_DEBOUNCE_MS) return
        deathBannerAtMs = now
        ui { copy(deathBannerId = deathBannerId + 1) }
    }

    private fun commitVitals() {
        val died = liveDeathInBatch
        liveDeathInBatch = false
        val found = pendingVitals
        if (found != null) {
            pendingVitals = null
            val owner = character ?: name
            if (vitals != found) {
                vitals = found
                if (owner.isNotEmpty()) store.setHmv(owner, found.stored, owner)
            }
            onVitalsCommitted(owner, found)
        }
        // Flash when this batch died and no later prompt shows them alive.
        val stillDead = vitals?.isDead ?: true
        if (died && stillDead) pulseDeathBanner()
        commitProgress()
    }

    /** The bar is shared; the roster keeps this character's own copy (iOS PR #182). */
    private fun onVitalsCommitted(owner: String, found: HmvPrompt.Vitals) {
        if (owner.isEmpty()) return
        val key = characterKey(owner)
        val slot = held[key] ?: return
        held[key] = slot.copy(vitals = found, headerSeq = headerSeq)
    }

    private fun restoreVitals() {
        val owner = character ?: name
        if (owner.isEmpty()) return
        savedVitals(owner)?.let {
            vitals = it
            return
        }
        // Relaunch is not a live death. Drop saved DEAD counts.
        val raw = store.hmv(owner) ?: return
        val heldName = store.hmvName(owner) ?: return
        if (!heldName.equals(owner, ignoreCase = true)) return
        val found = HmvPrompt.Vitals.parse(raw) ?: return
        if (found.isDead) store.clearHmv(owner)
    }

    /** Living prompt saved for [owner]. A stored DEAD is not current. */
    private fun savedVitals(owner: String): HmvPrompt.Vitals? {
        if (owner.isEmpty()) return null
        val raw = store.hmv(owner) ?: return null
        val heldName = store.hmvName(owner) ?: return null
        if (!heldName.equals(owner, ignoreCase = true)) return null
        val found = HmvPrompt.Vitals.parse(raw) ?: return null
        return if (found.isDead) null else found
    }

    /** Login, resume, or creation is about to apply its backlog. */
    private fun beginReentry() {
        if (reentryDepth == 0) reentrySawLiveDeath = false
        reentryDepth += 1
    }

    /** The backlog was applied. A DEAD header this entry did not confirm live is dropped. */
    private fun endReentry() {
        if (reentryDepth <= 0) return
        reentryDepth -= 1
        if (reentryDepth != 0) return
        if (!reentrySawLiveDeath) clearStaleDeath()
        reentrySawLiveDeath = false
        didApplyEntryBacklog = true
    }

    /** The attempt failed before a backlog was applied. Leave the header. */
    private fun cancelReentry() {
        if (reentryDepth <= 0) return
        reentryDepth -= 1
        if (reentryDepth != 0) return
        reentrySawLiveDeath = false
    }

    /** Removes a DEAD header and its saved copy. A living prompt is kept. */
    private fun clearStaleDeath() {
        if (vitals?.isDead != true) return
        vitals = null
        pendingVitals = null
        store.clearHmv(character ?: name)
    }

    /**
     * The login echo becomes the character on screen. A different character
     * gets their own header and a fresh seq gate (iOS PR #182), so the
     * previous session's higher seq cannot block this one's prompts.
     */
    private fun adoptCharacter(next: String?) {
        val previous = character
        canonicalReader.reset(next?.let { characterKey(it) }.orEmpty())
        character = next
        if (next.isNullOrEmpty()) return
        if (previous != null && !previous.equals(next, ignoreCase = true)) {
            restoreHeader(next)
            return
        }
        val heldName = store.hmvName(next) ?: return
        if (heldName.equals(next, ignoreCase = true)) return
        vitals = null
        headerSeq = 0
        store.clearHmv(next)
    }

    /** Shows [owner]'s own prompt, or clears the bar, with the seq gate back at zero. */
    private fun restoreHeader(owner: String) {
        pendingVitals = null
        liveDeathInBatch = false
        headerSeq = 0
        vitals = heldVitals(owner) ?: savedVitals(owner)
    }

    /** Living vitals held in memory for [owner]. */
    private fun heldVitals(owner: String): HmvPrompt.Vitals? =
        held[characterKey(owner)]?.vitals?.takeIf { !it.isDead }

    /**
     * iOS PR #216: past [MAX_LINES] the oldest server lines drop in one chunk
     * down to [TRIM_FLOOR_LINES], so the next few hundred appends keep the same
     * first row instead of shifting the whole list on every line. Separators
     * stay, in order, and no text is rewritten.
     */
    private fun trimmed(source: List<LineDto>): List<LineDto> {
        if (source.size <= MAX_LINES) return source
        var drop = source.size - TRIM_FLOOR_LINES
        val kept = ArrayList<LineDto>(TRIM_FLOOR_LINES + 1)
        for (line in source) {
            if (drop > 0 && line.isServerLine) {
                drop--
                continue
            }
            kept.add(line)
        }
        return kept
    }

    private fun noteDisconnect() {
        if (token == null || sessionId == null) return
        val owner = character
        if (store.hasDisconnectMarker(owner)) return
        store.setDisconnectMarker(owner, System.currentTimeMillis(), lastSeq, owner ?: name, serverMs = null)
    }

    private fun isNewerServerInstant(owner: String?, reportedMs: Long): Boolean {
        if (reportedMs <= 0) return false
        val shown = store.shownDisconnectMs(owner) ?: return true
        return reportedMs > shown
    }

    /**
     * Places one local separator after the last server line the user had
     * already seen. A login or since `disconnectedAt` newer than the last
     * separator is enough; the device clock is the fallback. The separator is
     * not a server seq, so `lastSeq` stays the since cursor.
     */
    private fun applyingDisconnectSeparator(
        source: List<LineDto>,
        seenSeq: Long,
        serverDisconnectedAt: Long?,
    ): List<LineDto> {
        val owner = character
        val reportedMs = serverDisconnectedAt?.takeIf { it > 0 }
        if (store.hasDisconnectMarker(owner)) {
            val heldName = store.disconnectName(owner)
            if (heldName.isNotEmpty() && !heldName.equals(owner ?: name, ignoreCase = true)) {
                store.clearDisconnectMarker(owner)
            }
        }
        if (store.hasDisconnectMarker(owner)) {
            if (reportedMs != null && isNewerServerInstant(owner, reportedMs)) {
                store.setDisconnectServerMs(owner, reportedMs)
            }
        } else if (reportedMs != null && isNewerServerInstant(owner, reportedMs) && seenSeq > 0) {
            // Server restart or a drop this process never observed.
            store.setDisconnectMarker(owner, reportedMs, seenSeq, owner ?: name, reportedMs)
        }
        if (!store.hasDisconnectMarker(owner)) return source
        val disconnectSeq = store.disconnectSeq(owner)
        val hasNewLine = source.any { it.isServerLine && it.seq > disconnectSeq }
        val hasAnchor = source.any { it.isServerLine && it.seq <= disconnectSeq }
        // Device-only gaps wait for a line after the drop.
        if (!hasNewLine && (store.disconnectServerMs(owner) == null || !hasAnchor)) return source
        val serverMs = store.disconnectServerMs(owner)
        val atMs = serverMs ?: store.disconnectAtMs(owner) ?: System.currentTimeMillis()
        val stamp = DisconnectSeparator.stamp(atMs)
        val afterSeen = source.indexOfLast { it.isServerLine && it.seq <= disconnectSeq }
        val insertAt = if (afterSeen >= 0) afterSeen + 1 else 0
        val alreadyShown = source.any { it.isSeparator && it.text == stamp }
        if ((insertAt < source.size && source[insertAt].isSeparator) || alreadyShown) {
            serverMs?.let { store.setShownDisconnectMs(owner, it) }
            store.clearDisconnectMarker(owner)
            return source
        }
        val next = source.toMutableList()
        next.add(
            insertAt,
            LineDto(
                seq = -1,
                at = atMs,
                kind = LineDto.KIND_SEPARATOR,
                text = stamp,
                localId = "separator-$disconnectSeq-$stamp",
            ),
        )
        serverMs?.let { store.setShownDisconnectMs(owner, it) }
        store.clearDisconnectMarker(owner)
        return next
    }

    // =====================================================================
    // Menu flag
    // =====================================================================

    /** `menu` wins when both fields arrive. `state` is `menu` or `playing`. */
    /**
     * True when a live `menu` / `state` flag was applied. A `disconnected`
     * or `closed` state (never expected, handled defensively) marks the
     * session detached and leaves the menu flag alone.
     */
    private fun applyArrivedMenu(menu: Boolean?, state: String?, whenAbsent: MenuWhenAbsent): Boolean {
        if (isDeadState(state)) {
            markDetached(null)
            return false
        }
        val wasMenu = atMenu
        applyMenuValue(menu, state, whenAbsent)
        noteMenuTransition(wasMenu)
        val folded = state?.trim()?.lowercase()
        return menu != null || folded == "menu" || folded == "playing"
    }

    private fun isDeadState(state: String?): Boolean =
        state?.trim()?.lowercase() in DEAD_STATES

    /**
     * Entering the menu remembers which live death had already happened.
     * Leaving it drops a DEAD header from before the menu unless a live line
     * said dead again since.
     */
    private fun noteMenuTransition(wasMenu: Boolean) {
        if (atMenu && !wasMenu) menuDeathEpoch = liveDeathEpoch
        if (wasMenu && !atMenu && liveDeathEpoch == menuDeathEpoch) clearStaleDeath()
    }

    private fun applyMenuValue(menu: Boolean?, state: String?, whenAbsent: MenuWhenAbsent) {
        when {
            menu != null -> atMenu = menu
            state != null -> when (state.trim().lowercase()) {
                "menu" -> atMenu = true
                "playing" -> atMenu = false
                else -> applyAbsentMenu(whenAbsent)
            }
            else -> applyAbsentMenu(whenAbsent)
        }
    }

    private fun applyAbsentMenu(whenAbsent: MenuWhenAbsent) {
        when (whenAbsent) {
            MenuWhenAbsent.Menu -> atMenu = true
            MenuWhenAbsent.Playing -> atMenu = false
            MenuWhenAbsent.Keep -> Unit
        }
    }

    private fun noteMenuFlag(data: String) {
        val obj = JsonFields.parseObject(api.json, data) ?: return
        applyArrivedMenu(JsonFields.strictBool(obj, "menu"), JsonFields.string(obj, "state"), MenuWhenAbsent.Keep)
    }

    private fun responseClosed(data: String): Boolean {
        val obj = JsonFields.parseObject(api.json, data) ?: return false
        return JsonFields.strictBool(obj, "closed") == true
    }

    // =====================================================================
    // Detached restore (imserver PR #203, iOS PR #188)
    // =====================================================================

    /**
     * Scrollback stays; the command bar comes down. A null reason keeps a
     * wizlock sentence that is already showing.
     */
    private fun markDetached(reason: String?) {
        val text = ServerErrors.bannerText(reason)
        val next = text ?: current.detachReason?.takeIf { it.isNotBlank() } ?: DETACHED_REASON
        ui { copy(detached = true, detachReason = next) }
        if (!current.reconnecting) status = next
    }

    /** The MUD is attached again. Backoff resets. The transcript is not rewritten. */
    private fun clearDetached() {
        reconnectAttempt = 0
        reconnectNotBeforeMs = 0L
        if (!current.detached && current.detachReason == null) return
        ui { copy(detached = false, detachReason = null) }
    }

    /**
     * Posts `/v1/login` for the on-screen detached session. Only an explicit
     * Log in reaches this (iOS PR #224). Overlapping calls share one attempt.
     */
    private suspend fun reconnectDetached(bypassBackoff: Boolean) {
        if (!isDetached) return
        if (token == null || sessionId == null) return
        if (reconnectInFlight) {
            if (!bypassBackoff) return
            val generation = screenGeneration
            while (reconnectInFlight) delay(50)
            if (generation != screenGeneration || !isDetached || token == null) return
        }
        if (!bypassBackoff && System.currentTimeMillis() < reconnectNotBeforeMs) return
        character?.takeIf { it.isNotEmpty() }?.let { if (!name.equals(it, ignoreCase = true)) name = it }
        if (password.isEmpty()) {
            val saved = resolvedPassword(character ?: name)
            if (saved.isNotEmpty()) {
                password = saved
                passwordOwner = character ?: name
            }
        }
        if (password.isEmpty()) {
            // No saved password. Leave the stored token so the next login can
            // resume, and do not make them open Unlink to reach the form.
            stopLive()
            token = null
            status = "Enter the password to reconnect."
            return
        }
        val generation = screenGeneration
        reconnectInFlight = true
        ui { copy(reconnecting = true) }
        status = current.reconnectBannerText
        try {
            passwordLogin()
        } finally {
            reconnectInFlight = false
            ui { copy(reconnecting = false) }
            if (isDetached && generation == screenGeneration) status = current.reconnectBannerText
        }
        if (generation != screenGeneration) return
        if (isDetached) {
            reconnectAttempt += 1
            val waitMs = (1_000L shl minOf(reconnectAttempt, 5)).coerceAtMost(RECONNECT_BACKOFF_MAX_MS)
            reconnectNotBeforeMs = System.currentTimeMillis() + waitMs
            // Stay on the scrollback. The poll must not retry the login.
            stopLive()
        } else {
            reconnectAttempt = 0
            reconnectNotBeforeMs = 0L
        }
    }

    /** Prefer the server's `message` on the banner. [fallback] is the `error` code. */
    private fun loginFailureBanner(body: String, fallback: String): String =
        ServerErrors.bannerText(ServerErrors.messageField(api.json, body))
            ?: fallback.trim().ifEmpty { "Could not reconnect." }

    /**
     * `409 not_connected` (imserver PR #203) or a legacy `500` whose error
     * says `not connected`. False for everything else, including a device-limit 409.
     */
    private fun notConnectedFailure(e: HttpFailure): Boolean {
        val folded = e.message.trim().lowercase()
        val mentions = folded == "not_connected" || folded.contains("not connected")
        return (e.status == 409 || e.status == 500) && mentions
    }

    /** True when this refusal means the MUD socket is gone. Marks the session detached. */
    private fun noteNotConnected(e: HttpFailure): Boolean {
        if (!notConnectedFailure(e)) return false
        markDetached(ServerErrors.bannerText(e.serverMessage) ?: "Not connected to the game.")
        return true
    }

    /**
     * `POST /input`. A dead MUD (`409 not_connected`, legacy `500 not
     * connected`, `410`) drops the command bar for the Reconnect banner and
     * starts one re-login; `401` / `403` / `404` route through the rejected
     * path. Either way the result is null, so nothing is dropped silently.
     */
    private suspend fun postInput(text: String): String? {
        try {
            return post(ImServer.Paths.INPUT, buildJsonObject { put("text", text) })
        } catch (e: HttpFailure) {
            if (noteNotConnected(e)) {
                stopLive()
                return null
            }
            when (e.status) {
                410 -> {
                    markDetached(null)
                    stopLive()
                    return null
                }
                401, 403, 404 -> {
                    stopLive()
                    handleRejectedSession(thenLogin = true)
                    return null
                }
            }
            throw e
        }
    }

    /**
     * `event: disconnected` on the live stream: the gap row the since path
     * uses, the banner, then one re-login. Game lines are not rewritten.
     */
    private fun noteStreamDisconnected(event: SseEvent.Disconnected) {
        if (event.disconnectedAt == null) noteDisconnect()
        if (lines.isNotEmpty()) lines = applyingDisconnectSeparator(lines, lastSeq, event.disconnectedAt)
        markDetached(event.message)
        // No re-login and no poll while the game is down. Reconnect opens login.
        stopLive()
    }

    /**
     * Where a login left the character when `menu` and `state` were absent.
     * Only the lines this login returned are read; the pre-restart scrollback
     * still has in-game prompts that must not count as playing.
     */
    private fun menuFallback(loginLines: List<LineDto>, wasDetached: Boolean, resumed: Boolean?): MenuWhenAbsent {
        inferredMenu(loginLines)?.let { return it }
        // A detached reconnect with no flags is the combined restart: the menu.
        if (wasDetached) return MenuWhenAbsent.Menu
        return if (resumed == true) MenuWhenAbsent.Playing else MenuWhenAbsent.Menu
    }

    /** Last matching line wins: `Make your choice:` is the menu; a prompt or the entry echo is playing. */
    private fun inferredMenu(source: List<LineDto>): MenuWhenAbsent? {
        var decision: MenuWhenAbsent? = null
        for (line in source) {
            if (!line.isServerLine) continue
            for (part in Ansi.strip(line.text).split('\n')) {
                val plain = part.trim()
                if (plain.isEmpty()) continue
                when {
                    plain.contains("make your choice", ignoreCase = true) -> decision = MenuWhenAbsent.Menu
                    plain.contains("into the game.", ignoreCase = true) -> decision = MenuWhenAbsent.Playing
                    PLAYING_PROMPT.containsMatchIn(plain) -> decision = MenuWhenAbsent.Playing
                }
            }
        }
        return decision
    }

    private fun arrivalAnnouncement(who: String, resumed: Boolean?): String = when {
        atMenu -> "At the menu as $who."
        resumed == true -> "Resumed $who."
        else -> "Playing as $who"
    }

    // =====================================================================
    // Persistence
    // =====================================================================

    private fun hydrateSavedSession() {
        val owner = character ?: name
        if (owner.isEmpty()) return
        if (token == null) token = secrets.token(owner)
        if (sessionId == null) sessionId = secrets.sessionId(owner)
        if (character == null && token != null) {
            character = owner
            lastSeq = store.lastSeq(owner)
        }
    }

    private fun persistAccount() {
        val owner = character ?: name
        if (owner.isNotEmpty()) {
            token?.takeIf { it.isNotEmpty() }?.let { secrets.setToken(owner, it) }
            sessionId?.takeIf { it.isNotEmpty() }?.let { secrets.setSessionId(owner, it) }
            if (password.isNotEmpty()) secrets.setPassword(owner, password)
        }
        if (name.isNotEmpty()) {
            store.name = name
            ui { copy(savedName = name) }
        }
        character?.takeIf { it.isNotEmpty() }?.let {
            store.character = it
            rememberCharacter(it)
        }
        persistCursor()
        ui { copy(savedTokenAvailable = token != null && sessionId != null) }
        snapshotActive()
    }

    private fun persistCursor() {
        store.setLastSeq(character, lastSeq)
    }

    private fun clearSessionSecrets() {
        val owner = character ?: name
        if (owner.isNotEmpty()) {
            secrets.setToken(owner, null)
            secrets.setSessionId(owner, null)
        }
        ui { copy(savedTokenAvailable = false) }
    }

    /** The form password for the on-screen character, else the roster copy, else the secret store. */
    private fun resolvedPassword(owner: String): String {
        if (owner.isEmpty()) return password
        val stored = held[characterKey(owner)]?.password.orEmpty()
        val saved = secrets.password(owner).orEmpty()
        if (current.addingCharacter) return stored.ifEmpty { saved }
        if (character?.equals(owner, ignoreCase = true) == true && password.isNotEmpty()) return password
        return stored.ifEmpty { saved }
    }

    // =====================================================================
    // Helpers
    // =====================================================================

    private suspend fun post(action: String, body: JsonObject): String {
        val sid = sessionId
        val bearer = token
        if (sid == null || bearer == null) throw HttpFailure(0, "No session to update.")
        return api.sessionPost(sid, bearer, action, body)
    }

    private fun nameMatchesHeld(): Boolean {
        val saved = current.savedName
        if (saved.isNotEmpty() && name.equals(saved, ignoreCase = true)) return true
        return character?.equals(name, ignoreCase = true) == true
    }

    /**
     * DNS, connection refused, timeout, and TLS failures are the proxy dialog.
     * No network at all, and cancellation, are not.
     */
    private fun transportOutage(e: IOException): OutageKind? {
        if (!network.isOnline()) return null
        return when (e) {
            is UnknownHostException,
            is ConnectException,
            is NoRouteToHostException,
            is InterruptedIOException,
            is SSLException,
            -> OutageKind.Proxy
            else -> null
        }
    }

    private fun failureMessage(e: Exception): String = when (e) {
        is HttpFailure -> e.message
        else -> if (!network.isOnline()) {
            "No network connection."
        } else {
            e.message?.takeIf { it.isNotBlank() } ?: "Could not reach the IM server."
        }
    }

    companion object {
        /** Longest wait between automatic re-logins of a detached session. */
        private const val RECONNECT_BACKOFF_MAX_MS = 30_000L

        /** `state` values that mean the MUD is not attached. */
        private val DEAD_STATES = setOf("disconnected", "closed", "detached", "dead")

        /** An HMV prompt, `<12h 34m 56v`: the reader is in the game. */
        private val PLAYING_PROMPT = Regex("""<\s*-?\d+h\s+-?\d+m\s+-?\d+v""")

        private const val NOT_CONNECTED_COPY = "Not connected to the game."

        /** How long each delete step waits for the game's answer. */
        private const val DELETE_STEP_TIMEOUT_MS = 15_000L

        /** [deleteStep] result when the session closed instead of answering. */
        private const val DELETE_STEP_CLOSED = "\u0000closed"

        /** iOS `trimmed`: the transcript keeps the newest 4000 server lines. */
        const val MAX_LINES = 4000
        const val POLL_INTERVAL_MS = 2_000L
        /** Since poll while the stream is open (iOS PR #216). */
        const val LIVE_HEARTBEAT_MS = 30_000L
        /** A chunk trim past [MAX_LINES] stops here (iOS PR #216). */
        const val TRIM_FLOOR_LINES = 3_500
        const val STREAM_RETRY_MIN_MS = 1_000L
        const val STREAM_RETRY_MAX_MS = 30_000L
        private const val LIVE_STATUS = "Live. Full transcript while the app is open."
        private const val STREAM_DROPPED_STATUS = "Live stream dropped; polling catch-up."
        private const val COMMAND_HISTORY_LIMIT = 100

        /** iOS: a prompt and the death sentence within 2.5 s start one overlay. */
        private const val DEATH_BANNER_DEBOUNCE_MS = 2_500L

        /** Join tokens last 60 s; a slightly wider window covers login replay. */
        private const val RAID_HANDOFF_LAUNCH_WINDOW_MS = 120_000L

        /** `say` plus [text], unless it already is a `say` line (any case). */
        fun sayLine(text: String): String {
            val trimmed = text.trim()
            val folded = trimmed.lowercase()
            return if (folded == "say" || folded.startsWith("say ")) trimmed else "say $trimmed"
        }

        /** TinTin++ `;` separator, as iOS `CommandSeparator.pieces`. */
        fun commandPieces(line: String): List<String> =
            line.split(';').map { it.trim() }.filter { it.isNotEmpty() }
    }
}
