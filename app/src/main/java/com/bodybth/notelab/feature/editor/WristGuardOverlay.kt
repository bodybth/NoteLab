package com.bodybth.notelab.feature.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.bodybth.notelab.core.engine.ScreenRect
import com.bodybth.notelab.core.model.WristGuardEdge

/**
 * Two-Layer Bulletproof Capacitive Wrist Guard shield docked flush at the Bottom, Left, or Right edge:
 *
 * Layer 1 (Compose Overlay at `zIndex(3f)` — above [NoteCanvasView], below toolbars/popovers/FloatingPenDock):
 * - Separates the slim `24.dp` resize drag handle from the shield body.
 * - Intercepts and consumes ALL pointer events inside the shield body at [PointerEventPass.Initial]
 *   so no touch leaks through to the canvas.
 *
 * Layer 2 (Engine-Level Coordinate Rejection):
 * - Reports the exact live [ScreenRect] (in `NoteCanvasView` local pixel coordinates) via [onBoundsChanged]
 *   immediately on mount, during resize dragging, and clears to `null` on dispose so [TouchInputController]
 *   also strictly rejects any primary or secondary palm touches landing inside the guard.
 */
@Composable
fun BoxScope.WristGuardOverlay(
    edge: WristGuardEdge,
    sizeDp: Float,
    opacity: Float,
    containerWidthPx: Float,
    containerHeightPx: Float,
    onBoundsChanged: (ScreenRect?) -> Unit,
    onSizeCommitted: (Float) -> Unit,
) {
    val density = LocalDensity.current
    var liveSizeDp by remember(sizeDp) { mutableFloatStateOf(sizeDp.coerceIn(64f, 420f)) }

    // Push live protected rectangle (shield body + resize handle area) to NoteCanvasView
    val liveSizePx = with(density) { liveSizeDp.dp.toPx() }
    val handleSizePx = with(density) { HANDLE_THICKNESS_DP.dp.toPx() }
    val protectedRect = remember(edge, liveSizePx, handleSizePx, containerWidthPx, containerHeightPx) {
        if (containerWidthPx <= 0f || containerHeightPx <= 0f) {
            null
        } else {
            // Protect the entire shield body (excluding only the slim outer resize handle from engine rejection
            // isn't even needed because Compose handles the drag handle above AndroidView — protecting the
            // full guard rect guarantees zero canvas ink leaks even near the handle edge!)
            when (edge) {
                WristGuardEdge.BOTTOM -> ScreenRect(
                    left = 0f,
                    top = (containerHeightPx - liveSizePx).coerceAtLeast(0f),
                    right = containerWidthPx,
                    bottom = containerHeightPx,
                )
                WristGuardEdge.LEFT -> ScreenRect(
                    left = 0f,
                    top = 0f,
                    right = liveSizePx.coerceAtMost(containerWidthPx),
                    bottom = containerHeightPx,
                )
                WristGuardEdge.RIGHT -> ScreenRect(
                    left = (containerWidthPx - liveSizePx).coerceAtLeast(0f),
                    top = 0f,
                    right = containerWidthPx,
                    bottom = containerHeightPx,
                )
            }
        }
    }

    LaunchedEffect(protectedRect) {
        onBoundsChanged(protectedRect)
    }
    DisposableEffect(Unit) {
        onDispose {
            onBoundsChanged(null)
        }
    }

    val alignment = when (edge) {
        WristGuardEdge.BOTTOM -> Alignment.BottomCenter
        WristGuardEdge.LEFT -> Alignment.CenterStart
        WristGuardEdge.RIGHT -> Alignment.CenterEnd
    }

    val outerSizeModifier = when (edge) {
        WristGuardEdge.BOTTOM -> Modifier
            .fillMaxWidth()
            .height(liveSizeDp.dp)
        WristGuardEdge.LEFT, WristGuardEdge.RIGHT -> Modifier
            .fillMaxHeight()
            .width(liveSizeDp.dp)
    }

    val shieldBg = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = opacity.coerceIn(0.15f, 0.80f))

    val dragHandle: @Composable () -> Unit = {
        val handleBoxModifier = when (edge) {
            WristGuardEdge.BOTTOM -> Modifier
                .fillMaxWidth()
                .height(HANDLE_THICKNESS_DP.dp)
            WristGuardEdge.LEFT, WristGuardEdge.RIGHT -> Modifier
                .fillMaxHeight()
                .width(HANDLE_THICKNESS_DP.dp)
        }
        Box(
            modifier = handleBoxModifier
                .background(shieldBg)
                .pointerInput(edge) {
                    detectDragGestures(
                        onDragEnd = { onSizeCommitted(liveSizeDp) },
                        onDragCancel = { onSizeCommitted(liveSizeDp) },
                    ) { change, dragAmount ->
                        change.consume()
                        val deltaDp = with(density) {
                            when (edge) {
                                WristGuardEdge.BOTTOM -> -dragAmount.y.toDp().value
                                WristGuardEdge.LEFT -> dragAmount.x.toDp().value
                                WristGuardEdge.RIGHT -> -dragAmount.x.toDp().value
                            }
                        }
                        liveSizeDp = (liveSizeDp + deltaDp).coerceIn(64f, 420f)
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .then(
                        if (edge == WristGuardEdge.BOTTOM) Modifier.width(56.dp).height(5.dp)
                        else Modifier.width(5.dp).height(56.dp),
                    )
                    .clip(RoundedCornerShape(3.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.75f)),
            )
        }
    }

    val shieldBody: @Composable (Modifier) -> Unit = { bodyModifier ->
        Box(
            modifier = bodyModifier
                .background(shieldBg)
                // Layer 1: Consume ALL pointer events at PointerEventPass.Initial so nothing leaks through
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                            event.changes.forEach { it.consume() }
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "Wrist Guard (Palm Shield)",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                modifier = Modifier.padding(8.dp),
            )
        }
    }

    // Docked flush at zIndex(3f): strictly above NoteCanvasView (0f), below FloatingPenDock (5f) & popovers (8f)
    Box(
        modifier = Modifier
            .align(alignment)
            .then(outerSizeModifier)
            .zIndex(3f),
    ) {
        when (edge) {
            WristGuardEdge.BOTTOM -> Column(modifier = Modifier.fillMaxSize()) {
                dragHandle()
                shieldBody(Modifier.weight(1f).fillMaxWidth())
            }
            WristGuardEdge.LEFT -> Row(modifier = Modifier.fillMaxSize()) {
                shieldBody(Modifier.weight(1f).fillMaxHeight())
                dragHandle()
            }
            WristGuardEdge.RIGHT -> Row(modifier = Modifier.fillMaxSize()) {
                dragHandle()
                shieldBody(Modifier.weight(1f).fillMaxHeight())
            }
        }
    }
}

private const val HANDLE_THICKNESS_DP = 24f
