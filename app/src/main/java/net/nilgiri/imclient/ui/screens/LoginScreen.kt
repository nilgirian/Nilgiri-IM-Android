package net.nilgiri.imclient.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import net.nilgiri.imclient.session.ImSessionManager
import net.nilgiri.imclient.session.SessionUiState
import net.nilgiri.imclient.ui.components.ClearableTextField
import net.nilgiri.imclient.ui.components.RevealablePasswordField
import net.nilgiri.imclient.ui.theme.NilgiriBlack
import net.nilgiri.imclient.ui.theme.NilgiriError
import net.nilgiri.imclient.ui.theme.TerminalInk

/**
 * Port of `LoginView.swift`: name, password, "Enter Nilgiri" (or "Resume
 * parked session" when a bearer for that name is stored), and the status
 * line. Clearing the name also clears the password.
 */
@Composable
fun LoginScreen(
    state: SessionUiState,
    session: ImSessionManager,
    modifier: Modifier = Modifier,
) {
    val canEnter = !state.busy && state.name.isNotEmpty()
    // Logging in another character: Back and Cancel return to the play screen.
    BackHandler(enabled = state.addingCharacter) { session.cancelAddingCharacter() }
    Box(
        modifier = modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .imePadding(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 32.dp),
            verticalArrangement = Arrangement.Top,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (state.addingCharacter) {
                TextButton(
                    onClick = { session.cancelAddingCharacter() },
                    modifier = Modifier.align(Alignment.Start),
                ) { Text("Cancel") }
            }
            Text(
                "Nilgiri the Forgotten World",
                style = MaterialTheme.typography.titleLarge,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(24.dp))
            ClearableTextField(
                value = state.name,
                onValueChange = session::updateName,
                label = "Name",
                onClear = {
                    session.updateName("")
                    session.updatePassword("")
                },
                enabled = !state.busy,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(12.dp))
            RevealablePasswordField(
                value = state.password,
                onValueChange = session::updatePassword,
                label = "Password",
                enabled = !state.busy,
                imeAction = ImeAction.Go,
                onImeAction = { if (canEnter) session.login() },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(24.dp))
            Button(
                onClick = { session.login() },
                enabled = canEnter,
                colors = ButtonDefaults.buttonColors(
                    containerColor = TerminalInk,
                    contentColor = NilgiriBlack,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
            ) {
                if (state.busy) {
                    CircularProgressIndicator(
                        strokeWidth = 2.dp,
                        color = NilgiriBlack,
                        modifier = Modifier.size(20.dp),
                    )
                } else {
                    Text(
                        if (state.offersResume) "Resume parked session" else "Enter Nilgiri",
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            Text(
                "– OR –",
                style = MaterialTheme.typography.labelMedium,
                color = TerminalInk,
                modifier = Modifier.padding(vertical = 10.dp),
            )
            OutlinedButton(
                onClick = { session.openCharacterCreation() },
                enabled = !state.busy,
                colors = ButtonDefaults.outlinedButtonColors(contentColor = TerminalInk),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
            ) {
                Text("Create new character")
            }
            Spacer(Modifier.height(20.dp))
            Text(
                // iOS PR #214: "No such character" gets a pointer to creation.
                text = if (state.status.contains("No such character")) {
                    state.status + "\nCheck the spelling, or tap Create new character to make one."
                } else {
                    state.status
                },
                style = MaterialTheme.typography.bodyMedium,
                color = if (state.characterMissing) NilgiriError else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth(),
            )
            if (state.characterMissing) {
                // The extra offer beside a "not a character yet" login error.
                TextButton(
                    onClick = { session.openCharacterCreation() },
                    enabled = !state.busy,
                    modifier = Modifier.align(Alignment.Start),
                ) {
                    Text("Create new character")
                }
            }
            val context = LocalContext.current
            TextButton(
                onClick = {
                    val player = state.name.trim().ifEmpty { "player" }
                    context.startActivity(net.nilgiri.imclient.raid.RaidActivity.intent(context, player))
                },
                modifier = Modifier.align(Alignment.Start).padding(top = 8.dp),
            ) {
                Text("3D Raid Sandbox")
            }
        }
    }
}
