package com.docdesk

import android.content.res.Configuration
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.math.abs

@Composable
internal fun landscape() =
    LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

@Composable
internal fun ReadingSurface(
    modifier: Modifier = Modifier.fillMaxSize(),
    page: Any = Unit,
    vertical: ScrollableState? = null,
    zoom: MutableFloatState = remember(page) { mutableFloatStateOf(1f) },
    turn: ((Int, Int) -> Unit)? = null,
    state: DeskState? = null,
    content: @Composable () -> Unit
) {
    val scope = rememberCoroutineScope()
    val navigate by rememberUpdatedState(turn)
    LaunchedEffect(state?.readerCommand) {
        val direction = state?.readerCommandDirection ?: return@LaunchedEffect
        if (direction == 2) zoom.floatValue = (zoom.floatValue + .5f).coerceAtMost(4f)
        else if (direction == -2) zoom.floatValue = (zoom.floatValue - .5f).coerceAtLeast(1f)
        else if (navigate != null) navigate?.invoke(direction, 0)
        else if (vertical != null) {
            scope.launch { vertical.animateScrollBy(direction * 650f) }
        }
    }
    var shift by remember(page) { mutableStateOf(Offset.Zero) }
    fun clamp(value: Offset, scale: Float, w: Int, h: Int): Offset {
        val edge = (scale - 1f) / 2
        return Offset(value.x.coerceIn(-w * edge, w * edge), value.y.coerceIn(-h * edge, h * edge))
    }
    Box(modifier.clipToBounds().pointerInput(page, vertical, zoom) {
        awaitEachGesture {
            awaitFirstDown(false, PointerEventPass.Initial)
            var travel = Offset.Zero
            var pinch = false
            var horizontal: Boolean? = null
            var panned = false
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.changes.count { it.pressed } > 1) pinch = true
                val delta = event.calculatePan()
                travel += delta
                if (horizontal == null && travel.getDistance() > viewConfiguration.touchSlop)
                    horizontal = abs(travel.x) > abs(travel.y)
                val old = zoom.floatValue
                if (pinch || old > 1f && horizontal != null) {
                    val scale = (old * event.calculateZoom()).coerceIn(1f, 4f)
                    val center = event.calculateCentroid(useCurrent = false)
                    if (center != Offset.Unspecified) {
                        val focus = center - Offset(size.width / 2f, size.height / 2f)
                        val before = clamp(shift, old, size.width, size.height)
                        val target = focus + (before - focus) * (scale / old) + delta
                        shift = clamp(target, scale, size.width, size.height)
                        if (abs(shift.x - before.x) > .01f) panned = true
                        if (!pinch) vertical?.dispatchRawDelta((shift.y - target.y) / scale)
                        zoom.floatValue = scale
                    }
                    event.changes.forEach { it.consume() }
                } else if (horizontal == true) {
                    event.changes.forEach { it.consume() }
                }
            } while (event.changes.any { it.pressed })
            if (!pinch && !panned && horizontal == true &&
                abs(travel.x) > maxOf(40.dp.toPx(), abs(travel.y) * 1.2f)) {
                val direction = if (travel.x < 0) 1 else -1
                val action = navigate
                if (action != null) action(direction, size.width)
                else if (vertical != null) {
                    val step = direction * size.height * .94f / zoom.floatValue
                    scope.launch { vertical.animateScrollBy(step) }
                }
            }
        }
    }) {
        Box(Modifier.fillMaxSize().graphicsLayer {
            scaleX = zoom.floatValue
            scaleY = scaleX
            val offset = clamp(shift, scaleX, size.width.toInt(), size.height.toInt())
            translationX = offset.x
            translationY = offset.y
        }) { content() }
    }
}

@Composable
internal fun GridSurface(
    page: Any,
    scroll: androidx.compose.foundation.ScrollState,
    rows: androidx.compose.foundation.lazy.LazyListState,
    atEdge: (Int) -> Boolean,
    state: DeskState? = null,
    content: @Composable () -> Unit
) {
    val scope = rememberCoroutineScope()
    ReadingSurface(page = page, vertical = rows, turn = { direction, width ->
        if (if (direction > 0) scroll.canScrollForward else scroll.canScrollBackward) {
            scope.launch { scroll.animateScrollBy(direction * width * .8f) }
        } else if (!atEdge(direction)) {
            scope.launch { rows.animateScrollBy(direction * rows.layoutInfo.viewportSize.height * .94f) }
        }
    }, state = state, content = content)
}
