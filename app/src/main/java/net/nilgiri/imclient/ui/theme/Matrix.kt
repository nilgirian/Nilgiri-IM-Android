package net.nilgiri.imclient.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * Matrix Mode, port of iOS `MatrixShade`. Display only: callers recolour what
 * they paint and leave every string alone. Off returns the colour unchanged.
 */
object MatrixShade {
    fun display(color: Color, enabled: Boolean): Color {
        if (!enabled) return color
        val y = luma(color.red, color.green, color.blue)
        return Color(red = y * 0.18f, green = y, blue = y * 0.08f, alpha = color.alpha)
    }

    /** Same shade for a packed ARGB colour (the ANSI palette). */
    fun display(argb: Int, enabled: Boolean): Int {
        if (!enabled) return argb
        val alpha = (argb ushr 24) and 0xFF
        val y = luma(
            ((argb shr 16) and 0xFF) / 255f,
            ((argb shr 8) and 0xFF) / 255f,
            (argb and 0xFF) / 255f,
        )
        fun channel(v: Float) = (v * 255f + 0.5f).toInt().coerceIn(0, 255)
        return (alpha shl 24) or (channel(y * 0.18f) shl 16) or (channel(y) shl 8) or channel(y * 0.08f)
    }

    /**
     * Rec. 709 brightness of the gamma-encoded channels, used as the green
     * channel; a smaller share goes to red and blue, so the hue stays green
     * and a brighter source stays brighter.
     */
    private fun luma(red: Float, green: Float, blue: Float): Float =
        (0.2126f * red + 0.7152f * green + 0.0722f * blue).coerceIn(0f, 1f)
}

/** True while the character in scope has Matrix Mode on. Provided by the app root. */
val LocalMatrixMode = compositionLocalOf { false }

/** Green of similar brightness while Matrix Mode is on (iOS `Color.matrix`). */
@Composable
@ReadOnlyComposable
fun Color.matrix(): Color = MatrixShade.display(this, LocalMatrixMode.current)
