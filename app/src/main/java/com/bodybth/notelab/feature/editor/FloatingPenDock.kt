package com.bodybth.notelab.feature.editor

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.BorderColor
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.Create
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DragIndicator
import androidx.compose.material.icons.filled.ScreenRotationAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bodybth.notelab.core.model.DockOrientation
import com.bodybth.notelab.core.model.PenPreset
import com.bodybth.notelab.core.model.ToolType
import kotlin.math.roundToInt

/**
 * Independent, draggable Floating Pen Dock showing saved custom pen presets.
 * Supports Horizontal/Vertical orientation switching, quick tap-to-select, long-press to edit/reorder/delete,
 * and `+` to create a new preset.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FloatingPenDock(
    presets: List<PenPreset>,
    activePresetId: String?,
    orientation: DockOrientation,
    initialOffsetX: Float,
    initialOffsetY: Float,
    containerWidthPx: Float,
    containerHeightPx: Float,
    onSelectPreset: (PenPreset) -> Unit,
    onEditPreset: (PenPreset) -> Unit,
    onAddPreset: () -> Unit,
    onToggleOrientation: () -> Unit,
    onPositionCommitted: (Float, Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    var offsetX by remember(initialOffsetX) { mutableFloatStateOf(initialOffsetX) }
    var offsetY by remember(initialOffsetY) { mutableFloatStateOf(initialOffsetY) }

    val maxX = (containerWidthPx - 120f).coerceAtLeast(16f)
    val maxY = (containerHeightPx - 120f).coerceAtLeast(16f)

    Surface(
        modifier = modifier
            .offset {
                IntOffset(
                    x = offsetX.coerceIn(8f, maxX).roundToInt(),
                    y = offsetY.coerceIn(8f, maxY).roundToInt(),
                )
            },
        shape = RoundedCornerShape(24.dp),
        tonalElevation = 6.dp,
        shadowElevation = 8.dp,
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f),
    ) {
        val dragModifier = Modifier.pointerInput(maxX, maxY) {
            detectDragGestures(
                onDragEnd = {
                    onPositionCommitted(
                        offsetX.coerceIn(8f, maxX),
                        offsetY.coerceIn(8f, maxY),
                    )
                },
            ) { change, dragAmount ->
                change.consume()
                offsetX = (offsetX + dragAmount.x).coerceIn(8f, maxX)
                offsetY = (offsetY + dragAmount.y).coerceIn(8f, maxY)
            }
        }

        if (orientation == DockOrientation.HORIZONTAL) {
            Row(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.DragIndicator,
                    contentDescription = "Drag Pen Dock",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = dragModifier.size(20.dp),
                )
                presets.forEach { preset ->
                    PresetCapsuleItem(
                        preset = preset,
                        selected = preset.id == activePresetId,
                        onClick = { onSelectPreset(preset) },
                        onLongClick = { onEditPreset(preset) },
                    )
                }
                IconButton(onClick = onAddPreset, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Filled.Add, contentDescription = "Add Preset", modifier = Modifier.size(18.dp))
                }
                IconButton(onClick = onToggleOrientation, modifier = Modifier.size(32.dp)) {
                    Icon(
                        Icons.Filled.ScreenRotationAlt,
                        contentDescription = "Switch Dock Orientation",
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        } else {
            Column(
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.DragIndicator,
                    contentDescription = "Drag Pen Dock",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = dragModifier.size(20.dp),
                )
                presets.forEach { preset ->
                    PresetCapsuleItem(
                        preset = preset,
                        selected = preset.id == activePresetId,
                        onClick = { onSelectPreset(preset) },
                        onLongClick = { onEditPreset(preset) },
                    )
                }
                IconButton(onClick = onAddPreset, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Filled.Add, contentDescription = "Add Preset", modifier = Modifier.size(18.dp))
                }
                IconButton(onClick = onToggleOrientation, modifier = Modifier.size(32.dp)) {
                    Icon(
                        Icons.Filled.ScreenRotationAlt,
                        contentDescription = "Switch Dock Orientation",
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PresetCapsuleItem(
    preset: PenPreset,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val icon = when (preset.toolType) {
        ToolType.PENCIL -> Icons.Filled.Brush
        ToolType.HIGHLIGHTER -> Icons.Filled.BorderColor
        else -> Icons.Filled.Create
    }
    val sizeLabel = if (preset.toolType == ToolType.HIGHLIGHTER) {
        "HL"
    } else {
        "%.1f".format(preset.widthPx / 10f)
    }

    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(
                if (selected) MaterialTheme.colorScheme.primaryContainer
                else Color.Transparent,
            )
            .border(
                width = if (selected) 1.5.dp else 0.dp,
                color = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
                shape = RoundedCornerShape(12.dp),
            )
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .padding(horizontal = 6.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(26.dp)
                .clip(CircleShape)
                .background(Color(preset.colorArgb).copy(alpha = preset.opacity.coerceIn(0.35f, 1f)))
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = preset.name,
                tint = if (isLightColor(preset.colorArgb)) Color(0xFF1A1C1E) else Color.White,
                modifier = Modifier.size(14.dp),
            )
        }
        Text(
            text = sizeLabel,
            fontSize = 10.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
fun PresetEditorDialog(
    preset: PenPreset,
    isCreating: Boolean,
    canDelete: Boolean,
    canMoveBackward: Boolean,
    canMoveForward: Boolean,
    onSave: (PenPreset) -> Unit,
    onDelete: (String) -> Unit,
    onMove: (String, Int) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember(preset.id) { mutableStateOf(preset.name) }
    var toolType by remember(preset.id) { mutableStateOf(preset.toolType) }
    var colorArgb by remember(preset.id) { mutableIntStateOf(preset.colorArgb) }
    var widthPx by remember(preset.id) { mutableFloatStateOf(preset.widthPx) }
    var opacity by remember(preset.id) { mutableFloatStateOf(preset.opacity) }
    var softness by remember(preset.id) { mutableFloatStateOf(preset.softness) }
    var adaptiveWidth by remember(preset.id) { mutableStateOf(preset.adaptiveWidth) }

    val quickPresetColors = listOf(
        0xFF1A1C1E.toInt(),
        0xFF37474F.toInt(),
        0xFF1565C0.toInt(),
        0xFFC62828.toInt(),
        0xFF2E7D32.toInt(),
        0xFF6A1B9A.toInt(),
        0xFFEF6C00.toInt(),
        0xFFFFEE58.toInt(),
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isCreating) "Add Pen Preset" else "Edit Pen Preset") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Preset Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(ToolType.PEN, ToolType.PENCIL, ToolType.HIGHLIGHTER).forEach { tool ->
                        FilterChip(
                            selected = toolType == tool,
                            onClick = {
                                toolType = tool
                                if (tool == ToolType.HIGHLIGHTER && widthPx < 12f) {
                                    widthPx = 22f
                                    opacity = 0.42f
                                }
                            },
                            label = {
                                Text(
                                    when (tool) {
                                        ToolType.PEN -> "Pen"
                                        ToolType.PENCIL -> "Pencil"
                                        ToolType.HIGHLIGHTER -> "Highlight"
                                        else -> ""
                                    },
                                )
                            },
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    quickPresetColors.forEach { c ->
                        val selected = (c and 0x00FFFFFF) == (colorArgb and 0x00FFFFFF)
                        Box(
                            modifier = Modifier
                                .size(26.dp)
                                .clip(CircleShape)
                                .background(Color(c))
                                .border(
                                    width = if (selected) 2.5.dp else 1.dp,
                                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                                    shape = CircleShape,
                                )
                                .clickable { colorArgb = c },
                        )
                    }
                }
                val widthRange = if (toolType == ToolType.HIGHLIGHTER) 8f..56f else 1f..28f
                LabeledSlider(
                    label = "Thickness",
                    valueText = "%.1f".format(widthPx),
                    value = widthPx.coerceIn(widthRange.start, widthRange.endInclusive),
                    range = widthRange,
                    onValueChange = { widthPx = it },
                )
                LabeledSlider(
                    label = "Opacity",
                    valueText = "${(opacity * 100).roundToInt()}%",
                    value = opacity.coerceIn(0.10f, 1.0f),
                    range = 0.10f..1.0f,
                    onValueChange = { opacity = it },
                )
                if (toolType == ToolType.PENCIL) {
                    LabeledSlider(
                        label = "Softness",
                        valueText = "${(softness * 100).roundToInt()}%",
                        value = softness.coerceIn(0f, 1f),
                        range = 0f..1f,
                        onValueChange = { softness = it },
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("Adaptive Width", style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = adaptiveWidth, onCheckedChange = { adaptiveWidth = it })
                }

                if (!isCreating) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedButton(
                            onClick = { onMove(preset.id, -1) },
                            enabled = canMoveBackward,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Filled.ArrowUpward, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Earlier")
                        }
                        OutlinedButton(
                            onClick = { onMove(preset.id, 1) },
                            enabled = canMoveForward,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Filled.ArrowDownward, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Later")
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(
                        preset.copy(
                            name = name.ifBlank { "Preset" },
                            toolType = toolType,
                            colorArgb = colorArgb,
                            widthPx = widthPx,
                            opacity = opacity,
                            softness = softness,
                            adaptiveWidth = adaptiveWidth,
                        ),
                    )
                },
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (!isCreating && canDelete) {
                    TextButton(onClick = { onDelete(preset.id) }) {
                        Icon(
                            Icons.Filled.Delete,
                            contentDescription = "Delete",
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("Delete", color = MaterialTheme.colorScheme.error)
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text("Cancel")
                }
            }
        },
    )
}

private fun isLightColor(argb: Int): Boolean {
    val r = (argb shr 16) and 0xFF
    val g = (argb shr 8) and 0xFF
    val b = argb and 0xFF
    return (0.299f * r + 0.587f * g + 0.114f * b) > 155f
}
