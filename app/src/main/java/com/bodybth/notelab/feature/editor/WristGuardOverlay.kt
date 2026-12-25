package com.bodybth.notelab.feature.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import com.bodybth.notelab.core.model.WristGuardEdge

/**
 * Toggleable translucent capacitive Wrist Guard shield docked at the Bottom, Left, or Right edge.
 * Consumes ALL pointer events inside its bounds so resting a wrist/palm never reaches NoteCanvasView.
 * Includes a slim drag handle to freely resize its height/width.
 */
@Composable
fun BoxScope.WristGuardOverlay(
    edge: WristGuardEdge,
    sizeDp: Float,
    opacity: Float,
    onSizeCommitted: (Float) -> Unit,
) {
    val density = LocalDensity.current
    var liveSizeDp by remember(sizeDp) { mutableFloatStateOf(sizeDp) }

    val alignment = when (edge) {
        WristGuardEdge.BOTTOM -> Alignment.BottomCenter
        WristGuardEdge.LEFT -> Alignment.CenterStart
        WristGuardEdge.RIGHT -> Alignment.CenterEnd
    }

    val shieldModifier = when (edge) {
        WristGuardEdge.BOTTOM -> Modifier
            .fillMaxWidth()
            .height(liveSizeDp.dp)
        WristGuardEdge.LEFT, WristGuardEdge.RIGHT -> Modifier
            .fillMaxHeight()
            .width(liveSizeDp.dp)
    }

    Box(
        modifier = Modifier
            .align(alignment)
            .then(shieldModifier)
            .background(
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = opacity.coerceIn(0.15f, 0.80f)),
            )
            // Consume every raw pointer event inside the shield so palm rests cannot leak to canvas
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        event.changes.forEach { it.consume() }
                    }
                }
            },
    ) {
        // Slim resize drag handle on the inner edge
        val handleAlign = when (edge) {
            WristGuardEdge.BOTTOM -> Alignment.TopCenter
            WristGuardEdge.LEFT -> Alignment.CenterEnd
            WristGuardEdge.RIGHT -> Alignment.CenterStart
        }

        val handleBoxModifier = when (edge) {
            WristGuardEdge.BOTTOM -> Modifier
                .fillMaxWidth()
                .height(22.dp)
            WristGuardEdge.LEFT, WristGuardEdge.RIGHT -> Modifier
                .fillMaxHeight()
                .width(22.dp)
        }

        Box(
            modifier = Modifier
                .align(handleAlign)
                .then(handleBoxModifier)
                .pointerInput(edge) {
                    detectDragGestures(
                        onDragEnd = { onSizeCommitted(liveSizeDp) },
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
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)),
            )
        }

        Text(
            text = "Wrist Guard (Palm Shield)",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
            modifier = Modifier
                .align(Alignment.Center)
                .padding(8.dp),
        )
    }
}
