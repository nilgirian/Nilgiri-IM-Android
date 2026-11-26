package net.nilgiri.imclient.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.nilgiri.imclient.session.ImSessionManager
import net.nilgiri.imclient.session.SessionUiState
import net.nilgiri.imclient.ui.theme.NilgiriBlack
import net.nilgiri.imclient.ui.theme.TerminalFont
import net.nilgiri.imclient.ui.theme.TerminalInk

private val csi = Regex("\u001B\\[[0-9;]*[A-Za-z]")

/**
 * Interim play screen: plain transcript rows (ANSI stripped), a command line,
 * and Enter / Quit while the welcome menu is up. The ANSI renderer and the
 * full welcome menu replace this next.
 */
@Composable
fun TranscriptScreen(
    state: SessionUiState,
    session: ImSessionManager,
    modifier: Modifier = Modifier,
) {
    var command by rememberSaveable { mutableStateOf("") }
    val listState = rememberLazyListState()
    LaunchedEffect(state.lines.size) {
        if (state.lines.isNotEmpty()) listState.scrollToItem(state.lines.lastIndex)
    }
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(NilgiriBlack)
            .safeDrawingPadding()
            .imePadding(),
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(state.character ?: "IM", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = { session.logout(closeMud = false) }) { Text("Park") }
            TextButton(onClick = { session.logout(closeMud = true) }) { Text("Unlink") }
        }
        Text(state.status, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 8.dp))
        LazyColumn(state = listState, modifier = Modifier.weight(1f).fillMaxWidth().padding(8.dp)) {
            items(state.lines, key = { it.id }) { line ->
                Text(
                    text = line.text.replace(csi, ""),
                    color = TerminalInk,
                    fontFamily = TerminalFont,
                    fontSize = 12.sp,
                )
            }
        }
        if (state.atMenu) {
            Row(Modifier.padding(8.dp)) {
                TextButton(onClick = { session.chooseMenu("1") }) { Text("Enter the game") }
                TextButton(onClick = { session.chooseMenu("0") }) { Text("Quit") }
            }
        } else {
            OutlinedTextField(
                value = command,
                onValueChange = { command = it },
                singleLine = true,
                label = { Text("Command") },
                modifier = Modifier.fillMaxWidth().padding(8.dp),
                trailingIcon = {
                    TextButton(onClick = {
                        session.submitCommand(command)
                        command = ""
                    }) { Text("Send") }
                },
            )
        }
    }
}
