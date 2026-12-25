package com.bodybth.notelab.feature.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.bodybth.notelab.core.model.BrushConfig
import com.bodybth.notelab.core.model.StrokeThickness
import com.bodybth.notelab.core.model.ToolType
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Compact floating popover opened when tapping the already-active tool on the Main Toolbar.
 * Uses the unified millimeter [StrokeThickness] scale across slider and quick size chips.
 */
@Composable
fun ToolOptionsPopover(
    toolState: ActiveToolState,
    recentColors: List<Int>,
    onUpdateBrush: ((BrushConfig) -> BrushConfig) -> Unit,
    onSelectQuickColor: (Int) -> Unit,
    onOpenColorPalette: () -> Unit,
    onUpdateEraserRadius: (Float) -> Unit,
    onClearPage: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tool = toolState.toolType
    val brush = toolState.activeBrush

    Surface(
        modifier = modifier.width(310.dp),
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
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = when (tool) {
                        ToolType.PEN -> "Pen Options"
                        ToolType.PENCIL -> "Pencil (Matte Soft)"
                        ToolType.HIGHLIGHTER -> "Highlighter Options"
                        ToolType.ERASER -> "Stroke Eraser"
                        ToolType.HAND -> "Hand Navigation"
                    },
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                )
                IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Filled.Close, contentDescription = "Close", modifier = Modifier.size(18.dp))
                }
            }

            if (tool == ToolType.ERASER) {
                LabeledSlider(
                    label = "Eraser Size",
                    valueText = "${toolState.eraserRadiusPx.roundToInt()} dp",
                    value = toolState.eraserRadiusPx,
                    range = 8f..56f,
                    onValueChange = onUpdateEraserRadius,
                )
                FilledTonalButton(
                    onClick = {
                        onClearPage()
                        onDismiss()
                    },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    ),
                ) {
                    Icon(Icons.Filled.DeleteSweep, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Clear Entire Canvas")
                }
            } else if (tool.isDrawingTool) {
                val widthRangeMm = StrokeThickness.rangeMmFor(tool)
                val currentMm = StrokeThickness.clampMm(tool, brush.widthMm)
                LabeledSlider(
                    label = "Thickness",
                    valueText = StrokeThickness.formatMmWithUnit(currentMm),
                    value = currentMm,
                    range = widthRangeMm,
                    onValueChange = { mm ->
                        onUpdateBrush { it.copy(widthPx = StrokeThickness.mmToPx(mm)) }
                    },
                )

                val quickSizesMm = StrokeThickness.quickSizesMmFor(tool)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    quickSizesMm.forEach { sizeMm ->
                        val isSelected = abs(currentMm - sizeMm) < 0.04f
                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    onUpdateBrush { it.copy(widthPx = StrokeThickness.mmToPx(sizeMm)) }
                                },
                            shape = RoundedCornerShape(8.dp),
                            color = if (isSelected) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant
                            },
                        ) {
                            Box(
                                modifier = Modifier.padding(vertical = 6.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = StrokeThickness.formatCompactMm(sizeMm),
                                    style = MaterialTheme.typography.labelMedium,
                                )
                            }
                        }
                    }
                }

                LabeledSlider(
                    label = "Opacity",
                    valueText = "${(brush.opacity * 100).roundToInt()}%",
                    value = brush.opacity.coerceIn(0.10f, 1.0f),
                    range = 0.10f..1.0f,
                    onValueChange = { o -> onUpdateBrush { it.copy(opacity = o) } },
                )

                if (tool == ToolType.PENCIL) {
                    LabeledSlider(
                        label = "Softness",
                        valueText = "${(brush.softness * 100).roundToInt()}%",
                        value = brush.softness.coerceIn(0f, 1f),
                        range = 0f..1f,
                        onValueChange = { s -> onUpdateBrush { it.copy(softness = s) } },
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Adaptive Stroke Width",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            text = "Balances thickness across zoom levels",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = brush.adaptiveWidth,
                        onCheckedChange = { checked -> onUpdateBrush { it.copy(adaptiveWidth = checked) } },
                    )
                }

                // Quick colors + Palette launcher
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val quickColors = recentColors.take(6).ifEmpty {
                        listOf(
                            0xFF1A1C1E.toInt(),
                            0xFF1565C0.toInt(),
                            0xFFC62828.toInt(),
                            0xFF2E7D32.toInt(),
                            0xFFFFEE58.toInt(),
                        )
                    }
                    quickColors.forEach { argb ->
                        val selected = (brush.colorArgb and 0x00FFFFFF) == (argb and 0x00FFFFFF)
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(Color(argb))
                                .border(
                                    width = if (selected) 2.5.dp else 1.dp,
                                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                                    shape = CircleShape,
                                )
                                .clickable {
                                    onSelectQuickColor(argb)
                                    onDismiss()
                                },
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    Surface(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(onClick = onOpenColorPalette),
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                Icons.Filled.Palette,
                                contentDescription = "More Colors",
                                modifier = Modifier.size(16.dp),
                            )
                            Text("Colors", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun LabeledSlider(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            Text(
                valueText,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.primary,
            )
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onValueChange,
            valueRange = range,
            modifier = Modifier.height(32.dp),
        )
    }
}
