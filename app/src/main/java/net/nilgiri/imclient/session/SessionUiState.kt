package net.nilgiri.imclient.session

import net.nilgiri.imclient.data.game.HmvPrompt
import net.nilgiri.imclient.data.game.RoomExitListing
import net.nilgiri.imclient.data.model.CreateLogSection
import net.nilgiri.imclient.data.model.CreateStep
import net.nilgiri.imclient.data.model.DEVICE_CHARACTER_LIMIT
import net.nilgiri.imclient.data.model.LineDto
import net.nilgiri.imclient.data.model.OutageKind
import net.nilgiri.imclient.raid.RaidLaunchRequest
import net.nilgiri.imclient.ui.terminal.AnsiState

/** Which root screen is up. Mirrors iOS `RootView`. */
enum class Screen {
    Login,
    Create,
    Transcript,
}

/** One batch of `+87 XP!` / `LEVEL!` overlays, in transcript order. iOS `ProgressPulse`. */
data class ProgressPulse(
    val id: Int,
    val messages: List<String>,
    /** Recent batches, oldest first, retained across coalesced UI updates. */
    val history: List<Event> = emptyList(),
) {
    data class Event(val id: Int, val messages: List<String>)

    fun messagesToShow(seen: Int): List<String> {
        if (id <= seen) return emptyList()
        if (history.isEmpty()) return messages
        return history.filter { it.id > seen }.flatMap { it.messages }
    }

    companion object {
        const val HISTORY_LIMIT = 32

        fun appending(id: Int, messages: List<String>, previous: ProgressPulse?): ProgressPulse =
            ProgressPulse(
                id,
                messages,
                (previous?.history.orEmpty() + Event(id, messages)).takeLast(HISTORY_LIMIT),
            )
    }
}

/** Default status line, as in `IMSession.status`. */
const val DEFAULT_STATUS = "Parked on the IM server when this app is in the background."

/** iOS default reconnect reason. */
const val DETACHED_REASON = "Disconnected from the game."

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
    /**
     * The scrollback is on screen but the MUD is not attached (imserver PR
     * #203, iOS PR #188): since said `connected:false` or closed+resumed, the
     * stream sent `disconnected`, or input was refused `not_connected`. The
     * command bar, compass, and hot buttons give way to the Reconnect banner.
     */
    val detached: Boolean = false,
    /**
     * iOS `pendingResumeReveal`: set with the login or since batch that
     * brought a disconnect separator, cleared once the transcript has eased
     * to the bottom. While true the transcript does not snap to the bottom.
     */
    val pendingResumeReveal: Boolean = false,
    /** Separator row the reveal parks on before easing to the newest line. */
    val resumeSeparatorId: String? = null,
    /** A re-login of the detached session is in flight. */
    val reconnecting: Boolean = false,
    /** Why the banner is up: a wizlock sentence or a short local line. */
    val detachReason: String? = null,
    /**
     * One-shot message shown over any screen until dismissed: the character
     * deletion confirmation. Null hides it.
     */
    val notice: String? = null,
    /**
     * Server sentence from a successful login or creation when this build's
     * version differs (iOS PR #220). Shown once in an OK alert; null hides
     * it. It never holds up or refuses the session.
     */
    val updateMessage: String? = null,
    val parked: Boolean = false,
    /** Transcript rows: server lines plus local disconnect separators. */
    val lines: List<LineDto> = emptyList(),
    /**
     * SGR at the start of each visible server line (iOS PR #224, Android
     * #12). Prompt-only lines that are not shown still move the colour, so a
     * reset on a hidden prompt is the next row's start. Text is not rewritten.
     */
    val colourStarts: Map<String, AnsiState> = emptyMap(),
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
    // ---- Multi-character (iOS roster) ----

    /** Characters this device still has a bearer for. The on-screen name is first. */
    val rosterNames: List<String> = emptyList(),
    /** Canonical spellings learned from `You login|reconnect <Name> into the game.`, keyed lowercased. */
    val displayNames: Map<String, String> = emptyMap(),
    val characterPickerPresented: Boolean = false,
    /** Locked after Unlink when more than one character remains: a choice is required. */
    val characterPickerLocked: Boolean = false,
    /** Login cover for another character. The character on screen stays connected. */
    val addingCharacter: Boolean = false,
    /** Unlink closed the on-screen character and more than one is still logged in. */
    val choosingCharacter: Boolean = false,
    /** From `GET /characters` or a login body, once known. */
    val reportedDeviceCount: Int? = null,
    val reportedDeviceLimit: Int = DEVICE_CHARACTER_LIMIT,
    /**
     * Last non-communication line sent from the input bar, one entry per
     * character, keyed by lowercased name (iOS PR #181). Memory only.
     */
    val lastCommands: Map<String, String> = emptyMap(),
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
    /**
     * Live `NILGIRI-RAID` handoff waiting for [net.nilgiri.imclient.raid.RaidActivity].
     * Null after the play screen consumes it.
     */
    val pendingRaidLaunch: RaidLaunchRequest? = null,
) {
    /**
     * iOS `RootView`, plus its add-character cover: a login (or creation) for
     * another character covers the play screen while the current one stays connected.
     */
    val screen: Screen
        get() = when {
            addingCharacter -> if (creating) Screen.Create else Screen.Login
            signedIn || choosingCharacter -> Screen.Transcript
            creating -> Screen.Create
            else -> Screen.Login
        }

    /** iOS `reconnectBannerText`. */
    val reconnectBannerText: String
        get() {
            val reason = detachReason?.trim().orEmpty()
            if (reconnecting) {
                if (reason.isEmpty() || reason == DETACHED_REASON) return "Reconnecting…"
                return "$reason\nReconnecting…"
            }
            return reason.ifEmpty { DETACHED_REASON }
        }

    /** The picker offers another login only below six characters and below the server count. */
    val canAddCharacter: Boolean
        get() {
            if (rosterNames.size >= DEVICE_CHARACTER_LIMIT) return false
            val count = reportedDeviceCount
            return count == null || count < reportedDeviceLimit
        }

    fun isCurrentCharacter(other: String): Boolean = character?.equals(other, ignoreCase = true) == true

    /** Name bar and picker spelling: a canonical name learned from the game wins. */
    fun displayedName(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return raw
        val known = displayNames[trimmed.lowercase()]
        return if (known != null && known.equals(trimmed, ignoreCase = true)) known else trimmed
    }

    /** The on-screen character's remembered line, or empty. */
    val lastCommand: String
        get() {
            val key = character?.trim()?.lowercase().orEmpty()
            return if (key.isEmpty()) "" else lastCommands[key].orEmpty()
        }

    /** Name bar text for the character on screen. */
    val displayedCharacter: String?
        get() = character?.takeIf { it.isNotEmpty() }?.let { displayedName(it) }

    /** True when Enter should try the saved bearer token before posting a login. */
    val offersResume: Boolean
        get() {
            if (addingCharacter) return false
            if (!(savedTokenAvailable || signedIn) || savedName.isEmpty()) return false
            if (name.equals(savedName, ignoreCase = true)) return true
            return character?.equals(name, ignoreCase = true) == true
        }
}
