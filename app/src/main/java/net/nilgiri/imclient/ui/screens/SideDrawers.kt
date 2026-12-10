package net.nilgiri.imclient.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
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
import kotlin.math.abs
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
 * Full-screen layer for one side card. It takes no touches while shut: the
 * opening swipe comes from [transcriptSwipe] on the log, clear of Android's
 * back-gesture edges. While the card is out, the rest of the screen dims by
 * 0.4 × progress; a tap there, Back, or a swipe toward the edge shuts it.
 */
@Composable
fun EdgeDrawer(
    state: EdgeDrawerState,
    edge: DrawerEdge,
    onOpenChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.(cardWidth: Dp) -> Unit,
) {
    val currentOnOpenChange by rememberUpdatedState(onOpenChange)
    state.onOpenChange = { currentOnOpenChange(it) }
    BackHandler(enabled = state.isOpen) { state.close() }
    val density = LocalDensity.current
    BoxWithConstraints(modifier.fillMaxSize()) {
        val cardWidth = min(300.dp, maxWidth * 0.84f)
        state.width = with(density) { cardWidth.toPx() }
        val width = state.width
        val progress = if (width > 0f) (state.travel / width).coerceIn(0f, 1f) else 0f
        val sign = if (edge == DrawerEdge.Start) 1f else -1f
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
    }
}

/**
 * Opening swipe for both cards, anywhere over the log: right pulls out
 * [start] (Keyboard Settings), left pulls out [end] (Action Slots). It runs
 * after the log and its children see the touch, so it never takes a tap or
 * a scroll: it gives up as soon as the log claims the drag or the finger
 * travels a slop vertically first, and only locks once the finger has gone
 * a slop sideways and that clearly outweighs the vertical movement. From
 * the lock it consumes the events (cancelling a half-pressed link or hot
 * button), the card follows the finger, and release settles it open past
 * 45 % of its width, counting a short fling.
 */
fun Modifier.transcriptSwipe(start: EdgeDrawerState, end: EdgeDrawerState): Modifier =
    pointerInput(start, end) {
        val slop = viewConfiguration.touchSlop
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            // A card already out (or still sliding) owns the screen.
            if (start.travel > 0f || end.travel > 0f) return@awaitEachGesture
            val tracker = VelocityTracker()
            tracker.addPosition(down.uptimeMillis, down.position)
            var dx = 0f
            var dy = 0f
            var target: EdgeDrawerState? = null
            var sign = 0f
            while (target == null) {
                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                    ?: return@awaitEachGesture
                if (!change.pressed || change.isConsumed) return@awaitEachGesture
                val delta = change.positionChange()
                dx += delta.x
                dy += delta.y
                tracker.addPosition(change.uptimeMillis, change.position)
                if (abs(dy) > slop && abs(dy) >= abs(dx)) return@awaitEachGesture
                if (abs(dx) > slop && abs(dx) > abs(dy) * 1.2f) {
                    sign = if (dx > 0f) 1f else -1f
                    target = if (dx > 0f) start else end
                    change.consume()
                }
            }
            val card = target
            card.dragging = true
            var travel = abs(dx) - slop
            card.follow(travel)
            var released = false
            try {
                while (true) {
                    val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    tracker.addPosition(change.uptimeMillis, change.position)
                    if (!change.pressed) {
                        change.consume()
                        released = true
                        break
                    }
                    travel += change.positionChange().x * sign
                    change.consume()
                    card.follow(travel)
                }
            } finally {
                card.dragging = false
                val fling = if (released) tracker.calculateVelocity().x * sign * 0.12f else 0f
                card.settle(card.travel + fling > card.width * 0.45f)
            }
        }
    }

/**
 * Horizontal pan on the dim and the open card, so a swipe toward the edge
 * slides it shut. A drag that starts while shut only counts when it moves
 * away from the edge. Release settles open past 45 % of the width, counting
 * a short fling.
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
private const val ULTIMATE_BEGINNERS_GUIDE_URL = "https://nilgiri.net/nilgiri/ultimate-beginners-guide"
private const val NEWBIE_GUIDE_URL = "https://nilgiri.net/nilgiri/newbie-strategy"
private const val ABOUT_URL = "https://nilgiri.net/nilgiri/im_client"
private const val GOSSIP_URL = "https://nilgiri.net/gossip/"
private const val RANK_URL = "https://nilgiri.net/rank/"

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
            SettingSwitch("Show quick reference button", settings.showQuickReference, ink) {
                onSettingChange(PlaySwitch.ShowQuickReference, it)
            }
            SettingSwitch("Matrix Mode", settings.matrixMode, ink) {
                onSettingChange(PlaySwitch.MatrixMode, it)
            }
            SettingSwitch("Show HMV in scrollback", settings.showHmvInScrollback, ink) {
                onSettingChange(PlaySwitch.ShowHmvInScrollback, it)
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
            SettingSwitch("Say only (hide Send)", settings.sayOnly, ink) {
                onSettingChange(PlaySwitch.SayOnly, it)
            }
            SettingSwitch("Autocorrect", settings.autocorrect, ink) {
                onSettingChange(PlaySwitch.Autocorrect, it)
            }
            SettingSwitch("Large status line", settings.largeStatusLine, ink) {
                onSettingChange(PlaySwitch.LargeStatusLine, it)
            }
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                InfoLink("Report issues", ink) { uriHandler.openUri(REPORT_ISSUES_URL) }
                InfoLink("Ultimate Beginner's Guide", ink) { uriHandler.openUri(ULTIMATE_BEGINNERS_GUIDE_URL) }
                InfoLink("Newbie guide", ink) { uriHandler.openUri(NEWBIE_GUIDE_URL) }
                InfoLink("About Nilgiri IM", ink) { uriHandler.openUri(ABOUT_URL) }
                InfoLink("Gossip", ink) { uriHandler.openUri(GOSSIP_URL) }
                InfoLink("Rank", ink) { uriHandler.openUri(RANK_URL) }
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
