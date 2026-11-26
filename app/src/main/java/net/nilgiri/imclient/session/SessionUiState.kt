package net.nilgiri.imclient.session

import net.nilgiri.imclient.data.game.HmvPrompt
import net.nilgiri.imclient.data.game.RoomExitListing
import net.nilgiri.imclient.data.model.CreateLogSection
import net.nilgiri.imclient.data.model.CreateStep
import net.nilgiri.imclient.data.model.LineDto
import net.nilgiri.imclient.data.model.OutageKind

/** Which root screen is up. Mirrors iOS `RootView`. */
enum class Screen {
    Login,
    Create,
    Transcript,
}

/** One batch of `+87 XP!` / `LEVEL!` overlays, in transcript order. iOS `ProgressPulse`. */
data class ProgressPulse(val id: Int, val messages: List<String>)

/** Default status line, as in `IMSession.status`. */
const val DEFAULT_STATUS = "Parked on the IM server when this app is in the background."

/**
 * Everything the Compose UI reads from [ImSessionManager]. Immutable; the
 * manager publishes a new copy on every change.
 */
data class SessionUiState(
    /** Login form name. */
    val name: String = "",
    /** Login form password. Never shown in the status line or logs. */
    val password: String = "",
    /** Name that was last saved with a session on this device. */
    val savedName: String = "",
    /** Character on screen, as the server spelled it at login. */
    val character: String? = null,
    /** A bearer token is held for the character on screen. */
    val signedIn: Boolean = false,
    /** A parked session (token + session id) is stored for [savedName]. */
    val savedTokenAvailable: Boolean = false,
    val status: String = DEFAULT_STATUS,
    /** Login or resume in flight. */
    val busy: Boolean = false,
    /** Outage alert for this attempt. Null hides it. */
    val outage: OutageKind? = null,
    /** Login failed because this name is not a character yet. */
    val characterMissing: Boolean = false,
    /** The welcome menu is up. */
    val atMenu: Boolean = false,
    /** A menu choice is in flight. */
    val menuBusy: Boolean = false,
    val parked: Boolean = false,
    /** Transcript rows: server lines plus local disconnect separators. */
    val lines: List<LineDto> = emptyList(),
    /**
     * Last HMV prompt that is still current, for the header. A saved or
     * catch-up DEAD is not current; a live line has to say dead again.
     */
    val vitals: HmvPrompt.Vitals? = null,
    /** Bumps when a line that just arrived says the character died. */
    val deathBannerId: Int = 0,
    /** Awards from lines that just arrived. A replaced transcript does not set it. */
    val progressPulse: ProgressPulse? = null,
    /** Latest long-exit listing. Null until one has been read. */
    val roomExits: RoomExitListing? = null,
    /** Commands sent from the input bar this session, oldest first. */
    val commandHistory: List<String> = emptyList(),

    // ---- Character creation (iOS `creating`, `createStep`, ...) ----

    /** Name/email form, then the creation wizard. */
    val creating: Boolean = false,
    val createName: String = "",
    val createEmail: String = "",
    /** Error on the name/email form, or on a step when no step is up yet. */
    val createError: String? = null,
    /** ANSI greeting for the wizard. Non-null once the server accepted name/email. */
    val createGreeting: String? = null,
    val createStep: CreateStep? = null,
    /** Bumped for every decoded step so the wizard resets its fields, including a reroll. */
    val createStepSerial: Int = 0,
    /** One section per server step whose info was copied, in arrival order. */
    val createLog: List<CreateLogSection> = emptyList(),
    val createBusy: Boolean = false,
) {
    val screen: Screen
        get() = when {
            signedIn -> Screen.Transcript
            creating -> Screen.Create
            else -> Screen.Login
        }

    /** True when Enter should try the saved bearer token before posting a login. */
    val offersResume: Boolean
        get() {
            if (!savedTokenAvailable || savedName.isEmpty()) return false
            if (name.equals(savedName, ignoreCase = true)) return true
            return character?.equals(name, ignoreCase = true) == true
        }
}
