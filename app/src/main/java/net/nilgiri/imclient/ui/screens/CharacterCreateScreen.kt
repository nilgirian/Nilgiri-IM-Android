package net.nilgiri.imclient.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.nilgiri.imclient.data.model.CreateStep
import net.nilgiri.imclient.session.ImSessionManager
import net.nilgiri.imclient.session.SessionUiState
import net.nilgiri.imclient.ui.components.ClearableTextField
import net.nilgiri.imclient.ui.components.RevealablePasswordField
import net.nilgiri.imclient.ui.terminal.TerminalText
import net.nilgiri.imclient.ui.theme.ChromeBar
import net.nilgiri.imclient.ui.theme.CreationInk
import net.nilgiri.imclient.ui.theme.NilgiriBlack
import net.nilgiri.imclient.ui.theme.NilgiriError
import net.nilgiri.imclient.ui.theme.PanelButton
import net.nilgiri.imclient.ui.theme.TerminalFont
import net.nilgiri.imclient.ui.theme.TerminalInk

/** The creation log is laid out for 80 columns, like the iOS wizard. */
private const val CREATION_COLUMNS = 80

/**
 * Port of `CharacterCreateView.swift`. Name and email first (`POST /v1/create`),
 * then the step wizard (`POST /v1/create/{cid}/answer`): step info scrolls
 * behind a choice panel at the bottom. Cancel (toolbar or system Back) sends
 * `DELETE /v1/create/{cid}` without waiting.
 */
@Composable
fun CharacterCreateScreen(
    state: SessionUiState,
    session: ImSessionManager,
    modifier: Modifier = Modifier,
) {
    BackHandler { session.cancelCharacterCreation() }
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(NilgiriBlack)
            .safeDrawingPadding()
            .imePadding(),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(ChromeBar)
                .padding(horizontal = 4.dp, vertical = 4.dp),
        ) {
            TextButton(
                onClick = { session.cancelCharacterCreation() },
                modifier = Modifier.align(Alignment.CenterStart),
            ) {
                Text("Cancel", color = TerminalInk)
            }
            Text(
                "Character Creation",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.align(Alignment.Center),
            )
        }
        if (state.createGreeting == null) {
            DetailsForm(state, session)
        } else {
            Wizard(state, session)
        }
    }
}

@Composable
private fun DetailsForm(state: SessionUiState, session: ImSessionManager) {
    val canStart = !state.createBusy &&
        state.createName.isNotBlank() &&
        state.createEmail.isNotBlank()
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            modifier = Modifier
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Character", style = MaterialTheme.typography.labelLarge, color = TerminalInk)
            ClearableTextField(
                value = state.createName,
                onValueChange = session::updateCreateName,
                label = "Name",
                onClear = { session.clearCreateForm() },
                modifier = Modifier.fillMaxWidth(),
            )
            ClearableTextField(
                value = state.createEmail,
                onValueChange = session::updateCreateEmail,
                label = "Email",
                onClear = { session.updateCreateEmail("") },
                keyboardType = KeyboardType.Email,
                imeAction = ImeAction.Done,
                onImeAction = { if (canStart) session.startCharacterCreation() },
                modifier = Modifier.fillMaxWidth(),
            )
            val error = state.createError
            if (!error.isNullOrEmpty()) {
                Text(error, color = NilgiriError, style = MaterialTheme.typography.bodyMedium)
            }
            ProgressButton(
                label = "Create",
                busy = state.createBusy,
                enabled = canStart,
                onClick = { session.startCharacterCreation() },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun Wizard(state: SessionUiState, session: ImSessionManager) {
    val step = state.createStep
    val density = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // Same sizing rule as iOS: 80 monospaced columns fill the width.
        val fontPx = ((maxWidth.value - 16f) / CREATION_COLUMNS / 0.62f).coerceAtLeast(8f)
        val fontSize: TextUnit = with(density) { fontPx.dp.toSp() }
        val panelCap = maxHeight * 0.62f
        val listState = rememberLazyListState()

        // The newest block starts at its own row; scroll it to the top.
        LaunchedEffect(state.createLog.size) {
            if (state.createLog.isNotEmpty()) {
                listState.animateScrollToItem(state.createLog.size) // +1 for the greeting row
            }
        }

        Column(Modifier.fillMaxSize()) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                item(key = "greeting") {
                    TerminalText(
                        raw = state.createGreeting.orEmpty(),
                        fontSize = fontSize,
                        modifier = Modifier.padding(8.dp),
                    )
                }
                itemsIndexed(state.createLog, key = { index, _ -> "create-log-$index" }) { _, section ->
                    Column(Modifier.fillMaxWidth()) {
                        HorizontalDivider(
                            color = Color(0xFF737373),
                            modifier = Modifier.padding(start = 8.dp, end = 8.dp, top = 10.dp, bottom = 6.dp),
                        )
                        val ansi = section.ansiLines
                        if (!ansi.isNullOrEmpty()) {
                            // One run so colour carries across the lines of this section.
                            TerminalText(
                                raw = ansi.joinToString("\n"),
                                fontSize = fontSize,
                                modifier = Modifier.padding(horizontal = 8.dp),
                            )
                        } else {
                            section.lines.forEach { line ->
                                Text(
                                    text = line.ifEmpty { " " },
                                    color = CreationInk,
                                    fontFamily = TerminalFont,
                                    fontSize = fontSize,
                                    modifier = Modifier.padding(horizontal = 8.dp),
                                )
                            }
                        }
                    }
                }
                item(key = "panel-clearance") { Spacer(Modifier.height(12.dp)) }
            }
            if (step != null) {
                Box(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
                    if (step.isPassword) {
                        PasswordStepPanel(state, step, session)
                    } else {
                        ChoiceStepPanel(state, step, session, panelCap.coerceAtLeast(160.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun ChoiceStepPanel(
    state: SessionUiState,
    step: CreateStep,
    session: ImSessionManager,
    maxHeight: Dp,
) {
    // Reset for every decoded step, including a reroll with the same question.
    var selectedIndex by rememberSaveable(state.createStepSerial) { mutableStateOf(-1) }
    var textAnswer by rememberSaveable(state.createStepSerial) { mutableStateOf("") }
    val choices = step.choices
    val answer = when {
        step.isText -> textAnswer
        selectedIndex in choices.indices -> choices[selectedIndex].value
        else -> ""
    }
    val submit = {
        if (!state.createBusy && answer.isNotEmpty()) session.answerCharacterCreation(answer)
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = maxHeight)
            .background(ChromeBar, RoundedCornerShape(16.dp))
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(step.label, style = MaterialTheme.typography.titleMedium, color = CreationInk)
        val error = step.error
        if (!error.isNullOrEmpty()) {
            Text(error, color = NilgiriError, style = MaterialTheme.typography.bodyMedium)
        }
        if (step.isText) {
            OutlinedTextField(
                value = textAnswer,
                onValueChange = { textAnswer = it },
                placeholder = { Text("Answer") },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = TerminalFont, fontSize = 16.sp),
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    autoCorrectEnabled = false,
                    imeAction = ImeAction.Next,
                ),
                keyboardActions = KeyboardActions(onAny = { submit() }),
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            choices.forEachIndexed { index, option ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .selectable(
                            selected = selectedIndex == index,
                            role = Role.RadioButton,
                            onClick = { selectedIndex = index },
                        )
                        .padding(vertical = 2.dp),
                ) {
                    RadioButton(selected = selectedIndex == index, onClick = null)
                    Spacer(Modifier.size(10.dp))
                    Text(option.label, color = CreationInk, modifier = Modifier.weight(1f))
                }
            }
        }
        ProgressButton(
            label = "Next",
            busy = state.createBusy,
            enabled = !state.createBusy && answer.isNotEmpty(),
            onClick = submit,
        )
    }
}

@Composable
private fun PasswordStepPanel(state: SessionUiState, step: CreateStep, session: ImSessionManager) {
    var passwordAnswer by rememberSaveable(state.createStepSerial) { mutableStateOf("") }
    val submit = {
        if (!state.createBusy && passwordAnswer.isNotEmpty()) session.answerCharacterCreation(passwordAnswer)
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(ChromeBar, RoundedCornerShape(16.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            step.passwordPrompt(fallbackEmail = state.createEmail),
            style = MaterialTheme.typography.titleMedium,
            color = CreationInk,
        )
        RevealablePasswordField(
            value = passwordAnswer,
            onValueChange = { passwordAnswer = it },
            label = "Password",
            imeAction = ImeAction.Next,
            onImeAction = submit,
            modifier = Modifier.fillMaxWidth(),
        )
        val error = step.error
        if (!error.isNullOrEmpty()) {
            Text(error, color = NilgiriError, style = MaterialTheme.typography.bodyMedium)
        }
        ProgressButton(
            label = "Next",
            busy = state.createBusy,
            enabled = !state.createBusy && passwordAnswer.isNotEmpty(),
            onClick = submit,
        )
    }
}

/** Filled grey button with an inline spinner while the request is in flight. */
@Composable
internal fun ProgressButton(
    label: String,
    busy: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        colors = ButtonDefaults.buttonColors(containerColor = PanelButton, contentColor = Color.White),
        modifier = modifier,
    ) {
        Text(label)
        if (busy) {
            Spacer(Modifier.size(8.dp))
            CircularProgressIndicator(
                strokeWidth = 2.dp,
                color = Color.White,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}
