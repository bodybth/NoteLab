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
import androidx.compose.material.icons.automirrored.filled.StickyNote2
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.AddBox
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.AutoFixNormal
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.BorderColor
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.Category
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Create
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Dock
import androidx.compose.material.icons.filled.Flare
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.HighlightAlt
import androidx.compose.material.icons.filled.IosShare
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Margin
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PanTool
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Tab
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VerticalSplit
import androidx.compose.material.icons.filled.ViewAgenda
import androidx.compose.material.icons.filled.ViewCarousel
import androidx.compose.material.icons.filled.ViewColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.bodybth.notelab.R
import com.bodybth.notelab.core.model.BrowsingMode
import com.bodybth.notelab.core.model.DockEdge
import com.bodybth.notelab.core.model.ToolType
import com.bodybth.notelab.core.model.ToolbarShortcut

/**
 * Always-visible, StarNote-inspired Main Toolbar supporting Top, Bottom, Left, and Right docking.
 * Exposes core writing, Phase 4 pro tools (Shapes, Lasso, Laser, Layers), and Phase 5 study tools
 * (Text, Insert Image / Slide Snip / Sticky Note, On-Demand PDF Search, Tabs & Split Screen).
 */
@Composable
fun MainToolbar(
    title: String,
    isMultiPageDocument: Boolean,
    isPdfDocument: Boolean,
    isCurrentPagePdfBacked: Boolean,
    currentPageNumber: Int,
    totalPageCount: Int,
    deletedPagesCount: Int,
    isCurrentPageBookmarked: Boolean,
    browsingMode: BrowsingMode,
    smartDarkMode: Boolean,
    toolState: ActiveToolState,
    canUndo: Boolean,
    canRedo: Boolean,
    wristGuardEnabled: Boolean,
    floatingDockVisible: Boolean,
    layersPanelOpen: Boolean,
    searchOpen: Boolean = false,
    openTabCount: Int = 1,
    splitScreenEnabled: Boolean = false,
    applyStatusBarPadding: Boolean = true,
    hasSystemClipboardText: Boolean,
    dockEdge: DockEdge,
    onBack: () -> Unit,
    onTitleClick: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onToolTap: (ToolType) -> Unit,
    onInsertImageFromGallery: () -> Unit = {},
    onInsertImageFromCamera: () -> Unit = {},
    onStartSlideCrop: () -> Unit = {},
    onInsertStickyNote: () -> Unit = {},
    onTogglePdfSearch: () -> Unit = {},
    onToggleTabBar: () -> Unit = {},
    onToggleSplitScreen: () -> Unit = {},
    onToggleLayersPanel: () -> Unit,
    onToggleZoomLock: () -> Unit,
    onToggleWristGuard: () -> Unit,
    onToggleFloatingDock: () -> Unit,
    onPasteSystemText: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenJumpToPage: () -> Unit,
    onOpenOverview: () -> Unit,
    onOpenPageMargins: () -> Unit,
    onOpenAddPage: () -> Unit,
    onOpenChangeTemplate: () -> Unit,
    onOpenChangeDefaultTemplate: () -> Unit,
    onOpenDeletedPages: () -> Unit,
    onToggleBookmark: () -> Unit,
    onSelectBrowsingMode: (BrowsingMode) -> Unit,
    onToggleSmartDarkMode: () -> Unit,
    onOpenExport: () -> Unit,
    visibleShortcuts: Set<ToolbarShortcut> = ToolbarShortcut.defaultVisible(),
    isDocumentLocked: Boolean = false,
    isTimerVisible: Boolean = false,
    isFullscreenFocus: Boolean = false,
    onToggleTimer: () -> Unit = {},
    onToggleFullscreenFocus: () -> Unit = {},
    onOpenCustomizeToolbar: () -> Unit = {},
    onToggleDocumentLock: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val isHorizontal = dockEdge == DockEdge.TOP || dockEdge == DockEdge.BOTTOM
    val insetsModifier = when (dockEdge) {
        DockEdge.TOP -> if (applyStatusBarPadding) {
            Modifier.statusBarsPadding().displayCutoutPadding()
        } else {
            Modifier.displayCutoutPadding()
        }
        DockEdge.BOTTOM -> Modifier.navigationBarsPadding().displayCutoutPadding()
        DockEdge.LEFT, DockEdge.RIGHT -> Modifier
            .then(if (applyStatusBarPadding) Modifier.statusBarsPadding() else Modifier)
            .navigationBarsPadding()
            .displayCutoutPadding()
    }

    var moreMenuExpanded by remember { mutableStateOf(false) }
    var insertMenuExpanded by remember { mutableStateOf(false) }

    val insertMenuAnchor: @Composable () -> Unit = {
        Box {
            ToolbarIconButton(
                icon = Icons.Filled.AddPhotoAlternate,
                contentDescription = "Insert Image, Slide Snip or Sticky Note",
                onClick = { insertMenuExpanded = true },
            )
            DropdownMenu(
                expanded = insertMenuExpanded,
                onDismissRequest = { insertMenuExpanded = false },
            ) {
                DropdownMenuItem(
                    text = { Text("Image from Gallery") },
                    leadingIcon = { Icon(Icons.Filled.PhotoLibrary, contentDescription = null) },
                    onClick = {
                        insertMenuExpanded = false
                        onInsertImageFromGallery()
                    },
                )
                DropdownMenuItem(
                    text = { Text("Take Photo (Camera)") },
                    leadingIcon = { Icon(Icons.Filled.PhotoCamera, contentDescription = null) },
                    onClick = {
                        insertMenuExpanded = false
                        onInsertImageFromCamera()
                    },
                )
                DropdownMenuItem(
                    text = { Text("Crop from Page (Slide Snip)") },
                    leadingIcon = { Icon(Icons.Filled.Crop, contentDescription = null) },
                    onClick = {
                        insertMenuExpanded = false
                        onStartSlideCrop()
                    },
                )
                HorizontalDivider()
                DropdownMenuItem(
                    text = { Text("Add Sticky Note") },
                    leadingIcon = { Icon(Icons.AutoMirrored.Filled.StickyNote2, contentDescription = null) },
                    onClick = {
                        insertMenuExpanded = false
                        onInsertStickyNote()
                    },
                )
            }
        }
    }

    val moreMenuAnchor: @Composable () -> Unit = {
        Box {
            ToolbarIconButton(
                icon = Icons.Filled.MoreVert,
                contentDescription = "Page & Export Options",
                onClick = { moreMenuExpanded = true },
            )
            DropdownMenu(
                expanded = moreMenuExpanded,
                onDismissRequest = { moreMenuExpanded = false },
            ) {
                if (isMultiPageDocument) {
                    DropdownMenuItem(
                        text = { Text("Document Overview (Grid)") },
                        leadingIcon = { Icon(Icons.Filled.GridView, contentDescription = null) },
                        onClick = {
                            moreMenuExpanded = false
                            onOpenOverview()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Jump to Page ($currentPageNumber / $totalPageCount)") },
                        leadingIcon = { Icon(Icons.Filled.ViewAgenda, contentDescription = null) },
                        onClick = {
                            moreMenuExpanded = false
                            onOpenJumpToPage()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(if (isCurrentPageBookmarked) "Remove Bookmark" else "Bookmark This Page") },
                        leadingIcon = {
                            Icon(
                                if (isCurrentPageBookmarked) Icons.Filled.Bookmark else Icons.Filled.BookmarkBorder,
                                contentDescription = null,
                            )
                        },
                        onClick = {
                            moreMenuExpanded = false
                            onToggleBookmark()
                        },
                    )
                    HorizontalDivider()
                    DropdownMenuItem(
                        text = { Text("Add Page") },
                        leadingIcon = { Icon(Icons.Filled.AddBox, contentDescription = null) },
                        onClick = {
                            moreMenuExpanded = false
                            onOpenAddPage()
                        },
                    )
                    if (!isCurrentPagePdfBacked) {
                        DropdownMenuItem(
                            text = { Text("Change Template (This Page)") },
                            leadingIcon = { Icon(Icons.Filled.GridView, contentDescription = null) },
                            onClick = {
                                moreMenuExpanded = false
                                onOpenChangeTemplate()
                            },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("Change New Page Template") },
                        leadingIcon = { Icon(Icons.Filled.AddBox, contentDescription = null) },
                        onClick = {
                            moreMenuExpanded = false
                            onOpenChangeDefaultTemplate()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Page Margins") },
                        leadingIcon = { Icon(Icons.Filled.Margin, contentDescription = null) },
                        onClick = {
                            moreMenuExpanded = false
                            onOpenPageMargins()
                        },
                    )
                    DropdownMenuItem(
                        text = {
                            Text(
                                if (deletedPagesCount > 0) "Deleted Pages ($deletedPagesCount)" else "Deleted Pages",
                            )
                        },
                        leadingIcon = { Icon(Icons.Filled.DeleteOutline, contentDescription = null) },
                        onClick = {
                            moreMenuExpanded = false
                            onOpenDeletedPages()
                        },
                    )
                    HorizontalDivider()
                    DropdownMenuItem(
                        text = {
                            Text(
                                "Vertical Scroll" +
                                    if (browsingMode == BrowsingMode.VERTICAL_CONTINUOUS) " ✓" else "",
                            )
                        },
                        leadingIcon = { Icon(Icons.Filled.ViewAgenda, contentDescription = null) },
                        onClick = {
                            moreMenuExpanded = false
                            onSelectBrowsingMode(BrowsingMode.VERTICAL_CONTINUOUS)
                        },
                    )
                    DropdownMenuItem(
                        text = {
                            Text(
                                "Horizontal Single-Page" +
                                    if (browsingMode == BrowsingMode.HORIZONTAL_SINGLE) " ✓" else "",
                            )
                        },
                        leadingIcon = { Icon(Icons.Filled.ViewCarousel, contentDescription = null) },
                        onClick = {
                            moreMenuExpanded = false
                            onSelectBrowsingMode(BrowsingMode.HORIZONTAL_SINGLE)
                        },
                    )
                    DropdownMenuItem(
                        text = {
                            Text(
                                "Two-Page Spread" +
                                    if (browsingMode == BrowsingMode.TWO_PAGE_SPREAD) " ✓" else "",
                            )
                        },
                        leadingIcon = { Icon(Icons.Filled.ViewColumn, contentDescription = null) },
                        onClick = {
                            moreMenuExpanded = false
                            onSelectBrowsingMode(BrowsingMode.TWO_PAGE_SPREAD)
                        },
                    )
                    if (isPdfDocument) {
                        HorizontalDivider()
                        DropdownMenuItem(
                            text = { Text("Smart Dark Mode (PDF)" + if (smartDarkMode) " ✓" else "") },
                            leadingIcon = { Icon(Icons.Filled.DarkMode, contentDescription = null) },
                            onClick = {
                                moreMenuExpanded = false
                                onToggleSmartDarkMode()
                            },
                        )
                    }
                    HorizontalDivider()
                }
                if (hasSystemClipboardText) {
                    DropdownMenuItem(
                        text = { Text("Paste Clipboard Text") },
                        leadingIcon = { Icon(Icons.Filled.ContentPaste, contentDescription = null) },
                        onClick = {
                            moreMenuExpanded = false
                            onPasteSystemText()
                        },
                    )
                }
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.menu_export_pdf)) },
                    leadingIcon = { Icon(Icons.Filled.IosShare, contentDescription = null) },
                    onClick = {
                        moreMenuExpanded = false
                        onOpenExport()
                    },
                )
                HorizontalDivider()
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.tool_timer)) },
                    leadingIcon = { Icon(Icons.Filled.Timer, contentDescription = null) },
                    onClick = {
                        moreMenuExpanded = false
                        onToggleTimer()
                    },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.tool_fullscreen)) },
                    leadingIcon = { Icon(Icons.Filled.Fullscreen, contentDescription = null) },
                    onClick = {
                        moreMenuExpanded = false
                        onToggleFullscreenFocus()
                    },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.tool_customize_toolbar)) },
                    leadingIcon = { Icon(Icons.Filled.Tune, contentDescription = null) },
                    onClick = {
                        moreMenuExpanded = false
                        onOpenCustomizeToolbar()
                    },
                )
                DropdownMenuItem(
                    text = {
                        Text(
                            if (isDocumentLocked) {
                                stringResource(R.string.action_unlock_doc)
                            } else {
                                stringResource(R.string.action_lock)
                            },
                        )
                    },
                    leadingIcon = {
                        Icon(
                            if (isDocumentLocked) Icons.Filled.LockOpen else Icons.Filled.Lock,
                            contentDescription = null,
                        )
                    },
                    onClick = {
                        moreMenuExpanded = false
                        onToggleDocumentLock()
                    },
                )
            }
        }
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
                            .widthIn(min = 54.dp, max = 140.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onTitleClick)
                            .padding(horizontal = 6.dp, vertical = 6.dp),
                    )
                    if (isMultiPageDocument) {
                        Surface(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .clickable(onClick = onOpenJumpToPage),
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            shape = RoundedCornerShape(10.dp),
                        ) {
                            Text(
                                text = "$currentPageNumber / $totalPageCount",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                            )
                        }
                    }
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
                        visibleShortcuts = visibleShortcuts,
                        onToolTap = onToolTap,
                    )
                    ToolbarDividerVertical()
                    UtilityButtons(
                        isPdfDocument = isPdfDocument,
                        searchOpen = searchOpen,
                        openTabCount = openTabCount,
                        splitScreenEnabled = splitScreenEnabled,
                        layersPanelOpen = layersPanelOpen,
                        zoomLocked = toolState.zoomLocked,
                        wristGuardEnabled = wristGuardEnabled,
                        floatingDockVisible = floatingDockVisible,
                        isTimerVisible = isTimerVisible,
                        isFullscreenFocus = isFullscreenFocus,
                        visibleShortcuts = visibleShortcuts,
                        insertMenuButton = insertMenuAnchor,
                        onTogglePdfSearch = onTogglePdfSearch,
                        onToggleTabBar = onToggleTabBar,
                        onToggleSplitScreen = onToggleSplitScreen,
                        onToggleLayersPanel = onToggleLayersPanel,
                        onToggleZoomLock = onToggleZoomLock,
                        onToggleWristGuard = onToggleWristGuard,
                        onToggleFloatingDock = onToggleFloatingDock,
                        onToggleTimer = onToggleTimer,
                        onToggleFullscreenFocus = onToggleFullscreenFocus,
                        onOpenSettings = onOpenSettings,
                        moreMenuButton = moreMenuAnchor,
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
                        contentDescription = stringResource(R.string.action_back),
                        onClick = onBack,
                    )
                    if (isMultiPageDocument) {
                        Surface(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(onClick = onOpenJumpToPage),
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            shape = RoundedCornerShape(8.dp),
                        ) {
                            Text(
                                text = "$currentPageNumber/$totalPageCount",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 3.dp),
                            )
                        }
                    }
                    ToolbarDividerHorizontal()
                    ToolbarIconButton(
                        icon = Icons.AutoMirrored.Filled.Undo,
                        contentDescription = stringResource(R.string.tool_undo),
                        enabled = canUndo,
                        onClick = onUndo,
                    )
                    ToolbarIconButton(
                        icon = Icons.AutoMirrored.Filled.Redo,
                        contentDescription = stringResource(R.string.tool_redo),
                        enabled = canRedo,
                        onClick = onRedo,
                    )
                    ToolbarDividerHorizontal()
                    ToolModeButtons(
                        toolState = toolState,
                        visibleShortcuts = visibleShortcuts,
                        onToolTap = onToolTap,
                    )
                    ToolbarDividerHorizontal()
                    UtilityButtons(
                        isPdfDocument = isPdfDocument,
                        searchOpen = searchOpen,
                        openTabCount = openTabCount,
                        splitScreenEnabled = splitScreenEnabled,
                        layersPanelOpen = layersPanelOpen,
                        zoomLocked = toolState.zoomLocked,
                        wristGuardEnabled = wristGuardEnabled,
                        floatingDockVisible = floatingDockVisible,
                        isTimerVisible = isTimerVisible,
                        isFullscreenFocus = isFullscreenFocus,
                        visibleShortcuts = visibleShortcuts,
                        insertMenuButton = insertMenuAnchor,
                        onTogglePdfSearch = onTogglePdfSearch,
                        onToggleTabBar = onToggleTabBar,
                        onToggleSplitScreen = onToggleSplitScreen,
                        onToggleLayersPanel = onToggleLayersPanel,
                        onToggleZoomLock = onToggleZoomLock,
                        onToggleWristGuard = onToggleWristGuard,
                        onToggleFloatingDock = onToggleFloatingDock,
                        onToggleTimer = onToggleTimer,
                        onToggleFullscreenFocus = onToggleFullscreenFocus,
                        onOpenSettings = onOpenSettings,
                        moreMenuButton = moreMenuAnchor,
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
    visibleShortcuts: Set<ToolbarShortcut>,
    onToolTap: (ToolType) -> Unit,
) {
    ToolbarIconButton(
        icon = Icons.Filled.Create,
        contentDescription = stringResource(R.string.tool_pen),
        selected = toolState.toolType == ToolType.PEN,
        accentDotColor = Color(toolState.penConfig.colorArgb),
        onClick = { onToolTap(ToolType.PEN) },
    )
    ToolbarIconButton(
        icon = Icons.Filled.Brush,
        contentDescription = stringResource(R.string.tool_pencil),
        selected = toolState.toolType == ToolType.PENCIL,
        accentDotColor = Color(toolState.pencilConfig.colorArgb),
        onClick = { onToolTap(ToolType.PENCIL) },
    )
    ToolbarIconButton(
        icon = Icons.Filled.BorderColor,
        contentDescription = stringResource(R.string.tool_highlighter),
        selected = toolState.toolType == ToolType.HIGHLIGHTER,
        accentDotColor = Color(toolState.highlighterConfig.colorArgb),
        onClick = { onToolTap(ToolType.HIGHLIGHTER) },
    )
    ToolbarIconButton(
        icon = Icons.Filled.AutoFixNormal,
        contentDescription = stringResource(R.string.tool_eraser),
        selected = toolState.toolType == ToolType.ERASER,
        onClick = { onToolTap(ToolType.ERASER) },
    )
    if (ToolbarShortcut.SHAPES in visibleShortcuts) {
        ToolbarIconButton(
            icon = Icons.Filled.Category,
            contentDescription = stringResource(R.string.tool_shapes),
            selected = toolState.toolType == ToolType.SHAPES,
            accentDotColor = Color(toolState.shapeColorArgb),
            onClick = { onToolTap(ToolType.SHAPES) },
        )
    }
    if (ToolbarShortcut.TEXT in visibleShortcuts) {
        ToolbarIconButton(
            icon = Icons.Filled.TextFields,
            contentDescription = stringResource(R.string.tool_text),
            selected = toolState.toolType == ToolType.TEXT,
            onClick = { onToolTap(ToolType.TEXT) },
        )
    }
    ToolbarIconButton(
        icon = Icons.Filled.HighlightAlt,
        contentDescription = stringResource(R.string.tool_lasso),
        selected = toolState.toolType == ToolType.LASSO,
        onClick = { onToolTap(ToolType.LASSO) },
    )
    if (ToolbarShortcut.PDF_SELECT in visibleShortcuts) {
        ToolbarIconButton(
            icon = Icons.Filled.SelectAll,
            contentDescription = stringResource(R.string.tool_pdf_select),
            selected = toolState.toolType == ToolType.PDF_SELECT,
            onClick = { onToolTap(ToolType.PDF_SELECT) },
        )
    }
    if (ToolbarShortcut.LASER in visibleShortcuts) {
        ToolbarIconButton(
            icon = Icons.Filled.Flare,
            contentDescription = stringResource(R.string.tool_laser),
            selected = toolState.toolType == ToolType.LASER,
            accentDotColor = Color(toolState.laserColorArgb),
            onClick = { onToolTap(ToolType.LASER) },
        )
    }
    ToolbarIconButton(
        icon = Icons.Filled.PanTool,
        contentDescription = stringResource(R.string.tool_hand),
        selected = toolState.toolType == ToolType.HAND,
        onClick = { onToolTap(ToolType.HAND) },
    )
}

@Composable
private fun UtilityButtons(
    isPdfDocument: Boolean,
    searchOpen: Boolean,
    openTabCount: Int,
    splitScreenEnabled: Boolean,
    layersPanelOpen: Boolean,
    zoomLocked: Boolean,
    wristGuardEnabled: Boolean,
    floatingDockVisible: Boolean,
    isTimerVisible: Boolean,
    isFullscreenFocus: Boolean,
    visibleShortcuts: Set<ToolbarShortcut>,
    insertMenuButton: @Composable () -> Unit,
    onTogglePdfSearch: () -> Unit,
    onToggleTabBar: () -> Unit,
    onToggleSplitScreen: () -> Unit,
    onToggleLayersPanel: () -> Unit,
    onToggleZoomLock: () -> Unit,
    onToggleWristGuard: () -> Unit,
    onToggleFloatingDock: () -> Unit,
    onToggleTimer: () -> Unit,
    onToggleFullscreenFocus: () -> Unit,
    onOpenSettings: () -> Unit,
    moreMenuButton: @Composable () -> Unit,
) {
    if (ToolbarShortcut.INSERT_IMAGE in visibleShortcuts) {
        insertMenuButton()
    }
    if (isPdfDocument) {
        ToolbarIconButton(
            icon = Icons.Filled.Search,
            contentDescription = stringResource(R.string.tool_pdf_search),
            selected = searchOpen,
            onClick = onTogglePdfSearch,
        )
    }
    ToolbarIconButton(
        icon = Icons.Filled.Tab,
        contentDescription = stringResource(R.string.tool_tabs),
        selected = openTabCount > 1,
        onClick = onToggleTabBar,
    )
    ToolbarIconButton(
        icon = Icons.Filled.VerticalSplit,
        contentDescription = stringResource(R.string.tool_split_screen),
        selected = splitScreenEnabled,
        onClick = onToggleSplitScreen,
    )
    ToolbarIconButton(
        icon = Icons.Filled.Layers,
        contentDescription = stringResource(R.string.tool_layers),
        selected = layersPanelOpen,
        onClick = onToggleLayersPanel,
    )
    if (ToolbarShortcut.ZOOM_LOCK in visibleShortcuts) {
        ToolbarIconButton(
            icon = if (zoomLocked) Icons.Filled.Lock else Icons.Filled.LockOpen,
            contentDescription = stringResource(R.string.tool_zoom_lock),
            selected = zoomLocked,
            onClick = onToggleZoomLock,
        )
    }
    if (ToolbarShortcut.WRIST_GUARD in visibleShortcuts) {
        ToolbarIconButton(
            icon = Icons.Filled.Shield,
            contentDescription = stringResource(R.string.tool_wrist_guard),
            selected = wristGuardEnabled,
            onClick = onToggleWristGuard,
        )
    }
    if (ToolbarShortcut.TIMER in visibleShortcuts) {
        ToolbarIconButton(
            icon = Icons.Filled.Timer,
            contentDescription = stringResource(R.string.tool_timer),
            selected = isTimerVisible,
            onClick = onToggleTimer,
        )
    }
    if (ToolbarShortcut.FULLSCREEN_FOCUS in visibleShortcuts) {
        ToolbarIconButton(
            icon = Icons.Filled.Fullscreen,
            contentDescription = stringResource(R.string.tool_fullscreen),
            selected = isFullscreenFocus,
            onClick = onToggleFullscreenFocus,
        )
    }
    ToolbarIconButton(
        icon = Icons.Filled.Dock,
        contentDescription = stringResource(R.string.tool_pen_dock),
        selected = floatingDockVisible,
        onClick = onToggleFloatingDock,
    )
    moreMenuButton()
    Spacer(modifier = Modifier.size(2.dp))
    ToolbarIconButton(
        icon = Icons.Filled.Settings,
        contentDescription = stringResource(R.string.menu_settings),
        onClick = onOpenSettings,
    )
}

@Composable
fun CustomizeToolbarDialog(
    visibleShortcuts: Set<ToolbarShortcut>,
    onToggleShortcut: (ToolbarShortcut) -> Unit,
    onResetDefaults: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.tool_customize_toolbar)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                ToolbarShortcut.entries.forEach { shortcut ->
                    val labelRes = when (shortcut) {
                        ToolbarShortcut.SHAPES -> R.string.tool_shapes
                        ToolbarShortcut.TEXT -> R.string.tool_text
                        ToolbarShortcut.PDF_SELECT -> R.string.tool_pdf_select
                        ToolbarShortcut.LASER -> R.string.tool_laser
                        ToolbarShortcut.INSERT_IMAGE -> R.string.tool_insert_image
                        ToolbarShortcut.ZOOM_LOCK -> R.string.tool_zoom_lock
                        ToolbarShortcut.WRIST_GUARD -> R.string.tool_wrist_guard
                        ToolbarShortcut.TIMER -> R.string.tool_timer
                        ToolbarShortcut.FULLSCREEN_FOCUS -> R.string.tool_fullscreen
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onToggleShortcut(shortcut) }
                            .padding(horizontal = 4.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = shortcut in visibleShortcuts,
                            onCheckedChange = { onToggleShortcut(shortcut) },
                        )
                        Text(
                            text = stringResource(labelRes),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_done)) }
        },
        dismissButton = {
            TextButton(onClick = onResetDefaults) { Text(stringResource(R.string.action_reset)) }
        },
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
