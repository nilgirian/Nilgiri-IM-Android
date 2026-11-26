package net.nilgiri.imclient.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import net.nilgiri.imclient.session.ImSessionManager
import net.nilgiri.imclient.session.SessionUiState
import net.nilgiri.imclient.ui.theme.NilgiriBlack
import net.nilgiri.imclient.ui.theme.TerminalInk

private val RowInk = Color(0xFFEBEBEB)

/**
 * Logged-in characters on this device, plus "Log in another character"
 * while fewer than six are in. Port of iOS `CharacterPickerSheet`: tapping
 * a row switches to that character; the current one has a check. When
 * Unlink left several characters the sheet is locked until one is chosen.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CharacterPickerSheet(state: SessionUiState, session: ImSessionManager) {
    val locked = state.characterPickerLocked
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = false,
        confirmValueChange = { value -> !(locked && value == SheetValue.Hidden) },
    )
    ModalBottomSheet(
        onDismissRequest = { session.dismissCharacterPicker() },
        sheetState = sheetState,
        containerColor = NilgiriBlack,
        contentColor = RowInk,
        sheetGesturesEnabled = !locked,
    ) {
        Column(Modifier.navigationBarsPadding()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
            ) {
                Text(
                    "Characters",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                if (!locked) {
                    TextButton(onClick = { session.dismissCharacterPicker() }) { Text("Done") }
                }
            }
            LazyColumn {
                items(state.rosterNames, key = { it.lowercase() }) { name ->
                    PickerRow(
                        label = state.displayedName(name),
                        current = state.isCurrentCharacter(name),
                        onClick = { session.switchToCharacter(name) },
                    )
                    HorizontalDivider(color = TerminalInk.copy(alpha = 0.2f))
                }
                if (state.canAddCharacter) {
                    item(key = "add-character") {
                        PickerRow(
                            label = "Log in another character",
                            current = false,
                            onClick = { session.beginAddingCharacter() },
                        )
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun PickerRow(label: String, current: Boolean, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .semantics { selected = current }
            .padding(horizontal = 20.dp, vertical = 14.dp),
    ) {
        Text(label, color = RowInk, style = MaterialTheme.typography.bodyLarge)
        if (current) {
            Icon(Icons.Filled.Check, contentDescription = null, tint = TerminalInk)
        }
    }
}
