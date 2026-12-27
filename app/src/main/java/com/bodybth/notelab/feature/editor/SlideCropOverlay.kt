package com.bodybth.notelab.feature.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.IosShare
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.bodybth.notelab.core.engine.ScreenRect
import kotlin.math.hypot

private enum class CropDragMode {
    NONE,
    MOVE,
    TOP_LEFT,
    TOP_RIGHT,
    BOTTOM_LEFT,
    BOTTOM_RIGHT,
}

/**
 * Lightweight native Kotlin/Compose crop overlay for Slide Crop & Paste ("Slide Snip")
 * AND non-destructive cropping of an already-inserted [ImageElement].
 * Zero third-party crop SDKs or extra bitmaps held in RAM.
 */
@Composable
fun SlideCropOverlay(
    containerWidthPx: Float,
    containerHeightPx: Float,
    isRecroppingExistingImage: Boolean,
    initialRect: ScreenRect? = null,
    onCopySnip: (ScreenRect) -> Unit,
    onInsertHere: (ScreenRect) -> Unit,
    onApplyImageCrop: (ScreenRect) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    onShareSnip: ((ScreenRect) -> Unit)? = null,
) {
    val safeW = containerWidthPx.coerceAtLeast(200f)
    val safeH = containerHeightPx.coerceAtLeast(200f)
    val minBoxPx = 64f

    var left by remember(initialRect, safeW, safeH) {
        mutableFloatStateOf(initialRect?.left?.coerceIn(0f, safeW - minBoxPx) ?: (safeW * 0.22f))
    }
    var top by remember(initialRect, safeW, safeH) {
        mutableFloatStateOf(initialRect?.top?.coerceIn(0f, safeH - minBoxPx) ?: (safeH * 0.22f))
    }
    var right by remember(initialRect, safeW, safeH) {
        mutableFloatStateOf(initialRect?.right?.coerceIn(left + minBoxPx, safeW) ?: (safeW * 0.78f))
    }
    var bottom by remember(initialRect, safeW, safeH) {
        mutableFloatStateOf(initialRect?.bottom?.coerceIn(top + minBoxPx, safeH) ?: (safeH * 0.72f))
    }
    var dragMode by remember { mutableStateOf(CropDragMode.NONE) }

    val primaryColor = MaterialTheme.colorScheme.primary

    Box(
        modifier = modifier
            .fillMaxSize()
            .zIndex(14f)
            .pointerInput(safeW, safeH) {
                detectDragGestures(
                    onDragStart = { start ->
                        val handleR = 44f
                        dragMode = when {
                            hypot(start.x - left, start.y - top) <= handleR -> CropDragMode.TOP_LEFT
                            hypot(start.x - right, start.y - top) <= handleR -> CropDragMode.TOP_RIGHT
                            hypot(start.x - left, start.y - bottom) <= handleR -> CropDragMode.BOTTOM_LEFT
                            hypot(start.x - right, start.y - bottom) <= handleR -> CropDragMode.BOTTOM_RIGHT
                            start.x in left..right && start.y in top..bottom -> CropDragMode.MOVE
                            else -> CropDragMode.NONE
                        }
                    },
                    onDragEnd = { dragMode = CropDragMode.NONE },
                    onDragCancel = { dragMode = CropDragMode.NONE },
                    onDrag = { change, dragAmount ->
                        change.consume()
                        when (dragMode) {
                            CropDragMode.MOVE -> {
                                val w = right - left
                                val h = bottom - top
                                val nl = (left + dragAmount.x).coerceIn(0f, safeW - w)
                                val nt = (top + dragAmount.y).coerceIn(0f, safeH - h)
                                left = nl
                                top = nt
                                right = nl + w
                                bottom = nt + h
                            }
                            CropDragMode.TOP_LEFT -> {
                                left = (left + dragAmount.x).coerceIn(0f, right - minBoxPx)
                                top = (top + dragAmount.y).coerceIn(0f, bottom - minBoxPx)
                            }
                            CropDragMode.TOP_RIGHT -> {
                                right = (right + dragAmount.x).coerceIn(left + minBoxPx, safeW)
                                top = (top + dragAmount.y).coerceIn(0f, bottom - minBoxPx)
                            }
                            CropDragMode.BOTTOM_LEFT -> {
                                left = (left + dragAmount.x).coerceIn(0f, right - minBoxPx)
                                bottom = (bottom + dragAmount.y).coerceIn(top + minBoxPx, safeH)
                            }
                            CropDragMode.BOTTOM_RIGHT -> {
                                right = (right + dragAmount.x).coerceIn(left + minBoxPx, safeW)
                                bottom = (bottom + dragAmount.y).coerceIn(top + minBoxPx, safeH)
                            }
                            CropDragMode.NONE -> Unit
                        }
                    },
                )
            },
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val scrim = Color(0x88000000)
            // Top, Bottom, Left, Right dim bands leaving the crop window completely clear
            drawRect(scrim, topLeft = Offset.Zero, size = Size(size.width, top))
            drawRect(scrim, topLeft = Offset(0f, bottom), size = Size(size.width, (size.height - bottom).coerceAtLeast(0f)))
            drawRect(scrim, topLeft = Offset(0f, top), size = Size(left, (bottom - top).coerceAtLeast(0f)))
            drawRect(
                scrim,
                topLeft = Offset(right, top),
                size = Size((size.width - right).coerceAtLeast(0f), (bottom - top).coerceAtLeast(0f)),
            )

            // Crisp crop frame border + rule-of-thirds guides
            val boxW = (right - left).coerceAtLeast(1f)
            val boxH = (bottom - top).coerceAtLeast(1f)
            drawRect(
                color = primaryColor,
                topLeft = Offset(left, top),
                size = Size(boxW, boxH),
                style = Stroke(width = 3f),
            )
            val gridColor = Color.White.copy(alpha = 0.45f)
            drawLine(gridColor, Offset(left + boxW / 3f, top), Offset(left + boxW / 3f, bottom), 1f)
            drawLine(gridColor, Offset(left + 2f * boxW / 3f, top), Offset(left + 2f * boxW / 3f, bottom), 1f)
            drawLine(gridColor, Offset(left, top + boxH / 3f), Offset(right, top + boxH / 3f), 1f)
            drawLine(gridColor, Offset(left, top + 2f * boxH / 3f), Offset(right, top + 2f * boxH / 3f), 1f)

            // 4 corner drag handles
            val corners = listOf(
                Offset(left, top),
                Offset(right, top),
                Offset(left, bottom),
                Offset(right, bottom),
            )
            corners.forEach { pt ->
                drawCircle(color = Color.White, radius = 14f, center = pt)
                drawCircle(color = primaryColor, radius = 10f, center = pt)
            }
        }

        // Compact floating action bar with safe bottom clearance
        Surface(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 28.dp),
            shape = RoundedCornerShape(16.dp),
            tonalElevation = 8.dp,
            shadowElevation = 10.dp,
            color = MaterialTheme.colorScheme.surface,
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val rect = ScreenRect(left, top, right, bottom)
                if (isRecroppingExistingImage) {
                    Button(onClick = { onApplyImageCrop(rect) }) {
                        Icon(Icons.Filled.Crop, contentDescription = null, modifier = Modifier.size(18.dp))
                        Text(" Apply Crop", modifier = Modifier.padding(start = 4.dp))
                    }
                } else {
                    Button(onClick = { onCopySnip(rect) }) {
                        Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                        Text(" Copy Snip", modifier = Modifier.padding(start = 4.dp))
                    }
                    FilledTonalButton(onClick = { onInsertHere(rect) }) {
                        Icon(Icons.Filled.AddPhotoAlternate, contentDescription = null, modifier = Modifier.size(18.dp))
                        Text(" Insert Here", modifier = Modifier.padding(start = 4.dp))
                    }
                    if (onShareSnip != null) {
                        FilledTonalButton(onClick = { onShareSnip(rect) }) {
                            Icon(Icons.Filled.IosShare, contentDescription = null, modifier = Modifier.size(18.dp))
                            Text(" Share Snip", modifier = Modifier.padding(start = 4.dp))
                        }
                    }
                }
                TextButton(onClick = onCancel) {
                    Icon(Icons.Filled.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                    Text(" Cancel")
                }
            }
        }
    }
}
