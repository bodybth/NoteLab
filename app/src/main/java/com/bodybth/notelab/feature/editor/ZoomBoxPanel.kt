package com.bodybth.notelab.feature.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.KeyboardReturn
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.bodybth.notelab.core.engine.NoteCanvasView
import com.bodybth.notelab.core.engine.ZoomBoxCanvasView
import com.bodybth.notelab.core.engine.ZoomBoxState
import com.bodybth.notelab.core.model.UserSettings
import java.util.Locale

/**
 * Docked bottom magnified writing panel (`Zoom Box`) with navigation strip (`←`, `→`, `↵`,
 * zoom `- / +`, `Auto-Advance`, `Close`) hosting [ZoomBoxCanvasView].
 */
@Composable
fun ZoomBoxPanel(
    hostCanvasView: NoteCanvasView?,
    zoomBoxState: ZoomBoxState,
    toolState: ActiveToolState,
    settings: UserSettings,
    hideNavBarPadding: Boolean,
    onZoomChange: (Float) -> Unit,
    onStepLeft: () -> Unit,
    onStepRight: () -> Unit,
    onCarriageReturn: () -> Unit,
    onToggleAutoAdvance: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var zoomViewRef by remember { mutableStateOf<ZoomBoxCanvasView?>(null) }

    // Keep ZoomBoxCanvasView repainted whenever main canvas mutates (Undo/Redo/PDF tiles)
    DisposableEffect(hostCanvasView, zoomViewRef) {
        val prev = hostCanvasView?.onSceneMutated
        hostCanvasView?.onSceneMutated = {
            prev?.invoke()
            zoomViewRef?.postInvalidateOnAnimation()
        }
        onDispose {
            hostCanvasView?.onSceneMutated = prev
        }
    }

    LaunchedEffect(zoomBoxState, toolState, settings, zoomViewRef) {
        zoomViewRef?.updateState(
            state = zoomBoxState,
            toolType = toolState.toolType,
            brushConfig = toolState.activeBrush,
            eraserRadiusPx = toolState.eraserRadiusPx,
            autoShapeSnapEnabled = settings.autoShapeSnapEnabled,
            autoShapeSnapHoldMs = settings.autoShapeSnapHoldMs,
        )
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .then(if (hideNavBarPadding) Modifier else Modifier.navigationBarsPadding()),
        shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
        tonalElevation = 6.dp,
        shadowElevation = 12.dp,
        color = MaterialTheme.colorScheme.surface,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Compact Navigation & Zoom Control Strip
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                IconButton(
                    onClick = { onZoomChange((zoomBoxState.zoomFactor - 0.5f).coerceAtLeast(ZoomBoxState.MIN_ZOOM)) },
                    modifier = Modifier.size(32.dp),
                ) {
                    Icon(Icons.Filled.Remove, contentDescription = "Zoom out", modifier = Modifier.size(18.dp))
                }
                Text(
                    text = String.format(Locale.US, "%.1fx", zoomBoxState.zoomFactor),
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.primary,
                )
                IconButton(
                    onClick = { onZoomChange((zoomBoxState.zoomFactor + 0.5f).coerceAtMost(ZoomBoxState.MAX_ZOOM)) },
                    modifier = Modifier.size(32.dp),
                ) {
                    Icon(Icons.Filled.Add, contentDescription = "Zoom in", modifier = Modifier.size(18.dp))
                }

                Spacer(Modifier.width(6.dp))

                IconButton(onClick = onStepLeft, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Step left", modifier = Modifier.size(18.dp))
                }
                IconButton(onClick = onStepRight, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = "Step right", modifier = Modifier.size(18.dp))
                }
                IconButton(onClick = onCarriageReturn, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardReturn, contentDescription = "Carriage return", modifier = Modifier.size(18.dp))
                }

                Spacer(Modifier.weight(1f))

                FilterChip(
                    selected = zoomBoxState.autoAdvanceEnabled,
                    onClick = onToggleAutoAdvance,
                    label = { Text("Auto-Advance", style = MaterialTheme.typography.labelSmall) },
                    modifier = Modifier.height(30.dp),
                )

                IconButton(onClick = onClose, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Filled.Close, contentDescription = "Close Zoom Box", modifier = Modifier.size(18.dp))
                }
            }

            HorizontalDivider()

            // Magnified Hardware-Accelerated Writing Surface
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(210.dp),
            ) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        ZoomBoxCanvasView(ctx).apply {
                            this.hostCanvasView = hostCanvasView
                            this.onAutoAdvanceRequested = onStepRight
                            zoomViewRef = this
                        }
                    },
                    update = { view ->
                        view.hostCanvasView = hostCanvasView
                        view.onAutoAdvanceRequested = onStepRight
                    },
                )
            }
        }
    }
}
