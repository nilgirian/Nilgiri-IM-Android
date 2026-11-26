package net.nilgiri.imclient.ui.session

import androidx.lifecycle.ViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import net.nilgiri.imclient.data.network.ImApiClient
import net.nilgiri.imclient.data.network.ImServer

enum class SessionDestination {
    Login,
    Create,
    Transcript,
}

/**
 * Placeholder session state. The iOS `IMSession` owns login, resume, creation,
 * the transcript buffer, park/unpark, the SSE stream, and the 2s `/since` poll.
 * Those behaviors land in later PRs; this type only drives the navigation shell.
 */
class ImSessionViewModel(
    val client: ImApiClient = ImApiClient(),
) : ViewModel() {
    private val _destination = MutableStateFlow(SessionDestination.Login)
    val destination: StateFlow<SessionDestination> = _destination.asStateFlow()

    private val _status = MutableStateFlow(
        "Parked on the IM server when this app is in the background.",
    )
    val status: StateFlow<String> = _status.asStateFlow()

    val host: String get() = ImServer.BASE_URL

    fun openCharacterCreation() {
        _destination.value = SessionDestination.Create
        _status.value = "Create a new character."
    }

    fun cancelCharacterCreation() {
        _destination.value = SessionDestination.Login
        _status.value = "Character creation cancelled."
    }

    fun notePlaceholder(message: String) {
        _status.value = message
    }
}
