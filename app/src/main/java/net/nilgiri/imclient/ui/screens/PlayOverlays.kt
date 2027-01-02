package net.nilgiri.imclient.ui.screens

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.key
import androidx.compose.runtime.withFrameNanos
import android.os.SystemClock
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import net.nilgiri.imclient.data.game.RoomExitListing
import net.nilgiri.imclient.session.ProgressPulse
import net.nilgiri.imclient.ui.theme.TerminalFont
import net.nilgiri.imclient.ui.theme.TerminalInk
import net.nilgiri.imclient.ui.theme.matrix

/** iOS: hold two seconds, then fade over 0.8 s. */
private const val FLASH_HOLD_MS = 2_000L
private const val FLASH_FADE_MS = 800

/** Android #3: the death banner holds one second longer than iOS so it can be read. */
private const val DEATH_HOLD_MS = FLASH_HOLD_MS + 1_000L

/**
 * YOU ARE DEAD! (red) and +87 XP! / LEVEL! (yellow) over the
 * transcript or raid, a third of the way down. Port of iOS AwardStack:
 * a newer award pushes the visible ones up while they fade; neither takes taps.
 * Ids seen when this screen appears are not replayed.
 */
@Composable
fun PlayFlashOverlay(
    deathBannerId: Int,
    progressPulse: ProgressPulse?,
    modifier: Modifier = Modifier,
    holdDeathBanner: Boolean = false,
) {
    val death = remember { Animatable(0f) }
    var stack by remember { mutableStateOf(AwardStack()) }
    var seenDeath by remember { mutableIntStateOf(deathBannerId) }
    var seenPulse by remember { mutableIntStateOf(progressPulse?.id ?: 0) }
    var wasHoldingDeath by remember { mutableStateOf(false) }
    LaunchedEffect(deathBannerId, holdDeathBanner) {
        if (holdDeathBanner) {
            // Raid death exit: keep the banner fully visible, and awards waiting,
            // until the raid screen closes.
            wasHoldingDeath = true
            seenDeath = maxOf(seenDeath, deathBannerId)
            stack = stack.beginDeath()
            playDeathBanner(
                hold = true,
                show = { death.snapTo(1f) },
                fade = { death.animateTo(0f, tween(FLASH_FADE_MS, easing = LinearOutSlowInEasing)) },
            )
            return@LaunchedEffect
        }
        if (wasHoldingDeath) {
            wasHoldingDeath = false
            death.snapTo(0f)
            stack = stack.endDeath(awardClockMs())
        }
        if (deathBannerId == seenDeath || deathBannerId <= 0) return@LaunchedEffect
        seenDeath = deathBannerId
        stack = stack.beginDeath()
        playDeathBanner(
            hold = false,
            show = { death.snapTo(1f) },
            fade = { death.animateTo(0f, tween(FLASH_FADE_MS, easing = LinearOutSlowInEasing)) },
        )
        stack = stack.endDeath(awardClockMs())
    }

    LaunchedEffect(progressPulse?.id) {
        val pulse = progressPulse ?: return@LaunchedEffect
        if (pulse.id <= seenPulse) return@LaunchedEffect
        val messages = pulse.messagesToShow(seenPulse)
        seenPulse = pulse.id
        if (holdDeathBanner) stack = stack.beginDeath()
        val now = awardClockMs()
        messages.forEach { stack = stack.add(it, now) }
    }
    // Awards that arrived before the primary award had its minimum time wait
    // in the queue and take the center slot in order once it has.
    LaunchedEffect(stack.queued.isNotEmpty(), stack.primarySinceMs, stack.deathActive, stack.entries.size) {
        while (true) {
            val wait = stack.timeUntilPromotionMs(awardClockMs()) ?: break
            if (wait > 0) delay(wait)
            stack = stack.promoteQueued(awardClockMs())
        }
    }

    BoxWithConstraints(modifier.fillMaxSize()) {
        val sizeDp = (maxOf(72f, minOf(maxWidth.value, maxHeight.value) * 0.28f) * 0.75f)
        val fontSize = with(LocalDensity.current) { sizeDp.dp.toSp() }
        val deathOpacity = if (holdDeathBanner) 1f else death.value
        if (deathOpacity > 0.01f) {
            FlashText("YOU ARE DEAD!", Color.Red.copy(alpha = 0.7f).matrix(), fontSize, deathOpacity, maxLines = 3)
        }
        stack.entries.forEach { entry ->
            key(entry.id) {
                LaunchedEffect(entry.id, entry.lift) {
                    if (entry.lift == 0) {
                        delay(FLASH_HOLD_MS)
                        stack = stack.beginFade(entry.id)
                        delay(FLASH_FADE_MS.toLong())
                    } else {
                        delay(AwardStack.STACK_MS.toLong())
                    }
                    stack = stack.remove(entry.id)
                }
                StackedAwardText(entry, fontSize)
            }
        }
    }
}

/** Shared timing: normal hold and fade, or full opacity with no fade until cancelled (raid death exit). */
internal suspend fun playDeathBanner(
    hold: Boolean,
    show: suspend () -> Unit,
    fade: suspend () -> Unit,
) {
    show()
    if (hold) {
        kotlinx.coroutines.awaitCancellation()
    }
    delay(DEATH_HOLD_MS)
    fade()
}

/** Monotonic clock for award timing. */
private fun awardClockMs(): Long = SystemClock.elapsedRealtime()

@Composable
private fun StackedAwardText(entry: AwardBanner, fontSize: TextUnit) {
    val lift = remember { Animatable(0f) }
    val opacity = remember { Animatable(1f) }
    val bornLifted = remember { entry.lift > 0 }
    LaunchedEffect(entry.lift) {
        if (entry.lift > 0) {
            // Created already pushed (should not happen with the minimum primary
            // time): draw it fully visible for one frame before moving and fading.
            if (bornLifted && lift.value == 0f) withFrameNanos { }
            lift.animateTo(entry.lift.toFloat(), tween(AwardStack.STACK_MS, easing = LinearOutSlowInEasing))
        }
    }
    val rising = entry.lift > 0
    LaunchedEffect(entry.fading, rising) {
        if (entry.fading) {
            if (bornLifted && opacity.value == 1f && lift.value == 0f) withFrameNanos { }
            val duration = if (rising) AwardStack.STACK_MS else FLASH_FADE_MS
            opacity.animateTo(0f, tween(duration, easing = LinearOutSlowInEasing))
        }
    }
    val stepPx = with(LocalDensity.current) { (fontSize * 1.2f).toPx() }
    FlashText(
        entry.message,
        Color.Yellow.copy(alpha = 0.7f).matrix(),
        fontSize,
        opacity.value,
        maxLines = 1,
        offsetY = -lift.value * stepPx,
    )
}

@Composable
private fun FlashText(
    text: String,
    color: Color,
    fontSize: TextUnit,
    opacity: Float,
    maxLines: Int,
    offsetY: Float = 0f,
) {
    Text(
        text = text,
        color = color,
        fontSize = fontSize,
        // Android #3: the inherited body style fixes lineHeight at 24 sp, so the
        // wrapped lines of this large text were drawn on top of each other.
        lineHeight = fontSize * 1.05f,
        fontWeight = FontWeight.Bold,
        textAlign = TextAlign.Center,
        maxLines = maxLines,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .alpha(opacity)
            // Centre the text on the upper third of the transcript.
            .layout { measurable, constraints ->
                val placeable = measurable.measure(constraints.copy(minHeight = 0))
                val height = if (constraints.hasBoundedHeight) constraints.maxHeight else placeable.height
                layout(constraints.maxWidth, height) {
                    val y = (height / 3 - placeable.height / 2).coerceAtLeast(0)
                    placeable.place((constraints.maxWidth - placeable.width) / 2, y + offsetY.roundToInt())
                }
            },
    )
}

/** Hot-button plate: white 0.20 over the bar, 0.42 while lit (iOS `Chrome`). */
private val PlateRest = Color.White.copy(alpha = 0.20f)
private val PlateLit = Color.White.copy(alpha = 0.42f)

private data class Direction(val label: String, val command: String)

private val COMPASS = listOf(
    Direction("N", "north"),
    Direction("S", "south"),
    Direction("W", "west"),
    Direction("E", "east"),
    Direction("U", "up"),
    Direction("D", "down"),
)

/**
 * Compass row from iOS `ActionPanel` (iOS PR #211), driven by the last
 * room-exit listing. Before any listing every letter works. Afterwards an
 * open exit shows its letter on the plate; a dark exit (unlit room) is the
 * outline with no fill and still sends; a closed door is the same outline
 * with a solid black interior and a grey letter and does not send; a
 * direction the listing does not name draws no plate and no letter, but
 * keeps its slot width so the other buttons do not shift. A tap lights the
 * plate for a quarter second. The command sent is the direction word.
 */
@Composable
fun CompassRow(
    exits: RoomExitListing?,
    onSend: (String) -> Unit,
    modifier: Modifier = Modifier,
    hideLabels: Boolean = false,
) {
    val inkRest = TerminalInk.matrix()
    val inkLit = Color.White.matrix()
    // iOS: the old grey (ink 0.78 at alpha 0.38 over the 0.20 plate) drawn
    // opaque on black: 0.78 * 0.38 + 0.20 * 0.62 = white 0.4204.
    val inkClosed = Color(0.4204f, 0.4204f, 0.4204f).matrix()
    val closedFill = Color.Black
    val lit = remember { mutableStateMapOf<String, Int>() }
    val scope = rememberCoroutineScope()
    Row(modifier.padding(horizontal = 4.dp).padding(top = 4.dp)) {
        COMPASS.forEach { direction ->
            val known = exits != null
            val door = exits?.door(direction.command)
            val present = !known || door != null
            val closed = door == RoomExitListing.Door.Closed
            val usable = !known || door == RoomExitListing.Door.Open || door == RoomExitListing.Door.Dark
            val isLit = usable && lit.containsKey(direction.command)
            val outlined = (door == RoomExitListing.Door.Dark && !isLit) || closed
            val ink = when {
                isLit -> inkLit
                closed -> inkClosed
                else -> inkRest
            }
            val shape = RoundedCornerShape(8.dp)
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .weight(1f)
                    .padding(3.dp)
                    .then(
                        when {
                            !present -> Modifier
                            closed -> Modifier
                                .background(closedFill, shape)
                                .border(BorderStroke(1.dp, PlateRest), shape)
                            outlined -> Modifier.border(BorderStroke(1.dp, PlateRest), shape)
                            else -> Modifier.background(if (isLit) PlateLit else PlateRest, shape)
                        },
                    )
                    .clickable(enabled = usable && present) {
                        val token = (lit[direction.command] ?: 0) + 1
                        lit[direction.command] = token
                        scope.launch {
                            delay(250)
                            if (lit[direction.command] == token) lit.remove(direction.command)
                        }
                        onSend(direction.command)
                    }
                    .then(
                        if (present) {
                            Modifier.semantics { contentDescription = direction.command }
                        } else {
                            Modifier.clearAndSetSemantics { }
                        },
                    )
                    .padding(vertical = 10.dp),
            ) {
                Text(
                    text = direction.label,
                    color = ink,
                    fontFamily = TerminalFont,
                    // "Hide hot button labels" hides the letter; the plate still lights.
                    modifier = Modifier.alpha(if (present && !hideLabels) 1f else 0f),
                )
            }
        }
    }
}
