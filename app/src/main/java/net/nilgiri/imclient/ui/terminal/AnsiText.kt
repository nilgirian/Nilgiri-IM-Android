package net.nilgiri.imclient.ui.terminal

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import net.nilgiri.imclient.ui.theme.LocalMatrixMode
import net.nilgiri.imclient.ui.theme.MatrixShade
import net.nilgiri.imclient.ui.theme.TerminalFont

/**
 * Builds the Compose string for one raw MUD line: SGR colours and bold,
 * column breaks, and tappable underlined links. Port of `Ansi.attributed`.
 * [matrix] recolours the paint only; the characters are still `raw`.
 */
fun ansiAnnotatedString(
    raw: String,
    columns: Int,
    initial: AnsiState = AnsiState.Initial,
    matrix: Boolean = false,
    wrap: Ansi.Wrap = Ansi.Wrap.Columns,
): AnnotatedString {
    val runs = Ansi.runs(normalizeLineBreaks(raw), columns, initial, wrap)
    return buildAnnotatedString {
        for (run in runs) {
            val link = run.link
            if (link != null) {
                val style = SpanStyle(
                    color = Color(MatrixShade.display(Ansi.LINK, matrix)),
                    fontWeight = if (run.bold) FontWeight.Bold else FontWeight.Normal,
                    textDecoration = TextDecoration.Underline,
                )
                withLink(LinkAnnotation.Url(link, TextLinkStyles(style = style))) {
                    append(run.text)
                }
            } else {
                withStyle(
                    SpanStyle(
                        color = Color(MatrixShade.display(run.color, matrix)),
                        fontWeight = if (run.bold) FontWeight.Bold else FontWeight.Normal,
                    ),
                ) {
                    append(run.text)
                }
            }
        }
    }
}

/**
 * Text style for MUD rows. The font's own line height, like the iOS
 * monospaced face with no paragraph spacing, so rows and ASCII art sit
 * tight. Without it a row inherits the theme's `bodyLarge` (24 sp line
 * height), which double- or triple-spaces an 8 sp phone transcript.
 */
val TerminalLineStyle: TextStyle = TextStyle(lineHeight = TextUnit.Unspecified)

/** CRLF becomes LF and a lone CR (prompt redraw) is dropped, so rows do not double-space. */
fun normalizeLineBreaks(raw: String): String {
    if (raw.indexOf('\r') < 0) return raw
    return raw.replace("\r\n", "\n").replace("\r", "")
}

/**
 * MUD text in the terminal face with ANSI colour. Used by the creation log;
 * the transcript renders its rows through [TranscriptRenderer] instead.
 */
@Composable
fun TerminalText(
    raw: String,
    fontSize: TextUnit,
    modifier: Modifier = Modifier,
    columns: Int = 80,
) {
    val matrix = LocalMatrixMode.current
    val text = remember(raw, columns, matrix) { ansiAnnotatedString(raw, columns, matrix = matrix) }
    Text(
        text = text,
        color = Color(MatrixShade.display(Ansi.INK, matrix)),
        fontFamily = TerminalFont,
        fontSize = fontSize,
        style = TerminalLineStyle,
        softWrap = true,
        modifier = modifier,
    )
}
