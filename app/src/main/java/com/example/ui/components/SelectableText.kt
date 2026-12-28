// Compose has no public way to choose what is selected: the selection is held here through its internal container. If a
// newer Compose stops this from compiling, the public SelectionContainer still works, without WholeValue.
@file:Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")

package com.example.ui.components

import androidx.collection.longObjectMapOf
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.LocalSelectionRegistrar
import androidx.compose.foundation.text.selection.Selection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.text.selection.SelectionRegistrarImpl
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/**
 * What is selected in a [SelectableColumn]. While a finger holds a value that a long press copies, the whole value is
 * selected instead of the word under the finger, so the "Copy" over the text copies the same.
 */
private class WholeValue {
    var selection by mutableStateOf<Selection?>(null)
        private set
    var registrar: SelectionRegistrarImpl? = null
    private var held: String? = null

    /** Counts the copies whose "Copied" is still showing; 0 when it is not. */
    var copied by mutableIntStateOf(0)

    fun hold(value: String) { held = value; select(selection) }
    fun release() { held = null }

    fun select(new: Selection?) {
        selection = new?.let { whole(it) } ?: new
    }

    private fun whole(word: Selection): Selection? {
        val value = held ?: return null
        val id = word.start.selectableId
        if (word.end.selectableId != id) return null // dragged on to other lines
        val registrar = registrar ?: return null
        val text = registrar.selectables.firstOrNull { it.selectableId == id } ?: return null
        val from = text.getText().text.indexOf(value)
        val all = text.getSelectAllSelection()
        if (from < 0 || all == null) return null
        val whole = all.copy(start = all.start.copy(offset = from), end = all.end.copy(offset = from + value.length))
        registrar.subselections = longObjectMapOf(id, whole)
        return whole
    }
}

private val LocalWholeValue = staticCompositionLocalOf<WholeValue?> { null }

/**
 * A column whose texts can be selected together with a long press, to copy or share them. Keep buttons out of it.
 * Compose joins the texts of a selection without anything between them, so each child is followed by an invisible line
 * break: what is copied has the lines that are on the screen.
 */
@Composable
fun SelectableColumn(modifier: Modifier = Modifier, spacing: Dp = 0.dp, content: @Composable () -> Unit) {
    val state = remember { WholeValue() }
    SelectionContainer(modifier, state.selection, state::select) {
        state.registrar = LocalSelectionRegistrar.current as? SelectionRegistrarImpl
        SubcomposeLayout { constraints ->
            val loose = constraints.copy(minWidth = 0, minHeight = 0)
            val lines = subcompose("lines") { CompositionLocalProvider(LocalWholeValue provides state, content = content) }.map { it.measure(loose) }
            val breaks = subcompose("breaks") {
                repeat(lines.size - 1) { BasicText("\n", Modifier.clearAndSetSemantics {}) }
            }.map { it.measure(Constraints.fixed(0, 0)) }
            val gap = spacing.roundToPx()
            val width = constraints.constrainWidth(lines.maxOfOrNull { it.width } ?: 0)
            val height = constraints.constrainHeight(lines.sumOf { it.height } + gap * (lines.size - 1).coerceAtLeast(0))
            val note = subcompose("copied") { if (state.copied > 0) CopiedNote() }.map { it.measure(Constraints()) }
            layout(width, height) {
                var y = 0
                lines.forEachIndexed { i, line ->
                    line.placeRelative(0, y)
                    y += line.height
                    // Selected texts are put in order by where they are: the break stays above the next line.
                    breaks.getOrNull(i)?.placeRelative(0, y - 1)
                    y += gap
                }
                // In the top right corner, over the texts; above a single line, which it would cover.
                note.forEach { it.place(width - it.width, if (lines.size > 1) 0 else -it.height) }
            }
        }
    }
    if (state.copied > 0) LaunchedEffect(state.copied) {
        delay(2_000)
        state.copied = 0
    }
}

/** Says that a long press copied. Drawn by the app: a system toast can be lost, and Android's own note is not on every phone. */
@Composable
private fun CopiedNote() = DisableSelection {
    Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary) {
        Text(
            "Copied", style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp).semantics { liveRegion = LiveRegionMode.Polite }
        )
    }
}

/**
 * For texts in a [SelectableColumn]: a long press copies [value]. It only watches the touch and never consumes it, so the same
 * long press also selects [value] in the text.
 */
fun Modifier.copyOnLongPress(value: String): Modifier = composed {
    val clipboard = LocalClipboardManager.current
    val whole by rememberUpdatedState(LocalWholeValue.current)
    val current by rememberUpdatedState(value)
    val copy by rememberUpdatedState {
        clipboard.setText(AnnotatedString(value))
        whole?.let { it.copied++ }
    }
    semantics { onLongClick("Copy") { copy(); true } }
        .pointerInput(Unit) {
            awaitEachGesture {
                // The initial pass comes before the text's own selection, which consumes the touch.
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                val ended = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val touch = event.changes.firstOrNull { it.id == down.id }
                        if (event.changes.size > 1 || touch == null || !touch.pressed ||
                            (touch.position - down.position).getDistance() > viewConfiguration.touchSlop
                        ) break
                        // A list that started scrolling, or anything else that took the touch.
                        if (awaitPointerEvent(PointerEventPass.Final).changes.any { it.isConsumed }) break
                    }
                }
                if (ended == null) {
                    copy()
                    whole?.hold(current)
                    try {
                        do { val event = awaitPointerEvent(PointerEventPass.Final) } while (event.changes.any { it.pressed })
                    } finally { whole?.release() }
                }
            }
        }
}
