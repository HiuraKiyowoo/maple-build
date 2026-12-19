/*
 * Press + drag physics for the glass tab pill.
 *
 * Ported from cosmictaserdev-creator/Convx's
 * `backdrop/catalog/utils/{DampedDragAnimation, InteractiveHighlight,
 * DragGestureInspector}.kt`, which are themselves vendored from
 * Kyant0/AndroidLiquidGlass (Apache-2.0). Trimmed to what this bar needs.
 *
 * Deliberate difference from the reference: tap and drag are handled by ONE
 * gesture detector instead of a `clickable` per tab plus a drag handler. A child
 * `clickable` consumes the pointer stream, so a swipe that starts on a label
 * would be eaten before the drag ever sees it. Folding both into one detector
 * lets the whole bar be swiped *and* tapped.
 */
package com.maple.app.ui.glass

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.util.fastFirstOrNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

/** The puck's pressed scale: the reference's 78/56 — a ~39% swell under the finger. */
private const val PressedScale = 78f / 56f

/** Travel (px) past which a press becomes a drag instead of a tap. */
private const val TapSlopPx = 12f

/**
 * Keeps the pressed morphology and the dragged tab position for one pill.
 *
 * [value] is a float tab index: it sits on an integer at rest and between two
 * integers while a finger is dragging, so the puck can be parked halfway.
 */
internal class GlassPress(
    private val scope: CoroutineScope,
    initialValue: Float,
    private val range: ClosedRange<Float>,
) {
    private val valueSpec = spring<Float>(1f, 1000f, 0.001f)
    // Reference press is critically damped and fast: the glass must appear
    // on touch, not ease in over ~300ms.
    private val pressSpec = spring<Float>(1f, 1000f, 0.001f)
    private val scaleXSpec = spring<Float>(0.6f, 250f, 0.001f)
    private val scaleYSpec = spring<Float>(0.7f, 250f, 0.001f)
    // The sheen blooms on its own, slower spring than the press itself: the
    // surface reacts instantly, the light lands a beat later. Same split as the
    // reference (its highlight animates separately from its press progress).
    private val sheenSpec = spring<Float>(0.5f, 300f, 0.001f)
    private val velocitySpec = spring<Float>(0.5f, 300f, 0.01f)
    private val fingerSpec = spring<Offset>(0.5f, 300f, Offset.VisibilityThreshold)

    private val valueAnim = Animatable(initialValue, 0.001f)
    private val pressAnim = Animatable(0f, 0.001f)
    private val sheenAnim = Animatable(0f, 0.001f)
    private val scaleXAnim = Animatable(1f, 0.001f)
    private val scaleYAnim = Animatable(1f, 0.001f)
    private val velocityAnim = Animatable(0f, 0.001f)
    private val fingerAnim = Animatable(Offset.Zero, Offset.VectorConverter, Offset.VisibilityThreshold)

    private var startFinger = Offset.Zero
    private var travelled = 0f

    /** Pixels per tab slot; the caller keeps this in sync with its measured width. */
    var pxPerTab: Float = 1f

    /** Fired when a drag lets go, with the tab it settled on. */
    var onSettled: ((Float) -> Unit)? = null

    /** Fired on a press that never travelled: a plain tap on [index]. */
    var onTap: ((Int) -> Unit)? = null

    val value: Float get() = valueAnim.value
    val pressProgress: Float get() = pressAnim.value

    /** Normalised drag velocity: stretches the puck along its travel. */
    val velocity: Float get() = velocityAnim.value
    val scaleX: Float get() = scaleXAnim.value
    val scaleY: Float get() = scaleYAnim.value

    /** Finger position relative to where it went down. */
    val finger: Offset get() = fingerAnim.value - startFinger

    val modifier: Modifier = Modifier.pointerInput(this) {
        inspectPressAndDrag(
            onPressStart = { down ->
                travelled = 0f
                startFinger = down.position
                scope.launch {
                    launch { pressAnim.animateTo(1f, pressSpec) }
                    launch { sheenAnim.animateTo(1f, sheenSpec) }
                    launch { scaleXAnim.animateTo(PressedScale, scaleXSpec) }
                    launch { scaleYAnim.animateTo(PressedScale, scaleYSpec) }
                    launch { fingerAnim.snapTo(startFinger) }
                }
            },
            onMove = { change, dragAmount ->
                travelled += abs(dragAmount.x)
                scope.launch { fingerAnim.snapTo(change.position) }
                if (dragAmount.x != 0f) {
                    val step = pxPerTab.coerceAtLeast(1f)
                    val next = (valueAnim.targetValue + dragAmount.x / step).coerceIn(range)
                    scope.launch {
                        valueAnim.snapTo(next)
                        velocityAnim.snapTo(dragAmount.x / step)
                    }
                }
            },
            onEnd = { upPosition, wasCancelled ->
                val tapped = !wasCancelled && travelled < TapSlopPx
                if (tapped) {
                    // Floor, not round: cell centres sit at (i + 0.5) * slot, so rounding
                    // maps every tap to the NEXT tab (Jelajah -> Jadwal).
                    val index = floor(upPosition.x / pxPerTab.coerceAtLeast(1f))
                        .toInt()
                        .coerceIn(range.start.toInt(), range.endInclusive.toInt())
                    onTap?.invoke(index)
                }
                release(animateTravel = !tapped)
            },
        )
    }

    /**
     * Additive white sheen under the finger. The reference draws this over the
     * glass so the surface reads as lighting up where it is touched, not just
     * scaling.
     */
    val sheen: Modifier = Modifier.drawWithContent {
        val p = sheenAnim.value
        if (p > 0f) {
            drawRect(color = Color.White.copy(alpha = 0.08f * p), blendMode = BlendMode.Plus)
            val pos = fingerAnim.value - startFinger
            val spot = Color.White.copy(alpha = 0.15f * p)
            drawRect(
                brush = Brush.radialGradient(
                    colorStops = arrayOf(
                        0f to spot,
                        0.5f to spot,
                        1f to Color.White.copy(alpha = 0f),
                    ),
                    center = Offset(
                        pos.x.coerceIn(0f, size.width),
                        pos.y.coerceIn(0f, size.height),
                    ),
                    radius = (size.minDimension * 1.5f).coerceAtLeast(1f),
                ),
                blendMode = BlendMode.Plus,
            )
        }
        drawContent()
    }

    /**
     * Programmatic move (selection changed elsewhere, swipe, tap): the puck
     * GLIDES. It must not fake a press on the way — inflating the pill and
     * lighting its lens on every tab switch reads as the bar twitching, not as
     * the user touching it.
     */
    fun animateToValue(target: Float) {
        val coerced = target.coerceIn(range)
        // Already there, or already heading there: a second animateTo on the same
        // Animatable would cancel the first and read as a stutter.
        if (valueAnim.value == coerced || valueAnim.targetValue == coerced) return
        scope.launch { valueAnim.animateTo(coerced, valueSpec) }
    }

    private fun release(animateTravel: Boolean) {
        val target = if (animateTravel) {
            valueAnim.value
                .roundToInt()
                .coerceIn(range.start.roundToInt(), range.endInclusive.roundToInt())
                .toFloat()
        } else {
            // Tap: the selection effect owns the travel, so leave the value where
            // it is and let animateToValue() drive it to the new index.
            valueAnim.value
        }
        scope.launch {
            if (animateTravel) launch { valueAnim.animateTo(target, valueSpec) }
            launch { velocityAnim.animateTo(0f, velocitySpec) }
            launch { pressAnim.animateTo(0f, pressSpec) }
            launch { sheenAnim.animateTo(0f, sheenSpec) }
            launch { scaleXAnim.animateTo(1f, scaleXSpec) }
            launch { scaleYAnim.animateTo(1f, scaleYSpec) }
            launch { fingerAnim.animateTo(startFinger, fingerSpec) }
        }
        // Report immediately, not after the settle: the caller's
        // LaunchedEffect(selected) then calls animateToValue(target), which no-ops
        // on the target check and lets the settle spring finish cleanly.
        if (animateTravel) onSettled?.invoke(target)
    }
}

/**
 * Reports one press as a whole gesture — down, every move, then up or cancel —
 * without consuming anything, so ancestors and other siblings still see the
 * stream. Reads on the Initial pass so a consuming child cannot hide the moves.
 */
private suspend fun PointerInputScope.inspectPressAndDrag(
    onPressStart: (down: PointerInputChange) -> Unit,
    onMove: (change: PointerInputChange, dragAmount: Offset) -> Unit,
    onEnd: (upPosition: Offset, wasCancelled: Boolean) -> Unit,
) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        onPressStart(down)
        val end = awaitMoveOrUp(down.id, onMove)
        onEnd(end?.position ?: down.position, end == null)
    }
}

/** Walks the stream for [pointerId]; null means the gesture was cancelled. */
private suspend inline fun AwaitPointerEventScope.awaitMoveOrUp(
    pointerId: PointerId,
    onMove: (PointerInputChange, Offset) -> Unit,
): PointerInputChange? {
    var pointer = pointerId
    while (true) {
        val event = awaitPointerEvent(PointerEventPass.Initial)
        val change = event.changes.fastFirstOrNull { it.id == pointer } ?: return null
        if (change.changedToUpIgnoreConsumed()) {
            // A second finger landing means this is a multi-touch gesture, not a tap.
            val otherDown = event.changes.fastFirstOrNull { it.pressed }
            if (otherDown == null) return change else pointer = otherDown.id
        } else if (change.previousPosition != change.position) {
            onMove(change, change.positionChange())
        }
    }
}
