package net.nilgiri.imclient

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import net.nilgiri.imclient.session.ImSessionManager
import net.nilgiri.imclient.session.Screen
import net.nilgiri.imclient.ui.screens.CharacterCreateScreen
import net.nilgiri.imclient.ui.screens.LoginScreen
import net.nilgiri.imclient.ui.screens.TranscriptScreen
import net.nilgiri.imclient.ui.theme.NilgiriImTheme

/**
 * Root view. Like iOS `RootView`, the screen follows session state rather
 * than a navigation stack: the transcript while a bearer is held, character
 * creation while it is open, otherwise login. The outage alert (OK / Retry)
 * sits above every screen.
 */
@Composable
fun NilgiriImApp(session: ImSessionManager) {
    val state by session.state.collectAsStateWithLifecycle()

    NilgiriImTheme {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background,
        ) {
            when (state.screen) {
                Screen.Login -> LoginScreen(state = state, session = session)
                Screen.Create -> CharacterCreateScreen(state = state, session = session)
                Screen.Transcript -> TranscriptScreen(state = state, session = session)
            }
        }

        val outage = state.outage
        if (outage != null) {
            AlertDialog(
                onDismissRequest = { session.acknowledgeOutage() },
                title = { Text(outage.message) },
                confirmButton = {
                    TextButton(onClick = { session.retryOutage() }) { Text("Retry") }
                },
                dismissButton = {
                    TextButton(onClick = { session.acknowledgeOutage() }) { Text("OK") }
                },
            )
        }
    }
}
