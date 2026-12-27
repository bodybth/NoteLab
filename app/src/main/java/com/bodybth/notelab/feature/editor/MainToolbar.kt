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
import androidx.compose.material.icons.filled.VerticalSplit
import androidx.compose.material.icons.filled.ViewAgenda
import androidx.compose.material.icons.filled.ViewCarousel
import androidx.compose.material.icons.filled.ViewColumn
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.bodybth.notelab.core.model.BrowsingMode
import com.bodybth.notelab.core.model.DockEdge
import com.bodybth.notelab.core.model.ToolType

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
                    text = { Text("Export / Share to PdfLab") },
                    leadingIcon = { Icon(Icons.Filled.IosShare, contentDescription = null) },
                    onClick = {
                        moreMenuExpanded = false
                        onOpenExport()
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
                        insertMenuButton = insertMenuAnchor,
                        onTogglePdfSearch = onTogglePdfSearch,
                        onToggleTabBar = onToggleTabBar,
                        onToggleSplitScreen = onToggleSplitScreen,
                        onToggleLayersPanel = onToggleLayersPanel,
                        onToggleZoomLock = onToggleZoomLock,
                        onToggleWristGuard = onToggleWristGuard,
                        onToggleFloatingDock = onToggleFloatingDock,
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
                        contentDescription = "Back",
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
                        isPdfDocument = isPdfDocument,
                        searchOpen = searchOpen,
                        openTabCount = openTabCount,
                        splitScreenEnabled = splitScreenEnabled,
                        layersPanelOpen = layersPanelOpen,
                        zoomLocked = toolState.zoomLocked,
                        wristGuardEnabled = wristGuardEnabled,
                        floatingDockVisible = floatingDockVisible,
                        insertMenuButton = insertMenuAnchor,
                        onTogglePdfSearch = onTogglePdfSearch,
                        onToggleTabBar = onToggleTabBar,
                        onToggleSplitScreen = onToggleSplitScreen,
                        onToggleLayersPanel = onToggleLayersPanel,
                        onToggleZoomLock = onToggleZoomLock,
                        onToggleWristGuard = onToggleWristGuard,
                        onToggleFloatingDock = onToggleFloatingDock,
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
        contentDescription = "Eraser",
        selected = toolState.toolType == ToolType.ERASER,
        onClick = { onToolTap(ToolType.ERASER) },
    )
    ToolbarIconButton(
        icon = Icons.Filled.Category,
        contentDescription = "Shapes",
        selected = toolState.toolType == ToolType.SHAPES,
        accentDotColor = Color(toolState.shapeColorArgb),
        onClick = { onToolTap(ToolType.SHAPES) },
    )
    ToolbarIconButton(
        icon = Icons.Filled.TextFields,
        contentDescription = "Text Box",
        selected = toolState.toolType == ToolType.TEXT,
        onClick = { onToolTap(ToolType.TEXT) },
    )
    ToolbarIconButton(
        icon = Icons.Filled.HighlightAlt,
        contentDescription = "Lasso",
        selected = toolState.toolType == ToolType.LASSO,
        onClick = { onToolTap(ToolType.LASSO) },
    )
    ToolbarIconButton(
        icon = Icons.Filled.SelectAll,
        contentDescription = "PDF Select",
        selected = toolState.toolType == ToolType.PDF_SELECT,
        onClick = { onToolTap(ToolType.PDF_SELECT) },
    )
    ToolbarIconButton(
        icon = Icons.Filled.Flare,
        contentDescription = "Laser Pointer",
        selected = toolState.toolType == ToolType.LASER,
        accentDotColor = Color(toolState.laserColorArgb),
        onClick = { onToolTap(ToolType.LASER) },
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
    isPdfDocument: Boolean,
    searchOpen: Boolean,
    openTabCount: Int,
    splitScreenEnabled: Boolean,
    layersPanelOpen: Boolean,
    zoomLocked: Boolean,
    wristGuardEnabled: Boolean,
    floatingDockVisible: Boolean,
    insertMenuButton: @Composable () -> Unit,
    onTogglePdfSearch: () -> Unit,
    onToggleTabBar: () -> Unit,
    onToggleSplitScreen: () -> Unit,
    onToggleLayersPanel: () -> Unit,
    onToggleZoomLock: () -> Unit,
    onToggleWristGuard: () -> Unit,
    onToggleFloatingDock: () -> Unit,
    onOpenSettings: () -> Unit,
    moreMenuButton: @Composable () -> Unit,
) {
    insertMenuButton()
    if (isPdfDocument) {
        ToolbarIconButton(
            icon = Icons.Filled.Search,
            contentDescription = "Search PDF Text",
            selected = searchOpen,
            onClick = onTogglePdfSearch,
        )
    }
    ToolbarIconButton(
        icon = Icons.Filled.Tab,
        contentDescription = "Open Tabs ($openTabCount)",
        selected = openTabCount > 1,
        onClick = onToggleTabBar,
    )
    ToolbarIconButton(
        icon = Icons.Filled.VerticalSplit,
        contentDescription = "Split Screen",
        selected = splitScreenEnabled,
        onClick = onToggleSplitScreen,
    )
    ToolbarIconButton(
        icon = Icons.Filled.Layers,
        contentDescription = "Layers",
        selected = layersPanelOpen,
        onClick = onToggleLayersPanel,
    )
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
    moreMenuButton()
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
