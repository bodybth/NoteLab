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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.bodybth.notelab.core.engine.ScreenRect
import com.bodybth.notelab.core.model.WristGuardEdge

/**
 * Capacitive Wrist Guard visual shield docked flush at the Bottom, Left, or Right edge.
 *
 * CRITICAL MULTI-TOUCH ARCHITECTURE:
 * - The translucent shield body is strictly touch pass-through (NO `pointerInput` consumption)
 *   so that when a palm rests on the guard FIRST (`ACTION_DOWN`), Android dispatches the entire
 *   multi-touch pointer stream to [NoteCanvasView], where [TouchInputController] isolates the
 *   guard pointer(s) in `ignoredGuardPointerIds` while promoting any simultaneous stylus/finger
 *   touches above the guard into uninterrupted drawing or 2-finger Pan/Zoom!
 * - Only the slim `24.dp` resize drag handle intercepts touch gestures so the user can freely
 *   adjust the guard's height/width.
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

    val liveSizePx = with(density) { liveSizeDp.dp.toPx() }
    val protectedRect = remember(edge, liveSizePx, containerWidthPx, containerHeightPx) {
        if (containerWidthPx <= 0f || containerHeightPx <= 0f) {
            null
        } else {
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

    // Touch pass-through translucent shield body (engine isolates pointers inside protectedRect)
    val shieldBody: @Composable (Modifier) -> Unit = { bodyModifier ->
        Box(
            modifier = bodyModifier.background(shieldBg),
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
