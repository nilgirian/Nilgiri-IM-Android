package net.nilgiri.imclient.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.nilgiri.imclient.BuildConfig
import net.nilgiri.imclient.R
import net.nilgiri.imclient.ui.theme.matrix

/** How long the launch cover stays before its fade (iOS: three seconds, then 0.35 s ease-out). */
const val LAUNCH_SPLASH_MS = 3_000L
const val LAUNCH_SPLASH_FADE_MS = 350

/**
 * White launch cover with the credits, port of iOS `LaunchSplash` (PR #183).
 * App name, the app credit, the world credit, and the version line sit an
 * eighth of the screen down; the knight and dice fill the space under them,
 * scaled to fit and resting on the bottom. Black on white in every mode
 * (Matrix Mode shades the ink only). Touches stop here while it is up.
 *
 * The art ships as an 800 px WebP in `drawable-nodpi` (about 50 KB, under
 * 3 MB decoded), so it is never scaled up per density on the 3 GB Tab M8.
 */
@Composable
fun LaunchSplash(modifier: Modifier = Modifier) {
    val ink = Color.Black.matrix()
    BoxWithConstraints(
        modifier
            .fillMaxSize()
            .background(Color.White)
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) awaitPointerEvent().changes.forEach { it.consume() }
                }
            }
            .semantics(mergeDescendants = true) {},
    ) {
        val top = maxHeight / 8
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing),
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(22.dp),
                modifier = Modifier.padding(start = 32.dp, end = 32.dp, top = top),
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Credit(stringResource(R.string.app_name), ink, size = 22, weight = FontWeight.SemiBold)
                    Credit("by Frederick Manligas Nacino", ink)
                }
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Credit("Nilgiri the Forgotten World", ink, size = 20, weight = FontWeight.Bold)
                    Credit("by", ink)
                    Credit("Robert Jeremy Bogue and Frederick Nacino", ink)
                }
                Credit("Version ${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})", ink)
            }
            Spacer(Modifier.height(12.dp))
            // Whatever is left under the credits; the photo fits inside it.
            Image(
                painter = painterResource(R.drawable.nilgiri_dice),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                alignment = Alignment.BottomCenter,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            )
        }
    }
}

/** iOS subheadline (15) by default; title2 / title3 for the two names. */
@Composable
private fun Credit(text: String, ink: Color, size: Int = 15, weight: FontWeight = FontWeight.Normal) {
    Text(text, color = ink, fontSize = size.sp, fontWeight = weight, textAlign = TextAlign.Center)
}
