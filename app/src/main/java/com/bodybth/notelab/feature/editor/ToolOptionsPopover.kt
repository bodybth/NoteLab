package com.bodybth.notelab.feature.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.automirrored.filled.StickyNote2
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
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
import com.bodybth.notelab.core.model.EraserMode
import com.bodybth.notelab.core.model.LaserMode
import com.bodybth.notelab.core.model.ShapeType
import com.bodybth.notelab.core.model.StrokeThickness
import com.bodybth.notelab.core.model.ToolType
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Compact floating popover opened when tapping the already-active tool on the Main Toolbar.
 * Supports Pen, Pencil, Highlighter (with Auto Shape Snap), Stroke/Partial Eraser,
 * Shapes, Lasso (with Paste), Text Box / Sticky Notes, and Laser Pointer.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ToolOptionsPopover(
    toolState: ActiveToolState,
    recentColors: List<Int>,
    autoShapeSnapEnabled: Boolean,
    clipboardHasContent: Boolean,
    clipboardItemCount: Int,
    hasSystemClipboardText: Boolean,
    onUpdateBrush: ((BrushConfig) -> BrushConfig) -> Unit,
    onSelectQuickColor: (Int) -> Unit,
    onOpenColorPalette: () -> Unit,
    onToggleAutoShapeSnap: (Boolean) -> Unit,
    onUpdateEraserRadius: (Float) -> Unit,
    onSelectEraserMode: (EraserMode) -> Unit,
    onToggleEraserHighlighterOnly: (Boolean) -> Unit,
    onSelectShapeType: (ShapeType) -> Unit,
    onUpdateShapeWidth: (Float) -> Unit,
    onUpdateShapeOpacity: (Float) -> Unit,
    onToggleShapeFill: (Boolean) -> Unit,
    onSelectLaserMode: (LaserMode) -> Unit,
    onSelectLaserColor: (Int) -> Unit,
    onLassoPaste: () -> Unit,
    onPasteSystemText: () -> Unit,
    onAddStickyNote: () -> Unit = {},
    onSetPdfSelectSubMode: (PdfSelectSubMode) -> Unit = {},
    onClearPage: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tool = toolState.toolType
    val brush = toolState.activeBrush

    Surface(
        modifier = modifier.width(320.dp),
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
                        ToolType.ERASER -> "Eraser Options"
                        ToolType.SHAPES -> "Vector Shapes"
                        ToolType.LASSO -> "Lasso Selection"
                        ToolType.LASER -> "Laser Pointer"
                        ToolType.TEXT -> "Text Box & Sticky Notes"
                        ToolType.PDF_SELECT -> "PDF Select"
                        ToolType.HAND -> "Hand Navigation"
                    },
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                )
                IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Filled.Close, contentDescription = "Close", modifier = Modifier.size(18.dp))
                }
            }

            when (tool) {
                ToolType.ERASER -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(
                            selected = toolState.eraserMode == EraserMode.STROKE,
                            onClick = { onSelectEraserMode(EraserMode.STROKE) },
                            label = { Text(androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.tool_eraser_stroke)) },
                            modifier = Modifier.weight(1f),
                        )
                        FilterChip(
                            selected = toolState.eraserMode == EraserMode.PARTIAL,
                            onClick = { onSelectEraserMode(EraserMode.PARTIAL) },
                            label = { Text(androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.tool_eraser_partial)) },
                            modifier = Modifier.weight(1f),
                        )
                    }

                    // Eraser size mapped to 3mm..30mm (1mm ~= 2 dp radius)
                    val currentMm = (toolState.eraserRadiusPx * 0.5f).coerceIn(3f, 30f)
                    LabeledSlider(
                        label = "Eraser Size",
                        valueText = "${currentMm.roundToInt()} mm",
                        value = currentMm,
                        range = 3f..30f,
                        onValueChange = { mm -> onUpdateEraserRadius(mm * 2f) },
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.tool_opt_highlighter_only),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                "Erase highlighter marks while keeping pen & pencil ink",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = toolState.eraserHighlighterOnly,
                            onCheckedChange = onToggleEraserHighlighterOnly,
                        )
                    }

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
                        Text(androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.tool_opt_clear_page))
                    }
                }

                ToolType.SHAPES -> {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        ShapeType.entries.forEach { st ->
                            FilterChip(
                                selected = toolState.shapeType == st,
                                onClick = { onSelectShapeType(st) },
                                label = { Text(st.displayName, style = MaterialTheme.typography.labelSmall) },
                            )
                        }
                    }

                    val currentMm = StrokeThickness.clampMm(ToolType.PEN, StrokeThickness.pxToMm(toolState.shapeWidthPx))
                    LabeledSlider(
                        label = "Stroke Thickness",
                        valueText = StrokeThickness.formatMmWithUnit(currentMm),
                        value = currentMm,
                        range = StrokeThickness.rangeMmFor(ToolType.PEN),
                        onValueChange = { mm -> onUpdateShapeWidth(StrokeThickness.mmToPx(mm)) },
                    )

                    LabeledSlider(
                        label = "Opacity",
                        valueText = "${(toolState.shapeOpacity * 100).roundToInt()}%",
                        value = toolState.shapeOpacity.coerceIn(0.10f, 1.0f),
                        range = 0.10f..1.0f,
                        onValueChange = onUpdateShapeOpacity,
                    )

                    if (toolState.shapeType.supportsFill) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.tool_opt_translucent_fill),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Switch(
                                checked = toolState.shapeFillEnabled,
                                onCheckedChange = onToggleShapeFill,
                            )
                        }
                    }

                    QuickColorsRow(
                        activeColorArgb = toolState.shapeColorArgb,
                        recentColors = recentColors,
                        onSelectQuickColor = { argb ->
                            onSelectQuickColor(argb)
                            onDismiss()
                        },
                        onOpenColorPalette = onOpenColorPalette,
                    )
                }

                ToolType.LASSO -> {
                    Text(
                        text = "Draw a loop around elements—or tap any grouped object, shape, or text—to move, scale, rotate, group, recolor, or copy.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (clipboardHasContent) {
                        FilledTonalButton(
                            onClick = {
                                onLassoPaste()
                                onDismiss()
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Filled.ContentPaste, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                androidx.compose.ui.res.stringResource(
                                    com.bodybth.notelab.R.string.tool_opt_paste_items,
                                    clipboardItemCount,
                                ),
                            )
                        }
                    }
                    if (hasSystemClipboardText) {
                        FilledTonalButton(
                            onClick = {
                                onPasteSystemText()
                                onDismiss()
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Filled.ContentPaste, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.tool_opt_paste_clipboard_text))
                        }
                    }
                }

                ToolType.LASER -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(
                            selected = toolState.laserMode == LaserMode.TRAIL,
                            onClick = { onSelectLaserMode(LaserMode.TRAIL) },
                            label = { Text(androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.tool_opt_laser_trail)) },
                            modifier = Modifier.weight(1f),
                        )
                        FilterChip(
                            selected = toolState.laserMode == LaserMode.DOT,
                            onClick = { onSelectLaserMode(LaserMode.DOT) },
                            label = { Text(androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.tool_opt_laser_dot)) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Text(
                        androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.tool_opt_laser_color),
                        style = MaterialTheme.typography.labelMedium,
                    )
                    val laserColors = listOf(
                        0xFFE53935.toInt(), // Red
                        0xFF43A047.toInt(), // Green
                        0xFF1E88E5.toInt(), // Blue
                        0xFF00ACC1.toInt(), // Cyan
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        laserColors.forEach { argb ->
                            val selected = (toolState.laserColorArgb and 0x00FFFFFF) == (argb and 0x00FFFFFF)
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(CircleShape)
                                    .background(Color(argb))
                                    .border(
                                        width = if (selected) 3.dp else 1.dp,
                                        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                                        shape = CircleShape,
                                    )
                                    .clickable {
                                        onSelectLaserColor(argb)
                                        onDismiss()
                                    },
                            )
                        }
                    }
                }

                ToolType.PEN, ToolType.PENCIL, ToolType.HIGHLIGHTER -> {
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
                            Text("Adaptive Stroke Width", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "Balances thickness across zoom levels",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = brush.adaptiveWidth,
                            onCheckedChange = { checked -> onUpdateBrush { it.copy(adaptiveWidth = checked) } },
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Auto Shape Snap", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "Hold stylus at end of stroke to snap into a crisp shape",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = autoShapeSnapEnabled,
                            onCheckedChange = onToggleAutoShapeSnap,
                        )
                    }

                    QuickColorsRow(
                        activeColorArgb = brush.colorArgb,
                        recentColors = recentColors,
                        onSelectQuickColor = { argb ->
                            onSelectQuickColor(argb)
                            onDismiss()
                        },
                        onOpenColorPalette = onOpenColorPalette,
                    )
                }

                ToolType.TEXT -> {
                    Text(
                        text = "Tap anywhere on the page to place a formatted Text Box (English & Arabic supported), or tap an existing text box to edit it.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FilledTonalButton(
                        onClick = {
                            onAddStickyNote()
                            onDismiss()
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.AutoMirrored.Filled.StickyNote2, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Add Collapsible Sticky Note")
                    }
                    if (hasSystemClipboardText) {
                        FilledTonalButton(
                            onClick = {
                                onPasteSystemText()
                                onDismiss()
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Filled.ContentPaste, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Paste Text from Clipboard")
                        }
                    }
                }

                ToolType.PDF_SELECT -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(
                            selected = toolState.pdfSelectSubMode == PdfSelectSubMode.SELECT_TEXT,
                            onClick = {
                                onSetPdfSelectSubMode(PdfSelectSubMode.SELECT_TEXT)
                                onDismiss()
                            },
                            label = { Text("Select Text") },
                            modifier = Modifier.weight(1f),
                        )
                        FilterChip(
                            selected = toolState.pdfSelectSubMode == PdfSelectSubMode.SELECT_REGION,
                            onClick = {
                                onSetPdfSelectSubMode(PdfSelectSubMode.SELECT_REGION)
                                onDismiss()
                            },
                            label = { Text("Select Region") },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Text(
                        text = if (toolState.pdfSelectSubMode == PdfSelectSubMode.SELECT_TEXT) {
                            "Drag across PDF text to Copy, Highlight, Underline, or convert to a Text Box."
                        } else {
                            "Drag a rectangular frame over any PDF diagram or equation to Copy, Insert, or Share a snip."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                ToolType.HAND -> Unit
            }
        }
    }
}

@Composable
private fun QuickColorsRow(
    activeColorArgb: Int,
    recentColors: List<Int>,
    onSelectQuickColor: (Int) -> Unit,
    onOpenColorPalette: () -> Unit,
) {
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
            val selected = (activeColorArgb and 0x00FFFFFF) == (argb and 0x00FFFFFF)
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
                    .clickable { onSelectQuickColor(argb) },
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
