package net.nilgiri.imclient.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import net.nilgiri.imclient.data.local.PlaySettings
import net.nilgiri.imclient.data.local.PlaySwitch
import net.nilgiri.imclient.ui.theme.TerminalFont
import net.nilgiri.imclient.ui.theme.matrix
import kotlin.math.roundToInt

/** Which screen edge a side card slides from. */
enum class DrawerEdge { Start, End }

/**
 * Slide position of one side card, port of the iOS drawers' `travel` /
 * `settleCard`. `travel` is 0 (shut) to the card width (open). [isOpen] is
 * the last settled edge only: mid-drag travel is not an open, so a swipe
 * that slides back shut does not report anything.
 */
@Stable
class EdgeDrawerState internal constructor(private val scope: CoroutineScope) {
    var travel by mutableFloatStateOf(0f)
        private set
    var isOpen by mutableStateOf(false)
        private set
    var dragging by mutableStateOf(false)
        internal set
    internal var width = 0f
    internal var onOpenChange: (Boolean) -> Unit = {}
    private var job: Job? = null

    internal fun follow(next: Float) {
        job?.cancel()
        travel = next.coerceIn(0f, width)
    }

    /** Snaps fully open or fully away (0.22 s ease-out) and reports that edge once. */
    fun settle(open: Boolean) {
        job?.cancel()
        val target = if (open) width else 0f
        job = scope.launch {
            animate(travel, target, animationSpec = tween(220, easing = FastOutSlowInEasing)) { value, _ ->
                travel = value
            }
        }
        if (open != isOpen) {
            isOpen = open
            onOpenChange(open)
        }
    }

    fun open() = settle(true)
    fun close() = settle(false)
}

@Composable
fun rememberEdgeDrawerState(): EdgeDrawerState {
    val scope = rememberCoroutineScope()
    return remember { EdgeDrawerState(scope) }
}

/** Dark grey, see-through, so the log shows behind the card (iOS `menuGrey`). */
private val MenuGrey = Color(0x8C383838)

/**
 * Full-screen layer for one side card. Only a strip along [edge] takes the
 * opening swipe (24 dp plus the system inset, like iOS), so the log and the
 * bars keep their own touches. The strip is excluded from the system back
 * gesture. While the card is out, the rest of the screen dims by 0.4 ×
 * progress; a tap there, Back, or a swipe toward the edge shuts it.
 * [stripTop] / [stripHeight] limit the strip to part of the screen (the
 * right strip only runs beside the log, as on iOS).
 */
@Composable
fun EdgeDrawer(
    state: EdgeDrawerState,
    edge: DrawerEdge,
    onOpenChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    stripTop: Dp = 0.dp,
    stripHeight: Dp? = null,
    content: @Composable ColumnScope.(cardWidth: Dp) -> Unit,
) {
    val currentOnOpenChange by rememberUpdatedState(onOpenChange)
    state.onOpenChange = { currentOnOpenChange(it) }
    BackHandler(enabled = state.isOpen) { state.close() }
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    BoxWithConstraints(modifier.fillMaxSize()) {
        val cardWidth = min(300.dp, maxWidth * 0.84f)
        state.width = with(density) { cardWidth.toPx() }
        val width = state.width
        val progress = if (width > 0f) (state.travel / width).coerceIn(0f, 1f) else 0f
        val sign = if (edge == DrawerEdge.Start) 1f else -1f
        val insets = WindowInsets.safeDrawing.asPaddingValues()
        val sideInset = if (edge == DrawerEdge.Start) {
            insets.calculateLeftPadding(layoutDirection)
        } else {
            insets.calculateRightPadding(layoutDirection)
        }
        val stripWidth = maxOf(24.dp, sideInset + 20.dp)
        val drag = Modifier.drawerDrag(state, sign)

        if (state.travel > 0f) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.4f * progress))
                    .pointerInput(state) { detectTapGestures { state.close() } }
                    .then(drag),
            )
            val shape = if (edge == DrawerEdge.Start) {
                RoundedCornerShape(topEnd = 18.dp, bottomEnd = 18.dp)
            } else {
                RoundedCornerShape(topStart = 18.dp, bottomStart = 18.dp)
            }
            Column(
                modifier = Modifier
                    .align(if (edge == DrawerEdge.Start) Alignment.CenterStart else Alignment.CenterEnd)
                    .offset { IntOffset((sign * (state.travel - width)).roundToInt(), 0) }
                    .width(cardWidth)
                    .fillMaxHeight()
                    .shadow(14.dp, shape)
                    .clip(shape)
                    .background(MenuGrey)
                    .then(drag),
            ) {
                content(cardWidth)
            }
        }

        // The opening strip. Absent while the card is out so it cannot eat
        // taps meant for the card.
        if (state.travel < 8f || state.dragging) {
            Box(
                Modifier
                    .align(if (edge == DrawerEdge.Start) Alignment.TopStart else Alignment.TopEnd)
                    .offset(y = stripTop)
                    .width(stripWidth)
                    .then(if (stripHeight != null) Modifier.heightIn(max = stripHeight).fillMaxHeight() else Modifier.fillMaxHeight())
                    .systemGestureExclusion()
                    .then(drag),
            )
        }
    }
}

/**
 * Horizontal pan shared by the strip, the dim, and the card. A drag that
 * starts while shut only counts when it moves away from the edge. Release
 * settles open past 45 % of the width, counting a short fling.
 */
private fun Modifier.drawerDrag(state: EdgeDrawerState, sign: Float): Modifier =
    pointerInput(state, sign) {
        var origin = 0f
        var moved = 0f
        var decided = false
        var ignore = false
        val tracker = VelocityTracker()
        detectHorizontalDragGestures(
            onDragStart = {
                origin = state.travel
                moved = 0f
                decided = false
                ignore = false
                tracker.resetTracking()
            },
            onDragEnd = {
                state.dragging = false
                if (!ignore) {
                    val velocity = tracker.calculateVelocity().x * sign
                    val predicted = state.travel + velocity * 0.12f
                    state.settle(predicted > state.width * 0.45f)
                }
            },
            onDragCancel = {
                state.dragging = false
                if (!ignore) state.settle(state.travel > state.width * 0.45f)
            },
        ) { change, amount ->
            if (ignore) return@detectHorizontalDragGestures
            if (!decided) {
                decided = true
                // A shut card only follows a swipe away from its edge.
                if (origin < 1f && amount * sign <= 0f) {
                    ignore = true
                    return@detectHorizontalDragGestures
                }
                state.dragging = true
            }
            tracker.addPosition(change.uptimeMillis, change.position)
            moved += amount
            change.consume()
            state.follow(origin + moved * sign)
        }
    }

private const val REPORT_ISSUES_URL = "https://github.com/nilgirian/Nilgiri-IM-Android/issues/new/choose"
private const val NEWBIE_GUIDE_URL = "https://nilgiri.net/nilgiri/newbie-strategy"
private const val ABOUT_URL = "https://nilgiri.net/nilgiri/im_client"

/**
 * Left-edge card, port of iOS `KeyboardSettingsDrawer`: the keyboard
 * switches, Matrix Mode, Hide hot button labels, Keep last command, and
 * Show action help at the top; Report issues, the newbie guide, and About
 * open in the browser; Unlink, while in the game, sits at the bottom.
 */
@Composable
fun KeyboardSettingsDrawer(
    state: EdgeDrawerState,
    settings: PlaySettings,
    onSettingChange: (PlaySwitch, Boolean) -> Unit,
    showsUnlink: Boolean,
    onUnlink: () -> Unit,
    onOpenChange: (Boolean) -> Unit,
) {
    val uriHandler = LocalUriHandler.current
    EdgeDrawer(state = state, edge = DrawerEdge.Start, onOpenChange = onOpenChange) {
        val ink = Color(0xFFEBEBEB).matrix()
        // The rows scroll on a short landscape window; Unlink stays on the bottom.
        Column(
            verticalArrangement = Arrangement.spacedBy(22.dp),
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(
                    WindowInsets.safeDrawing
                        .only(WindowInsetsSides.Top + WindowInsetsSides.Start)
                        .asPaddingValues(),
                )
                .padding(start = 20.dp, end = 18.dp, top = 24.dp, bottom = 20.dp),
        ) {
            Text(
                "Keyboard",
                fontFamily = TerminalFont,
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.sp,
                color = Color(0xFF9E9E9E).matrix(),
                modifier = Modifier.semantics { heading() },
            )
            SettingSwitch("Hide keyboard in portrait mode", settings.hideKeyboardPortrait, ink) {
                onSettingChange(PlaySwitch.HideKeyboardPortrait, it)
            }
            SettingSwitch("Hide keyboard in landscape mode", settings.hideKeyboardLandscape, ink) {
                onSettingChange(PlaySwitch.HideKeyboardLandscape, it)
            }
            SettingSwitch("Matrix Mode", settings.matrixMode, ink) {
                onSettingChange(PlaySwitch.MatrixMode, it)
            }
            SettingSwitch("Hide hot button labels", settings.hideHotButtonLabels, ink) {
                onSettingChange(PlaySwitch.HideHotButtonLabels, it)
            }
            SettingSwitch("Keep last command", settings.keepLastCommand, ink) {
                onSettingChange(PlaySwitch.KeepLastCommand, it)
            }
            SettingSwitch("Show action help", settings.showActionHelp, ink) {
                onSettingChange(PlaySwitch.ShowActionHelp, it)
            }
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                InfoLink("Report issues", ink) { uriHandler.openUri(REPORT_ISSUES_URL) }
                InfoLink("Newbie guide", ink) { uriHandler.openUri(NEWBIE_GUIDE_URL) }
                InfoLink("About Nilgiri IM", ink) { uriHandler.openUri(ABOUT_URL) }
            }
        }
        if (showsUnlink) {
            Box(
                Modifier
                    .padding(
                        WindowInsets.safeDrawing
                            .only(WindowInsetsSides.Bottom + WindowInsetsSides.Start)
                            .asPaddingValues(),
                    )
                    .padding(start = 20.dp, bottom = 20.dp),
            ) {
                Text(
                    "Unlink",
                    color = ink,
                    fontSize = 17.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(Color.White.copy(alpha = 0.12f))
                        .clickable(role = Role.Button) {
                            state.close()
                            onUnlink()
                        }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun SettingSwitch(label: String, checked: Boolean, ink: Color, onChange: (Boolean) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Switch) { onChange(!checked) },
    ) {
        Text(label, color = ink, fontSize = 17.sp, modifier = Modifier.weight(1f).padding(end = 12.dp))
        Switch(
            checked = checked,
            onCheckedChange = null,
            colors = SwitchDefaults.colors(
                checkedTrackColor = Color(0xFFC7C7C7).matrix(),
                checkedThumbColor = Color.White,
                checkedBorderColor = Color.Transparent,
            ),
        )
    }
}

@Composable
private fun InfoLink(title: String, ink: Color, onClick: () -> Unit) {
    Text(
        title,
        color = ink,
        fontSize = 17.sp,
        textDecoration = TextDecoration.Underline,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = "Open in the browser", onClick = onClick)
            .padding(vertical = 6.dp),
    )
}
