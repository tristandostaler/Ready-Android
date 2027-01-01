package com.example.ui.components

import android.graphics.Bitmap
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.splineBasedDecay
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.toSize
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/** How far a picture is zoomed in, and which part of it is on the screen. */
class ZoomState {
    /** 1 is the size it opens at. */
    var scale by mutableFloatStateOf(1f)
        private set
    private var offset by mutableStateOf(Offset.Zero)
    internal var viewport by mutableStateOf(Size.Zero)
    /** The size of the picture at scale 1. */
    internal var base by mutableStateOf(Size.Zero)

    internal val content get() = base * scale
    /** Where the picture's corner is, from the corner of the view. A side smaller than the view is centred. */
    internal val topLeft get() = Offset(within(offset.x, viewport.width, content.width), within(offset.y, viewport.height, content.height))

    private fun within(at: Float, view: Float, size: Float) = if (size <= view) (view - size) / 2 else at.coerceIn(view - size, 0f)

    internal fun moveTo(to: Offset) { offset = to; offset = topLeft }
    fun moveBy(by: Offset) = moveTo(topLeft + by)

    /** Zooms so that what is under [around] stays there. */
    fun zoomTo(to: Float, around: Offset = Offset(viewport.width / 2, viewport.height / 2)) {
        val next = to.coerceIn(1f, MAX)
        val corner = around - (around - topLeft) * (next / scale)
        scale = next
        moveTo(corner)
    }

    /** Whether a finger moving sideways by [dx] has more of the picture to show. */
    internal fun canMoveSideways(dx: Float) = if (dx > 0) topLeft.x < -0.5f else topLeft.x + content.width > viewport.width + 0.5f

    companion object { const val MAX = 8f }
}

/** A part of the picture (0..1 on both sides) drawn again with all its detail. */
private class SharpPart(val picture: ImageBitmap, val at: Rect)

/**
 * A picture that fills the view's width ([whole]: that shows all of it) and can be zoomed with two fingers or a double tap.
 * A swipe sideways that has nothing more to show is left to what is around it, so a pager still turns the page.
 *
 * [sharp] draws a part of the picture (0..1 on both sides) at a size in pixels, for when it is zoomed past the detail [bitmap] has.
 */
@Composable
fun ZoomPicture(
    bitmap: Bitmap,
    description: String,
    modifier: Modifier = Modifier,
    zoom: ZoomState = remember(bitmap) { ZoomState() },
    whole: Boolean = false,
    sharp: (suspend (part: Rect, size: IntSize) -> Bitmap?)? = null,
    onTap: (() -> Unit)? = null
) {
    val image = remember(bitmap) { bitmap.asImageBitmap() }
    val scope = rememberCoroutineScope()
    val tap by rememberUpdatedState(onTap)
    var part by remember(bitmap) { mutableStateOf<SharpPart?>(null) }
    // What still moves by itself after the fingers left; the next touch stops it.
    val moving = remember(zoom) { arrayOfNulls<Job>(1) }

    if (sharp != null) LaunchedEffect(bitmap, zoom) {
        snapshotFlow { Triple(zoom.topLeft, zoom.content, zoom.viewport) }.collectLatest { (corner, size, view) ->
            if (view.isEmpty() || size.isEmpty() || size.width <= bitmap.width * 1.05f) { part = null; return@collectLatest }
            delay(120) // once the fingers rest
            val shown = Rect(corner, size).intersect(Rect(Offset.Zero, view)).translate(-corner)
            val px = IntSize(shown.width.roundToInt(), shown.height.roundToInt())
            if (px.width < 1 || px.height < 1) return@collectLatest
            val at = Rect(shown.left / size.width, shown.top / size.height, shown.right / size.width, shown.bottom / size.height)
            sharp(at, px)?.let { part = SharpPart(it.asImageBitmap(), at) }
        }
    }

    Canvas(
        modifier
            .clipToBounds()
            .onSizeChanged { px ->
                val view = px.toSize()
                val fill = view.width / bitmap.width
                val fit = if (whole) minOf(fill, view.height / bitmap.height) else fill
                zoom.viewport = view
                zoom.base = Size(bitmap.width * fit, bitmap.height * fit)
            }
            .semantics { contentDescription = description; role = Role.Image }
            .pointerInput(zoom) {
                detectTapGestures(
                    onDoubleTap = { at ->
                        moving[0]?.cancel()
                        moving[0] = scope.launch { animate(zoom.scale, if (zoom.scale > 1.05f) 1f else 2.5f) { s, _ -> zoom.zoomTo(s, at) } }
                    },
                    onTap = { tap?.invoke() }
                )
            }
            .pointerInput(zoom) {
                val decay = splineBasedDecay<Offset>(this)
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    moving[0]?.cancel()
                    val speed = VelocityTracker()
                    var total = Offset.Zero
                    var ours = false
                    var left = false
                    do {
                        val event = awaitPointerEvent()
                        val fingers = event.changes.filter { it.pressed }
                        if (fingers.size > 1) {
                            ours = true
                            left = false
                            val around = event.calculateCentroid()
                            zoom.moveBy(event.calculatePan())
                            if (around != Offset.Unspecified) zoom.zoomTo(zoom.scale * event.calculateZoom(), around)
                            speed.resetTracking()
                            event.changes.forEach { it.consume() }
                        } else if (fingers.size == 1 && !left) {
                            val by = event.calculatePan()
                            if (!ours) {
                                total += by
                                if (total.getDistance() > viewConfiguration.touchSlop) {
                                    if (abs(total.x) > abs(total.y) && !zoom.canMoveSideways(total.x)) left = true else ours = true
                                }
                            }
                            if (ours) {
                                zoom.moveBy(by)
                                speed.addPosition(fingers[0].uptimeMillis, fingers[0].position)
                                fingers[0].consume()
                            }
                        }
                    } while (event.changes.any { it.pressed })
                    if (ours) {
                        val v = speed.calculateVelocity()
                        if (v.x != 0f || v.y != 0f) moving[0] = scope.launch {
                            AnimationState(Offset.VectorConverter, zoom.topLeft, Offset(v.x, v.y)).animateDecay(decay) { zoom.moveTo(value) }
                        }
                    }
                }
            }
    ) {
        if (zoom.content.isEmpty()) return@Canvas
        drawPart(image, zoom, Rect(0f, 0f, 1f, 1f))
        part?.let { drawPart(it.picture, zoom, it.at) }
    }
}

private fun DrawScope.drawPart(image: ImageBitmap, zoom: ZoomState, at: Rect) {
    val corner = zoom.topLeft
    val size = zoom.content
    val x = (corner.x + at.left * size.width).roundToInt()
    val y = (corner.y + at.top * size.height).roundToInt()
    val to = IntSize((corner.x + at.right * size.width).roundToInt() - x, (corner.y + at.bottom * size.height).roundToInt() - y)
    drawImage(image, dstOffset = IntOffset(x, y), dstSize = to, filterQuality = FilterQuality.Medium)
}

/** Two fingers on a text change its size: [onZoom] gets by how much. One finger still scrolls. */
fun Modifier.pinch(onZoom: (Float) -> Unit) = pointerInput(Unit) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        do {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (event.changes.count { it.pressed } > 1) {
                onZoom(event.calculateZoom())
                event.changes.forEach { it.consume() }
            }
        } while (event.changes.any { it.pressed })
    }
}

/** Zooming without two fingers. [onZoom] gets by how much. */
@Composable
fun ZoomButtons(scale: Float, max: Float, onZoom: (Float) -> Unit) {
    IconButton(onClick = { onZoom(1 / 1.5f) }, enabled = scale > 1f) { Icon(Icons.Filled.ZoomOut, contentDescription = "Zoom out") }
    IconButton(onClick = { onZoom(1.5f) }, enabled = scale < max) { Icon(Icons.Filled.ZoomIn, contentDescription = "Zoom in") }
}
