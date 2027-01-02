package net.nilgiri.imclient.raid

import net.nilgiri.imclient.ui.screens.PlayFlashOverlay
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import net.nilgiri.imclient.ui.terminal.ansiAnnotatedString
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import net.nilgiri.imclient.ui.actions.ActionMenuStore
import net.nilgiri.imclient.ui.actions.ActionShortcut
import net.nilgiri.imclient.ui.screens.ActionSlotsDrawer
import net.nilgiri.imclient.ui.screens.HotButtonStack
import net.nilgiri.imclient.ui.screens.rememberEdgeDrawerState
import net.nilgiri.imclient.raid.filament.RaidFilamentView
import kotlin.math.hypot
import kotlin.math.roundToInt

@Composable
fun RaidScreen(
    playerName: String,
    onClose: () -> Unit,
    autoLive: Boolean = false,
    wsUrl: String = "",
    raidId: String = "",
    joinToken: String = "",
    roomId: Int = 0,
    playerId: String = "",
) {
    val context = LocalContext.current
    val session = remember(playerName, autoLive, wsUrl, raidId, joinToken) {
        if (!autoLive) RaidLogStore.shared.clear()
        RaidSession(
            playerName,
            autoLive = autoLive,
            initialRaidId = if (autoLive) raidId else null,
        )
    }
    val state by session.state.collectAsStateWithLifecycle()
    val menu = remember { ActionMenuStore(context) }
    val actionDrawer = rememberEdgeDrawerState()
    var showLiveSheet by remember { mutableStateOf(false) }
    var filamentView by remember { mutableStateOf<RaidFilamentView?>(null) }

    LaunchedEffect(playerName) { menu.reload(playerName) }
    LaunchedEffect(autoLive, wsUrl, raidId, joinToken, playerId, roomId) {
        if (!autoLive) return@LaunchedEffect
        session.connectLive(
            url = wsUrl,
            token = joinToken,
            raidId = raidId,
            playerId = playerId,
        )
    }
    DisposableEffect(session) {
        session.onDismiss = onClose
        onDispose {
            session.setStrafe(0.0)
            session.shutdown()
            filamentView?.destroy()
        }
    }
    LaunchedEffect(state) { filamentView?.apply(state) }

    val targetName = state.world.targetedId?.let { state.world.entity(it)?.commandKeyword }
    val playerFacing = state.world.selfPlayer?.facing ?: 0.0
    val orbitYaw = if (state.cameraMode == RaidCameraMode.firstPerson) state.firstPersonCamera.yaw else state.thirdPersonCamera.yaw
    val lookYaw = RaidMath.lockedCameraLookYaw(playerFacing, orbitYaw)
    val needle = RaidMath.compassNeedleAngle(state.world.roomNorthHeading, lookYaw)

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            factory = { ctx ->
                RaidFilamentView(ctx, session).also { filamentView = it }
            },
            modifier = Modifier.fillMaxSize(),
            update = { it.apply(state) },
        )

        Column(Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 8.dp)) {
            RaidTopBar(
                state = state,
                onClose = { session.dismiss() },
                onToggleCamera = { session.toggleCamera() },
                onLive = {
                    if (state.mode == RaidPlayMode.sandbox) showLiveSheet = true else session.startSandbox()
                },
                onKeyboard = { session.toggleKeyboard() },
            )
            Spacer(Modifier.weight(1f))
            RaidBottomChrome(state, session)
        }

        RaidCompass(
            needleRadians = needle,
            modifier = Modifier.align(Alignment.TopStart).padding(top = 52.dp, start = 16.dp),
        )

        RaidStrafeButtons(
            onChange = { session.setStrafe(it) },
            modifier = Modifier.align(Alignment.TopEnd).padding(top = 52.dp, end = 56.dp),
        )

        Row(
            modifier = Modifier.align(Alignment.BottomStart).padding(start = 16.dp, bottom = 78.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            RaidDPad(cameraOrbitActive = state.cameraOrbitActive) { x, y -> session.setPadMove(x, y) }
            RaidCameraOrbitButton(
                active = state.cameraOrbitActive,
                onSingleTap = { session.toggleCameraOrbit() },
                onDoubleTap = { session.resetCamera() },
            )
        }

        HotButtonStack(
            buttons = menu.buttons,
            target = targetName,
            hideLabels = false,
            onSend = { button ->
                ActionShortcut.command(button.text, targetName)?.let(session::command)
            },
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 8.dp, bottom = 8.dp)
                .fillMaxHeight(),
        )

        // Nilgiri-Raid #26: death / XP / level banners, same overlay as chat. Takes no touches.
        PlayFlashOverlay(
            deathBannerId = state.deathBannerId,
            progressPulse = state.progressPulse,
            holdDeathBanner = state.holdsDeathBanner,
        )

        ActionSlotsDrawer(
            state = actionDrawer,
            menu = menu,
            hilitedWord = targetName,
            onOpenChange = {},
            onSend = { session.command(it) },
        )
    }

    if (showLiveSheet) {
        RaidLiveJoinSheet(
            state = state,
            onHost = { session.updateLiveFields(host = it) },
            onRaidId = { session.updateLiveFields(raidId = it) },
            onToken = { session.updateLiveFields(token = it) },
            onPlayerId = { session.updateLiveFields(playerId = it) },
            onConnect = {
                session.connectLive()
                showLiveSheet = false
            },
            onDismiss = { showLiveSheet = false },
        )
    }
}

@Composable
private fun RaidTopBar(
    state: RaidUiState,
    onClose: () -> Unit,
    onToggleCamera: () -> Unit,
    onLive: () -> Unit,
    onKeyboard: () -> Unit,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ChromeButton("Close", onClose)
        Text(state.status, color = Color.White.copy(alpha = 0.85f), fontSize = 12.sp, fontFamily = FontFamily.Monospace, maxLines = 1)
        Spacer(Modifier.weight(1f))
        state.world.selfPlayer?.let { player ->
            Text(
                "HP ${(player.hp ?: 0.0).toInt()}/${(player.maxHp ?: 0.0).toInt()}   Mana ${(player.mana ?: 0.0).toInt()}/${(player.maxMana ?: 0.0).toInt()}",
                color = Color.White.copy(alpha = 0.85f),
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace,
            )
        }
        ChromeButton(if (state.cameraMode == RaidCameraMode.thirdPerson) "1P" else "3P", onToggleCamera)
        ChromeButton(if (state.mode == RaidPlayMode.sandbox) "Live Raid" else "Sandbox", onLive)
        ChromeButton("⌨", onKeyboard)
    }
}

@Composable
private fun RaidBottomChrome(state: RaidUiState, session: RaidSession) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (state.showKeyboard) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BasicTextField(
                    value = state.commandText,
                    onValueChange = session::setCommandText,
                    singleLine = true,
                    textStyle = TextStyle(color = Color.White, fontSize = 14.sp, fontFamily = FontFamily.Monospace),
                    cursorBrush = SolidColor(Color.White),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { session.submitCommand() }),
                    modifier = Modifier
                        .weight(1f)
                        .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    decorationBox = { inner ->
                        if (state.commandText.isEmpty()) {
                            Text("command", color = Color.White.copy(alpha = 0.4f), fontSize = 14.sp)
                        }
                        inner()
                    },
                )
                ChromeButton("Send") { session.submitCommand() }
            }
        }
        val listState = rememberLazyListState()
        LaunchedEffect(state.logLines.size) {
            if (state.logLines.isNotEmpty()) {
                listState.scrollToItem(state.logLines.lastIndex)
            }
        }
        state.connectionStatus?.let { connectionStatus ->
            Text(
                text = connectionStatus,
                color = Color.White,
                fontSize = 11.sp,
                modifier = Modifier
                    .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            )
        }
        LazyColumn(
            state = listState,
            modifier = Modifier
                .widthIn(max = 520.dp)
                .fillMaxWidth(0.62f)
                .heightIn(min = 54.dp, max = 82.dp)
                .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(8.dp))
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            itemsIndexed(state.logLines) { _, line ->
                Text(
                    text = ansiAnnotatedString(raw = line, columns = 80),
                    fontSize = 11.sp,
                    lineHeight = 14.sp,
                    fontFamily = FontFamily.Monospace,
                )
            }
        }
    }
}

@Composable
private fun ChromeButton(label: String, onClick: () -> Unit) {
    Text(
        label,
        color = Color.White,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(Color.White.copy(alpha = 0.16f))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    )
}

@Composable
private fun RaidLiveJoinSheet(
    state: RaidUiState,
    onHost: (String) -> Unit,
    onRaidId: (String) -> Unit,
    onToken: (String) -> Unit,
    onPlayerId: (String) -> Unit,
    onConnect: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Live Raid") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(state.liveHost, onHost, label = { Text("ws://…") }, singleLine = true)
                OutlinedTextField(state.liveRaidId, onRaidId, label = { Text("raid_id") }, singleLine = true)
                OutlinedTextField(state.liveToken, onToken, label = { Text("token") }, singleLine = true)
                OutlinedTextField(state.livePlayerId, onPlayerId, label = { Text("player_id") }, singleLine = true)
                Text("Connects over OkHttp WebSocket and authenticates with the join token.", fontSize = 12.sp)
            }
        },
        confirmButton = { TextButton(onClick = onConnect) { Text("Connect") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun RaidCompass(needleRadians: Double, modifier: Modifier = Modifier) {
    Canvas(modifier.size(50.dp)) {
        drawCircle(Color.Black.copy(alpha = 0.48f))
        drawCircle(Color.White.copy(alpha = 0.38f), style = Stroke(width = 2f))
        rotate(Math.toDegrees(needleRadians).toFloat()) {
            drawLine(Color.White.copy(alpha = 0.55f), Offset(size.width / 2, size.height / 2 + 4), Offset(size.width / 2, size.height / 2 + 16), strokeWidth = 4f)
            val path = Path().apply {
                moveTo(size.width / 2, 8f)
                lineTo(size.width / 2 + 6f, 24f)
                lineTo(size.width / 2 - 6f, 24f)
                close()
            }
            drawPath(path, Color.Red)
        }
    }
}

@Composable
private fun RaidStrafeButtons(onChange: (Double) -> Unit, modifier: Modifier = Modifier) {
    var left by remember { mutableStateOf(false) }
    var right by remember { mutableStateOf(false) }
    fun emit() {
        var value = 0.0
        if (right) value += 1
        if (left) value -= 1
        onChange(value)
    }
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ImmediateHold("‹", left) { held ->
            left = held
            emit()
        }
        ImmediateHold("›", right) { held ->
            right = held
            emit()
        }
    }
}

@Composable
private fun ImmediateHold(label: String, held: Boolean, onHold: (Boolean) -> Unit) {
    val hold = rememberUpdatedState(onHold)
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(40.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (held) Color.Yellow else Color.White.copy(alpha = 0.16f))
            .border(if (held) 2.dp else 1.dp, if (held) Color.Yellow else Color.White.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val pointerId = down.id
                    hold.value(true)
                    down.consume()
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == pointerId } ?: continue
                            if (change.changedToUp() || !change.pressed) {
                                change.consume()
                                break
                            }
                        }
                    } finally {
                        hold.value(false)
                    }
                }
            },
    ) {
        Text(label, color = if (held) Color.Black else Color.White, fontWeight = FontWeight.Bold, fontSize = 20.sp)
    }
}

@Composable
private fun RaidCameraOrbitButton(active: Boolean, onSingleTap: () -> Unit, onDoubleTap: () -> Unit) {
    var lastTap by remember { mutableLongStateOf(0L) }
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(40.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (active) Color.Yellow else Color.White.copy(alpha = 0.16f))
            .border(if (active) 2.dp else 1.dp, if (active) Color.Yellow else Color.White.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
            .clickable {
                val now = System.currentTimeMillis()
                if (now - lastTap <= 320L) {
                    onDoubleTap()
                    lastTap = 0L
                } else {
                    onSingleTap()
                    lastTap = now
                }
            },
    ) {
        Icon(Icons.Filled.PhotoCamera, contentDescription = "Camera", tint = if (active) Color.Black else Color.White)
    }
}

@Composable
private fun RaidDPad(cameraOrbitActive: Boolean, onChange: (Double, Double) -> Unit) {
    val size = 118.dp
    val knob = 46.dp
    var knobX by remember { mutableFloatStateOf(0f) }
    var knobY by remember { mutableFloatStateOf(0f) }
    val padChange = rememberUpdatedState(onChange)
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.12f))
            .border(1.dp, Color.White.copy(alpha = 0.35f), CircleShape)
            .pointerInput(cameraOrbitActive) {
                fun emit(x: Float, y: Float) {
                    val radius = ((size.toPx() - knob.toPx()) / 2f)
                    var dx = x - size.toPx() / 2f
                    var dy = y - size.toPx() / 2f
                    val length = hypot(dx, dy)
                    if (length > radius && length > 0f) {
                        dx = dx / length * radius
                        dy = dy / length * radius
                    }
                    knobX = dx
                    knobY = dy
                    padChange.value((dx / radius).toDouble(), (-dy / radius).toDouble())
                }
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val pointerId = down.id
                    emit(down.position.x, down.position.y)
                    down.consume()
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == pointerId } ?: continue
                            if (change.changedToUp() || !change.pressed) {
                                change.consume()
                                break
                            }
                            emit(change.position.x, change.position.y)
                            change.consume()
                        }
                    } finally {
                        knobX = 0f
                        knobY = 0f
                        padChange.value(0.0, 0.0)
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .offset { IntOffset(knobX.roundToInt(), knobY.roundToInt()) }
                .size(knob)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.35f)),
        )
    }
}
