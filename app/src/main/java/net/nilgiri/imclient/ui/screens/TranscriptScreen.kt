package net.nilgiri.imclient.ui.screens

import android.content.res.Configuration
import android.text.InputType
import android.view.KeyCharacterMap
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import net.nilgiri.imclient.data.game.ScrollbackExit
import net.nilgiri.imclient.data.local.PlaySettings
import net.nilgiri.imclient.data.local.PlaySwitch
import net.nilgiri.imclient.session.CharacterDeletion
import net.nilgiri.imclient.session.ImSessionManager
import net.nilgiri.imclient.session.SessionUiState
import net.nilgiri.imclient.ui.actions.ActionMenuStore
import net.nilgiri.imclient.ui.actions.ActionShortcut
import net.nilgiri.imclient.ui.components.RevealablePasswordField
import net.nilgiri.imclient.ui.terminal.Ansi
import net.nilgiri.imclient.ui.terminal.CommunicationLine
import net.nilgiri.imclient.ui.terminal.TerminalLineStyle
import net.nilgiri.imclient.ui.terminal.TranscriptRenderer
import net.nilgiri.imclient.ui.terminal.TranscriptRow
import net.nilgiri.imclient.ui.terminal.TranscriptWord
import net.nilgiri.imclient.ui.terminal.transcriptColumns
import net.nilgiri.imclient.ui.theme.ChromeBar
import net.nilgiri.imclient.ui.theme.LocalMatrixMode
import net.nilgiri.imclient.ui.theme.MatrixShade
import net.nilgiri.imclient.ui.theme.NilgiriBlack
import net.nilgiri.imclient.ui.theme.NilgiriError
import net.nilgiri.imclient.ui.theme.NilgiriMuted
import net.nilgiri.imclient.ui.theme.PanelButton
import net.nilgiri.imclient.ui.theme.TerminalFont
import net.nilgiri.imclient.ui.theme.TerminalInk
import net.nilgiri.imclient.ui.theme.matrix
import kotlin.math.abs

/** Transcript width in terminal columns, as on iOS. */
private const val TRANSCRIPT_COLUMNS = 80

/** Rows whose bottom is within this much of the viewport bottom count as "at the bottom" (iOS: 80pt). */
private val BOTTOM_SLACK = 80.dp

/** Key of the zero-height item after the last transcript row. */
private const val BOTTOM_ANCHOR_KEY = "transcript-bottom"

/**
 * The play screen: ANSI transcript on a black terminal surface, the command
 * bar, and the welcome menu while the game shows it. Port of iOS
 * `TranscriptView`.
 */
@Composable
fun TranscriptScreen(
    state: SessionUiState,
    session: ImSessionManager,
    settings: PlaySettings,
    onSettingChange: (PlaySwitch, Boolean) -> Unit,
    modifier: Modifier = Modifier,
    launchSplashVisible: Boolean = false,
) {
    val keyboardDrawer = rememberEdgeDrawerState()
    // iOS keeps the direction row folded away until an upward swipe on the
    // input bar, which also leaves the log more room on a short landscape
    // screen. Leaving the game for the welcome menu folds it again.
    var compassShown by rememberSaveable { mutableStateOf(false) }
    // The welcome menu and a detached session (Reconnect banner) both take
    // the command bar's place: no compass, hot buttons, or typed commands.
    val inputLocked = state.atMenu || state.detached
    val actionDrawer = rememberEdgeDrawerState()
    LaunchedEffect(inputLocked) {
        if (inputLocked) {
            compassShown = false
            if (state.detached && actionDrawer.isOpen) actionDrawer.close()
        }
    }
    val context = LocalContext.current
    val menu = remember { ActionMenuStore(context) }
    // Edits upload through /prefs; a newer server copy reloads the lists (iOS PR #189).
    SideEffect { menu.onEdited = session.prefsSync::noteListsEdited }
    LaunchedEffect(state.character) { menu.reload(state.character) }
    val appliedPrefs by session.prefsSync.applied.collectAsStateWithLifecycle()
    LaunchedEffect(appliedPrefs) {
        val who = state.character?.trim().orEmpty()
        if (who.isNotEmpty() && appliedPrefs.characterKey == who.lowercase()) menu.reload(who, force = true)
    }
    val commandFocus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val portrait = LocalConfiguration.current.orientation != Configuration.ORIENTATION_LANDSCAPE
    val hidesKeyboard = settings.hidesKeyboard(portrait)

    // Port of the iOS keyboard rules. The launch cover, a side card, the character picker, or
    // the welcome menu holds the command field's keyboard back. Otherwise the
    // switch for this orientation decides: on drops the keyboard, off brings
    // it up again (after a rotation, a moved switch, or a closed card).
    // iOS PR #217: the quick-reference card holds the keyboard back too.
    var quickReferenceOpen by remember { mutableStateOf(false) }
    val keyboardPaused = launchSplashVisible || keyboardDrawer.isOpen || actionDrawer.isOpen ||
        state.characterPickerPresented || inputLocked || quickReferenceOpen
    LaunchedEffect(keyboardPaused, hidesKeyboard, portrait) {
        when {
            keyboardPaused -> focusManager.clearFocus()
            hidesKeyboard -> {
                keyboard?.hide()
                focusManager.clearFocus()
            }
            else -> {
                runCatching { commandFocus.requestFocus() }
                keyboard?.show()
            }
        }
    }
    // iOS PR #212 / Android #5: with a hardware keyboard attached (or when
    // the send came from a physical Return), the field keeps focus even with
    // the hide switch on, so typing can go on. With none, the switch still
    // drops the keyboard on send.
    val configuration = LocalConfiguration.current
    val hardwareKeyboard = configuration.keyboard != Configuration.KEYBOARD_NOKEYS &&
        configuration.hardKeyboardHidden == Configuration.HARDKEYBOARDHIDDEN_NO
    val afterSend: (Boolean) -> Unit = { physicalKey ->
        if (hidesKeyboard && !physicalKey && !hardwareKeyboard) {
            keyboard?.hide()
            focusManager.clearFocus()
        }
    }

    // The word hilited in the log (iOS `hilitedWord`). One per character on
    // screen: a switch, or leaving the play screen, drops it. Sending an
    // action or a hot button keeps it.
    var hilite by remember(state.character) { mutableStateOf<WordHilite?>(null) }
    val hilitedWord = hilite?.word

    // Hot buttons and actions post their text whole (iOS `sendDirection`):
    // no `;` splitting, and the history and the grey last command stay as
    // they were. Not on the welcome menu.
    val sendShortcut: (String) -> Unit = { text ->
        val command = text.trim()
        if (!inputLocked && command.isNotEmpty()) session.sendDirect(command)
    }

    // iOS PR #212: a hot button's line becomes the grey hint in the command
    // field, per character (screen memory only). The draft is cleared, the
    // next keystroke replaces the hint, and Send on an empty field repeats
    // it. It is not stored as the last command; a typed Send drops it.
    val hotButtonRecalls = remember { mutableStateMapOf<String, String>() }
    val recallKey = state.character?.trim()?.lowercase().orEmpty()
    var clearDraftTick by remember { mutableIntStateOf(0) }
    val sendHotButton: (String) -> Unit = { text ->
        val command = text.trim()
        if (!inputLocked && command.isNotEmpty()) {
            clearDraftTick++
            if (recallKey.isNotEmpty()) hotButtonRecalls[recallKey] = command
            session.sendDirect(command)
        }
    }

    Box(
        modifier
            .fillMaxSize()
            .background(NilgiriBlack),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .imePadding(),
        ) {
            TranscriptTopBar(
                state = state,
                session = session,
                onOpenKeyboardSettings = keyboardDrawer::open,
                onOpenActions = actionDrawer::open,
                compassShown = compassShown,
                onToggleCompass = { compassShown = !compassShown },
                largeStatusLine = settings.largeStatusLine,
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    // Swipe right anywhere on the log for Keyboard Settings,
                    // left for Action Slots; scrolling and taps win first.
                    .transcriptSwipe(start = keyboardDrawer, end = actionDrawer),
            ) {
                Transcript(
                    state = state,
                    hilite = hilite,
                    onHilite = { hilite = it },
                    onExitCommand = { command ->
                        val trimmed = command.trim()
                        if (!inputLocked && trimmed.isNotEmpty()) {
                            session.sendDirect(trimmed)
                            true
                        } else {
                            false
                        }
                    },
                    launchSplashVisible = launchSplashVisible,
                    onRevealFinished = session::finishResumeReveal,
                    modifier = Modifier.fillMaxSize(),
                )
                if (!inputLocked) {
                    // Packed to the bottom right of the log, a thumb's width
                    // off the bezel, above the compass row.
                    HotButtonStack(
                        buttons = menu.buttons,
                        target = hilitedWord,
                        hideLabels = settings.hideHotButtonLabels,
                        onSend = { button -> ActionShortcut.command(button.text, hilitedWord)?.let(sendHotButton) },
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(top = 8.dp, end = 16.dp, bottom = 8.dp)
                            .fillMaxHeight(),
                    )
                }
                if (settings.showQuickReference && !launchSplashVisible && !quickReferenceOpen &&
                    !state.characterPickerPresented
                ) {
                    // Just under the name bar; 32 dp in from the right edge, as on iOS.
                    QuickReferenceButton(
                        onClick = { quickReferenceOpen = true },
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = 6.dp, end = 32.dp),
                    )
                }
                PlayFlashOverlay(
                    deathBannerId = state.deathBannerId,
                    progressPulse = state.progressPulse,
                )
            }
            if (state.detached) {
                ReconnectBanner(state, session)
            } else if (state.atMenu) {
                GameMenuPanel(state, session)
            } else {
                Surface(
                    color = ChromeBar,
                    modifier = Modifier.pointerInput(Unit) {
                        // Up past 30 dp toggles the compass; any downward swipe
                        // folds it and drops the keyboard (iOS input bar).
                        var total = 0f
                        detectVerticalDragGestures(
                            onDragStart = { total = 0f },
                            onDragEnd = {
                                if (total < -30.dp.toPx()) {
                                    compassShown = !compassShown
                                } else if (total > 0f) {
                                    keyboard?.hide()
                                    focusManager.clearFocus()
                                    compassShown = false
                                }
                            },
                        ) { _, dy -> total += dy }
                    },
                ) {
                    Column {
                        if (compassShown) {
                            CompassRow(
                                exits = state.roomExits,
                                onSend = session::sendDirect,
                                hideLabels = settings.hideHotButtonLabels,
                            )
                            HorizontalDivider(color = Color.White.copy(alpha = 0.12f))
                        }
                        CommandBar(
                            state = state,
                            session = session,
                            keepLastCommand = settings.keepLastCommand,
                            sayOnly = settings.sayOnly,
                            autocorrect = settings.autocorrect,
                            focusRequester = commandFocus,
                            afterSend = afterSend,
                            hotButtonRecall = hotButtonRecalls[recallKey].orEmpty(),
                            onTypedSend = { if (recallKey.isNotEmpty()) hotButtonRecalls.remove(recallKey) },
                            clearDraftTick = clearDraftTick,
                        )
                    }
                }
            }
        }
        ActionSlotsDrawer(
            state = actionDrawer,
            menu = menu,
            hilitedWord = hilitedWord,
            onOpenChange = {},
            onSend = sendShortcut,
        )
        KeyboardSettingsDrawer(
            state = keyboardDrawer,
            settings = settings,
            onSettingChange = onSettingChange,
            showsUnlink = !state.atMenu,
            onUnlink = { session.logout(closeMud = true) },
            onOpenChange = {},
        )
        if (state.characterPickerPresented) {
            CharacterPickerSheet(state, session)
        }
        if (quickReferenceOpen) {
            QuickReferenceCard(onClose = { quickReferenceOpen = false })
        }
    }
}

@Composable
private fun TranscriptTopBar(
    state: SessionUiState,
    session: ImSessionManager,
    onOpenKeyboardSettings: () -> Unit,
    onOpenActions: () -> Unit,
    compassShown: Boolean,
    onToggleCompass: () -> Unit,
    largeStatusLine: Boolean,
) {
    val context = LocalContext.current
    var menuOpen by remember { mutableStateOf(false) }
    Surface(color = ChromeBar) {
        // Name, vitals and status are centred on the bar itself. Both sides
        // keep the overflow button's width, so the ⋮ on the right does not
        // pull the text off centre.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 4.dp),
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .align(Alignment.Center)
                    .fillMaxWidth()
                    .padding(horizontal = 48.dp),
            ) {
                SessionHeader(state, large = largeStatusLine, onOpenPicker = session::openCharacterPicker)
                Text(
                    text = state.status,
                    style = MaterialTheme.typography.bodySmall,
                    color = NilgiriMuted.matrix(),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
            }
            Box(Modifier.align(Alignment.CenterEnd)) {
                IconButton(onClick = { menuOpen = true }) {
                    Icon(Icons.Filled.MoreVert, contentDescription = "Session options", tint = Color.White.matrix())
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    // The same cards a sideways swipe on the log opens (iOS
                    // exposes them as accessibility actions).
                    DropdownMenuItem(
                        text = { Text("Keyboard settings") },
                        onClick = {
                            menuOpen = false
                            onOpenKeyboardSettings()
                        },
                    )
                    if (!state.atMenu && !state.detached) {
                        DropdownMenuItem(
                            text = { Text(if (compassShown) "Hide compass" else "Show compass") },
                            onClick = {
                                menuOpen = false
                                onToggleCompass()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Action buttons") },
                            onClick = {
                                menuOpen = false
                                onOpenActions()
                            },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("3D Raid Sandbox") },
                        onClick = {
                            menuOpen = false
                            val player = state.character?.trim().orEmpty().ifEmpty { "player" }
                            context.startActivity(
                                net.nilgiri.imclient.raid.RaidActivity.intent(context, player),
                            )
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Park and sign out") },
                        onClick = {
                            menuOpen = false
                            session.logout(closeMud = false)
                        },
                    )
                }
            }
        }
    }
}

/** Muted grey for the resting / sitting / sleeping caption (iOS white 0.62). */
private val PositionGrey = Color(red = 0.62f, green = 0.62f, blue = 0.62f)

/**
 * Character name with the latest prompt beside it: `Sin  30h 100m 97v`.
 * A downed condition is bold red (`STUNNED`, `DEAD`, `INCAPACITATED`);
 * otherwise resting, sitting, or sleeping is a muted grey caption.
 * Port of iOS `sessionHeader`.
 */
@Composable
private fun SessionHeader(state: SessionUiState, large: Boolean, onOpenPicker: () -> Unit) {
    // Large status line (iOS PR #213, Android #10): iOS goes from 12 to 17 pt.
    // Android's bar already starts larger (titleMedium / bodyMedium), so on
    // grows the name to 22 sp and the counts and alarm to 20 sp.
    val nameStyle = if (large) MaterialTheme.typography.titleMedium.copy(fontSize = 22.sp, lineHeight = 26.sp)
    else MaterialTheme.typography.titleMedium
    val countStyle = if (large) MaterialTheme.typography.bodyMedium.copy(fontSize = 20.sp, lineHeight = 24.sp)
    else MaterialTheme.typography.bodyMedium
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        // The name opens the character list; the counts are not part of that button.
        Text(
            text = state.displayedCharacter ?: if (state.choosingCharacter) "Choose" else "IM",
            style = nameStyle,
            fontFamily = TerminalFont,
            fontWeight = FontWeight.SemiBold,
            color = Color.White.matrix(),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f, fill = false)
                .clickable(onClickLabel = "Show logged-in characters", onClick = onOpenPicker),
        )
        state.vitals?.let { vitals ->
            Text(
                text = vitals.label,
                style = countStyle,
                fontFamily = TerminalFont,
                fontWeight = FontWeight.Medium,
                color = Color.Yellow.matrix(),
                maxLines = 1,
            )
            val alarm = vitals.alarm
            if (alarm != null) {
                Text(
                    text = alarm,
                    style = countStyle,
                    fontFamily = TerminalFont,
                    fontWeight = FontWeight.Bold,
                    color = Color.Red.matrix(),
                    maxLines = 1,
                )
            } else {
                // Resting / sitting / sleeping in muted grey (Android #13, iOS PR #224).
                vitals.position?.let { position ->
                    Text(
                        text = position,
                        style = countStyle,
                        fontFamily = TerminalFont,
                        fontWeight = FontWeight.Medium,
                        color = PositionGrey.matrix(),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun Transcript(
    state: SessionUiState,
    hilite: WordHilite?,
    onHilite: (WordHilite?) -> Unit,
    onExitCommand: (String) -> Boolean,
    launchSplashVisible: Boolean,
    onRevealFinished: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val matrix = LocalMatrixMode.current
    BoxWithConstraints(modifier) {
        // Same sizing rule as iOS: 80 monospaced columns fill the width.
        val fontDp = ((maxWidth.value - 16f) / TRANSCRIPT_COLUMNS / 0.62f).coerceAtLeast(8f)
        val fontSize: TextUnit = with(density) { fontDp.dp.toSp() }

        // Seqs are per session, so a new character gets a fresh colour cache.
        // Matrix Mode repaints every row, so it also starts a fresh cache.
        val renderer = remember(state.character, matrix) { TranscriptRenderer(matrix) }
        // Port of iOS `enlargeCommunication`: on a portrait phone, speech and
        // channel lines are 4 points larger and re-wrapped to the columns
        // that face fits. Tablets (600 dp and up) and landscape keep one size.
        val configuration = LocalConfiguration.current
        val enlargeCommunication = configuration.smallestScreenWidthDp in 1 until 600 &&
            configuration.screenHeightDp >= configuration.screenWidthDp
        val communicationDp = fontDp + CommunicationLine.PORTRAIT_BOOST
        val communicationFontSize: TextUnit = with(density) { communicationDp.dp.toSp() }
        val communicationColumns = if (enlargeCommunication) {
            transcriptColumns(communicationDp, maxWidth.value)
        } else {
            TRANSCRIPT_COLUMNS
        }
        val rows = remember(renderer, state.lines, state.colourStarts, enlargeCommunication, communicationColumns) {
            renderer.render(
                state.lines,
                TRANSCRIPT_COLUMNS,
                enlargeCommunication,
                communicationColumns,
                state.colourStarts,
            )
        }

        // A fresh list, pin and count per character, so a switch (or the
        // first login) always opens on that character's newest line.
        val listState = remember(state.character) { LazyListState() }
        val slackPx = with(density) { BOTTOM_SLACK.roundToPx() }

        // Port of the iOS `stickToBottom` pin. It starts on, and only the
        // reader changes it: a scroll that began with a finger drag sets it
        // from where that scroll came to rest. The keyboard, the compass,
        // rotation and our own snaps resize or move the list without a drag,
        // so they never drop it.
        var follow by remember(state.character) { mutableStateOf(true) }
        var unseen by remember(state.character) { mutableIntStateOf(0) }
        // Index of the zero-height anchor after the last row. Scrolling to it
        // lands on the true end of the content (the whole last row and the
        // bottom padding), because the list cannot scroll past its end.
        val bottomIndex = rows.size
        val currentBottom by rememberUpdatedState(bottomIndex)
        // Every snap is a request applied on the next measure, never a
        // suspending scroll. A suspending scrollToItem from two coroutines
        // (this collector and the new-line effect below, both firing as
        // "Enter the game" lands its batch while the keyboard rises) let the
        // second cancel the first through the scroll mutex, and that
        // CancellationException ended the collector for good: from then on
        // nothing followed the keyboard. A request cannot be cancelled and
        // does not fight a finger's scroll.
        fun snapToBottom() {
            if (!listState.isScrollInProgress) listState.requestScrollToItem(currentBottom)
        }
        // iOS `revealBlocksBottomPin`: a resume reveal owns the offset until it
        // has eased to the bottom. The launch cover is not that reveal.
        var revealing by remember(listState) { mutableStateOf(false) }
        // Bumped by each finger drag, so a reveal that is waiting can tell
        // the reader took over (iOS `scrollViewWillBeginDragging`).
        var dragSerial by remember(listState) { mutableIntStateOf(0) }
        // Android #6: a mouse wheel (or touchpad) scroll has no DragInteraction,
        // so it used to leave the pin on and the log snapped back to the newest
        // line. A wheel event now counts as the reader's own scroll.
        val wheelScrolled = remember(listState) { WheelFlag() }
        val blocksPin by rememberUpdatedState(
            revealing || (state.pendingResumeReveal && !launchSplashVisible),
        )
        // Entering the game from the welcome menu always lands on the newest
        // line, even if the reader had scrolled up to read the banner.
        LaunchedEffect(listState, state.atMenu, state.detached) {
            if (!state.atMenu && !blocksPin) {
                follow = true
                unseen = 0
                snapToBottom()
            }
        }
        LaunchedEffect(listState) {
            var dragged = false
            launch {
                listState.interactionSource.interactions.collect {
                    if (it is DragInteraction.Start) {
                        dragged = true
                        dragSerial++
                    }
                }
            }
            // One collector, so a scroll that just ended is judged before the
            // pin acts on it. Re-snaps whenever the end slipped out of view
            // while pinned: the viewport shrank (keyboard up, compass shown,
            // rotation), a row was added or grew, or a resume batch landed.
            // The viewport height and row count are part of the key, so each
            // frame of the keyboard animation is a new emission even while
            // "can scroll forward" stays true from one frame to the next.
            var wasScrolling = false
            snapshotFlow {
                val info = listState.layoutInfo
                PinProbe(
                    scrolling = listState.isScrollInProgress,
                    canScrollForward = listState.canScrollForward,
                    viewportHeight = info.viewportSize.height,
                    itemCount = info.totalItemsCount,
                )
            }
                .collect { (scrolling, canScrollForward) ->
                    if (scrolling) {
                        wasScrolling = true
                        return@collect
                    }
                    if (wasScrolling) {
                        wasScrolling = false
                        if (dragged || wheelScrolled.set) {
                            dragged = false
                            wheelScrolled.set = false
                            follow = listState.isNearBottom(slackPx)
                        }
                    }
                    if (follow && !blocksPin) {
                        unseen = 0
                        if (canScrollForward) snapToBottom()
                    }
                }
        }
        // iOS `remapHilite`: new lines or a trim of other rows keep the word
        // on its row; it moves to the nearest same word if that row was
        // rebuilt, and drops once the row has left the buffer.
        val currentHilite by rememberUpdatedState(hilite)
        LaunchedEffect(rows) {
            val anchor = currentHilite ?: return@LaunchedEffect
            val text = (rows.firstOrNull { it.key == anchor.rowKey } as? TranscriptRow.Mud)?.text?.text
            if (text == null) {
                onHilite(null)
                return@LaunchedEffect
            }
            if (anchor.end <= text.length && text.substring(anchor.start, anchor.end) == anchor.word) return@LaunchedEffect
            val found = TranscriptWord.find(anchor.word, text, anchor.start)
            onHilite(found?.let { anchor.copy(start = it.start, end = it.end) })
        }
        // iOS `clearHiliteIfOffscreen`: the word stays hilited until its
        // glyphs leave the log's visible window (a scroll, or the keyboard
        // covering it); still being in the buffer is not enough.
        LaunchedEffect(listState) {
            snapshotFlow {
                val anchor = currentHilite ?: return@snapshotFlow true
                val info = listState.layoutInfo
                if (info.visibleItemsInfo.isEmpty()) return@snapshotFlow true
                val item = info.visibleItemsInfo.firstOrNull { it.key == anchor.rowKey } ?: return@snapshotFlow false
                val top = item.offset + anchor.top
                val bottom = item.offset + anchor.bottom
                bottom - 1f > info.viewportStartOffset && top + 1f < info.viewportEndOffset
            }.collect { visible -> if (!visible) onHilite(null) }
        }

        val lastKey = rows.lastOrNull()?.key
        LaunchedEffect(listState, lastKey) {
            if (rows.isEmpty()) return@LaunchedEffect
            if (follow) {
                if (!blocksPin) snapToBottom()
            } else {
                unseen++
            }
        }

        // Port of the iOS resume reveal (`beginReveal`): a login or since batch
        // that brought a disconnect separator parks the separator on the
        // bottom edge (what the reader saw before leaving), holds 0.4 s, then
        // eases to the newest line over 1.0 s ease-in-out. A finger drag ends
        // it where the reader left it. Under the launch cover it is skipped
        // and the log stays pinned (iOS `prepareForLaunchSplashEnd`).
        val currentRows by rememberUpdatedState(rows)
        val revealId = state.resumeSeparatorId
        LaunchedEffect(listState, state.pendingResumeReveal, revealId, launchSplashVisible) {
            if (!state.pendingResumeReveal || revealId == null) return@LaunchedEffect
            fun finish(pin: Boolean) {
                revealing = false
                if (pin) {
                    follow = true
                    unseen = 0
                    snapToBottom()
                }
                onRevealFinished(revealId)
            }
            if (launchSplashVisible) {
                finish(pin = true)
                return@LaunchedEffect
            }
            revealing = true
            try {
                // Let the batch lay out first (iOS `DispatchQueue.main.async`).
                withFrameNanos { }
                val drags = dragSerial
                if (!jumpToSeparator(listState, currentRows, revealId)) {
                    finish(pin = true)
                    return@LaunchedEffect
                }
                delay(REVEAL_HOLD_MS)
                if (dragSerial != drags) {
                    finish(pin = false)
                    return@LaunchedEffect
                }
                jumpToSeparator(listState, currentRows, revealId)
                listState.animateScrollBy(
                    remainingScroll(listState),
                    tween(durationMillis = REVEAL_EASE_MS, easing = RevealEasing),
                )
                finish(pin = dragSerial == drags)
            } catch (e: CancellationException) {
                // Still active: a finger drag took the scroll (user input wins
                // the scroll mutex). The drag decides the pin.
                if (!currentCoroutineContext().isActive) {
                    revealing = false
                    throw e
                }
                finish(pin = false)
            }
        }

        SelectionContainer {
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(wheelScrolled) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                if (event.type == PointerEventType.Scroll) {
                                    wheelScrolled.set = true
                                    dragSerial++
                                }
                            }
                        }
                    },
            ) {
                itemsIndexed(rows, key = { _, it -> it.key }, contentType = { _, it -> it::class }) { index, row ->
                    when (row) {
                        is TranscriptRow.Mud -> MudRow(
                            row = row,
                            fontSize = if (row.enlarged) communicationFontSize else fontSize,
                            matrix = matrix,
                            hilite = hilite?.takeIf { it.rowKey == row.key },
                            onExitTap = {
                                val lineIndex = if (index in state.lines.indices && state.lines[index].id == row.key) {
                                    index
                                } else {
                                    state.lines.indexOfFirst { it.id == row.key }
                                }
                                val command = ScrollbackExit.command(state.lines, lineIndex)
                                command != null && onExitCommand(command)
                            },
                            onWordTap = { hit, top, bottom ->
                                val current = hilite
                                // The same word again clears it; another word moves it.
                                if (current != null && current.rowKey == row.key &&
                                    current.start == hit.start && current.end == hit.end
                                ) {
                                    onHilite(null)
                                } else {
                                    onHilite(WordHilite(row.key, hit.word, hit.start, hit.end, top, bottom))
                                }
                            },
                        )
                        is TranscriptRow.Separator -> SeparatorRow(row.stamp)
                    }
                }
                item(key = BOTTOM_ANCHOR_KEY, contentType = BOTTOM_ANCHOR_KEY) { Spacer(Modifier.fillMaxWidth()) }
            }
        }

        if (!follow && rows.isNotEmpty()) {
            val jump: () -> Unit = {
                follow = true
                unseen = 0
                listState.requestScrollToItem(bottomIndex)
            }
            if (unseen > 0) {
                ExtendedFloatingActionButton(
                    onClick = jump,
                    containerColor = PanelButton,
                    contentColor = Color.White,
                    icon = { Icon(Icons.Filled.KeyboardArrowDown, contentDescription = null) },
                    text = { Text("New lines") },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 12.dp),
                )
            } else {
                SmallFloatingActionButton(
                    onClick = jump,
                    containerColor = PanelButton,
                    contentColor = Color.White,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(12.dp),
                ) {
                    Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "Scroll to the newest line")
                }
            }
        }
    }
}

/** What the bottom pin watches; a new value on every viewport or row-count change. */
private data class PinProbe(
    val scrolling: Boolean,
    val canScrollForward: Boolean,
    val viewportHeight: Int,
    val itemCount: Int,
)

/**
 * One hilited word, port of iOS `WordHilite`: tied to its row by key and
 * offset, so a cap trim or new lines keep it. [top] / [bottom] are the
 * word's glyph box inside the row, for the off-screen check.
 */
@Immutable
private data class WordHilite(
    val rowKey: String,
    val word: String,
    val start: Int,
    val end: Int,
    val top: Float,
    val bottom: Float,
)

/** iOS `hiliteFill`: a yellow wash behind the glyphs (green in Matrix Mode). */
private val HiliteFill = Color(red = 0.98f, green = 0.80f, blue = 0.22f, alpha = 0.45f)

/** Brief (~250 ms) brighten flash behind a tapped scrollback exit row (Android #16). */
private const val EXIT_TAP_FLASH_MS = 250
private val ExitTapFlashColor = Color.White.copy(alpha = 0.24f)

/**
 * One MUD line. A quick tap on a word hilites it (the wash is painted behind
 * the glyphs and the line itself is not edited); tapping an exit row under
 * `Obvious exits:` sends that direction (or `open <direction>` for a closed
 * door) instead of hiliting, unless the tap is un-hiliting the active word.
 */
@Composable
private fun MudRow(
    row: TranscriptRow.Mud,
    fontSize: TextUnit,
    matrix: Boolean,
    hilite: WordHilite?,
    onExitTap: () -> Boolean,
    onWordTap: (TranscriptWord.Hit, Float, Float) -> Unit,
) {
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    var exitFlashTick by remember(row.key) { mutableIntStateOf(0) }
    val exitFlashAlpha = remember(row.key) { Animatable(0f) }
    LaunchedEffect(exitFlashTick) {
        if (exitFlashTick == 0) return@LaunchedEffect
        exitFlashAlpha.snapTo(1f)
        exitFlashAlpha.animateTo(0f, tween(durationMillis = EXIT_TAP_FLASH_MS))
    }
    val wash = MatrixShade.display(HiliteFill, matrix)
    val exitFlashWash = MatrixShade.display(ExitTapFlashColor, matrix)
    val density = LocalDensity.current
    val slopX = with(density) { 2.dp.toPx() }
    val slopY = with(density) { 3.dp.toPx() }
    val currentHilite by rememberUpdatedState(hilite)
    val currentOnExitTap by rememberUpdatedState(onExitTap)
    val currentOnWordTap by rememberUpdatedState(onWordTap)
    Text(
        text = row.text,
        color = Color(MatrixShade.display(Ansi.INK, matrix)),
        fontFamily = TerminalFont,
        fontSize = fontSize,
        style = TerminalLineStyle,
        softWrap = true,
        onTextLayout = { layout = it },
        modifier = Modifier
            .fillMaxWidth()
            .drawBehind {
                val flash = exitFlashAlpha.value
                if (flash > 0f) {
                    drawRoundRect(
                        color = exitFlashWash.copy(alpha = exitFlashWash.alpha * flash),
                        cornerRadius = CornerRadius(4.dp.toPx()),
                    )
                }
                val result = layout ?: return@drawBehind
                val word = hilite ?: return@drawBehind
                val length = result.layoutInput.text.length
                if (word.start < 0 || word.end > length || word.start >= word.end) return@drawBehind
                val first = result.getLineForOffset(word.start)
                val last = result.getLineForOffset(word.end - 1)
                for (line in first..last) {
                    val from = maxOf(word.start, result.getLineStart(line))
                    val to = minOf(word.end, result.getLineEnd(line))
                    if (from >= to) continue
                    val left = result.getHorizontalPosition(from, usePrimaryDirection = true)
                    val right = result.getHorizontalPosition(to, usePrimaryDirection = true)
                    val top = result.getLineTop(line) + 0.5f
                    val bottom = result.getLineBottom(line) - 0.5f
                    if (right - left <= 0.5f || bottom - top <= 0.5f) continue
                    drawRoundRect(
                        color = wash,
                        topLeft = Offset(minOf(left, right), top),
                        size = Size(abs(right - left), bottom - top),
                        cornerRadius = CornerRadius(2.dp.toPx()),
                    )
                }
            }
            .quickTap { position ->
                val result = layout ?: return@quickTap
                val text = result.layoutInput.text.text
                if (text.isEmpty()) return@quickTap
                // The glyph under the finger, with the iOS slop; a tap on a
                // gap or past the end of the line hits nothing.
                val caret = result.getOffsetForPosition(position)
                val index = listOf(caret, caret - 1).firstOrNull { i ->
                    i in text.indices && result.getBoundingBox(i).let { box ->
                        position.x >= box.left - slopX && position.x <= box.right + slopX &&
                            position.y >= box.top - slopY && position.y <= box.bottom + slopY
                    }
                } ?: return@quickTap
                val hit = TranscriptWord.span(text, index)
                val active = currentHilite
                // Standing rule: tapping the currently hilited word unhilites it first.
                if (hit != null && active != null && active.start == hit.start && active.end == hit.end) {
                    val top = result.getLineTop(result.getLineForOffset(hit.start))
                    val bottom = result.getLineBottom(result.getLineForOffset(hit.end - 1))
                    currentOnWordTap(hit, top, bottom)
                    return@quickTap
                }
                if (currentOnExitTap()) {
                    exitFlashTick++
                    return@quickTap
                }
                if (hit == null) return@quickTap
                val top = result.getLineTop(result.getLineForOffset(hit.start))
                val bottom = result.getLineBottom(result.getLineForOffset(hit.end - 1))
                currentOnWordTap(hit, top, bottom)
            },
    )
}

/**
 * A quick tap that never takes the touch from anyone else (iOS: the word
 * tap does not cancel touches and waits for the scroll pan to fail). It
 * watches on the final pass and gives up once the finger travels past touch
 * slop, the log scroll or the side-card swipe consumes the move, a second
 * finger lands, or the press outlasts a long press (text selection). Links
 * still open, and a link tap also hilites its word, as on iOS.
 */
private fun Modifier.quickTap(onTap: (Offset) -> Unit): Modifier = pointerInput(Unit) {
    val slop = viewConfiguration.touchSlop
    val longPress = viewConfiguration.longPressTimeoutMillis
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Final)
        val released = withTimeoutOrNull(longPress) {
            var outcome: Boolean? = null
            while (outcome == null) {
                val event = awaitPointerEvent(PointerEventPass.Final)
                val change = event.changes.firstOrNull { it.id == down.id }
                outcome = when {
                    change == null || event.changes.size > 1 -> false
                    !change.pressed -> true
                    change.isConsumed -> false
                    (change.position - down.position).getDistance() > slop -> false
                    else -> null
                }
            }
            outcome
        }
        if (released == true) onTap(down.position)
    }
}

/** iOS `UIView.AnimationOptions.curveEaseInOut`. */
private val RevealEasing = CubicBezierEasing(0.42f, 0f, 0.58f, 1f)
private const val REVEAL_HOLD_MS = 400L
private const val REVEAL_EASE_MS = 1_000

/**
 * iOS `jumpToSeparator`: the separator row's bottom on the viewport's bottom
 * edge, so the lines above are the ones the reader had already seen.
 * False when the separator is no longer in the buffer.
 */
private suspend fun jumpToSeparator(listState: LazyListState, rows: List<TranscriptRow>, id: String): Boolean {
    val index = rows.indexOfFirst { it is TranscriptRow.Separator && it.key == id }
    if (index < 0) return false
    listState.scrollToItem(index)
    val info = listState.layoutInfo
    val item = info.visibleItemsInfo.firstOrNull { it.index == index } ?: return true
    val viewport = info.viewportEndOffset - info.afterContentPadding - item.offset
    val back = viewport - item.size
    if (back > 0) listState.scrollBy(-back.toFloat())
    return true
}

/**
 * Distance from here to the end of the list. Rows past the visible window
 * are not measured yet, so they count at the visible rows' average height;
 * the pin after the ease lands exactly on the newest line.
 */
private fun remainingScroll(listState: LazyListState): Float {
    val info = listState.layoutInfo
    val visible = info.visibleItemsInfo
    val last = visible.lastOrNull() ?: return 0f
    val average = visible.sumOf { it.size }.toFloat() / visible.size
    val beyond = (info.totalItemsCount - 1 - last.index).coerceAtLeast(0)
    val tail = (last.offset + last.size - info.viewportEndOffset + info.afterContentPadding).coerceAtLeast(0)
    return tail + beyond * average
}

private fun LazyListState.isNearBottom(slackPx: Int): Boolean {
    val info = layoutInfo
    val last = info.visibleItemsInfo.lastOrNull() ?: return true
    if (last.index < info.totalItemsCount - 1) return false
    return last.offset + last.size <= info.viewportEndOffset + slackPx
}

/** Local disconnect divider: a rule, the stamp in caption type, a rule. */
@Composable
private fun SeparatorRow(stamp: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
    ) {
        HorizontalDivider(Modifier.weight(1f), color = NilgiriMuted)
        Text(
            text = stamp,
            style = MaterialTheme.typography.labelSmall,
            color = NilgiriMuted,
            textAlign = TextAlign.Center,
        )
        HorizontalDivider(Modifier.weight(1f), color = NilgiriMuted)
    }
}

/**
 * Command line: send on IME Send or the button. Up/Down (buttons or a
 * hardware keyboard's arrows) walk this session's command history; a
 * half-typed line is kept as the draft below the newest entry.
 */
@Composable
private fun CommandBar(
    state: SessionUiState,
    session: ImSessionManager,
    keepLastCommand: Boolean,
    sayOnly: Boolean,
    autocorrect: Boolean,
    focusRequester: FocusRequester,
    afterSend: (physicalKey: Boolean) -> Unit,
    hotButtonRecall: String,
    onTypedSend: () -> Unit,
    clearDraftTick: Int,
) {
    val ink = TerminalInk.matrix()
    // The typed line and the recall position belong to the character on screen.
    var field by remember(state.character) { mutableStateOf(TextFieldValue("")) }
    // -1 means the draft line, else an index into commandHistory.
    var historyIndex by rememberSaveable(state.character) { mutableIntStateOf(-1) }
    var draft by rememberSaveable(state.character) { mutableStateOf("") }
    val history = state.commandHistory
    // Grey placeholder: the hot-button line just sent (iOS PR #212), else this
    // character's last line, only while their switch is on.
    val placeholder = hotButtonRecall.ifEmpty { if (keepLastCommand) state.lastCommand else "" }

    fun show(text: String) {
        field = TextFieldValue(text, selection = TextRange(text.length))
    }

    fun recallOlder() {
        if (history.isEmpty()) return
        if (historyIndex == -1) {
            draft = field.text
            historyIndex = history.lastIndex
        } else if (historyIndex > 0) {
            historyIndex--
        }
        show(history[historyIndex.coerceIn(0, history.lastIndex)])
    }

    fun recallNewer() {
        if (historyIndex == -1) return
        if (historyIndex < history.lastIndex) {
            historyIndex++
            show(history[historyIndex])
        } else {
            historyIndex = -1
            show(draft)
        }
    }

    /**
     * Port of iOS `sendCommand`: a blank field repeats the grey last command
     * (split on `;` again); a separators-only line posts nothing; any other
     * line is remembered for this character, then split and posted.
     */
    fun send(physicalKey: Boolean = false) {
        val typed = field.text.trim()
        historyIndex = -1
        draft = ""
        if (typed.isEmpty()) {
            if (field.text.isNotEmpty()) show("")
            if (placeholder.isNotEmpty()) {
                session.submitCommand(placeholder, recordHistory = false)
                afterSend(physicalKey)
            }
            return
        }
        show("")
        if (ImSessionManager.commandPieces(typed).isEmpty()) return
        onTypedSend()
        session.rememberLastCommand(typed)
        session.submitCommand(typed)
        afterSend(physicalKey)
    }

    // A hot button clears the draft (iOS PR #212); focus is left alone.
    LaunchedEffect(clearDraftTick) {
        if (clearDraftTick > 0) {
            historyIndex = -1
            draft = ""
            if (field.text.isNotEmpty()) show("")
        }
    }

    /**
     * Port of iOS `sendSay`: posts `say` plus the trimmed field (as typed when
     * it already starts with `say`), whole, without `;` splitting and without
     * touching the grey last command. The field clears at once; a failed post
     * puts the draft back if nothing new was typed. The keyboard follows the
     * same hide switch as Send, after the line went out.
     */
    fun say(physicalKey: Boolean = false) {
        val draftLine = field.text
        if (draftLine.isBlank()) return
        historyIndex = -1
        draft = ""
        show("")
        session.submitSay(draftLine) { sent ->
            if (sent) {
                afterSend(physicalKey)
            } else if (field.text.isEmpty()) {
                show(draftLine)
            }
        }
    }

    /**
     * Return / IME Send. Say only (iOS PR #213) sends Return as say; a blank
     * Return then does nothing (no grey hint, no keyboard change).
     */
    fun submit(physicalKey: Boolean = false) {
        if (sayOnly) say(physicalKey) else send(physicalKey)
    }

    val canSay = field.text.isNotBlank()
    val canSend = canSay || placeholder.isNotEmpty()
    val iconInk = Color.White.matrix()

    Surface(color = ChromeBar) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 4.dp),
        ) {
            IconButton(onClick = ::recallOlder, enabled = history.isNotEmpty()) {
                Icon(Icons.Filled.KeyboardArrowUp, contentDescription = "Previous command", tint = Color.White.matrix())
            }
            IconButton(onClick = ::recallNewer, enabled = historyIndex != -1) {
                Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "Next command", tint = Color.White.matrix())
            }
            // Android #4 / iOS PR #213: Compose's autoCorrectEnabled=false is only a
            // hint, and Gboard keeps suggesting and correcting. With the Autocorrect
            // switch off the field also asks for NO_SUGGESTIONS, which turns
            // correction and the composing underline off in Gboard and Samsung
            // Keyboard. That composing region is the likely cause of IM-Client
            // #200, where a sent command came back into the field.
            val fieldWeight = Modifier.weight(1f)
            NoSuggestionsTextInput(enabled = !autocorrect) {
                OutlinedTextField(
                    value = field,
                    onValueChange = {
                        field = it
                        if (historyIndex != -1 && it.text != history.getOrNull(historyIndex)) historyIndex = -1
                    },
                    singleLine = true,
                    placeholder = {
                        if (placeholder.isNotEmpty()) {
                            Text(placeholder, fontFamily = TerminalFont, color = NilgiriMuted.matrix(), maxLines = 1)
                        }
                    },
                    textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = TerminalFont, color = ink),
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.None,
                        autoCorrectEnabled = autocorrect,
                        imeAction = ImeAction.Send,
                    ),
                    keyboardActions = KeyboardActions(onSend = { submit() }),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = ink,
                        unfocusedTextColor = ink,
                        cursorColor = ink,
                    ),
                    modifier = fieldWeight
                        .focusRequester(focusRequester)
                        .onPreviewKeyEvent { event ->
                            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                            when (event.key) {
                                Key.DirectionUp -> {
                                    recallOlder()
                                    true
                                }
                                Key.DirectionDown -> {
                                    recallNewer()
                                    true
                                }
                                Key.Enter, Key.NumPadEnter -> {
                                    // A physical Return keeps the field focused (Android #5).
                                    val device = event.nativeKeyEvent.deviceId
                                    submit(physicalKey = device != KeyCharacterMap.VIRTUAL_KEYBOARD)
                                    true
                                }
                                else -> false
                            }
                        },
                )
            }
            // Say then Send, as on iOS (`bubble.left.fill`, `paperplane.fill`).
            // Dimmed while they would do nothing: Say needs typed text; Send
            // also repeats the grey last command from an empty field.
            IconButton(onClick = ::say, enabled = canSay) {
                Icon(
                    Icons.Filled.ChatBubble,
                    contentDescription = "Say",
                    tint = if (canSay) iconInk else iconInk.copy(alpha = 0.38f),
                )
            }
            if (!sayOnly) {
                IconButton(onClick = { send() }, enabled = canSend) {
                    Icon(
                        Icons.AutoMirrored.Filled.Send,
                        contentDescription = "Send",
                        tint = if (canSend) iconInk else iconInk.copy(alpha = 0.38f),
                    )
                }
            }
        }
    }
}

/**
 * Welcome menu: Enter the game (`1`), Change password (`POST /password`),
 * Quit (`0`, which unlinks and returns to the name and password screen),
 * and Delete character when the menu lists it. Port of iOS `GameMenuPanel`.
 */
/**
 * In the command bar's place while the MUD is not attached (iOS PR #188
 * `ReconnectBanner`). The scrollback above is the saved transcript,
 * unchanged. Reconnect does not log in by itself (iOS PR #224, IM-Client
 * #222): it opens the login screen, where any character can be entered.
 */
@Composable
private fun ReconnectBanner(state: SessionUiState, session: ImSessionManager) {
    Surface(color = ChromeBar) {
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
        ) {
            Text(
                text = state.reconnectBannerText,
                color = Color.White,
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.fillMaxWidth(),
            )
            Button(
                onClick = { session.reconnect() },
                enabled = !state.reconnecting && !state.busy,
                colors = ButtonDefaults.buttonColors(containerColor = PanelButton, contentColor = Color.White),
                modifier = Modifier
                    .widthIn(max = 420.dp)
                    .fillMaxWidth()
                    .align(Alignment.CenterHorizontally),
            ) {
                Text("Reconnect", fontWeight = FontWeight.SemiBold)
                if (state.reconnecting) {
                    Spacer(Modifier.size(8.dp))
                    CircularProgressIndicator(
                        strokeWidth = 2.dp,
                        color = Color.White,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun GameMenuPanel(state: SessionUiState, session: ImSessionManager) {
    var changing by rememberSaveable { mutableStateOf(false) }
    var deleting by rememberSaveable(state.character) { mutableStateOf(false) }
    // Only a server that lists "3) Delete this character." on this menu gets the button.
    val offersDelete = remember(state.lines) { CharacterDeletion.menuOffersDelete(state.lines) }
    Surface(color = ChromeBar) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            if (changing) {
                ChangePasswordForm(session = session, onDone = { changing = false })
            } else {
                // One after the other, all the same prominent button (Android #15).
                MenuButton("Enter the game", enabled = !state.menuBusy, showsProgress = state.menuBusy) {
                    session.chooseMenu("1")
                }
                MenuButton("Change password", enabled = !state.menuBusy) { changing = true }
                MenuButton("Quit", enabled = !state.menuBusy) { session.chooseMenu("0") }
                if (offersDelete) {
                    MenuButton("Delete character", enabled = !state.menuBusy, destructive = true) { deleting = true }
                }
            }
        }
    }
    if (deleting) {
        DeleteCharacterDialog(
            character = state.character.orEmpty(),
            session = session,
            onDismiss = { deleting = false },
        )
    }
}

/**
 * One welcome-menu choice, the same full-width prominent button as Enter the
 * game (iOS PR #224 `menuButton`). Delete is red. The label is the game's
 * choice, not rewritten server text.
 */
@Composable
private fun MenuButton(
    title: String,
    enabled: Boolean,
    showsProgress: Boolean = false,
    destructive: Boolean = false,
    onClick: () -> Unit,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        colors = ButtonDefaults.buttonColors(
            containerColor = if (destructive) NilgiriError else PanelButton,
            contentColor = Color.White,
        ),
        modifier = Modifier
            .widthIn(max = 420.dp)
            .fillMaxWidth(),
    ) {
        Text(title, fontWeight = FontWeight.SemiBold)
        if (showsProgress) {
            Spacer(Modifier.size(8.dp))
            CircularProgressIndicator(
                strokeWidth = 2.dp,
                color = Color.White,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

/**
 * Menu choice `3`: the game's own warning, then the current password twice.
 * Confirm stays off until both fields are filled and match. The passwords go
 * only to the game's two prompts, never into history.
 */
@Composable
private fun DeleteCharacterDialog(character: String, session: ImSessionManager, onDismiss: () -> Unit) {
    var first by remember { mutableStateOf("") }
    var second by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val ready = first.isNotEmpty() && second.isNotEmpty() && first == second

    fun submit() {
        if (busy || !ready) return
        error = null
        busy = true
        session.deleteCharacter(first, second) { message ->
            busy = false
            first = ""
            second = ""
            if (message == null) onDismiss() else error = message
        }
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        icon = { Icon(Icons.Filled.Warning, contentDescription = null, tint = NilgiriError) },
        title = { Text(if (character.isEmpty()) "Delete character?" else "Delete $character?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(CharacterDeletion.WARNING, color = NilgiriError, fontWeight = FontWeight.SemiBold)
                Text("This cannot be undone. Enter your current password twice to confirm.")
                RevealablePasswordField(
                    value = first,
                    onValueChange = { first = it; error = null },
                    label = "Current password",
                    enabled = !busy,
                    imeAction = ImeAction.Next,
                    modifier = Modifier.fillMaxWidth(),
                )
                RevealablePasswordField(
                    value = second,
                    onValueChange = { second = it; error = null },
                    label = "Re-enter current password",
                    enabled = !busy,
                    onImeAction = { submit() },
                    modifier = Modifier.fillMaxWidth(),
                )
                if (second.isNotEmpty() && first.isNotEmpty() && first != second) {
                    Text("The passwords do not match.", color = NilgiriError, style = MaterialTheme.typography.bodySmall)
                }
                error?.let { Text(it, color = NilgiriError, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            Button(
                onClick = { submit() },
                enabled = ready && !busy,
                colors = ButtonDefaults.buttonColors(containerColor = NilgiriError, contentColor = Color.White),
            ) {
                if (busy) {
                    CircularProgressIndicator(strokeWidth = 2.dp, color = Color.White, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(8.dp))
                }
                Text("Delete forever")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy) { Text("Cancel") }
        },
    )
}

@Composable
private fun ChangePasswordForm(session: ImSessionManager, onDone: () -> Unit) {
    var current by remember { mutableStateOf("") }
    var new by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val filled = current.isNotEmpty() && new.isNotEmpty() && confirm.isNotEmpty()

    fun submit() {
        if (busy) return
        if (current.isEmpty() || new.isEmpty()) {
            error = "Enter the current and new password."
            return
        }
        if (new != confirm) {
            error = "New passwords do not match."
            return
        }
        error = null
        busy = true
        session.changePassword(current, new) { message ->
            busy = false
            if (message == null) onDone() else error = message
        }
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .widthIn(max = 420.dp)
            .fillMaxWidth(),
    ) {
        Text("Change password", style = MaterialTheme.typography.titleMedium, color = Color.White)
        RevealablePasswordField(
            value = current,
            onValueChange = { current = it },
            label = "Current password",
            enabled = !busy,
            imeAction = ImeAction.Next,
            modifier = Modifier.fillMaxWidth(),
        )
        RevealablePasswordField(
            value = new,
            onValueChange = { new = it },
            label = "New password",
            enabled = !busy,
            imeAction = ImeAction.Next,
            modifier = Modifier.fillMaxWidth(),
        )
        RevealablePasswordField(
            value = confirm,
            onValueChange = { confirm = it },
            label = "Confirm new password",
            enabled = !busy,
            imeAction = ImeAction.Done,
            onImeAction = { if (filled) submit() },
            modifier = Modifier.fillMaxWidth(),
        )
        error?.let {
            Text(it, color = NilgiriError, style = MaterialTheme.typography.bodyMedium)
        }
        Row(
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            TextButton(onClick = onDone, enabled = !busy) { Text("Cancel") }
            Spacer(Modifier.size(8.dp))
            ProgressButton(
                label = "Change",
                busy = busy,
                enabled = !busy && filled,
                onClick = ::submit,
            )
        }
    }
}

/**
 * Adds `TYPE_TEXT_FLAG_NO_SUGGESTIONS` (and drops `AUTO_CORRECT`) on the
 * editor the field opens while [enabled]. The interceptor is always in the
 * tree so flipping the switch does not rebuild the field; the new flags
 * apply from the next input session.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun NoSuggestionsTextInput(enabled: Boolean, content: @Composable () -> Unit) {
    val active by rememberUpdatedState(enabled)
    InterceptPlatformTextInput(
        interceptor = { request, nextHandler ->
            val modified = PlatformTextInputMethodRequest { outAttributes ->
                request.createInputConnection(outAttributes).also {
                    if (active) {
                        outAttributes.inputType = (outAttributes.inputType or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS) and
                            InputType.TYPE_TEXT_FLAG_AUTO_CORRECT.inv()
                    }
                }
            }
            nextHandler.startInputMethod(modified)
        },
        content = content,
    )
}

/** Set by a mouse-wheel event on the log, cleared when that scroll settles (Android #6). */
private class WheelFlag {
    var set: Boolean = false
}
