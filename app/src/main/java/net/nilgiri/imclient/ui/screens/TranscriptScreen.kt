package net.nilgiri.imclient.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import net.nilgiri.imclient.ui.session.ImSessionViewModel

/**
 * Placeholder for `TranscriptView.swift` and its related panels:
 * the ANSI transcript, command bar, HMV header, welcome [GameMenuPanel],
 * [KeyboardSettingsDrawer], [ActionSlotsDrawer], character picker, and
 * death / XP overlays.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TranscriptScreen(
    session: ImSessionViewModel,
    onSignedOut: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val status by session.status.collectAsStateWithLifecycle()
    var command by rememberSaveable { mutableStateOf("") }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp),
    ) {
        Text("Nilgiri IM", style = MaterialTheme.typography.titleLarge)
        Text(status, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(12.dp))
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
        ) {
            Text(
                "The live transcript, ANSI colors, vitals, room exits, and " +
                    "disconnect separators will be ported here from the iOS client.",
                style = MaterialTheme.typography.bodyLarge,
            )
            Spacer(Modifier.height(16.dp))
            Text("Coming in later PRs", style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PlaceholderChip("Welcome menu — Enter the game / Change password / Quit")
                PlaceholderChip("Action slots and hot buttons")
                PlaceholderChip("Keyboard settings")
                PlaceholderChip("Character picker (up to 6)")
            }
        }
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = command,
            onValueChange = { command = it },
            label = { Text("Command") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            supportingText = { Text("POST /v1/sessions/{id}/input  {\"text\": …}") },
        )
        TextButton(onClick = onSignedOut) {
            Text("Return to login")
        }
    }
}

@Composable
private fun PlaceholderChip(label: String) {
    Text(
        text = "• $label",
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(vertical = 2.dp),
    )
}
