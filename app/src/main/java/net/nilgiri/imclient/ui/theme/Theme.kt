package net.nilgiri.imclient.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val NilgiriDarkColors = darkColorScheme(
    primary = MatrixGreen,
    onPrimary = NilgiriBlack,
    secondary = MatrixDim,
    background = NilgiriBlack,
    onBackground = NilgiriOnSurface,
    surface = NilgiriSurface,
    onSurface = NilgiriOnSurface,
    onSurfaceVariant = NilgiriMuted,
)

/** The iOS client forces a dark play screen (`preferredColorScheme(.dark)`). */
@Composable
fun NilgiriImTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = NilgiriDarkColors,
        typography = NilgiriTypography,
        content = content,
    )
}
