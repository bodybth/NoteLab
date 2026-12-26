package com.bodybth.notelab.feature.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.StickyNote2
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FileCopy
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.bodybth.notelab.core.engine.ScreenRect
import com.bodybth.notelab.core.model.Layer
import com.bodybth.notelab.core.model.StrokeThickness
import kotlin.math.roundToInt

/**
 * Compact floating action bar anchored cleanly above or below the active Lasso selection box,
 * with safe bottom clearance so it is never obscured by system navigation controls.
 */
@Composable
fun LassoSelectionBar(
    selectedCount: Int,
    isGrouped: Boolean,
    hasEditableText: Boolean,
    hasEditableImage: Boolean = false,
    hasEditableStickyNote: Boolean = false,
    screenBounds: ScreenRect,
    containerWidthPx: Float,
    containerHeightPx: Float,
    safeBottomInsetPx: Float,
    layers: List<Layer>,
    onOpenStyle: () -> Unit,
    onEditText: () -> Unit,
    onCropImage: () -> Unit = {},
    onEditStickyNote: () -> Unit = {},
    onGroup: () -> Unit,
    onUngroup: () -> Unit,
    onCopy: () -> Unit,
    onCut: () -> Unit,
    onDuplicate: () -> Unit,
    onMoveToLayer: (String) -> Unit,
    onDelete: () -> Unit,
    onClearSelection: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val extraButtons = (if (isGrouped || selectedCount >= 2) 1 else 0) +
        (if (hasEditableText) 1 else 0) +
        (if (hasEditableImage) 1 else 0) +
        (if (hasEditableStickyNote) 1 else 0)
    val barWidthPx = with(density) { (304 + extraButtons * 38).dp.toPx() }
    val barHeightPx = with(density) { 46.dp.toPx() }
    val marginPx = with(density) { 12.dp.toPx() }
    val bottomClearancePx = with(density) { 28.dp.toPx() } + safeBottomInsetPx

    val centerX = (screenBounds.left + screenBounds.right) * 0.5f
    val xPx = (centerX - barWidthPx * 0.5f)
        .coerceIn(marginPx, (containerWidthPx - barWidthPx - marginPx).coerceAtLeast(marginPx))
    val aboveY = screenBounds.top - with(density) { 88.dp.toPx() }
    val belowY = screenBounds.bottom + with(density) { 14.dp.toPx() }
    val maxY = (containerHeightPx - barHeightPx - bottomClearancePx).coerceAtLeast(marginPx)
    val yPx = if (aboveY >= marginPx) {
        aboveY.coerceAtMost(maxY)
    } else {
        belowY.coerceIn(marginPx, maxY)
    }

    var layerMenuExpanded by remember { mutableStateOf(false) }

    Surface(
        modifier = modifier.offset { IntOffset(xPx.roundToInt(), yPx.roundToInt()) },
        shape = RoundedCornerShape(14.dp),
        tonalElevation = 6.dp,
        shadowElevation = 10.dp,
        color = MaterialTheme.colorScheme.surface,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = if (isGrouped) "G·$selectedCount" else "$selectedCount",
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 6.dp),
            )
            if (hasEditableText) {
                IconButton(onClick = onEditText, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Filled.Edit, contentDescription = "Edit Text", modifier = Modifier.size(19.dp))
                }
            }
            if (hasEditableImage) {
                IconButton(onClick = onCropImage, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Filled.Crop, contentDescription = "Crop Image", modifier = Modifier.size(19.dp))
                }
            }
            if (hasEditableStickyNote) {
                IconButton(onClick = onEditStickyNote, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.AutoMirrored.Filled.StickyNote2, contentDescription = "Edit Sticky Note", modifier = Modifier.size(19.dp))
                }
            }
            if (isGrouped) {
                IconButton(onClick = onUngroup, modifier = Modifier.size(36.dp)) {
                    Icon(
                        Icons.Filled.LinkOff,
                        contentDescription = "Ungroup",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(19.dp),
                    )
                }
            } else if (selectedCount >= 2) {
                IconButton(onClick = onGroup, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Filled.Link, contentDescription = "Group", modifier = Modifier.size(19.dp))
                }
            }
            IconButton(onClick = onOpenStyle, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Filled.Palette, contentDescription = "Color & Thickness", modifier = Modifier.size(19.dp))
            }
            IconButton(onClick = onCopy, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Filled.ContentCopy, contentDescription = "Copy", modifier = Modifier.size(19.dp))
            }
            IconButton(onClick = onCut, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Filled.ContentCut, contentDescription = "Cut", modifier = Modifier.size(19.dp))
            }
            IconButton(onClick = onDuplicate, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Filled.FileCopy, contentDescription = "Duplicate", modifier = Modifier.size(19.dp))
            }
            if (layers.size > 1) {
                Box {
                    IconButton(onClick = { layerMenuExpanded = true }, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Filled.Layers, contentDescription = "Move to Layer", modifier = Modifier.size(19.dp))
                    }
                    DropdownMenu(
                        expanded = layerMenuExpanded,
                        onDismissRequest = { layerMenuExpanded = false },
                    ) {
                        layers.sortedByDescending { it.orderIndex }.forEach { layer ->
                            DropdownMenuItem(
                                text = { Text("Move to ${layer.name}") },
                                enabled = layer.isEditable,
                                onClick = {
                                    layerMenuExpanded = false
                                    onMoveToLayer(layer.id)
                                },
                            )
                        }
                    }
                }
            }
            IconButton(onClick = onDelete, modifier = Modifier.size(36.dp)) {
                Icon(
                    Icons.Filled.DeleteOutline,
                    contentDescription = "Delete",
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(19.dp),
                )
            }
            IconButton(onClick = onClearSelection, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Filled.Close, contentDescription = "Deselect", modifier = Modifier.size(16.dp))
            }
        }
    }
}

/**
 * Compact floating Paste bar shown with safe bottom clearance (never hidden behind system nav buttons).
 * Supports pasting both NoteLab internal vector elements AND external text from Android's clipboard.
 */
@Composable
fun LassoPastePill(
    internalItemCount: Int,
    hasSystemText: Boolean,
    onPasteInternal: () -> Unit,
    onPasteSystemText: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .navigationBarsPadding()
            .padding(bottom = 28.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (internalItemCount > 0) {
            Surface(
                modifier = Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .clickable(onClick = onPasteInternal),
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
                shadowElevation = 6.dp,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        Icons.Filled.ContentPaste,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = "Paste ($internalItemCount)",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
            }
        }
        if (hasSystemText) {
            Surface(
                modifier = Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .clickable(onClick = onPasteSystemText),
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.secondaryContainer,
                shadowElevation = 6.dp,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        Icons.Filled.TextFields,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = "Paste Text",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
            }
        }
    }
}

/**
 * Compact popover to recolor or change stroke/text size on all Lasso-selected elements in place.
 */
@Composable
fun LassoStylePopover(
    recentColors: List<Int>,
    onApplyColor: (Int) -> Unit,
    onApplyWidthPx: (Float) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var widthMm by remember { mutableFloatStateOf(0.45f) }
    val swatches = remember(recentColors) {
        (recentColors + listOf(
            0xFF1A1C1E.toInt(),
            0xFFC62828.toInt(),
            0xFF1565C0.toInt(),
            0xFF2E7D32.toInt(),
            0xFFEF6C00.toInt(),
            0xFF6A1B9A.toInt(),
            0xFFFFEE58.toInt(),
            0xFFFFFFFF.toInt(),
        )).distinct().take(8)
    }

    Surface(
        modifier = modifier.width(296.dp),
        shape = RoundedCornerShape(16.dp),
        tonalElevation = 6.dp,
        shadowElevation = 10.dp,
        color = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Selection Color & Thickness",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                )
                IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Filled.Close, contentDescription = "Close", modifier = Modifier.size(18.dp))
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                swatches.forEach { argb ->
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(Color(argb))
                            .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
                            .clickable {
                                onApplyColor(argb)
                                onDismiss()
                            },
                    )
                }
            }

            LabeledSlider(
                label = "Thickness / Size",
                valueText = StrokeThickness.formatMmWithUnit(widthMm),
                value = widthMm,
                range = 0.15f..5.0f,
                onValueChange = { mm ->
                    widthMm = mm
                    onApplyWidthPx(StrokeThickness.mmToPx(mm))
                },
            )
        }
    }
}
