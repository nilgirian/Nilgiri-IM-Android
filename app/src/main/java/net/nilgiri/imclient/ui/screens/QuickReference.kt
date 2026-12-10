package net.nilgiri.imclient.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.nilgiri.imclient.R
import net.nilgiri.imclient.ui.theme.TerminalFont
import net.nilgiri.imclient.ui.theme.matrix
import kotlin.math.max
import kotlin.math.min

private const val BEGINNER_GUIDE_URL = "https://nilgiri.net/nilgiri/ultimate-beginners-guide"
private const val STRATEGY_GUIDE_URL = "https://nilgiri.net/nilgiri/newbie-strategy"

/** The asset is the iOS 3200 x 1920 picture. */
private const val IMAGE_WIDTH = 3200f
private const val IMAGE_HEIGHT = 1920f
private const val MAX_ZOOM = 5f

/**
 * The purple guide phrases on the picture, in normalised image coordinates
 * (top-left origin), as measured for iOS PR #217. The two rects meet in the
 * gap between the lines, so a tap lands on one of them.
 */
private val LINK_AREAS = listOf(
    BEGINNER_GUIDE_URL to Rect(0.483f, 0.854f, 0.483f + 0.205f, 0.854f + 0.043f),
    STRATEGY_GUIDE_URL to Rect(0.538f, 0.897f, 0.538f + 0.127f, 0.897f + 0.043f),
)

/**
 * "QUICK REFERENCE" chip just under the name bar on the log (iOS PR #217).
 * 11 sp semibold monospaced, white 0.92 on white 0.30, 8 dp corners.
 */
@Composable
fun QuickReferenceButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Text(
        text = "QUICK REFERENCE",
        fontFamily = TerminalFont,
        fontWeight = FontWeight.SemiBold,
        fontSize = 11.sp,
        color = Color(0.92f, 0.92f, 0.92f).matrix(),
        maxLines = 1,
        modifier = modifier
            .background(Color(0.30f, 0.30f, 0.30f).matrix(), RoundedCornerShape(8.dp))
            .clickable(onClickLabel = "Open quick reference", onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .semantics { contentDescription = "Quick reference" },
    )
}

/**
 * Full-screen quick-reference card (iOS `QuickReferenceCard`, PR #217). The
 * picture is fitted on black inside the safe area. Pinch zooms up to five
 * times the fit and a drag pans while zoomed. A tap on either guide line
 * opens that page; any other tap, or Back, closes the card while the
 * picture is at the fit scale.
 */
@Composable
fun QuickReferenceCard(onClose: () -> Unit) {
    val uriHandler = LocalUriHandler.current
    val close by rememberUpdatedState(onClose)
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    BackHandler(onBack = onClose)
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            // The black margin outside the safe area.
            .pointerInput(Unit) { detectTapGestures { if (scale <= 1.05f) close() } }
            .clearAndSetSemantics {
                contentDescription = "Quick reference. Pinch to zoom. Tap to close."
                customActions = listOf(
                    CustomAccessibilityAction("Close") { close(); true },
                    CustomAccessibilityAction("Ultimate Beginner's Guide to playing DikuMUD") {
                        uriHandler.openUri(BEGINNER_GUIDE_URL); true
                    },
                    CustomAccessibilityAction("Strategy for Newbies Guide") {
                        uriHandler.openUri(STRATEGY_GUIDE_URL); true
                    },
                )
            },
    ) {
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
            val width = constraints.maxWidth.toFloat()
            val height = constraints.maxHeight.toFloat()
            val fit = min(width / IMAGE_WIDTH, height / IMAGE_HEIGHT)
            val fitWidth = IMAGE_WIDTH * fit
            val fitHeight = IMAGE_HEIGHT * fit
            val center = Offset(width / 2f, height / 2f)

            fun clamp(candidate: Offset, s: Float): Offset {
                val maxX = max(0f, (fitWidth * s - width) / 2f)
                val maxY = max(0f, (fitHeight * s - height) / 2f)
                return Offset(candidate.x.coerceIn(-maxX, maxX), candidate.y.coerceIn(-maxY, maxY))
            }

            Image(
                painter = painterResource(R.drawable.quick_reference),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(width, height) {
                        detectTransformGestures { centroid, pan, zoom, _ ->
                            val next = (scale * zoom).coerceIn(1f, MAX_ZOOM)
                            // Keep the picture point under the fingers in place.
                            val moved = centroid - center - (centroid - center - offset) * (next / scale) + pan
                            scale = next
                            offset = clamp(moved, next)
                        }
                    }
                    .pointerInput(width, height) {
                        detectTapGestures { point ->
                            // Undo the layer transform, then normalise to the fitted picture.
                            val local = center + (point - center - offset) / scale
                            val nx = (local.x - (width - fitWidth) / 2f) / fitWidth
                            val ny = (local.y - (height - fitHeight) / 2f) / fitHeight
                            val url = LINK_AREAS.firstOrNull { it.second.contains(Offset(nx, ny)) }?.first
                            when {
                                url != null -> uriHandler.openUri(url)
                                scale <= 1.05f -> close()
                            }
                        }
                    }
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = offset.x
                        translationY = offset.y
                    },
            )
        }
    }
}
