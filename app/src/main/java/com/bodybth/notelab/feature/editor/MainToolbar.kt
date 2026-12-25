package com.bodybth.notelab.feature.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.AutoFixNormal
import androidx.compose.material.icons.filled.BorderColor
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.Create
import androidx.compose.material.icons.filled.Dock
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.PanTool
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.bodybth.notelab.core.model.DockEdge
import com.bodybth.notelab.core.model.ToolType

/**
 * Always-visible, StarNote-inspired Main Toolbar supporting Top, Bottom, Left, and Right docking.
 * Uses explicit fixed bar thickness (`56.dp`), WindowInsets padding, and highest `zIndex` so it is
 * never clipped under system bars, never collapses, and is never painted over by `NoteCanvasView`.
 *
 * Order:
 * Back | Doc Title | Undo | Redo | Pen | Pencil | Highlighter | Eraser | Hand Mode |
 * Zoom Lock | Wrist Guard | Toggle Pen Dock | Settings
 */
@Composable
fun MainToolbar(
    title: String,
    toolState: ActiveToolState,
    canUndo: Boolean,
    canRedo: Boolean,
    wristGuardEnabled: Boolean,
    floatingDockVisible: Boolean,
    dockEdge: DockEdge,
    onBack: () -> Unit,
    onTitleClick: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onToolTap: (ToolType) -> Unit,
    onToggleZoomLock: () -> Unit,
    onToggleWristGuard: () -> Unit,
    onToggleFloatingDock: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isHorizontal = dockEdge == DockEdge.TOP || dockEdge == DockEdge.BOTTOM
    val insetsModifier = when (dockEdge) {
        DockEdge.TOP -> Modifier.statusBarsPadding().displayCutoutPadding()
        DockEdge.BOTTOM -> Modifier.navigationBarsPadding().displayCutoutPadding()
        DockEdge.LEFT, DockEdge.RIGHT -> Modifier
            .statusBarsPadding()
            .navigationBarsPadding()
            .displayCutoutPadding()
    }

    Surface(
        modifier = modifier
            .zIndex(10f)
            .then(
                if (isHorizontal) Modifier.fillMaxWidth() else Modifier.fillMaxHeight(),
            ),
        tonalElevation = 4.dp,
        shadowElevation = 6.dp,
        color = MaterialTheme.colorScheme.surface,
    ) {
        if (isHorizontal) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(insetsModifier),
            ) {
                if (dockEdge == DockEdge.BOTTOM) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp)
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    ToolbarIconButton(
                        icon = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        onClick = onBack,
                    )
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .widthIn(min = 60.dp, max = 160.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onTitleClick)
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                    )
                    ToolbarDividerVertical()
                    ToolbarIconButton(
                        icon = Icons.AutoMirrored.Filled.Undo,
                        contentDescription = "Undo",
                        enabled = canUndo,
                        onClick = onUndo,
                    )
                    ToolbarIconButton(
                        icon = Icons.AutoMirrored.Filled.Redo,
                        contentDescription = "Redo",
                        enabled = canRedo,
                        onClick = onRedo,
                    )
                    ToolbarDividerVertical()
                    ToolModeButtons(
                        toolState = toolState,
                        onToolTap = onToolTap,
                    )
                    ToolbarDividerVertical()
                    UtilityButtons(
                        zoomLocked = toolState.zoomLocked,
                        wristGuardEnabled = wristGuardEnabled,
                        floatingDockVisible = floatingDockVisible,
                        onToggleZoomLock = onToggleZoomLock,
                        onToggleWristGuard = onToggleWristGuard,
                        onToggleFloatingDock = onToggleFloatingDock,
                        onOpenSettings = onOpenSettings,
                    )
                }
                if (dockEdge == DockEdge.TOP) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxHeight()
                    .then(insetsModifier),
            ) {
                if (dockEdge == DockEdge.RIGHT) {
                    VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
                Column(
                    modifier = Modifier
                        .fillMaxHeight()
                        .width(56.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    ToolbarIconButton(
                        icon = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        onClick = onBack,
                    )
                    ToolbarDividerHorizontal()
                    ToolbarIconButton(
                        icon = Icons.AutoMirrored.Filled.Undo,
                        contentDescription = "Undo",
                        enabled = canUndo,
                        onClick = onUndo,
                    )
                    ToolbarIconButton(
                        icon = Icons.AutoMirrored.Filled.Redo,
                        contentDescription = "Redo",
                        enabled = canRedo,
                        onClick = onRedo,
                    )
                    ToolbarDividerHorizontal()
                    ToolModeButtons(
                        toolState = toolState,
                        onToolTap = onToolTap,
                    )
                    ToolbarDividerHorizontal()
                    UtilityButtons(
                        zoomLocked = toolState.zoomLocked,
                        wristGuardEnabled = wristGuardEnabled,
                        floatingDockVisible = floatingDockVisible,
                        onToggleZoomLock = onToggleZoomLock,
                        onToggleWristGuard = onToggleWristGuard,
                        onToggleFloatingDock = onToggleFloatingDock,
                        onOpenSettings = onOpenSettings,
                    )
                }
                if (dockEdge == DockEdge.LEFT) {
                    VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
        }
    }
}

@Composable
private fun ToolbarDividerVertical() {
    Box(
        modifier = Modifier
            .padding(horizontal = 3.dp)
            .width(1.dp)
            .height(24.dp)
            .background(MaterialTheme.colorScheme.outlineVariant),
    )
}

@Composable
private fun ToolbarDividerHorizontal() {
    Box(
        modifier = Modifier
            .padding(vertical = 3.dp)
            .width(24.dp)
            .height(1.dp)
            .background(MaterialTheme.colorScheme.outlineVariant),
    )
}

@Composable
private fun ToolModeButtons(
    toolState: ActiveToolState,
    onToolTap: (ToolType) -> Unit,
) {
    ToolbarIconButton(
        icon = Icons.Filled.Create,
        contentDescription = "Pen",
        selected = toolState.toolType == ToolType.PEN,
        accentDotColor = Color(toolState.penConfig.colorArgb),
        onClick = { onToolTap(ToolType.PEN) },
    )
    ToolbarIconButton(
        icon = Icons.Filled.Brush,
        contentDescription = "Pencil",
        selected = toolState.toolType == ToolType.PENCIL,
        accentDotColor = Color(toolState.pencilConfig.colorArgb),
        onClick = { onToolTap(ToolType.PENCIL) },
    )
    ToolbarIconButton(
        icon = Icons.Filled.BorderColor,
        contentDescription = "Highlighter",
        selected = toolState.toolType == ToolType.HIGHLIGHTER,
        accentDotColor = Color(toolState.highlighterConfig.colorArgb),
        onClick = { onToolTap(ToolType.HIGHLIGHTER) },
    )
    ToolbarIconButton(
        icon = Icons.Filled.AutoFixNormal,
        contentDescription = "Stroke Eraser",
        selected = toolState.toolType == ToolType.ERASER,
        onClick = { onToolTap(ToolType.ERASER) },
    )
    ToolbarIconButton(
        icon = Icons.Filled.PanTool,
        contentDescription = "Hand Mode",
        selected = toolState.toolType == ToolType.HAND,
        onClick = { onToolTap(ToolType.HAND) },
    )
}

@Composable
private fun UtilityButtons(
    zoomLocked: Boolean,
    wristGuardEnabled: Boolean,
    floatingDockVisible: Boolean,
    onToggleZoomLock: () -> Unit,
    onToggleWristGuard: () -> Unit,
    onToggleFloatingDock: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    ToolbarIconButton(
        icon = if (zoomLocked) Icons.Filled.Lock else Icons.Filled.LockOpen,
        contentDescription = "Zoom Lock",
        selected = zoomLocked,
        onClick = onToggleZoomLock,
    )
    ToolbarIconButton(
        icon = Icons.Filled.Shield,
        contentDescription = "Wrist Guard",
        selected = wristGuardEnabled,
        onClick = onToggleWristGuard,
    )
    ToolbarIconButton(
        icon = Icons.Filled.Dock,
        contentDescription = "Toggle Pen Dock",
        selected = floatingDockVisible,
        onClick = onToggleFloatingDock,
    )
    Spacer(modifier = Modifier.size(2.dp))
    ToolbarIconButton(
        icon = Icons.Filled.Settings,
        contentDescription = "Settings",
        onClick = onOpenSettings,
    )
}

@Composable
private fun ToolbarIconButton(
    icon: ImageVector,
    contentDescription: String,
    selected: Boolean = false,
    enabled: Boolean = true,
    accentDotColor: Color? = null,
    onClick: () -> Unit,
) {
    val bgColor = if (selected) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        Color.Transparent
    }
    val tint = when {
        !enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.30f)
        selected -> MaterialTheme.colorScheme.onPrimaryContainer
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(bgColor)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(20.dp),
        )
        if (accentDotColor != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(4.dp)
                    .size(9.dp)
                    .clip(CircleShape)
                    .background(accentDotColor)
                    .border(1.dp, MaterialTheme.colorScheme.surface, CircleShape),
            )
        }
    }
}
