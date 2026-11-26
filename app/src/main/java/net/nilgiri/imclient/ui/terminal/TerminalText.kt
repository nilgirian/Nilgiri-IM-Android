package net.nilgiri.imclient.ui.terminal

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.TextUnit
import net.nilgiri.imclient.ui.theme.TerminalFont
import net.nilgiri.imclient.ui.theme.TerminalInk

private val csi = Regex("\u001B\\[[0-9;]*[A-Za-z]")

/** MUD text in the terminal face. Colour codes are hidden. */
@Composable
fun TerminalText(
    raw: String,
    fontSize: TextUnit,
    modifier: Modifier = Modifier,
) {
    Text(
        text = raw.replace(csi, ""),
        color = TerminalInk,
        fontFamily = TerminalFont,
        fontSize = fontSize,
        modifier = modifier,
    )
}
