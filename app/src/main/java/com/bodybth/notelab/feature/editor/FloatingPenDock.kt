package com.bodybth.notelab.feature.editor

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.BorderColor
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.Create
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DragIndicator
import androidx.compose.material.icons.filled.Palette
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.zIndex
import com.bodybth.notelab.core.model.DockOrientation
import com.bodybth.notelab.core.model.PenPreset
import com.bodybth.notelab.core.model.StrokeThickness
import com.bodybth.notelab.core.model.ToolType
import kotlinx.coroutines.launch
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure helper computing automatic Horizontal / Vertical dock orientation based on proximity
 * to the 4 safe edges with hysteresis so the dock never jitters near screen corners.
 */
internal fun computeAutoDockOrientation(
    centerX: Float,
    centerY: Float,
    safeMinX: Float,
    safeMaxX: Float,
    safeMinY: Float,
    safeMaxY: Float,
    currentOrientation: DockOrientation,
    hysteresisPx: Float,
): DockOrientation {
    val distTop = (centerY - safeMinY).coerceAtLeast(0f)
    val distBottom = (safeMaxY - centerY).coerceAtLeast(0f)
    val distLeft = (centerX - safeMinX).coerceAtLeast(0f)
    val distRight = (safeMaxX - centerX).coerceAtLeast(0f)

    val verticalEdgeMin = min(distTop, distBottom) // closest to Top/Bottom -> HORIZONTAL
    val horizontalEdgeMin = min(distLeft, distRight) // closest to Left/Right -> VERTICAL

    return when (currentOrientation) {
        DockOrientation.HORIZONTAL -> {
            if (horizontalEdgeMin + hysteresisPx < verticalEdgeMin) {
                DockOrientation.VERTICAL
            } else {
                DockOrientation.HORIZONTAL
            }
        }
        DockOrientation.VERTICAL -> {
            if (verticalEdgeMin + hysteresisPx < horizontalEdgeMin) {
                DockOrientation.HORIZONTAL
            } else {
                DockOrientation.VERTICAL
            }
        }
    }
}

/**
 * Independent, draggable Floating Pen Dock showing saved custom pen presets.
 *
 * Phase 1.2 Improvements:
 * - Smooth 1:1 continuous dragging at 60 FPS using root-space pointer coordinates (`localToRoot`)
 *   and GPU-only `graphicsLayer` translation — completely immune to offset feedback loops or jumping.
 * - Automatic Horizontal / Vertical orientation based on nearest safe screen edge with hysteresis,
 *   immediate re-clamping after orientation flip, and persisted normalized `(0..1)` position.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FloatingPenDock(
    presets: List<PenPreset>,
    activePresetId: String?,
    persistedOrientation: DockOrientation,
    initialNormX: Float,
    initialNormY: Float,
    containerWidthPx: Float,
    containerHeightPx: Float,
    safeInsetTopPx: Float,
    safeInsetBottomPx: Float,
    safeInsetLeftPx: Float,
    safeInsetRightPx: Float,
    onSelectPreset: (PenPreset) -> Unit,
    onEditPreset: (PenPreset) -> Unit,
    onAddPreset: () -> Unit,
    onDockStateCommitted: (normX: Float, normY: Float, orientation: DockOrientation) -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val marginPx = with(density) { 10.dp.toPx() }
    val hysteresisPx = with(density) { 36.dp.toPx() }
    val scope = rememberCoroutineScope()

    var dockSize by remember { mutableStateOf(IntSize.Zero) }
    var currentOrientation by remember { mutableStateOf(persistedOrientation) }
    var isDragging by remember { mutableStateOf(false) }
    var initializedFromStore by remember { mutableStateOf(false) }

    val animX = remember { Animatable(marginPx) }
    val animY = remember { Animatable(marginPx) }

    val safeMinX = safeInsetLeftPx + marginPx
    val safeMinY = safeInsetTopPx + marginPx
    val safeMaxRight = (containerWidthPx - safeInsetRightPx - marginPx).coerceAtLeast(safeMinX + 48f)
    val safeMaxBottom = (containerHeightPx - safeInsetBottomPx - marginPx).coerceAtLeast(safeMinY + 48f)

    val maxTopLeftX = (safeMaxRight - dockSize.width.toFloat()).coerceAtLeast(safeMinX)
    val maxTopLeftY = (safeMaxBottom - dockSize.height.toFloat()).coerceAtLeast(safeMinY)

    // Keep latest bounds & callbacks readable inside stable pointerInput(Unit)
    val latestBounds by rememberUpdatedState(
        Triple(
            Pair(safeMinX, maxTopLeftX),
            Pair(safeMinY, maxTopLeftY),
            Pair(safeMaxRight, safeMaxBottom),
        ),
    )
    val latestSize by rememberUpdatedState(dockSize)
    val latestCommit by rememberUpdatedState(onDockStateCommitted)

    // Sync initial persisted position once container & dock dimensions are known
    LaunchedEffect(containerWidthPx, containerHeightPx, dockSize, initialNormX, initialNormY, persistedOrientation) {
        if (containerWidthPx <= 0f || containerHeightPx <= 0f || dockSize == IntSize.Zero) return@LaunchedEffect
        if (!isDragging) {
            if (!initializedFromStore) {
                currentOrientation = persistedOrientation
                val targetX = safeMinX + initialNormX.coerceIn(0f, 1f) * (maxTopLeftX - safeMinX)
                val targetY = safeMinY + initialNormY.coerceIn(0f, 1f) * (maxTopLeftY - safeMinY)
                animX.snapTo(targetX.coerceIn(safeMinX, maxTopLeftX))
                animY.snapTo(targetY.coerceIn(safeMinY, maxTopLeftY))
                initializedFromStore = true
            } else {
                // Re-clamp cleanly whenever orientation flips or tablet rotates
                val clampedX = animX.value.coerceIn(safeMinX, maxTopLeftX)
                val clampedY = animY.value.coerceIn(safeMinY, maxTopLeftY)
                if (clampedX != animX.value) animX.snapTo(clampedX)
                if (clampedY != animY.value) animY.snapTo(clampedY)
            }
        }
    }

    var dockCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }

    Surface(
        modifier = modifier
            .zIndex(5f)
            .graphicsLayer {
                translationX = animX.value
                translationY = animY.value
            }
            .onGloballyPositioned { coords -> dockCoords = coords }
            .onSizeChanged { newSize ->
                val oldSize = dockSize
                dockSize = newSize
                // Preserve dock center when orientation flips so it pivots smoothly in place
                if (oldSize != IntSize.Zero && oldSize != newSize && initializedFromStore) {
                    val centerX = animX.value + oldSize.width * 0.5f
                    val centerY = animY.value + oldSize.height * 0.5f
                    val newMaxX = (safeMaxRight - newSize.width).coerceAtLeast(safeMinX)
                    val newMaxY = (safeMaxBottom - newSize.height).coerceAtLeast(safeMinY)
                    val targetX = (centerX - newSize.width * 0.5f).coerceIn(safeMinX, newMaxX)
                    val targetY = (centerY - newSize.height * 0.5f).coerceIn(safeMinY, newMaxY)
                    scope.launch {
                        animX.snapTo(targetX)
                        animY.snapTo(targetY)
                    }
                }
            },
        shape = RoundedCornerShape(24.dp),
        tonalElevation = 6.dp,
        shadowElevation = 8.dp,
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
    ) {
        val dragModifier = Modifier.pointerInput(Unit) {
            var grabOffsetX = 0f
            var grabOffsetY = 0f
            detectDragGestures(
                onDragStart = { localStart ->
                    val coords = dockCoords ?: return@detectDragGestures
                    val rootStart = coords.localToRoot(localStart)
                    isDragging = true
                    grabOffsetX = rootStart.x - animX.value
                    grabOffsetY = rootStart.y - animY.value
                },
                onDragCancel = {
                    isDragging = false
                },
                onDragEnd = {
                    isDragging = false
                    val (xRange, yRange, maxEdges) = latestBounds
                    val sz = latestSize
                    val finalX = animX.value.coerceIn(xRange.first, xRange.second)
                    val finalY = animY.value.coerceIn(yRange.first, yRange.second)
                    val centerX = finalX + sz.width * 0.5f
                    val centerY = finalY + sz.height * 0.5f
                    val nextOrientation = computeAutoDockOrientation(
                        centerX = centerX,
                        centerY = centerY,
                        safeMinX = xRange.first,
                        safeMaxX = maxEdges.first,
                        safeMinY = yRange.first,
                        safeMaxY = maxEdges.second,
                        currentOrientation = currentOrientation,
                        hysteresisPx = hysteresisPx * 0.5f,
                    )
                    currentOrientation = nextOrientation
                    scope.launch {
                        launch {
                            animX.animateTo(
                                finalX,
                                animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                            )
                        }
                        launch {
                            animY.animateTo(
                                finalY,
                                animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                            )
                        }
                    }
                    val spanX = (xRange.second - xRange.first).coerceAtLeast(1f)
                    val spanY = (yRange.second - yRange.first).coerceAtLeast(1f)
                    val normX = ((finalX - xRange.first) / spanX).coerceIn(0f, 1f)
                    val normY = ((finalY - yRange.first) / spanY).coerceIn(0f, 1f)
                    latestCommit(normX, normY, nextOrientation)
                },
            ) { change, _ ->
                change.consume()
                val coords = dockCoords ?: return@detectDragGestures
                val rootPos = coords.localToRoot(change.position)
                val (xRange, yRange, maxEdges) = latestBounds
                val sz = latestSize
                val nextX = (rootPos.x - grabOffsetX).coerceIn(xRange.first, xRange.second)
                val nextY = (rootPos.y - grabOffsetY).coerceIn(yRange.first, yRange.second)
                scope.launch {
                    animX.snapTo(nextX)
                    animY.snapTo(nextY)
                }
                val centerX = nextX + sz.width * 0.5f
                val centerY = nextY + sz.height * 0.5f
                val autoOrient = computeAutoDockOrientation(
                    centerX = centerX,
                    centerY = centerY,
                    safeMinX = xRange.first,
                    safeMaxX = maxEdges.first,
                    safeMinY = yRange.first,
                    safeMaxY = maxEdges.second,
                    currentOrientation = currentOrientation,
                    hysteresisPx = hysteresisPx,
                )
                if (autoOrient != currentOrientation) {
                    currentOrientation = autoOrient
                    // Re-anchor grab offset after flip so finger stays centered on drag handle
                    grabOffsetX = rootPos.x - animX.value
                    grabOffsetY = rootPos.y - animY.value
                }
            }
        }

        if (currentOrientation == DockOrientation.HORIZONTAL) {
            Row(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    modifier = dragModifier
                        .size(28.dp)
                        .clip(CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Filled.DragIndicator,
                        contentDescription = "Drag Pen Dock",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
                presets.forEach { preset ->
                    val isSelected = preset.id == activePresetId
                    PresetCapsuleItem(
                        preset = preset,
                        selected = isSelected,
                        onClick = {
                            if (isSelected) onEditPreset(preset) else onSelectPreset(preset)
                        },
                        onLongClick = { onEditPreset(preset) },
                    )
                }
                IconButton(onClick = onAddPreset, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Filled.Add, contentDescription = "Add Preset", modifier = Modifier.size(18.dp))
                }
            }
        } else {
            Column(
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    modifier = dragModifier
                        .size(28.dp)
                        .clip(CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Filled.DragIndicator,
                        contentDescription = "Drag Pen Dock",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
                presets.forEach { preset ->
                    val isSelected = preset.id == activePresetId
                    PresetCapsuleItem(
                        preset = preset,
                        selected = isSelected,
                        onClick = {
                            if (isSelected) onEditPreset(preset) else onSelectPreset(preset)
                        },
                        onLongClick = { onEditPreset(preset) },
                    )
                }
                IconButton(onClick = onAddPreset, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Filled.Add, contentDescription = "Add Preset", modifier = Modifier.size(18.dp))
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
    val sizeLabel = StrokeThickness.formatCompactMm(preset.widthMm)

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
    recentColors: List<Int>,
    favoriteColors: List<Int>,
    onToggleFavoriteColor: (Int) -> Unit,
    onRecordRecentColor: (Int) -> Unit,
    onSave: (PenPreset) -> Unit,
    onDelete: (String) -> Unit,
    onMove: (String, Int) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember(preset.id) { mutableStateOf(preset.name) }
    var toolType by remember(preset.id) { mutableStateOf(preset.toolType) }
    var colorArgb by remember(preset.id) { mutableIntStateOf(preset.colorArgb) }
    var widthMm by remember(preset.id) {
        mutableFloatStateOf(StrokeThickness.clampMm(preset.toolType, preset.widthMm))
    }
    var opacity by remember(preset.id) { mutableFloatStateOf(preset.opacity) }
    var softness by remember(preset.id) {
        mutableFloatStateOf(
            if (preset.toolType == ToolType.PENCIL && preset.softness <= 0.01f) 0.65f else preset.softness,
        )
    }
    var adaptiveWidth by remember(preset.id) { mutableStateOf(preset.adaptiveWidth) }
    var showFullColorPalette by remember { mutableStateOf(false) }

    val quickPresetColors = listOf(
        0xFF1A1C1E.toInt(),
        0xFF37474F.toInt(),
        0xFF1565C0.toInt(),
        0xFFC62828.toInt(),
        0xFF2E7D32.toInt(),
        0xFF6A1B9A.toInt(),
        0xFFFFEE58.toInt(),
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isCreating) "Add Pen Preset" else "Edit Pen Preset") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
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
                                widthMm = StrokeThickness.clampMm(tool, widthMm)
                                when (tool) {
                                    ToolType.HIGHLIGHTER -> {
                                        if (widthMm < 1.5f) widthMm = 2.2f
                                        if (opacity > 0.7f) opacity = 0.42f
                                    }
                                    ToolType.PENCIL -> {
                                        if (softness <= 0.01f) softness = 0.65f
                                        if (widthMm > 2.5f) widthMm = 0.6f
                                    }
                                    ToolType.PEN -> {
                                        if (widthMm > 2.5f) widthMm = 0.35f
                                    }
                                    else -> Unit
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

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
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
                                    .clickable {
                                        colorArgb = c
                                        onRecordRecentColor(c)
                                    },
                            )
                        }
                    }

                    OutlinedButton(
                        onClick = { showFullColorPalette = true },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(18.dp)
                                .clip(CircleShape)
                                .background(Color(colorArgb).copy(alpha = opacity.coerceIn(0.2f, 1f)))
                                .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape),
                        )
                        Spacer(Modifier.width(8.dp))
                        Icon(Icons.Filled.Palette, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("More Colors / Palette")
                    }
                }

                val widthRangeMm = StrokeThickness.rangeMmFor(toolType)
                val clampedWidthMm = StrokeThickness.clampMm(toolType, widthMm)
                LabeledSlider(
                    label = "Thickness",
                    valueText = StrokeThickness.formatMmWithUnit(clampedWidthMm),
                    value = clampedWidthMm,
                    range = widthRangeMm,
                    onValueChange = { widthMm = it },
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
                    val finalMm = StrokeThickness.clampMm(toolType, widthMm)
                    onSave(
                        preset.copy(
                            name = name.ifBlank {
                                "${toolType.name.lowercase().replaceFirstChar(Char::uppercase)} ${StrokeThickness.formatMmWithUnit(finalMm)}"
                            },
                            toolType = toolType,
                            colorArgb = colorArgb,
                            widthPx = StrokeThickness.mmToPx(finalMm),
                            opacity = opacity,
                            softness = if (toolType == ToolType.PENCIL) softness else 0f,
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

    if (showFullColorPalette) {
        Dialog(onDismissRequest = { showFullColorPalette = false }) {
            ColorPalettePopover(
                currentColorArgb = colorArgb,
                currentOpacity = opacity,
                recentColors = recentColors,
                favoriteColors = favoriteColors,
                onSelectColor = { picked ->
                    val opaque = picked or (0xFF shl 24)
                    colorArgb = opaque
                    onRecordRecentColor(opaque)
                },
                onOpacityChange = { op -> opacity = op },
                onToggleFavorite = onToggleFavoriteColor,
                onDismiss = { showFullColorPalette = false },
            )
        }
    }
}

private fun isLightColor(argb: Int): Boolean {
    val r = (argb shr 16) and 0xFF
    val g = (argb shr 8) and 0xFF
    val b = argb and 0xFF
    return (0.299f * r + 0.587f * g + 0.114f * b) > 155f
}
