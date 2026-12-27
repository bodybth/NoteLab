package com.bodybth.notelab.feature.library

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DriveFileMove
import androidx.compose.material.icons.automirrored.filled.LibraryBooks
import androidx.compose.material.icons.automirrored.filled.NoteAdd
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AllInclusive
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.IosShare
import androidx.compose.material.icons.filled.LocalOffer
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bodybth.notelab.core.model.Document
import com.bodybth.notelab.core.model.DocumentMode
import com.bodybth.notelab.core.model.Folder
import com.bodybth.notelab.core.model.LibraryFilter
import com.bodybth.notelab.core.model.LibraryQueryHelper
import com.bodybth.notelab.core.model.LibrarySortOrder
import com.bodybth.notelab.core.model.LibraryViewMode
import com.bodybth.notelab.core.model.Tag
import com.bodybth.notelab.core.pdf.ExportResult
import com.bodybth.notelab.feature.editor.ExportDialog
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun LibraryScreen(
    viewModel: LibraryViewModel,
    onOpenDocument: (String) -> Unit,
    onRequestImportPdf: (targetFolderId: String?) -> Unit,
    onOpenSettings: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    // Dialog states
    var showNewNotebookDialog by remember { mutableStateOf(false) }
    var showNewCanvasDialog by remember { mutableStateOf(false) }
    var newCanvasTitle by remember { mutableStateOf("") }
    var showCreateFolderDialog by remember { mutableStateOf(false) }
    var createFolderParentId by remember { mutableStateOf<String?>(null) }
    var createFolderParentName by remember { mutableStateOf<String?>(null) }
    var showCreateTagDialog by remember { mutableStateOf(false) }

    var renameDocTarget by remember { mutableStateOf<Document?>(null) }
    var renameDocDraft by remember { mutableStateOf("") }
    var deleteDocTarget by remember { mutableStateOf<Document?>(null) }
    var manageTagsDocTarget by remember { mutableStateOf<Document?>(null) }
    var moveFolderDocTarget by remember { mutableStateOf<Document?>(null) }

    var renameFolderTarget by remember { mutableStateOf<Folder?>(null) }
    var renameFolderDraft by remember { mutableStateOf("") }
    var deleteFolderTarget by remember { mutableStateOf<Folder?>(null) }

    var showCreateMenu by remember { mutableStateOf(false) }
    var showSortMenu by remember { mutableStateOf(false) }

    // SAF Save launchers for direct Library Export
    var pendingSaveExport by remember { mutableStateOf<ExportResult?>(null) }
    val savePdfExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf"),
    ) { destUri ->
        val src = pendingSaveExport
        pendingSaveExport = null
        if (destUri != null && src != null) viewModel.saveExportedFileToUri(src.file, destUri)
    }
    val savePngExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("image/png"),
    ) { destUri ->
        val src = pendingSaveExport
        pendingSaveExport = null
        if (destUri != null && src != null) viewModel.saveExportedFileToUri(src.file, destUri)
    }
    val saveJpgExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("image/jpeg"),
    ) { destUri ->
        val src = pendingSaveExport
        pendingSaveExport = null
        if (destUri != null && src != null) viewModel.saveExportedFileToUri(src.file, destUri)
    }

    val launchShareSheet: (ExportResult) -> Unit = remember(context) {
        { exported ->
            val resolvedMime = com.bodybth.notelab.core.pdf.ExportModeRouter.resolveMimeType(exported)
            val contentUri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                exported.file,
            )
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = resolvedMime
                putExtra(Intent.EXTRA_STREAM, contentUri)
                putExtra(Intent.EXTRA_SUBJECT, exported.suggestedFileName)
                clipData = android.content.ClipData.newRawUri(exported.suggestedFileName, contentUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(shareIntent, "Share / Open in PdfLab"))
        }
    }

    LaunchedEffect(uiState.quickShareResult) {
        val result = uiState.quickShareResult ?: return@LaunchedEffect
        viewModel.consumeQuickShareResult()
        launchShareSheet(result)
    }

    LaunchedEffect(uiState.statusMessage) {
        if (uiState.statusMessage != null && !uiState.isQuickSharing) {
            delay(2_600L)
            viewModel.clearStatusMessage()
        }
    }

    val tagById = remember(uiState.tags) { uiState.tags.associateBy { it.id } }
    val tagsByDocId = remember(uiState.docTagRefs, tagById) {
        uiState.docTagRefs.groupBy({ it.documentId }, { tagById[it.tagId] })
            .mapValues { (_, list) -> list.filterNotNull() }
    }
    val dateFormat = remember { SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()) }

    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isWideTablet = maxWidth >= 720.dp

        val sidebarContent: @Composable (onDismissDrawer: () -> Unit) -> Unit = { dismissDrawer ->
            LibrarySidebarContent(
                uiState = uiState,
                onSelectFilter = { f ->
                    viewModel.selectFilter(f)
                    dismissDrawer()
                },
                onCreateRootFolder = {
                    createFolderParentId = null
                    createFolderParentName = null
                    showCreateFolderDialog = true
                },
                onCreateTag = { showCreateTagDialog = true },
                onDeleteTag = viewModel::deleteTag,
                onOpenSettings = {
                    dismissDrawer()
                    onOpenSettings()
                },
            )
        }

        val mainContent: @Composable (showMenuButton: Boolean) -> Unit = { showMenuButton ->
            Scaffold(
                floatingActionButton = {
                    Box {
                        FloatingActionButton(
                            onClick = { showCreateMenu = true },
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                        ) {
                            Icon(Icons.Filled.Add, contentDescription = "Create Note or Import PDF")
                        }
                        DropdownMenu(
                            expanded = showCreateMenu,
                            onDismissRequest = { showCreateMenu = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text("New Notebook") },
                                leadingIcon = { Icon(Icons.AutoMirrored.Filled.LibraryBooks, contentDescription = null) },
                                onClick = {
                                    showCreateMenu = false
                                    showNewNotebookDialog = true
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("New Infinite Canvas") },
                                leadingIcon = { Icon(Icons.Filled.AllInclusive, contentDescription = null) },
                                onClick = {
                                    showCreateMenu = false
                                    newCanvasTitle = ""
                                    showNewCanvasDialog = true
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Import PDF") },
                                leadingIcon = { Icon(Icons.Filled.PictureAsPdf, contentDescription = null) },
                                onClick = {
                                    showCreateMenu = false
                                    onRequestImportPdf(uiState.currentFolderId)
                                },
                            )
                        }
                    }
                },
            ) { innerPadding ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        // Top Header: Menu (portrait), Title, Search, Sort, View Toggle, Settings
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (showMenuButton) {
                                IconButton(onClick = { scope.launch { drawerState.open() } }) {
                                    Icon(Icons.Filled.Menu, contentDescription = "Open Library Sidebar")
                                }
                            }
                            Text(
                                text = sectionHeading(uiState),
                                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (uiState.isQuickSharing) {
                                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                            }
                            // Sort Menu
                            Box {
                                IconButton(onClick = { showSortMenu = true }) {
                                    Icon(Icons.AutoMirrored.Filled.Sort, contentDescription = "Sort Notes")
                                }
                                DropdownMenu(
                                    expanded = showSortMenu,
                                    onDismissRequest = { showSortMenu = false },
                                ) {
                                    listOf(
                                        LibrarySortOrder.LAST_MODIFIED to "Last Modified",
                                        LibrarySortOrder.NAME_ASC to "Name (A–Z)",
                                        LibrarySortOrder.DATE_CREATED to "Date Created",
                                        LibrarySortOrder.TYPE to "Type (Infinite / Notebook / PDF)",
                                    ).forEach { (order, label) ->
                                        DropdownMenuItem(
                                            text = {
                                                Text(label + if (uiState.sortOrder == order) " ✓" else "")
                                            },
                                            onClick = {
                                                showSortMenu = false
                                                viewModel.setSortOrder(order)
                                            },
                                        )
                                    }
                                }
                            }
                            IconButton(onClick = viewModel::toggleViewMode) {
                                Icon(
                                    imageVector = if (uiState.viewMode == LibraryViewMode.GRID) {
                                        Icons.AutoMirrored.Filled.ViewList
                                    } else {
                                        Icons.Filled.GridView
                                    },
                                    contentDescription = "Toggle Grid or List",
                                )
                            }
                            if (showMenuButton) {
                                IconButton(onClick = onOpenSettings) {
                                    Icon(Icons.Filled.Settings, contentDescription = "Settings")
                                }
                            }
                        }

                        // Instant Search Bar (Title, Folder Name, Tag Names)
                        OutlinedTextField(
                            value = uiState.searchQuery,
                            onValueChange = viewModel::updateSearchQuery,
                            placeholder = { Text("Search notes, folders, or tags…") },
                            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                            trailingIcon = if (uiState.searchQuery.isNotEmpty()) {
                                {
                                    IconButton(onClick = { viewModel.updateSearchQuery("") }) {
                                        Icon(Icons.Filled.Close, contentDescription = "Clear Search")
                                    }
                                }
                            } else {
                                null
                            },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )

                        // Breadcrumb bar when inside folders (or root folder shortcut)
                        if (uiState.breadcrumbs.isNotEmpty() || uiState.filter is LibraryFilter.AllNotes) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Row(
                                    modifier = Modifier
                                        .weight(1f)
                                        .horizontalScroll(rememberScrollState()),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    if (uiState.breadcrumbs.isNotEmpty()) {
                                        TextButton(
                                            onClick = { viewModel.selectFilter(LibraryFilter.AllNotes) },
                                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                                        ) {
                                            Text("All Notes")
                                        }
                                        uiState.breadcrumbs.forEach { crumb ->
                                            Icon(
                                                Icons.Filled.ChevronRight,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp),
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                            TextButton(
                                                onClick = { viewModel.selectFilter(LibraryFilter.ByFolder(crumb.id)) },
                                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                                            ) {
                                                Text(
                                                    crumb.name,
                                                    fontWeight = if (crumb.id == uiState.currentFolderId) FontWeight.SemiBold else FontWeight.Normal,
                                                )
                                            }
                                        }
                                    }
                                }

                                OutlinedButton(
                                    onClick = {
                                        val parent = uiState.breadcrumbs.lastOrNull()
                                        createFolderParentId = parent?.id
                                        createFolderParentName = parent?.name
                                        showCreateFolderDialog = true
                                    },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                ) {
                                    Icon(Icons.Filled.CreateNewFolder, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        if (uiState.currentFolderId != null) "New Subfolder" else "New Folder",
                                        style = MaterialTheme.typography.labelMedium,
                                    )
                                }
                            }
                        }

                        // Subfolders strip (when browsing All Notes or inside a Folder)
                        if (uiState.visibleSubfolders.isNotEmpty()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                uiState.visibleSubfolders.forEach { folder ->
                                    FolderChipCard(
                                        folder = folder,
                                        noteCount = uiState.folderCounts[folder.id] ?: 0,
                                        onOpen = { viewModel.selectFilter(LibraryFilter.ByFolder(folder.id)) },
                                        onRename = {
                                            renameFolderTarget = folder
                                            renameFolderDraft = folder.name
                                        },
                                        onDelete = { deleteFolderTarget = folder },
                                    )
                                }
                            }
                        }

                        // Documents Grid or List
                        if (uiState.displayedDocuments.isEmpty()) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth(),
                                contentAlignment = Alignment.Center,
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Icon(
                                        Icons.AutoMirrored.Filled.LibraryBooks,
                                        contentDescription = null,
                                        modifier = Modifier.size(48.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                                    )
                                    Text(
                                        text = if (uiState.searchQuery.isNotBlank()) {
                                            "No notes match \"${uiState.searchQuery}\""
                                        } else {
                                            "No notes here yet"
                                        },
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Text(
                                        text = "Tap + to create a Notebook, Infinite Canvas, or import a PDF.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        } else if (uiState.viewMode == LibraryViewMode.GRID) {
                            LazyVerticalGrid(
                                columns = GridCells.Adaptive(minSize = 230.dp),
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(bottom = 84.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                items(uiState.displayedDocuments, key = { it.id }) { doc ->
                                    LibraryDocumentCard(
                                        document = doc,
                                        tags = tagsByDocId[doc.id].orEmpty(),
                                        formattedDate = dateFormat.format(Date(doc.updatedAt)),
                                        isListStyle = false,
                                        onOpen = { onOpenDocument(doc.id) },
                                        onToggleFavorite = { viewModel.toggleFavorite(doc) },
                                        onManageTags = { manageTagsDocTarget = doc },
                                        onMoveToFolder = { moveFolderDocTarget = doc },
                                        onRename = {
                                            renameDocTarget = doc
                                            renameDocDraft = doc.title
                                        },
                                        onDuplicate = { viewModel.duplicateDocument(doc.id) },
                                        onExport = { viewModel.openExportForDocument(doc) },
                                        onShare = { viewModel.quickShareDocument(doc) },
                                        onDelete = { deleteDocTarget = doc },
                                    )
                                }
                            }
                        } else {
                            LazyColumn(
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(bottom = 84.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                items(uiState.displayedDocuments, key = { it.id }) { doc ->
                                    LibraryDocumentCard(
                                        document = doc,
                                        tags = tagsByDocId[doc.id].orEmpty(),
                                        formattedDate = dateFormat.format(Date(doc.updatedAt)),
                                        isListStyle = true,
                                        onOpen = { onOpenDocument(doc.id) },
                                        onToggleFavorite = { viewModel.toggleFavorite(doc) },
                                        onManageTags = { manageTagsDocTarget = doc },
                                        onMoveToFolder = { moveFolderDocTarget = doc },
                                        onRename = {
                                            renameDocTarget = doc
                                            renameDocDraft = doc.title
                                        },
                                        onDuplicate = { viewModel.duplicateDocument(doc.id) },
                                        onExport = { viewModel.openExportForDocument(doc) },
                                        onShare = { viewModel.quickShareDocument(doc) },
                                        onDelete = { deleteDocTarget = doc },
                                    )
                                }
                            }
                        }
                    }

                    uiState.statusMessage?.let { msg ->
                        Snackbar(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(16.dp),
                        ) {
                            Text(msg)
                        }
                    }
                }
            }
        }

        if (isWideTablet) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .safeDrawingPadding(),
            ) {
                Surface(
                    modifier = Modifier
                        .width(248.dp)
                        .fillMaxHeight(),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                ) {
                    sidebarContent {}
                }
                VerticalDivider()
                Box(modifier = Modifier.weight(1f)) {
                    mainContent(false)
                }
            }
        } else {
            ModalNavigationDrawer(
                drawerState = drawerState,
                drawerContent = {
                    ModalDrawerSheet(modifier = Modifier.width(280.dp)) {
                        sidebarContent { scope.launch { drawerState.close() } }
                    }
                },
            ) {
                mainContent(true)
            }
        }
    }

    // ---- Dialogs ----

    if (showNewNotebookDialog) {
        NewNotebookDialog(
            defaultSize = uiState.settings.quickNotePaperSize,
            defaultTemplate = uiState.settings.quickNoteTemplate,
            defaultTint = uiState.settings.quickNotePaperTint,
            defaultSpacing = uiState.settings.quickNoteSpacing,
            onConfirm = { title, size, template, tint, spacing ->
                showNewNotebookDialog = false
                viewModel.createNotebook(title, size, template, tint, spacing, onOpenDocument)
            },
            onDismiss = { showNewNotebookDialog = false },
        )
    }

    if (showNewCanvasDialog) {
        AlertDialog(
            onDismissRequest = { showNewCanvasDialog = false },
            title = { Text("New Infinite Canvas") },
            text = {
                OutlinedTextField(
                    value = newCanvasTitle,
                    onValueChange = { newCanvasTitle = it },
                    label = { Text("Canvas Title") },
                    placeholder = { Text("e.g. Circuit Scratchpad") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showNewCanvasDialog = false
                        viewModel.createInfiniteCanvas(newCanvasTitle.ifBlank { "Untitled Canvas" }, onOpenDocument)
                    },
                ) {
                    Text("Create")
                }
            },
            dismissButton = {
                TextButton(onClick = { showNewCanvasDialog = false }) { Text("Cancel") }
            },
        )
    }

    if (showCreateFolderDialog) {
        CreateFolderDialog(
            parentFolderName = createFolderParentName,
            onConfirm = { name, color ->
                showCreateFolderDialog = false
                viewModel.createFolder(name, createFolderParentId, color)
            },
            onDismiss = { showCreateFolderDialog = false },
        )
    }

    if (showCreateTagDialog) {
        CreateTagDialog(
            onConfirm = { name, color ->
                showCreateTagDialog = false
                viewModel.createTag(name, color)
            },
            onDismiss = { showCreateTagDialog = false },
        )
    }

    manageTagsDocTarget?.let { doc ->
        val currentTagIds = remember(uiState.docTagRefs, doc.id) {
            uiState.docTagRefs.filter { it.documentId == doc.id }.map { it.tagId }.toSet()
        }
        ManageDocumentTagsDialog(
            documentTitle = doc.title,
            allTags = uiState.tags,
            initialSelectedTagIds = currentTagIds,
            onCreateTag = viewModel::createTag,
            onSave = { selected ->
                viewModel.setDocumentTags(doc.id, selected)
                manageTagsDocTarget = null
            },
            onDismiss = { manageTagsDocTarget = null },
        )
    }

    moveFolderDocTarget?.let { doc ->
        MoveToFolderDialog(
            documentTitle = doc.title,
            currentFolderId = doc.folderId,
            allFolders = uiState.folders,
            onSelectFolder = { targetId ->
                viewModel.moveDocumentToFolder(doc.id, targetId)
                moveFolderDocTarget = null
            },
            onDismiss = { moveFolderDocTarget = null },
        )
    }

    renameDocTarget?.let { doc ->
        AlertDialog(
            onDismissRequest = { renameDocTarget = null },
            title = { Text("Rename Note") },
            text = {
                OutlinedTextField(
                    value = renameDocDraft,
                    onValueChange = { renameDocDraft = it },
                    label = { Text("Title") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.renameDocument(doc.id, renameDocDraft)
                        renameDocTarget = null
                    },
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { renameDocTarget = null }) { Text("Cancel") }
            },
        )
    }

    deleteDocTarget?.let { doc ->
        AlertDialog(
            onDismissRequest = { deleteDocTarget = null },
            title = { Text("Delete \"${doc.title}\"?") },
            text = {
                Text(
                    if (doc.mode == DocumentMode.PDF) {
                        "This removes the NoteLab document and its annotations. Your original external PDF file will NOT be deleted or modified."
                    } else {
                        "This permanently removes this note and its pages from NoteLab."
                    },
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.deleteDocument(doc.id)
                        deleteDocTarget = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteDocTarget = null }) { Text("Cancel") }
            },
        )
    }

    renameFolderTarget?.let { folder ->
        AlertDialog(
            onDismissRequest = { renameFolderTarget = null },
            title = { Text("Rename Folder") },
            text = {
                OutlinedTextField(
                    value = renameFolderDraft,
                    onValueChange = { renameFolderDraft = it },
                    label = { Text("Folder Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.renameFolder(folder.id, renameFolderDraft)
                        renameFolderTarget = null
                    },
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { renameFolderTarget = null }) { Text("Cancel") }
            },
        )
    }

    deleteFolderTarget?.let { folder ->
        AlertDialog(
            onDismissRequest = { deleteFolderTarget = null },
            title = { Text("Delete folder \"${folder.name}\"?") },
            text = {
                Text("Notes and subfolders inside this folder will be moved safely to the parent level—nothing is lost.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.deleteFolder(folder.id)
                        deleteFolderTarget = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                ) {
                    Text("Delete Folder")
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteFolderTarget = null }) { Text("Cancel") }
            },
        )
    }

    // Direct Export Dialog from Library Card
    val exportingDoc = uiState.exportingDocument
    if (exportingDoc != null) {
        ExportDialog(
            isPdfDocument = exportingDoc.mode != DocumentMode.INFINITE_CANVAS,
            currentPageNumber = 1,
            totalPages = uiState.exportingDocumentPages.size.coerceAtLeast(1),
            isExporting = uiState.isExporting,
            progressText = uiState.exportProgressText,
            exportResult = uiState.lastExportResult,
            onExportFullPdf = viewModel::exportFullPdf,
            onExportRangePdf = viewModel::exportRangePdf,
            onExportCurrentImage = viewModel::exportFirstPageImage,
            onClearExportResult = viewModel::clearExportResult,
            onSaveToStorage = { exported ->
                pendingSaveExport = exported
                when (com.bodybth.notelab.core.pdf.ExportModeRouter.resolveLauncherKind(exported)) {
                    com.bodybth.notelab.core.pdf.ExportLauncherKind.PDF ->
                        savePdfExportLauncher.launch(exported.suggestedFileName)
                    com.bodybth.notelab.core.pdf.ExportLauncherKind.PNG ->
                        savePngExportLauncher.launch(exported.suggestedFileName)
                    com.bodybth.notelab.core.pdf.ExportLauncherKind.JPEG ->
                        saveJpgExportLauncher.launch(exported.suggestedFileName)
                }
            },
            onShareToPdfLab = launchShareSheet,
            onDismiss = viewModel::dismissExportDialog,
        )
    }
}

@Composable
private fun LibrarySidebarContent(
    uiState: LibraryUiState,
    onSelectFilter: (LibraryFilter) -> Unit,
    onCreateRootFolder: () -> Unit,
    onCreateTag: () -> Unit,
    onDeleteTag: (String) -> Unit,
    onOpenSettings: () -> Unit,
) {
    val flattenedFolders = remember(uiState.folders) {
        buildList {
            fun visit(parentId: String?, depth: Int) {
                for (child in LibraryQueryHelper.childFolders(uiState.folders, parentId)) {
                    add(child to depth)
                    visit(child.id, depth + 1)
                }
            }
            visit(null, 0)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = "NoteLab",
            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
        )

        SidebarNavRow(
            icon = Icons.AutoMirrored.Filled.LibraryBooks,
            label = "All Notes",
            count = uiState.allDocuments.size,
            selected = uiState.filter == LibraryFilter.AllNotes,
            onClick = { onSelectFilter(LibraryFilter.AllNotes) },
        )
        SidebarNavRow(
            icon = Icons.Filled.Star,
            label = "Favorites",
            count = uiState.favoritesCount,
            selected = uiState.filter == LibraryFilter.Favorites,
            onClick = { onSelectFilter(LibraryFilter.Favorites) },
        )

        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

        // Folders Section
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                "Folders",
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            IconButton(onClick = onCreateRootFolder, modifier = Modifier.size(28.dp)) {
                Icon(Icons.Filled.Add, contentDescription = "New Folder", modifier = Modifier.size(18.dp))
            }
        }
        if (flattenedFolders.isEmpty()) {
            Text(
                "No folders yet",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            )
        } else {
            flattenedFolders.forEach { (folder, depth) ->
                val selected = (uiState.filter as? LibraryFilter.ByFolder)?.folderId == folder.id
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(
                            if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                        )
                        .clickable { onSelectFilter(LibraryFilter.ByFolder(folder.id)) }
                        .padding(start = (10 + depth * 14).dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        Icons.Filled.Folder,
                        contentDescription = null,
                        tint = Color(folder.colorArgb),
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = folder.name,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = "${uiState.folderCounts[folder.id] ?: 0}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

        // Tags Section
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                "Tags",
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            IconButton(onClick = onCreateTag, modifier = Modifier.size(28.dp)) {
                Icon(Icons.Filled.Add, contentDescription = "New Tag", modifier = Modifier.size(18.dp))
            }
        }
        if (uiState.tags.isEmpty()) {
            Text(
                "No tags yet",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            )
        } else {
            uiState.tags.forEach { tag ->
                val selected = (uiState.filter as? LibraryFilter.ByTag)?.tagId == tag.id
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(
                            if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                        )
                        .clickable { onSelectFilter(LibraryFilter.ByTag(tag.id)) }
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(Color(tag.colorArgb)),
                    )
                    Text(
                        text = tag.name,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = "${uiState.tagCounts[tag.id] ?: 0}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    IconButton(
                        onClick = { onDeleteTag(tag.id) },
                        modifier = Modifier.size(22.dp),
                    ) {
                        Icon(
                            Icons.Filled.Close,
                            contentDescription = "Delete Tag",
                            modifier = Modifier.size(14.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

        SidebarNavRow(
            icon = Icons.Filled.Settings,
            label = "Settings & Backup",
            count = null,
            selected = false,
            onClick = onOpenSettings,
        )
    }
}

@Composable
private fun SidebarNavRow(
    icon: ImageVector,
    label: String,
    count: Int?,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium.copy(
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            ),
            color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        if (count != null) {
            Text(
                text = count.toString(),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun FolderChipCard(
    folder: Folder,
    noteCount: Int,
    onOpen: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }

    Card(
        modifier = Modifier.clickable(onClick = onOpen),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)),
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                Icons.Filled.Folder,
                contentDescription = null,
                tint = Color(folder.colorArgb),
                modifier = Modifier.size(22.dp),
            )
            Column {
                Text(
                    text = folder.name,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                )
                Text(
                    text = "$noteCount note(s)",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Box {
                IconButton(onClick = { menuExpanded = true }, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Filled.MoreVert, contentDescription = "Folder Options", modifier = Modifier.size(16.dp))
                }
                DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                    DropdownMenuItem(
                        text = { Text("Rename") },
                        leadingIcon = { Icon(Icons.Filled.Edit, contentDescription = null) },
                        onClick = {
                            menuExpanded = false
                            onRename()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Delete Folder") },
                        leadingIcon = { Icon(Icons.Filled.Delete, contentDescription = null) },
                        onClick = {
                            menuExpanded = false
                            onDelete()
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun LibraryDocumentCard(
    document: Document,
    tags: List<Tag>,
    formattedDate: String,
    isListStyle: Boolean,
    onOpen: () -> Unit,
    onToggleFavorite: () -> Unit,
    onManageTags: () -> Unit,
    onMoveToFolder: () -> Unit,
    onRename: () -> Unit,
    onDuplicate: () -> Unit,
    onExport: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }

    val (modeLabel, modeIcon, modeColor) = when (document.mode) {
        DocumentMode.PDF -> Triple("PDF", Icons.Filled.PictureAsPdf, Color(0xFFDC2626))
        DocumentMode.NOTEBOOK -> Triple("Notebook", Icons.Filled.Description, Color(0xFF2563EB))
        DocumentMode.INFINITE_CANVAS -> Triple("Infinite", Icons.Filled.AllInclusive, Color(0xFF059669))
    }

    val overflowMenu: @Composable () -> Unit = {
        Box {
            IconButton(onClick = { menuExpanded = true }, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Filled.MoreVert, contentDescription = "Document Actions", modifier = Modifier.size(18.dp))
            }
            DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                DropdownMenuItem(
                    text = { Text(if (document.isFavorite) "Unfavorite" else "Favorite") },
                    leadingIcon = {
                        Icon(
                            if (document.isFavorite) Icons.Filled.Star else Icons.Filled.StarBorder,
                            contentDescription = null,
                        )
                    },
                    onClick = {
                        menuExpanded = false
                        onToggleFavorite()
                    },
                )
                DropdownMenuItem(
                    text = { Text("Manage Tags") },
                    leadingIcon = { Icon(Icons.Filled.LocalOffer, contentDescription = null) },
                    onClick = {
                        menuExpanded = false
                        onManageTags()
                    },
                )
                DropdownMenuItem(
                    text = { Text("Move to Folder") },
                    leadingIcon = { Icon(Icons.AutoMirrored.Filled.DriveFileMove, contentDescription = null) },
                    onClick = {
                        menuExpanded = false
                        onMoveToFolder()
                    },
                )
                DropdownMenuItem(
                    text = { Text("Rename") },
                    leadingIcon = { Icon(Icons.Filled.Edit, contentDescription = null) },
                    onClick = {
                        menuExpanded = false
                        onRename()
                    },
                )
                DropdownMenuItem(
                    text = { Text("Duplicate") },
                    leadingIcon = { Icon(Icons.Filled.ContentCopy, contentDescription = null) },
                    onClick = {
                        menuExpanded = false
                        onDuplicate()
                    },
                )
                HorizontalDivider()
                DropdownMenuItem(
                    text = { Text("Export") },
                    leadingIcon = { Icon(Icons.Filled.IosShare, contentDescription = null) },
                    onClick = {
                        menuExpanded = false
                        onExport()
                    },
                )
                DropdownMenuItem(
                    text = { Text("Share") },
                    leadingIcon = { Icon(Icons.Filled.Share, contentDescription = null) },
                    onClick = {
                        menuExpanded = false
                        onShare()
                    },
                )
                HorizontalDivider()
                DropdownMenuItem(
                    text = { Text("Delete", color = MaterialTheme.colorScheme.error) },
                    leadingIcon = {
                        Icon(Icons.Filled.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                    },
                    onClick = {
                        menuExpanded = false
                        onDelete()
                    },
                )
            }
        }
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen),
        shape = RoundedCornerShape(14.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
    ) {
        if (isListStyle) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(modeColor.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(modeIcon, contentDescription = null, tint = modeColor, modifier = Modifier.size(22.dp))
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = document.title,
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (document.isFavorite) {
                            Icon(
                                Icons.Filled.Star,
                                contentDescription = "Favorite",
                                tint = Color(0xFFF59E0B),
                                modifier = Modifier.size(15.dp),
                            )
                        }
                    }
                    Text(
                        text = "$modeLabel • ${
                            if (document.mode == DocumentMode.INFINITE_CANVAS) "Infinite" else "${document.pageCount} page(s)"
                        } • $formattedDate",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (tags.isNotEmpty()) {
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            tags.take(3).forEach { tag -> TagMiniChip(tag) }
                        }
                    }
                }
                overflowMenu()
            }
        } else {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // Visual preview header reflecting mode & notebook paper tint
                val headerBg = when (document.mode) {
                    DocumentMode.NOTEBOOK -> Color(document.defaultPaperTint.backgroundArgb)
                    else -> modeColor.copy(alpha = 0.10f)
                }
                val headerFg = if (document.mode == DocumentMode.NOTEBOOK && document.defaultPaperTint.isDark) {
                    Color(0xFFE2E8F0)
                } else {
                    modeColor
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(82.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(headerBg)
                        .padding(8.dp),
                ) {
                    Icon(
                        imageVector = modeIcon,
                        contentDescription = null,
                        tint = headerFg,
                        modifier = Modifier
                            .size(30.dp)
                            .align(Alignment.Center),
                    )
                    Surface(
                        modifier = Modifier.align(Alignment.TopStart),
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
                    ) {
                        Text(
                            text = if (document.mode == DocumentMode.NOTEBOOK) {
                                "${document.defaultTemplateType.displayName} • ${document.pageCount}p"
                            } else if (document.mode == DocumentMode.PDF) {
                                "PDF • ${document.pageCount}p"
                            } else {
                                "Infinite"
                            },
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                    IconButton(
                        onClick = onToggleFavorite,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .size(28.dp),
                    ) {
                        Icon(
                            imageVector = if (document.isFavorite) Icons.Filled.Star else Icons.Filled.StarBorder,
                            contentDescription = "Favorite",
                            tint = if (document.isFavorite) Color(0xFFF59E0B) else headerFg.copy(alpha = 0.7f),
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = document.title,
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = formattedDate,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    overflowMenu()
                }

                if (tags.isNotEmpty()) {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        tags.take(3).forEach { tag -> TagMiniChip(tag) }
                    }
                }
            }
        }
    }
}

@Composable
private fun TagMiniChip(tag: Tag) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = Color(tag.colorArgb).copy(alpha = 0.16f),
    ) {
        Text(
            text = "#${tag.name}",
            style = MaterialTheme.typography.labelSmall,
            color = Color(tag.colorArgb),
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

private fun sectionHeading(uiState: LibraryUiState): String = when (val f = uiState.filter) {
    LibraryFilter.AllNotes -> "All Notes"
    LibraryFilter.Favorites -> "Favorites"
    is LibraryFilter.ByTag -> "#${uiState.tags.firstOrNull { it.id == f.tagId }?.name ?: "Tag"}"
    is LibraryFilter.ByFolder -> uiState.folders.firstOrNull { it.id == f.folderId }?.name ?: "Folder"
}
