package net.nilgiri.imclient.session

import android.content.Context
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.nilgiri.imclient.data.local.NetworkMonitor
import net.nilgiri.imclient.data.local.SessionSecrets
import net.nilgiri.imclient.data.local.SessionStore
import net.nilgiri.imclient.data.model.DEVICE_FULL_MESSAGE
import net.nilgiri.imclient.data.model.DisconnectSeparator
import net.nilgiri.imclient.data.model.JsonFields
import net.nilgiri.imclient.data.model.LineDto
import net.nilgiri.imclient.data.model.LoginResponse
import net.nilgiri.imclient.data.model.OutageKind
import net.nilgiri.imclient.data.model.ServerErrors
import net.nilgiri.imclient.data.model.SinceResponse
import net.nilgiri.imclient.data.network.HttpFailure
import net.nilgiri.imclient.data.network.ImApiClient
import net.nilgiri.imclient.data.network.ImServer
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
    private var didRestore = false
    private var didAutoLogin = false
    private var desiredParked = false
    private var parkApplying = false
    private var lastParkOK = true
    private var pendingUnpark = false
    private val parkWaiters = mutableListOf<CompletableDeferred<Unit>>()

    /** Bumped in [stopLive]. A since that started earlier belongs to the old session. */
    private var liveEpoch = 0
    private var pollJob: Job? = null

    /** Process is in the foreground. Set by the lifecycle observer. */
    @Volatile
    var inForeground: Boolean = true
        private set

    private sealed interface OutageFollowUp {
        data object Login : OutageFollowUp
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
        val storedCharacter = store.activeCharacter ?: store.character
        val activeName = storedCharacter ?: storedName
        var initialPassword = ""
        if (activeName.isNotEmpty()) {
            secrets.password(activeName)?.let {
                initialPassword = it
                passwordOwner = activeName
            }
        }
        ui {
            copy(
                name = activeName,
                savedName = activeName,
                character = storedCharacter,
                password = initialPassword,
            )
        }
        if (storedCharacter != null) {
            token = secrets.token(storedCharacter)
            sessionId = secrets.sessionId(storedCharacter)
            lastSeq = store.lastSeq(storedCharacter)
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
        scope.launch { restoreOnLaunchInternal() }
    }

    fun login() {
        if (current.busy) return
        scope.launch { loginInternal() }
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
    fun submitCommand(typed: String) {
        val text = typed.trim()
        if (text.isEmpty() || atMenu) return
        rememberCommand(text)
        val pieces = commandPieces(text)
        if (pieces.isEmpty()) return
        scope.launch {
            for (piece in pieces) {
                if (atMenu) return@launch
                sendLine(piece)
            }
        }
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
     * `closeMud = true` sends `POST /close` and unlinks this character.
     * `false` parks and returns to the login screen, keeping the stored bearer
     * so "Resume parked session" reattaches.
     */
    fun logout(closeMud: Boolean) {
        scope.launch { logoutInternal(closeMud) }
    }

    // =====================================================================
    // Login and resume
    // =====================================================================

    private suspend fun restoreOnLaunchInternal() {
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
                ResumeOutcome.Detached -> autoPasswordLogin()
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
                    ResumeOutcome.Detached -> Unit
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
        }
    }

    private suspend fun passwordLogin() {
        ui { copy(characterMissing = false) }
        if (name.isEmpty()) return
        if (password.isEmpty()) {
            token = null
            status = "Enter the password to reattach the parked character."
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
            if (includeSince) put("since", lastSeq)
        }
        val result = try {
            api.login(body)
        } catch (e: IOException) {
            val kind = transportOutage(e)
            if (kind != null) {
                didAutoLogin = false
                reportOutage(kind)
                return
            }
            status = failureMessage(e)
            return
        }
        OutageKind.http(api.json, result.status, result.body)?.let { kind ->
            // Leave the stored pair in place. Retry resumes it.
            didAutoLogin = false
            reportOutage(kind)
            return
        }
        if (result.status == 409 && ServerErrors.isDeviceLimit(api.json, result.body)) {
            // No session was created. Do not /close, and do not drop whoever is on screen.
            status = DEVICE_FULL_MESSAGE
            return
        }
        if (result.status == 401) {
            // Wrong password leaves the parked session alone. Do not close it.
            val message = ServerErrors.errorField(api.json, result.body) ?: "Login failed (401)"
            status = message
            ui { copy(characterMissing = ServerErrors.indicatesMissingCharacter(message)) }
            atMenu = false
            ui { copy(menuBusy = false) }
            stopLive()
            token = null
            return
        }
        if (result.status != 200) {
            val message = ServerErrors.errorField(api.json, result.body) ?: "Login failed (${result.status})"
            status = message
            ui {
                copy(
                    characterMissing = ServerErrors.indicatesMissingCharacter(message) || result.status == 404,
                    menuBusy = false,
                )
            }
            atMenu = false
            token = null
            return
        }
        val login = LoginResponse.parse(api.json, result.body)
        if (login == null) {
            status = "Login failed."
            return
        }
        val previous = character
        val switching = previous != null && !previous.equals(login.character, ignoreCase = true)
        if (switching) {
            stopLive()
            lines = emptyList()
            lastSeq = 0
        }
        character = login.character
        token = login.token
        sessionId = login.sessionId
        ui { copy(parked = login.parked ?: false, savedName = name) }
        // A fresh login stops on the menu. A resumed reattach is linkdead:
        // stay in the game unless the server still says menu.
        applyArrivedMenu(
            login.menu,
            login.state,
            if (login.resumed == true) MenuWhenAbsent.Playing else MenuWhenAbsent.Menu,
        )
        val serverDisconnectedAt = if (login.resumed == false) null else login.disconnectedAt
        if (login.resumed == false) {
            store.clearDisconnectMarker(character)
            store.clearShownDisconnect(character)
        }
        if (!switching && login.resumed == true && includeSince) {
            append(login.lines.orEmpty(), serverDisconnectedAt)
        } else {
            replaceTranscript(
                login.lines.orEmpty(),
                serverDisconnectedAt,
                trustCursor = !switching && login.resumed != false && nameMatchesHeld(),
            )
            if (includeSince && lines.isEmpty()) {
                lastSeq = 0
                persistCursor()
            }
        }
        persistAccount()
        settleAfterResume(arrivalAnnouncement(login.character, login.resumed))
    }

    /**
     * The bearer never expires. Prefer GET since, then unpark, before logging in again.
     * A detached restore has already placed the divider; the caller logs in next.
     */
    private suspend fun resumeDirect(): ResumeOutcome {
        val outcome = fetchSince()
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

    private suspend fun fetchSince(): ResumeOutcome {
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
                    replaceTranscript(since.lines, since.disconnectedAt)
                } else {
                    append(since.lines, since.disconnectedAt)
                }
                applyArrivedMenu(since.menu, since.state, MenuWhenAbsent.Keep)
                when {
                    since.closed && since.resumed == true -> ResumeOutcome.Detached
                    since.closed -> ResumeOutcome.Closed
                    else -> ResumeOutcome.Ready
                }
            }
            401, 403, 404 -> ResumeOutcome.Rejected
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
        val outcome = fetchSince()
        if (epoch != liveEpoch || sessionId != owner) return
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
                // A login is already reattaching this restore. Don't drop the bearer.
                if (didAutoLogin) return
                stopLive()
                scope.launch { autoPasswordLogin() }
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

    /** One automatic re-login per failed resume. A ready since arms it again. */
    private suspend fun autoPasswordLogin() {
        if (didAutoLogin) {
            token = null
            showLoginAfterSessionLoss("Could not reattach the parked session.")
            return
        }
        passwordLogin()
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
        val closingMenu = value && atMenu
        ui { copy(parked = value) }
        if (value && !closingMenu) noteDisconnect()
        // A menu park is about to drop the session. Leave the stored token
        // unset so a kill during the request cannot resume it.
        if (token != null && sessionId != null && !closingMenu) persistAccount()
        return try {
            val data = post(ImServer.Paths.PARK, buildJsonObject { put("parked", value) })
            // Unlink during this request already returned to the login screen.
            if (token == null) return true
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
                "Live. Full transcript while the app is open."
            }
            true
        } catch (e: Exception) {
            if (e !is IOException && e !is HttpFailure) throw e
            if (token == null) return true
            if (closingMenu) menuExit = false
            status = failureMessage(e)
            false
        }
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
        showLoginAfterSessionLoss("MUD session closed (idle, unlink, or logout).")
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
        if (thenLogin) autoPasswordLogin()
        return false
    }

    /** Menu quit, or park while the menu is up (`{"closed":true}`). */
    private fun finishMenuUnlink() {
        menuExit = false
        retireActiveCharacter("Unlinked. The MUD session is closed.")
    }

    private suspend fun logoutInternal(closeMud: Boolean) {
        if (closeMud) {
            stopLive()
            try {
                post(ImServer.Paths.CLOSE, JsonObject(emptyMap()))
            } catch (e: Exception) {
                if (e !is IOException && e !is HttpFailure) throw e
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

    /** Drops the bearer for the character on screen. The password stays. */
    private fun forgetActiveToken() {
        stopLive()
        clearSessionSecrets()
        token = null
        sessionId = null
        ui { copy(savedTokenAvailable = false) }
    }

    /** The on-screen character's MUD session is closed. Back to the login form. */
    private fun retireActiveCharacter(statusMessage: String) {
        val retiring = character
        val retiringPassword = resolvedPassword(retiring ?: name)
        stopLive()
        if (!retiring.isNullOrEmpty() && retiringPassword.isNotEmpty()) {
            secrets.setPassword(retiring, retiringPassword)
        }
        clearSessionSecrets()
        lines = emptyList()
        lastSeq = 0
        menuExit = false
        token = null
        sessionId = null
        ui {
            copy(
                atMenu = false,
                menuBusy = false,
                parked = false,
                savedTokenAvailable = false,
                commandHistory = emptyList(),
            )
        }
        showLoginAfterSessionLoss(statusMessage)
    }

    /** Multi-character picker is a later milestone: with one character, go to login. */
    private fun showLoginAfterSessionLoss(statusMessage: String) {
        val who = character
        if (!who.isNullOrEmpty()) name = who
        character = null
        token = null
        sessionId = null
        store.character = null
        store.activeCharacter = null
        status = statusMessage
    }

    // =====================================================================
    // Input, menu, password
    // =====================================================================

    private suspend fun sendLine(text: String) {
        val line = text.trim()
        if (line.isEmpty() || atMenu) return
        menuExit = false
        try {
            val data = post(ImServer.Paths.INPUT, buildJsonObject { put("text", line) })
            noteMenuFlag(data)
        } catch (e: Exception) {
            if (e !is IOException && e !is HttpFailure) throw e
            status = failureMessage(e)
        }
    }

    private suspend fun chooseMenuInternal(choice: String) {
        if (!atMenu || current.menuBusy) return
        if (choice != "0" && choice != "1") return
        ui { copy(menuBusy = true) }
        menuExit = choice == "0"
        try {
            val data = post(ImServer.Paths.INPUT, buildJsonObject { put("text", choice) })
            // A since poll may have already dropped this menu session.
            if (token == null) return
            if (responseClosed(data)) {
                finishMenuUnlink()
                return
            }
            noteMenuFlag(data)
            if (choice == "0" && atMenu) menuExit = false
        } catch (e: Exception) {
            if (e !is IOException && e !is HttpFailure) throw e
            if (choice == "0" && token != null) menuExit = false
            if (token != null) status = failureMessage(e)
        } finally {
            ui { copy(menuBusy = false) }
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
                if (owner.isNotEmpty()) secrets.setPassword(owner, newPassword)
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
    // Live updates (since poll)
    // =====================================================================

    private fun startLive() {
        stopLive()
        pollJob = scope.launch {
            while (isActive) {
                catchUp()
                delay(POLL_INTERVAL_MS)
            }
        }
    }

    private fun stopLive() {
        // Bump before cancel so a response that already arrived still sees it.
        liveEpoch += 1
        pollJob?.cancel()
        pollJob = null
    }

    // =====================================================================
    // Transcript buffer
    // =====================================================================

    private fun replaceTranscript(
        incoming: List<LineDto>,
        serverDisconnectedAt: Long?,
        trustCursor: Boolean = true,
    ) {
        // Another character's saved cursor is not a gap in this transcript.
        val seenSeq = if (trustCursor) lastSeq else 0L
        val shown = ArrayList<LineDto>(incoming.size)
        var maxSeq = 0L
        for (line in incoming) {
            if (line.seq > maxSeq) maxSeq = line.seq
            if (shouldShow(line)) shown.add(line)
        }
        lastSeq = maxSeq
        val window = if (shown.size > MAX_LINES) shown.subList(shown.size - MAX_LINES, shown.size) else shown
        lines = trimmed(applyingDisconnectSeparator(window, seenSeq, serverDisconnectedAt))
        persistCursor()
    }

    private fun append(incoming: List<LineDto>, serverDisconnectedAt: Long? = null) {
        val seenSeq = lastSeq
        val next = ArrayList(lines)
        for (line in incoming) {
            // A repeated seq (poll and stream overlap) is not shown twice.
            if (line.seq <= lastSeq) continue
            lastSeq = line.seq
            if (shouldShow(line)) next.add(line)
        }
        val updated = trimmed(applyingDisconnectSeparator(next, seenSeq, serverDisconnectedAt))
        if (updated != lines) lines = updated
        persistCursor()
    }

    private fun shouldShow(line: LineDto): Boolean = !line.text.contains("Do you want text color")

    private fun trimmed(source: List<LineDto>): List<LineDto> {
        if (source.size <= MAX_LINES) return source
        val copy = source.toMutableList()
        var excess = copy.size - MAX_LINES
        val iterator = copy.iterator()
        while (excess > 0 && iterator.hasNext()) {
            if (iterator.next().isServerLine) {
                iterator.remove()
                excess--
            }
        }
        return copy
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
    private fun applyArrivedMenu(menu: Boolean?, state: String?, whenAbsent: MenuWhenAbsent) {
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
            store.activeCharacter = it
        }
        persistCursor()
        ui { copy(savedTokenAvailable = token != null && sessionId != null) }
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

    private fun resolvedPassword(owner: String): String {
        if (owner.isEmpty()) return password
        if (password.isNotEmpty() && (owner.equals(name, ignoreCase = true) || owner.equals(character, ignoreCase = true))) {
            return password
        }
        return secrets.password(owner).orEmpty()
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
        /** iOS `trimmed`: the transcript keeps the newest 4000 server lines. */
        const val MAX_LINES = 4000
        const val POLL_INTERVAL_MS = 2_000L
        private const val COMMAND_HISTORY_LIMIT = 100

        /** TinTin++ `;` separator, as iOS `CommandSeparator.pieces`. */
        fun commandPieces(line: String): List<String> =
            line.split(';').map { it.trim() }.filter { it.isNotEmpty() }
    }
}
