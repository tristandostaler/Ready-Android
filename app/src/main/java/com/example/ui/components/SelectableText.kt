package com.example.ui.components

import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** A column whose texts can be selected together with a long press, to copy or share them. Keep buttons out of it. */
@Composable
fun SelectableColumn(modifier: Modifier = Modifier, spacing: Dp = 0.dp, content: @Composable ColumnScope.() -> Unit) {
    SelectionContainer(modifier) {
        Column(verticalArrangement = Arrangement.spacedBy(spacing), content = content)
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
