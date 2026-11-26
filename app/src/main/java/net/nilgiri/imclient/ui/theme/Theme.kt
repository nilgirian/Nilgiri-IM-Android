package net.nilgiri.imclient.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color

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

/**
 * The iOS client forces a dark play screen (`preferredColorScheme(.dark)`).
 * Matrix Mode shades the Material palette green, so buttons, fields and
 * labels follow without each screen opting in, and provides
 * [LocalMatrixMode] for the terminal and the hand-painted chrome.
 */
@Composable
fun NilgiriImTheme(matrix: Boolean = false, content: @Composable () -> Unit) {
    val colors = remember(matrix) { if (matrix) NilgiriDarkColors.matrixShaded() else NilgiriDarkColors }
    CompositionLocalProvider(LocalMatrixMode provides matrix) {
        MaterialTheme(
            colorScheme = colors,
            typography = NilgiriTypography,
            content = content,
        )
    }
}

private fun ColorScheme.matrixShaded(): ColorScheme {
    fun Color.shade() = MatrixShade.display(this, enabled = true)
    return copy(
        primary = primary.shade(),
        onPrimary = onPrimary.shade(),
        primaryContainer = primaryContainer.shade(),
        onPrimaryContainer = onPrimaryContainer.shade(),
        secondary = secondary.shade(),
        onSecondary = onSecondary.shade(),
        secondaryContainer = secondaryContainer.shade(),
        onSecondaryContainer = onSecondaryContainer.shade(),
        tertiary = tertiary.shade(),
        onTertiary = onTertiary.shade(),
        onBackground = onBackground.shade(),
        onSurface = onSurface.shade(),
        onSurfaceVariant = onSurfaceVariant.shade(),
        outline = outline.shade(),
        outlineVariant = outlineVariant.shade(),
        error = error.shade(),
        onError = onError.shade(),
        inverseSurface = inverseSurface.shade(),
        inverseOnSurface = inverseOnSurface.shade(),
        inversePrimary = inversePrimary.shade(),
    )
}
