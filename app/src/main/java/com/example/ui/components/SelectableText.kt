package com.example.ui.components

import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp

/**
 * A column whose texts can be selected together with a long press, to copy or share them. Keep buttons out of it.
 * Compose joins the texts of a selection without anything between them, so each child is followed by an invisible line
 * break: what is copied has the lines that are on the screen.
 */
@Composable
fun SelectableColumn(modifier: Modifier = Modifier, spacing: Dp = 0.dp, content: @Composable () -> Unit) {
    SelectionContainer(modifier) {
        SubcomposeLayout { constraints ->
            val loose = constraints.copy(minWidth = 0, minHeight = 0)
            val lines = subcompose("lines", content).map { it.measure(loose) }
            val breaks = subcompose("breaks") {
                repeat(lines.size - 1) { BasicText("\n", Modifier.clearAndSetSemantics {}) }
            }.map { it.measure(Constraints.fixed(0, 0)) }
            val gap = spacing.roundToPx()
            val width = constraints.constrainWidth(lines.maxOfOrNull { it.width } ?: 0)
            val height = constraints.constrainHeight(lines.sumOf { it.height } + gap * (lines.size - 1).coerceAtLeast(0))
            layout(width, height) {
                var y = 0
                lines.forEachIndexed { i, line ->
                    line.placeRelative(0, y)
                    y += line.height
                    // Selected texts are put in order by where they are: the break stays above the next line.
                    breaks.getOrNull(i)?.placeRelative(0, y - 1)
                    y += gap
                }
            }
        }
    }
}

/**
 * A long press copies [value]. It only watches the touch and never consumes it, so inside a [SelectableColumn] the same
 * long press also starts selecting the text.
 */
fun Modifier.copyOnLongPress(value: String): Modifier = composed {
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val copy by rememberUpdatedState {
        clipboard.setText(AnnotatedString(value))
        // Android 13 and later show what was copied by themselves.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) Toast.makeText(context, "Copied $value", Toast.LENGTH_SHORT).show()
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
                if (ended == null) copy()
            }
        }
}
