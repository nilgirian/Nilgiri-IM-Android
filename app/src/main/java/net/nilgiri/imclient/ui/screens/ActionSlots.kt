package net.nilgiri.imclient.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import net.nilgiri.imclient.ui.actions.ActionMenuStore
import net.nilgiri.imclient.ui.actions.ActionShortcut
import net.nilgiri.imclient.ui.actions.HotButton
import net.nilgiri.imclient.ui.actions.ShortcutColor
import net.nilgiri.imclient.ui.theme.ChromeBar
import net.nilgiri.imclient.ui.theme.TerminalFont
import net.nilgiri.imclient.ui.theme.TerminalInk
import net.nilgiri.imclient.ui.theme.matrix
import kotlin.math.abs
import kotlin.math.roundToInt

/** Row pitch, the editor (field plus colour row), and the swipe that deletes an action (iOS metrics). */
private val ROW_STRIDE = 48.dp
private val FIELD_HEIGHT = 48.dp
private val COLOR_ROW_HEIGHT = 40.dp
private val EDITOR_STRIDE = FIELD_HEIGHT + COLOR_ROW_HEIGHT
private val DELETE_DISTANCE = 64.dp

/** Air between the colour row and the top of the keyboard (PR #184). */
private val KEYBOARD_GAP = 12.dp

private enum class DragList { Actions, HotButtons }

private enum class DragAxis { Horizontal, Vertical }

/** Row being held. Translation is the finger's travel since the hold began. */
private data class HeldDrag(
    val id: String,
    val list: DragList,
    val origin: Int,
    val translation: Offset,
    val axis: DragAxis?,
)

/**
 * Right-edge card, port of iOS `ActionSlotsDrawer` with PR #184. Actions
 * (up to 30) above, the Hot Buttons well (up to 6) below.
 *
 * - Tap a row: send it whole, plus the hilited log word, and close the card. A blank row opens its editor instead.
 * - Double tap: edit the words and the colour in place; the trash deletes.
 * - Hold and drag an action: up/down reorders, right past 64 dp deletes,
 *   down past the list moves it into Hot Buttons.
 * - Hold and drag a hot button: reorder, or drag it out of the well to move it back to Actions.
 * - Tap a hot button's plate while editing its words to edit the 0–2 character icon.
 *
 * PR #184: while a field here has the keyboard, the list is shortened by the
 * keyboard (plus a 12 dp gap) and the editing row is scrolled so its colour
 * row rests just above the keys instead of underneath them.
 */
@Composable
fun ActionSlotsDrawer(
    state: EdgeDrawerState,
    menu: ActionMenuStore,
    showActionHelp: Boolean,
    hilitedWord: String?,
    onOpenChange: (Boolean) -> Unit,
    onSend: (String) -> Unit,
) {
    var editingId by remember { mutableStateOf<String?>(null) }
    var editingIconId by remember { mutableStateOf<String?>(null) }
    var editingButtonId by remember { mutableStateOf<String?>(null) }
    var held by remember { mutableStateOf<HeldDrag?>(null) }
    val density = LocalDensity.current
    val stride = with(density) { ROW_STRIDE.toPx() }
    fun dp(value: Int) = with(density) { value.dp.toPx() }

    LaunchedEffect(state.isOpen) {
        if (!state.isOpen) {
            editingId = null
            editingIconId = null
            editingButtonId = null
            held = null
        }
    }

    fun editShortcut(id: String) {
        editingIconId = null
        editingButtonId = null
        editingId = id
    }

    fun editButton(id: String) {
        editingId = null
        editingIconId = null
        editingButtonId = id
    }

    fun editIcon(id: String) {
        editingId = null
        editingButtonId = null
        editingIconId = id
    }

    /** Single tap: send and close. Blank text has nothing to send, so it opens the editor. */
    fun activate(text: String, edit: () -> Unit) {
        // The joined command already carries the hilited word (iOS `activate`).
        val command = ActionShortcut.command(text, hilitedWord) ?: return edit()
        editingId = null
        editingIconId = null
        editingButtonId = null
        state.close()
        onSend(command)
    }

    fun deleteShortcut(id: String) {
        if (editingId == id) editingId = null
        if (held?.id == id) held = null
        menu.removeShortcut(id)
    }

    fun deleteButton(id: String) {
        if (editingIconId == id) editingIconId = null
        if (editingButtonId == id) editingButtonId = null
        if (held?.id == id) held = null
        menu.removeButton(id)
    }

    fun moveShortcut(id: String, by: Int) {
        val index = menu.shortcuts.indexOfFirst { it.id == id }
        if (index >= 0) menu.moveShortcut(index, index + by)
    }

    fun moveButton(id: String, by: Int) {
        val index = menu.buttons.indexOfFirst { it.id == id }
        if (index >= 0) menu.moveHotButton(index, index + by)
    }

    /** Rightward travel deletes an action; vertical travel reorders it or carries it into the hot buttons. */
    fun lockedAxis(translation: Offset, current: DragAxis?): DragAxis? {
        if (current != null) return current
        if (translation.x > dp(16) && translation.x > abs(translation.y) * 1.25f) return DragAxis.Horizontal
        if (abs(translation.y) > dp(16)) return DragAxis.Vertical
        return null
    }

    /** Clamped travel and the slot it lands on. */
    fun verticalTarget(origin: Int, translationY: Float, count: Int): Int {
        if (count <= 0 || origin !in 0 until count) return maxOf(0, origin)
        val travel = translationY.coerceIn(-origin * stride, (count - 1 - origin) * stride)
        return (origin + (travel / stride).roundToInt()).coerceIn(0, count - 1)
    }

    fun draggedIntoHotButtons(origin: Int, translationY: Float): Boolean =
        translationY - maxOf(0, menu.shortcuts.size - 1 - origin) * stride > dp(40)

    /** Up past the top of the well, down past its last row, or clearly sideways. */
    fun hotDragExited(origin: Int, translation: Offset): Boolean {
        val count = menu.buttons.size
        if (-translation.y - origin * stride > dp(28)) return true
        if (translation.y - maxOf(0, count - 1 - origin) * stride > dp(36)) return true
        return abs(translation.x) > dp(56) && abs(translation.x) > abs(translation.y) * 1.1f
    }

    fun beginDrag(id: String, list: DragList) {
        if (editingId != null || editingIconId != null || editingButtonId != null) return
        val index = when (list) {
            DragList.Actions -> menu.shortcuts.indexOfFirst { it.id == id }
            DragList.HotButtons -> menu.buttons.indexOfFirst { it.id == id }
        }
        if (index < 0) return
        held = HeldDrag(id, list, index, Offset.Zero, null)
    }

    fun updateDrag(delta: Offset) {
        val current = held ?: return
        val translation = current.translation + delta
        val axis = if (current.list == DragList.Actions) lockedAxis(translation, current.axis) else current.axis
        held = current.copy(translation = translation, axis = axis)
    }

    fun finishDrag(committed: Boolean) {
        val current = held ?: return
        held = null
        if (!state.isOpen) return
        val axis = if (current.list == DragList.Actions) lockedAxis(current.translation, current.axis) else null
        if (current.list == DragList.Actions) {
            // Already past the line: the row goes even if the hold was cancelled.
            if (axis == DragAxis.Horizontal && current.translation.x >= with(density) { DELETE_DISTANCE.toPx() }) {
                deleteShortcut(current.id)
                return
            }
            if (!committed || axis != DragAxis.Vertical) return
            val shortcut = menu.shortcuts.firstOrNull { it.id == current.id } ?: return
            if (draggedIntoHotButtons(current.origin, current.translation.y)) {
                menu.moveToHotButtons(shortcut.text, menu.buttons.size, reposition = true)
                return
            }
            val index = menu.shortcuts.indexOf(shortcut)
            val target = verticalTarget(current.origin, current.translation.y, menu.shortcuts.size)
            val dest = index + (target - current.origin)
            if (dest in menu.shortcuts.indices && dest != index) menu.moveShortcut(index, dest)
        } else {
            if (!committed) return
            if (hotDragExited(current.origin, current.translation)) {
                // Leaving the well removes this entry only and appends it to Actions.
                menu.moveToActions(current.id, menu.shortcuts.size, reposition = true)
                return
            }
            val index = menu.buttons.indexOfFirst { it.id == current.id }
            if (index < 0) return
            val target = verticalTarget(current.origin, current.translation.y, menu.buttons.size)
            val dest = index + (target - current.origin)
            if (dest in menu.buttons.indices && dest != index) menu.moveHotButton(index, dest)
        }
    }

    /** Where a row sits while another is held: the held row follows the finger, the rest make room. */
    fun rowOffset(list: DragList, index: Int, count: Int): Offset {
        val drag = held ?: return Offset.Zero
        if (drag.list != list) return Offset.Zero
        if (list == DragList.Actions && drag.axis == null) return Offset.Zero
        if (index == drag.origin) {
            return when {
                list == DragList.Actions && drag.axis == DragAxis.Horizontal -> Offset(maxOf(0f, drag.translation.x), 0f)
                list == DragList.Actions -> Offset(0f, drag.translation.y)
                else -> drag.translation
            }
        }
        if (list == DragList.Actions && drag.axis != DragAxis.Vertical) return Offset.Zero
        if (list == DragList.Actions && draggedIntoHotButtons(drag.origin, drag.translation.y)) {
            return if (index > drag.origin) Offset(0f, -stride) else Offset.Zero
        }
        if (list == DragList.HotButtons && hotDragExited(drag.origin, drag.translation)) {
            return if (index > drag.origin) Offset(0f, -stride) else Offset.Zero
        }
        val target = verticalTarget(drag.origin, drag.translation.y, count)
        return when {
            drag.origin < target && index in (drag.origin + 1)..target -> Offset(0f, -stride)
            target < drag.origin && index in target until drag.origin -> Offset(0f, stride)
            else -> Offset.Zero
        }
    }

    val actionIntoHot = held?.let {
        it.list == DragList.Actions && it.axis == DragAxis.Vertical && draggedIntoHotButtons(it.origin, it.translation.y)
    } == true
    val showAppendBar = held?.let { it.list == DragList.Actions && it.axis == DragAxis.Vertical } == true
    val imeUp = WindowInsets.ime.getBottom(density) > 0
    val labelInk = Color(0xFFEBEBEB).matrix()
    val titleInk = Color(0xFF9E9E9E).matrix()

    EdgeDrawer(
        state = state,
        edge = DrawerEdge.End,
        onOpenChange = onOpenChange,
    ) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Column(
                verticalArrangement = Arrangement.spacedBy(22.dp),
                modifier = Modifier
                    .fillMaxSize()
                    // The safe area includes the keyboard, so the list is
                    // shortened by it; the gap keeps the colour row clear.
                    .padding(
                        WindowInsets.safeDrawing
                            .only(WindowInsetsSides.Vertical + WindowInsetsSides.End)
                            .asPaddingValues(),
                    )
                    .padding(bottom = if (imeUp) KEYBOARD_GAP else 0.dp)
                    .verticalScroll(rememberScrollState(), enabled = held == null)
                    .padding(start = 18.dp, end = 20.dp, top = 24.dp, bottom = 20.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            SectionTitle("Actions", titleInk)
                            if (menu.canAdd) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clickable(onClickLabel = "Add shortcut", role = Role.Button) {
                                            menu.addBlank()?.let(::editShortcut)
                                        },
                                ) {
                                    Text(
                                        "+",
                                        fontFamily = TerminalFont,
                                        fontWeight = FontWeight.Medium,
                                        fontSize = 22.sp,
                                        color = labelInk,
                                    )
                                }
                            }
                        }
                        if (showActionHelp) {
                            Text(
                                "Double tap to edit",
                                fontFamily = TerminalFont,
                                fontSize = 12.sp,
                                color = titleInk,
                            )
                        }
                    }
                    Column(Modifier.fillMaxWidth().heightIn(min = ROW_STRIDE)) {
                        menu.shortcuts.forEachIndexed { index, shortcut ->
                            val dragging = held?.id == shortcut.id
                            val offset = rowOffset(DragList.Actions, index, menu.shortcuts.size)
                            val deleting = dragging && held?.axis == DragAxis.Horizontal
                            val editing = editingId == shortcut.id
                            val trimmed = shortcut.text.trim()
                            Box(
                                contentAlignment = Alignment.CenterStart,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(if (editing) EDITOR_STRIDE else ROW_STRIDE)
                                    .zIndex(if (dragging) 1f else 0f),
                            ) {
                                if (deleting) {
                                    val reveal = ((held?.translation?.x ?: 0f) / with(density) { DELETE_DISTANCE.toPx() })
                                        .coerceIn(0f, 1f)
                                    Text(
                                        "Delete",
                                        fontFamily = TerminalFont,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 13.sp,
                                        color = Color.Red.copy(alpha = 0.9f).matrix(),
                                        modifier = Modifier.padding(start = 2.dp).alpha(reveal),
                                    )
                                }
                                if (editing) {
                                    ShortcutEditor(
                                        text = shortcut.text,
                                        placeholder = "shortcut",
                                        ink = shortcut.color.label.matrix(),
                                        selected = shortcut.color,
                                        onText = { menu.updateShortcut(shortcut.id, it) },
                                        onColor = { menu.updateShortcutColor(shortcut.id, it) },
                                        onCommit = { if (editingId == shortcut.id) editingId = null },
                                        onDelete = { deleteShortcut(shortcut.id) },
                                        bringIntoView = imeUp,
                                    )
                                } else {
                                    Box(
                                        contentAlignment = Alignment.CenterStart,
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .offset { IntOffset(offset.x.roundToInt(), offset.y.roundToInt()) }
                                            .background(if (deleting) Color(0xFF383838) else Color.Transparent)
                                            .rowGestures(
                                                key = shortcut,
                                                onTap = { activate(shortcut.text) { editShortcut(shortcut.id) } },
                                                onDoubleTap = { editShortcut(shortcut.id) },
                                                onHoldBegan = { beginDrag(shortcut.id, DragList.Actions) },
                                                onHoldMoved = ::updateDrag,
                                                onHoldEnded = ::finishDrag,
                                            )
                                            .semantics {
                                                contentDescription = if (trimmed.isEmpty()) "Empty shortcut" else shortcut.text
                                                stateDescription = shortcutHint(hilitedWord)
                                                customActions = listOf(
                                                    CustomAccessibilityAction("Edit") { editShortcut(shortcut.id); true },
                                                    CustomAccessibilityAction("Delete") { deleteShortcut(shortcut.id); true },
                                                    CustomAccessibilityAction("Move up") { moveShortcut(shortcut.id, -1); true },
                                                    CustomAccessibilityAction("Move down") { moveShortcut(shortcut.id, 1); true },
                                                    CustomAccessibilityAction("Add to hot buttons") {
                                                        menu.moveToHotButtons(shortcut.text, menu.buttons.size, reposition = true)
                                                    },
                                                )
                                            },
                                    ) {
                                        Text(
                                            text = if (trimmed.isEmpty()) "shortcut" else shortcut.text,
                                            fontFamily = TerminalFont,
                                            fontSize = 17.sp,
                                            color = shortcut.color.label.matrix()
                                                .copy(alpha = if (trimmed.isEmpty()) 0.35f else 1f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(Color.White.copy(alpha = 0.12f)),
                )
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionTitle("Hot Buttons", titleInk)
                    val wellFill = when {
                        actionIntoHot -> 0.12f
                        menu.buttons.isEmpty() -> 0.06f
                        else -> 0f
                    }
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = ROW_STRIDE)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color.White.copy(alpha = wellFill)),
                    ) {
                        menu.buttons.forEachIndexed { index, button ->
                            HotButtonRow(
                                button = button,
                                offset = rowOffset(DragList.HotButtons, index, menu.buttons.size),
                                dragging = held?.id == button.id,
                                editingText = editingButtonId == button.id,
                                editingIcon = editingIconId == button.id,
                                labelInk = labelInk,
                                hint = hotButtonHint(hilitedWord),
                                bringIntoView = imeUp,
                                onTap = { activate(button.text) { editButton(button.id) } },
                                onDoubleTap = { editButton(button.id) },
                                onHoldBegan = { beginDrag(button.id, DragList.HotButtons) },
                                onHoldMoved = ::updateDrag,
                                onHoldEnded = ::finishDrag,
                                onEditIcon = { editIcon(button.id) },
                                onText = { menu.updateButtonText(button.id, it) },
                                onColor = { menu.updateButtonColor(button.id, it) },
                                onIcon = { menu.updateIcon(button.id, it) },
                                onCommitText = { if (editingButtonId == button.id) editingButtonId = null },
                                onCommitIcon = { if (editingIconId == button.id) editingIconId = null },
                                onDelete = { deleteButton(button.id) },
                                accessibilityActions = listOf(
                                    CustomAccessibilityAction("Edit") { editButton(button.id); true },
                                    CustomAccessibilityAction("Edit icon") { editIcon(button.id); true },
                                    CustomAccessibilityAction("Delete") { deleteButton(button.id); true },
                                    CustomAccessibilityAction("Move up") { moveButton(button.id, -1); true },
                                    CustomAccessibilityAction("Move down") { moveButton(button.id, 1); true },
                                    CustomAccessibilityAction("Move to actions") {
                                        menu.moveToActions(button.id, menu.shortcuts.size, reposition = true)
                                    },
                                ),
                            )
                        }
                    }
                }
            }
            // Shown while an action is dragged down, so the target stays on
            // screen when the well has scrolled away.
            if (showAppendBar) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(Color(if (actionIntoHot) 0xF0575757 else 0xF02E2E2E))
                        .padding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom).asPaddingValues())
                        .heightIn(min = ROW_STRIDE),
                ) {
                    Text(
                        "Hot Buttons",
                        fontFamily = TerminalFont,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                        color = Color(0xFFC7C7C7).matrix(),
                    )
                }
            }
        }
    }
}

@Composable
private fun SectionTitle(title: String, color: Color) {
    Text(
        title,
        fontFamily = TerminalFont,
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.sp,
        color = color,
        modifier = Modifier.semantics { heading() },
    )
}

/**
 * Tap, double tap, and hold-and-drag on one row. A hold with no movement does
 * not also count as a tap. [key] restarts the detectors when the row changes.
 */
private fun Modifier.rowGestures(
    key: Any,
    onTap: () -> Unit,
    onDoubleTap: () -> Unit,
    onHoldBegan: () -> Unit,
    onHoldMoved: (Offset) -> Unit,
    onHoldEnded: (Boolean) -> Unit,
): Modifier =
    pointerInput(key) {
        detectTapGestures(onTap = { onTap() }, onDoubleTap = { onDoubleTap() }, onLongPress = {})
    }.pointerInput(key) {
        detectDragGesturesAfterLongPress(
            onDragStart = { onHoldBegan() },
            onDragEnd = { onHoldEnded(true) },
            onDragCancel = { onHoldEnded(false) },
        ) { change, amount ->
            change.consume()
            onHoldMoved(amount)
        }
    }

@Composable
private fun HotButtonRow(
    button: HotButton,
    offset: Offset,
    dragging: Boolean,
    editingText: Boolean,
    editingIcon: Boolean,
    labelInk: Color,
    hint: String,
    bringIntoView: Boolean,
    onTap: () -> Unit,
    onDoubleTap: () -> Unit,
    onHoldBegan: () -> Unit,
    onHoldMoved: (Offset) -> Unit,
    onHoldEnded: (Boolean) -> Unit,
    onEditIcon: () -> Unit,
    onText: (String) -> Unit,
    onColor: (ShortcutColor) -> Unit,
    onIcon: (String) -> Unit,
    onCommitText: () -> Unit,
    onCommitIcon: () -> Unit,
    onDelete: () -> Unit,
    accessibilityActions: List<CustomAccessibilityAction>,
) {
    val trimmed = button.text.trim()
    val gestures = if (editingText || editingIcon) {
        Modifier
    } else {
        Modifier.rowGestures(button, onTap, onDoubleTap, onHoldBegan, onHoldMoved, onHoldEnded)
    }
    Row(
        verticalAlignment = if (editingText) Alignment.Top else Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .height(if (editingText) EDITOR_STRIDE else ROW_STRIDE)
            .zIndex(if (dragging) 1f else 0f)
            .offset { IntOffset(offset.x.roundToInt(), offset.y.roundToInt()) }
            .then(gestures)
            .semantics {
                contentDescription = (if (trimmed.isEmpty()) "Empty hot button" else button.text) +
                    if (button.icon.isEmpty()) ", no icon" else ", icon ${button.icon}"
                stateDescription = hint
                customActions = accessibilityActions
            },
    ) {
        val plateModifier = Modifier
            .padding(top = if (editingText) 8.dp else 0.dp)
            .size(width = 40.dp, height = 32.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(button.color.menuPlate)
        if (editingIcon) {
            IconEditor(button.icon, onIcon, onCommitIcon, plateModifier)
        } else {
            Box(
                contentAlignment = Alignment.Center,
                modifier = plateModifier.then(
                    if (editingText) Modifier.clickable(onClickLabel = "Edit icon", onClick = onEditIcon) else Modifier,
                ),
            ) {
                Text(
                    button.icon,
                    fontFamily = TerminalFont,
                    fontWeight = FontWeight.Bold,
                    fontSize = 17.sp,
                    color = labelInk,
                    maxLines = 1,
                )
            }
        }
        if (editingText) {
            ShortcutEditor(
                text = button.text,
                placeholder = "action",
                ink = labelInk,
                selected = button.color,
                onText = onText,
                onColor = onColor,
                onCommit = onCommitText,
                onDelete = onDelete,
                bringIntoView = bringIntoView,
                modifier = Modifier.weight(1f),
            )
        } else {
            Text(
                text = if (trimmed.isEmpty()) "action" else button.text,
                fontFamily = TerminalFont,
                fontSize = 17.sp,
                color = labelInk.copy(alpha = if (trimmed.isEmpty()) 0.35f else 1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/**
 * Inline field plus the six colour swatches, port of iOS `ShortcutEditor`.
 * Done (or leaving the field) ends the edit; the trash deletes the row. A
 * swatch tap does not take focus, so the keyboard stays up for another pick.
 */
@Composable
private fun ShortcutEditor(
    text: String,
    placeholder: String,
    ink: Color,
    selected: ShortcutColor,
    onText: (String) -> Unit,
    onColor: (ShortcutColor) -> Unit,
    onCommit: () -> Unit,
    onDelete: () -> Unit,
    bringIntoView: Boolean,
    modifier: Modifier = Modifier,
) {
    var value by remember { mutableStateOf(TextFieldValue(text, TextRange(text.length))) }
    // The store refuses a duplicate; show what it kept.
    LaunchedEffect(text) {
        if (value.text != text) value = TextFieldValue(text, TextRange(text.length))
    }
    val focus = remember { FocusRequester() }
    var hadFocus by remember { mutableStateOf(false) }
    val relocation = remember { BringIntoViewRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    // PR #184: rest the whole editor (field, trash, swatches) on the keyboard.
    LaunchedEffect(bringIntoView) {
        if (bringIntoView) {
            delay(50)
            relocation.bringIntoView()
            delay(300)
            relocation.bringIntoView()
        }
    }
    Column(
        modifier
            .fillMaxWidth()
            .height(EDITOR_STRIDE)
            .bringIntoViewRequester(relocation),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.height(FIELD_HEIGHT)) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (value.text.isEmpty()) {
                    Text(placeholder, fontFamily = TerminalFont, fontSize = 17.sp, color = ink.copy(alpha = 0.35f))
                }
                BasicTextField(
                    value = value,
                    onValueChange = { next ->
                        val flat = next.text.replace("\n", " ").replace("\r", "")
                        value = if (flat == next.text) next else next.copy(text = flat)
                        onText(flat)
                    },
                    singleLine = true,
                    textStyle = TextStyle(fontFamily = TerminalFont, fontSize = 17.sp, color = ink),
                    cursorBrush = SolidColor(ink),
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.None,
                        autoCorrectEnabled = false,
                        keyboardType = KeyboardType.Ascii,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { onCommit() }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focus)
                        .onFocusChanged {
                            if (it.isFocused) {
                                hadFocus = true
                            } else if (hadFocus) {
                                onCommit()
                            }
                        }
                        .semantics { contentDescription = if (placeholder == "action") "Hot button text" else "Shortcut text" },
                )
            }
            IconButton(onClick = onDelete) {
                Icon(Icons.Filled.Delete, contentDescription = "Delete", tint = Color.Red.copy(alpha = 0.9f).matrix())
            }
        }
        Row(Modifier.height(COLOR_ROW_HEIGHT).fillMaxWidth()) {
            ShortcutColor.entries.forEach { color ->
                val marked = color == selected
                val fill = color.label.matrix()
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable(role = Role.Button) { onColor(color) }
                        .semantics {
                            contentDescription = color.spokenName
                            this.selected = marked
                        },
                ) {
                    Canvas(Modifier.size(30.dp)) {
                        val radius = 11.dp.toPx()
                        drawCircle(fill, radius)
                        if (marked) drawCircle(Color.White, radius + 4.dp.toPx(), style = Stroke(width = 2.dp.toPx()))
                    }
                }
            }
        }
    }
}

/** Icon field on a hot-button row: two characters at most; empty keeps a blank plate. */
@Composable
private fun IconEditor(icon: String, onIcon: (String) -> Unit, onCommit: () -> Unit, modifier: Modifier) {
    var value by remember { mutableStateOf(TextFieldValue(icon, TextRange(icon.length))) }
    val focus = remember { FocusRequester() }
    var hadFocus by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    val ink = Color(0xFFEBEBEB).matrix()
    Box(modifier, contentAlignment = Alignment.Center) {
        BasicTextField(
            value = value,
            onValueChange = { next ->
                val clamped = HotButton.clampedIcon(next.text)
                value = TextFieldValue(clamped, TextRange(clamped.length))
                onIcon(clamped)
            },
            singleLine = true,
            textStyle = TextStyle(
                fontFamily = TerminalFont,
                fontWeight = FontWeight.Bold,
                fontSize = 17.sp,
                color = ink,
                textAlign = TextAlign.Center,
            ),
            cursorBrush = SolidColor(ink),
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { onCommit() }),
            modifier = Modifier
                .width(40.dp)
                .focusRequester(focus)
                .onFocusChanged {
                    if (it.isFocused) hadFocus = true else if (hadFocus) onCommit()
                }
                .semantics { contentDescription = "Hot button icon" },
        )
    }
}

/**
 * Play-screen hot buttons, port of iOS `HotButtonStack`: one plate per hot
 * button, packed to the bottom right of the log. 44 dp plates with a 4 dp gap
 * when they fit; the gap shrinks first, then six plates step down to 24 dp
 * so a short landscape log (the Tab M8 with the keyboard up) can hold them.
 * A tap lights the plate for a quarter second and sends the action.
 */
@Composable
fun HotButtonStack(
    buttons: List<HotButton>,
    /** Hilited log word, spoken with each plate's action (iOS `target`). */
    target: String?,
    hideLabels: Boolean,
    onSend: (HotButton) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (buttons.isEmpty()) return
    val lit = remember { mutableStateMapOf<String, Int>() }
    val scope = rememberCoroutineScope()
    BoxWithConstraints(modifier) {
        val room = maxHeight.value
        val count = buttons.size
        val full = 44f
        val gaps = (count - 1).coerceAtLeast(0)
        var side = full
        var spacing = 4f
        var font = 17f
        if (room.isFinite() && count * full + gaps * 4f > room) {
            val shrunk = if (gaps > 0) kotlin.math.floor((room - count * full) / gaps) else -1f
            if (shrunk >= 0f) {
                spacing = shrunk
            } else {
                side = kotlin.math.floor(room / count).coerceIn(24f, full)
                spacing = 0f
                font = (17f * side / full).roundToInt().toFloat().coerceAtLeast(11f)
            }
        }
        Column(
            verticalArrangement = Arrangement.spacedBy(spacing.dp),
            modifier = Modifier.align(Alignment.BottomEnd),
        ) {
            buttons.forEach { button ->
                val isLit = lit.containsKey(button.id)
                val shape = RoundedCornerShape(8.dp)
                val command = ActionShortcut.command(button.text, target)
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(side.dp)
                        .clip(shape)
                        // iOS `Chrome.hotButtonBarOpacity` (PR #195): a quarter under the 0.5 bar frost.
                        .background(ChromeBar.copy(alpha = 0.375f))
                        .background(button.color.playPlate)
                        .clickable(role = Role.Button) {
                            if (command == null) return@clickable
                            val token = (lit[button.id] ?: 0) + 1
                            lit[button.id] = token
                            scope.launch {
                                delay(250)
                                if (lit[button.id] == token) lit.remove(button.id)
                            }
                            onSend(button)
                        }
                        .semantics { contentDescription = command ?: "Hot button" },
                ) {
                    if (isLit) {
                        Box(
                            Modifier
                                .fillMaxSize()
                                .padding(3.dp)
                                .clip(shape)
                                .background(button.color.playFlash),
                        )
                    }
                    Text(
                        button.icon,
                        fontFamily = TerminalFont,
                        fontWeight = FontWeight.Bold,
                        fontSize = font.sp,
                        maxLines = 1,
                        color = (if (isLit) Color.White else TerminalInk).matrix(),
                        // The glyph hides; the plate and the press light stay.
                        modifier = Modifier.alpha(if (hideLabels || button.icon.isEmpty()) 0f else 1f),
                    )
                }
            }
        }
    }
}

/** Spoken after an action row, port of iOS `shortcutHint`. */
private fun shortcutHint(hilitedWord: String?): String {
    val name = hilitedWord?.trim().orEmpty()
    return if (name.isEmpty()) "Sends this shortcut" else "Sends this shortcut followed by $name"
}

/** Spoken after a hot button row in the card, port of iOS `hotButtonHint`. */
private fun hotButtonHint(hilitedWord: String?): String {
    val name = hilitedWord?.trim().orEmpty()
    return if (name.isEmpty()) {
        "Sends this hot button. Drag out of hot buttons to move it back to actions"
    } else {
        "Sends this hot button followed by $name. Drag out of hot buttons to move it back to actions"
    }
}
