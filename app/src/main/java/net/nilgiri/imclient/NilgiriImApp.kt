package net.nilgiri.imclient

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import net.nilgiri.imclient.ui.screens.CharacterCreateScreen
import net.nilgiri.imclient.ui.screens.LoginScreen
import net.nilgiri.imclient.ui.screens.Routes
import net.nilgiri.imclient.ui.screens.TranscriptScreen
import net.nilgiri.imclient.ui.session.ImSessionViewModel
import net.nilgiri.imclient.ui.session.SessionDestination
import net.nilgiri.imclient.ui.theme.NilgiriImTheme

/**
 * Material 3 shell. Navigation mirrors [Nilgiri-IM-Client] RootView:
 * login, character creation, or the transcript once a session token exists.
 */
@Composable
fun NilgiriImApp(session: ImSessionViewModel = viewModel()) {
    val destination by session.destination.collectAsStateWithLifecycle()
    val navController = rememberNavController()
    val start = when (destination) {
        SessionDestination.Login -> Routes.Login
        SessionDestination.Create -> Routes.Create
        SessionDestination.Transcript -> Routes.Transcript
    }

    NilgiriImTheme {
        Surface(modifier = Modifier.fillMaxSize()) {
            NavHost(
                navController = navController,
                startDestination = start,
            ) {
                composable(Routes.Login) {
                    LoginScreen(
                        session = session,
                        onEnterGame = { navController.navigate(Routes.Transcript) { popUpTo(Routes.Login) { inclusive = true } } },
                        onCreateCharacter = { navController.navigate(Routes.Create) },
                    )
                }
                composable(Routes.Create) {
                    CharacterCreateScreen(
                        session = session,
                        onFinished = { navController.navigate(Routes.Transcript) { popUpTo(Routes.Login) { inclusive = true } } },
                        onCancel = { navController.popBackStack() },
                    )
                }
                composable(Routes.Transcript) {
                    TranscriptScreen(
                        session = session,
                        onSignedOut = {
                            navController.navigate(Routes.Login) {
                                popUpTo(0) { inclusive = true }
                            }
                        },
                    )
                }
            }
        }
    }
}
