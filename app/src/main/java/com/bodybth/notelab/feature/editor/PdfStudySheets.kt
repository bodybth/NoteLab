package com.bodybth.notelab.feature.editor

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.NoteAdd
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.IosShare
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.RestoreFromTrash
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.bodybth.notelab.core.model.OverviewSelectionState
import com.bodybth.notelab.core.model.PageGeometry
import com.bodybth.notelab.core.model.PageInsertPosition
import com.bodybth.notelab.core.model.PageMargins
import com.bodybth.notelab.core.model.PageOperations
import com.bodybth.notelab.core.model.PageTemplateType
import com.bodybth.notelab.core.model.PaperTint
import com.bodybth.notelab.core.model.PdfImportMode
import com.bodybth.notelab.core.model.TemplateSpacing
import com.bodybth.notelab.core.model.VirtualPage
import com.bodybth.notelab.core.pdf.ExportResult
import com.bodybth.notelab.core.pdf.ImageExportFormat
import com.bodybth.notelab.core.pdf.PageRangeParser
import com.bodybth.notelab.core.pdf.PageRangeResult
import com.bodybth.notelab.core.pdf.PdfDocumentController
import com.bodybth.notelab.core.pdf.PendingPdfImport
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Explicit PDF Import dialog allowing user to choose between:
 * 1. Internal Copy (Default — offline forever, immune to external file moves/deletions)
 * 2. Open without Copy (Storage Saver — SAF persistable URI, disabled cleanly for temporary intents)
 */
@Composable
fun PdfImportDialog(
    pending: PendingPdfImport,
    isImporting: Boolean,
    errorMessage: String?,
    onConfirm: (title: String, mode: PdfImportMode) -> Unit,
    onDismiss: () -> Unit,
) {
    var title by remember(pending.uri) { mutableStateOf(pending.displayName) }
    var selectedMode by remember(pending.uri) { mutableStateOf(PdfImportMode.INTERNAL_COPY) }

    AlertDialog(
        onDismissRequest = { if (!isImporting) onDismiss() },
        title = { Text("Import PDF into NoteLab") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Document Title") },
                    singleLine = true,
                    enabled = !isImporting,
                    modifier = Modifier.fillMaxWidth(),
                )

                Text(
                    text = "Storage Mode",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                )

                // Option 1: Internal Copy (Default)
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = !isImporting) { selectedMode = PdfImportMode.INTERNAL_COPY },
                    colors = CardDefaults.cardColors(
                        containerColor = if (selectedMode == PdfImportMode.INTERNAL_COPY) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                        },
                    ),
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = selectedMode == PdfImportMode.INTERNAL_COPY,
                            onClick = { if (!isImporting) selectedMode = PdfImportMode.INTERNAL_COPY },
                        )
                        Column(modifier = Modifier.padding(start = 6.dp)) {
                            Text(
                                "Internal Copy (Recommended)",
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                            )
                            Text(
                                "Copies PDF inside NoteLab so it works 100% offline forever. Never modifies or deletes your original file.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                // Option 2: Open without Copy (Storage Saver)
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = !isImporting && pending.canPersistUriPermission) {
                            selectedMode = PdfImportMode.LINKED_URI
                        },
                    colors = CardDefaults.cardColors(
                        containerColor = if (selectedMode == PdfImportMode.LINKED_URI) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                        },
                    ),
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = selectedMode == PdfImportMode.LINKED_URI,
                            enabled = !isImporting && pending.canPersistUriPermission,
                            onClick = {
                                if (!isImporting && pending.canPersistUriPermission) {
                                    selectedMode = PdfImportMode.LINKED_URI
                                }
                            },
                        )
                        Column(modifier = Modifier.padding(start = 6.dp)) {
                            Text(
                                "Open without Copy (Storage Saver)",
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = if (pending.canPersistUriPermission) {
                                    MaterialTheme.colorScheme.onSurface
                                } else {
                                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f)
                                },
                            )
                            Text(
                                text = if (pending.canPersistUriPermission) {
                                    "Links directly via Android storage permissions without duplicating the PDF."
                                } else {
                                    "Unavailable for temporary Share / Open With links. Using Internal Copy keeps your notes permanently accessible."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                if (isImporting) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        Text("Importing PDF pages…", style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (errorMessage != null) {
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !isImporting,
                onClick = { onConfirm(title, selectedMode) },
            ) {
                Text("Import")
            }
        },
        dismissButton = {
            TextButton(enabled = !isImporting, onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}

/**
 * Page Margin Adjustment Dialog:
 * - Sliders for Left, Top, Right, Bottom margins (0% to +200% of page content dimensions)
 * - Quick presets (+50% Right, +100% Right, Reset)
 * - Toggle: Apply to current page vs Apply to all pages
 * Anchored origin `(0, 0)` ensures existing strokes NEVER shift when margins expand.
 */
@Composable
fun PageMarginsDialog(
    page: VirtualPage,
    onApply: (PageMargins, applyToAll: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val contentW = PageGeometry.effectiveContentWidth(page)
    val contentH = PageGeometry.effectiveContentHeight(page)

    var leftPct by remember(page.id) { mutableFloatStateOf((page.margins.left / contentW * 100f).coerceIn(0f, 200f)) }
    var topPct by remember(page.id) { mutableFloatStateOf((page.margins.top / contentH * 100f).coerceIn(0f, 200f)) }
    var rightPct by remember(page.id) { mutableFloatStateOf((page.margins.right / contentW * 100f).coerceIn(0f, 200f)) }
    var bottomPct by remember(page.id) { mutableFloatStateOf((page.margins.bottom / contentH * 100f).coerceIn(0f, 200f)) }
    var applyToAll by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Page Margins (Note Space)") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "Expand white space around slides for solving problems. Existing strokes stay locked to the slide.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                // Quick presets
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    OutlinedButton(
                        onClick = { rightPct = 50f },
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                    ) {
                        Text("+50% R", style = MaterialTheme.typography.labelMedium)
                    }
                    OutlinedButton(
                        onClick = { rightPct = 100f },
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                    ) {
                        Text("+100% R", style = MaterialTheme.typography.labelMedium)
                    }
                    OutlinedButton(
                        onClick = {
                            leftPct = 0f
                            topPct = 0f
                            rightPct = 0f
                            bottomPct = 0f
                        },
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                    ) {
                        Text("Reset", style = MaterialTheme.typography.labelMedium)
                    }
                }

                LabeledSlider(
                    label = "Right Margin",
                    valueText = "+${rightPct.roundToInt()}%",
                    value = rightPct,
                    range = 0f..200f,
                    onValueChange = { rightPct = it },
                )
                LabeledSlider(
                    label = "Left Margin",
                    valueText = "+${leftPct.roundToInt()}%",
                    value = leftPct,
                    range = 0f..200f,
                    onValueChange = { leftPct = it },
                )
                LabeledSlider(
                    label = "Bottom Margin",
                    valueText = "+${bottomPct.roundToInt()}%",
                    value = bottomPct,
                    range = 0f..200f,
                    onValueChange = { bottomPct = it },
                )
                LabeledSlider(
                    label = "Top Margin",
                    valueText = "+${topPct.roundToInt()}%",
                    value = topPct,
                    range = 0f..200f,
                    onValueChange = { topPct = it },
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("Apply to all pages", style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = applyToAll, onCheckedChange = { applyToAll = it })
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val margins = PageMargins(
                        left = contentW * (leftPct / 100f),
                        top = contentH * (topPct / 100f),
                        right = contentW * (rightPct / 100f),
                        bottom = contentH * (bottomPct / 100f),
                    )
                    onApply(margins, applyToAll)
                },
            ) {
                Text("Apply")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

/**
 * Quick Add Page Dialog (Phase 3 upgraded):
 * - Position: Before / After / Last page
 * - Recently used templates + all 5 vector templates (Blank, Lined, Grid, Cornell, Isometric)
 * - Paper Tint (Pure White, Warm Cream, Soft Dark) + Spacing (Narrow, Medium, Wide)
 * - Import Pages from Another PDF (all or range)
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AddPageDialog(
    defaultTemplate: PageTemplateType,
    defaultPaperTint: PaperTint,
    defaultSpacing: TemplateSpacing,
    recentTemplates: List<PageTemplateType>,
    selectedExternalPdfUri: Uri?,
    selectedExternalPdfName: String?,
    selectedExternalPdfPageCount: Int,
    onPickExternalPdf: () -> Unit,
    onAddTemplatePage: (PageInsertPosition, PageTemplateType, PaperTint, TemplateSpacing) -> Unit,
    onImportExternalPdfPages: (Uri, PageInsertPosition, pageRange: String?) -> Unit,
    onDismiss: () -> Unit,
) {
    var position by remember { mutableStateOf(PageInsertPosition.AFTER) }
    var selectedTemplate by remember { mutableStateOf(defaultTemplate) }
    var selectedTint by remember { mutableStateOf(defaultPaperTint) }
    var selectedSpacing by remember { mutableStateOf(defaultSpacing) }
    var importAllPages by remember { mutableStateOf(true) }
    var rangeText by remember { mutableStateOf("1") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add Page") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("Insert Position", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        PageInsertPosition.BEFORE to "Before",
                        PageInsertPosition.AFTER to "After",
                        PageInsertPosition.LAST to "Last",
                    ).forEach { (pos, label) ->
                        FilterChip(
                            selected = position == pos,
                            onClick = { position = pos },
                            label = { Text(label) },
                        )
                    }
                }

                HorizontalDivider()

                if (recentTemplates.isNotEmpty()) {
                    Text(
                        "Recently Used",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        recentTemplates.distinct().take(4).forEach { tpl ->
                            FilterChip(
                                selected = selectedTemplate == tpl,
                                onClick = { selectedTemplate = tpl },
                                label = { Text(tpl.displayName) },
                            )
                        }
                    }
                }

                Text("Template", style = MaterialTheme.typography.labelLarge)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    PageTemplateType.entries.forEach { tpl ->
                        FilterChip(
                            selected = selectedTemplate == tpl,
                            onClick = { selectedTemplate = tpl },
                            label = { Text(tpl.displayName) },
                        )
                    }
                }

                Text("Paper Tint", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    PaperTint.entries.forEach { tint ->
                        FilterChip(
                            selected = selectedTint == tint,
                            onClick = { selectedTint = tint },
                            leadingIcon = {
                                Box(
                                    modifier = Modifier
                                        .size(14.dp)
                                        .clip(CircleShape)
                                        .background(Color(tint.backgroundArgb))
                                        .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape),
                                )
                            },
                            label = { Text(tint.displayName.split(" ").last()) },
                        )
                    }
                }

                if (selectedTemplate != PageTemplateType.BLANK) {
                    Text("Line / Grid Spacing", style = MaterialTheme.typography.labelLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TemplateSpacing.entries.forEach { sp ->
                            FilterChip(
                                selected = selectedSpacing == sp,
                                onClick = { selectedSpacing = sp },
                                label = { Text(sp.displayName) },
                            )
                        }
                    }
                }

                Button(
                    onClick = { onAddTemplatePage(position, selectedTemplate, selectedTint, selectedSpacing) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.AutoMirrored.Filled.NoteAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Add ${selectedTemplate.displayName} Page")
                }

                HorizontalDivider()

                Text("Import Pages from Another PDF", style = MaterialTheme.typography.labelLarge)
                OutlinedButton(
                    onClick = onPickExternalPdf,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Filled.FileOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(selectedExternalPdfName ?: "Choose PDF File…")
                }

                if (selectedExternalPdfUri != null) {
                    Text(
                        text = "Detected $selectedExternalPdfPageCount page(s)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("Import all pages", style = MaterialTheme.typography.bodyMedium)
                        Switch(checked = importAllPages, onCheckedChange = { importAllPages = it })
                    }
                    if (!importAllPages) {
                        OutlinedTextField(
                            value = rangeText,
                            onValueChange = { rangeText = it },
                            label = { Text("Pages (e.g. 1-3, 5)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Button(
                        onClick = {
                            onImportExternalPdfPages(
                                selectedExternalPdfUri,
                                position,
                                if (importAllPages) null else rangeText,
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Insert Selected PDF Pages")
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        },
    )
}

/**
 * Quick Jump to Page (1..N) Dialog.
 */
@Composable
fun JumpToPageDialog(
    currentPageNumber: Int,
    totalPages: Int,
    onJump: (zeroBasedIndex: Int) -> Unit,
    onOpenOverview: () -> Unit,
    onDismiss: () -> Unit,
) {
    var input by remember { mutableStateOf(currentPageNumber.toString()) }
    val parsed = input.trim().toIntOrNull()
    val isValid = parsed != null && parsed in 1..totalPages

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Jump to Page") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it.filter(Char::isDigit).take(5) },
                    label = { Text("Page Number (1–$totalPages)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    isError = input.isNotEmpty() && !isValid,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedButton(
                    onClick = onOpenOverview,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Open Document Overview Grid")
                }
            }
        },
        confirmButton = {
            Button(
                enabled = isValid,
                onClick = {
                    if (parsed != null) onJump(parsed - 1)
                },
            ) {
                Text("Go")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

/**
 * Full-screen lazy-loaded Document Overview Grid (150+ pages friendly):
 * - All Pages / Bookmarks filter tab
 * - Tap to jump
 * - Drag-and-drop reorder (long-press drag) + crisp move backward/forward controls
 * - Rotate 90°, Duplicate, Soft-delete (with Undo), and Toggle Bookmark
 */
@Composable
fun DocumentOverviewScreen(
    pages: List<VirtualPage>,
    currentPageIndex: Int,
    primaryPdfSource: String?,
    pdfController: PdfDocumentController,
    onJumpToPage: (Int) -> Unit,
    onReorderPage: (fromIndex: Int, toIndex: Int) -> Unit,
    onRotatePage: (String) -> Unit,
    onDuplicatePage: (String) -> Unit,
    onDeletePage: (String) -> Unit,
    onBatchRotatePages: (Set<String>) -> Unit,
    onBatchDuplicatePages: (Set<String>) -> Unit,
    onBatchDeletePages: (Set<String>, keepFirstIfAllSelected: Boolean) -> Unit,
    onBatchExportPages: (pageRange: String) -> Unit,
    onToggleBookmark: (String) -> Unit,
    onAddPage: () -> Unit,
    onClose: () -> Unit,
) {
    var selectedTab by remember { mutableIntStateOf(0) } // 0 = All Pages, 1 = Bookmarks
    val gridState = rememberLazyGridState()
    var draggingPageIndex by remember { mutableStateOf<Int?>(null) }
    var selection by remember { mutableStateOf(OverviewSelectionState()) }
    var showDeleteAllGuardDialog by remember { mutableStateOf(false) }

    // Keep selection pruned if pages list changes (e.g., after batch delete)
    val activeIdSet = remember(pages) { pages.map { it.id }.toSet() }
    LaunchedEffect(activeIdSet) {
        selection = selection.prune(activeIdSet)
    }

    val displayedEntries = remember(pages, selectedTab) {
        if (selectedTab == 0) {
            pages.mapIndexed { idx, p -> idx to p }
        } else {
            pages.mapIndexedNotNull { idx, p -> if (p.isBookmarked) idx to p else null }
        }
    }
    val visiblePageIds = remember(displayedEntries) { displayedEntries.map { it.second.id } }
    val allVisibleSelected = selection.isAllSelected(visiblePageIds)

    Surface(
        modifier = Modifier
            .fillMaxSize()
            .zIndex(18f),
        color = MaterialTheme.colorScheme.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Document Overview",
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                    )
                    Text(
                        text = "${pages.size} pages • Tap checkbox or Select All for batch actions",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(
                        enabled = visiblePageIds.isNotEmpty(),
                        onClick = { selection = selection.toggleSelectAll(visiblePageIds) },
                    ) {
                        Icon(Icons.Filled.SelectAll, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(if (allVisibleSelected) "Deselect All" else "Select All")
                    }
                    OutlinedButton(onClick = onAddPage) {
                        Icon(Icons.AutoMirrored.Filled.NoteAdd, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Add Page")
                    }
                    IconButton(onClick = onClose) {
                        Icon(Icons.Filled.Close, contentDescription = "Close Overview")
                    }
                }
            }

            TabRow(selectedTabIndex = selectedTab) {
                Tab(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    text = { Text("All Pages (${pages.size})") },
                )
                val bookmarkCount = pages.count { it.isBookmarked }
                Tab(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    text = { Text("Bookmarks ($bookmarkCount)") },
                )
            }

            // Compact Batch Action Bar when 1 or more pages are selected
            if (selection.isSelecting) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                    tonalElevation = 2.dp,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "${selection.count} selected",
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                        Spacer(Modifier.width(4.dp))
                        OutlinedButton(
                            onClick = {
                                val ids = selection.selectedPageIds
                                if (ids.size >= pages.size) {
                                    showDeleteAllGuardDialog = true
                                } else {
                                    onBatchDeletePages(ids, false)
                                    selection = selection.deselectAll()
                                }
                            },
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = MaterialTheme.colorScheme.error,
                            ),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        ) {
                            Icon(Icons.Filled.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Delete")
                        }
                        OutlinedButton(
                            onClick = { onBatchRotatePages(selection.selectedPageIds) },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        ) {
                            Icon(Icons.AutoMirrored.Filled.RotateRight, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Rotate 90°")
                        }
                        OutlinedButton(
                            onClick = {
                                onBatchDuplicatePages(selection.selectedPageIds)
                                selection = selection.deselectAll()
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        ) {
                            Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Duplicate")
                        }
                        OutlinedButton(
                            onClick = {
                                val range = PageOperations.formatSelectedPageRange(pages, selection.selectedPageIds)
                                if (range.isNotEmpty()) {
                                    onBatchExportPages(range)
                                }
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        ) {
                            Icon(Icons.Filled.IosShare, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Export")
                        }
                        Button(
                            onClick = { selection = selection.deselectAll() },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Text("Done")
                        }
                    }
                }
            }

            if (displayedEntries.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = "No bookmarked pages yet. Tap the star/bookmark icon on any page.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                LazyVerticalGrid(
                    state = gridState,
                    columns = GridCells.Adaptive(minSize = 156.dp),
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .pointerInput(selectedTab, pages.size, selection.isSelecting) {
                            if (selectedTab != 0 || selection.isSelecting) return@pointerInput
                            detectDragGesturesAfterLongPress(
                                onDragStart = { offset ->
                                    val hit = gridState.layoutInfo.visibleItemsInfo.firstOrNull { item ->
                                        offset.x >= item.offset.x &&
                                            offset.x <= item.offset.x + item.size.width &&
                                            offset.y >= item.offset.y &&
                                            offset.y <= item.offset.y + item.size.height
                                    }
                                    draggingPageIndex = hit?.index
                                },
                                onDragEnd = { draggingPageIndex = null },
                                onDragCancel = { draggingPageIndex = null },
                                onDrag = { change, _ ->
                                    val from = draggingPageIndex ?: return@detectDragGesturesAfterLongPress
                                    val pos = change.position
                                    val target = gridState.layoutInfo.visibleItemsInfo.firstOrNull { item ->
                                        pos.x >= item.offset.x &&
                                            pos.x <= item.offset.x + item.size.width &&
                                            pos.y >= item.offset.y &&
                                            pos.y <= item.offset.y + item.size.height
                                    }?.index
                                    if (target != null && target != from) {
                                        change.consume()
                                        onReorderPage(from, target)
                                        draggingPageIndex = target
                                    }
                                },
                            )
                        },
                    contentPadding = PaddingValues(14.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    itemsIndexed(displayedEntries, key = { _, pair -> pair.second.id }) { _, (actualIdx, page) ->
                        val isSelected = selection.selectedPageIds.contains(page.id)
                        PageThumbnailCard(
                            page = page,
                            pageIndex = actualIdx,
                            totalPages = pages.size,
                            isCurrent = actualIdx == currentPageIndex,
                            isDragging = draggingPageIndex == actualIdx,
                            isSelected = isSelected,
                            isSelectingMode = selection.isSelecting,
                            allowReorder = selectedTab == 0 && !selection.isSelecting,
                            primaryPdfSource = primaryPdfSource,
                            pdfController = pdfController,
                            onTap = {
                                if (selection.isSelecting) {
                                    selection = selection.toggle(page.id)
                                } else {
                                    onJumpToPage(actualIdx)
                                }
                            },
                            onToggleSelect = { selection = selection.toggle(page.id) },
                            onMoveLeft = { onReorderPage(actualIdx, actualIdx - 1) },
                            onMoveRight = { onReorderPage(actualIdx, actualIdx + 1) },
                            onRotate = { onRotatePage(page.id) },
                            onDuplicate = { onDuplicatePage(page.id) },
                            onDelete = { onDeletePage(page.id) },
                            onToggleBookmark = { onToggleBookmark(page.id) },
                        )
                    }
                }
            }
        }
    }

    if (showDeleteAllGuardDialog) {
        val canKeepFirst = pages.size > 1
        AlertDialog(
            onDismissRequest = { showDeleteAllGuardDialog = false },
            title = { Text("Cannot Delete All Pages") },
            text = {
                Text(
                    if (canKeepFirst) {
                        "A document must keep at least 1 page. Would you like to keep Page 1 and move the other ${pages.size - 1} page(s) to Deleted Pages?"
                    } else {
                        "A document must keep at least 1 page."
                    },
                )
            },
            confirmButton = {
                if (canKeepFirst) {
                    Button(
                        onClick = {
                            showDeleteAllGuardDialog = false
                            onBatchDeletePages(selection.selectedPageIds, true)
                            selection = selection.deselectAll()
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    ) {
                        Text("Keep Page 1 & Delete Others")
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteAllGuardDialog = false }) {
                    Text(if (canKeepFirst) "Cancel" else "OK")
                }
            },
        )
    }
}

@Composable
private fun PageThumbnailCard(
    page: VirtualPage,
    pageIndex: Int,
    totalPages: Int,
    isCurrent: Boolean,
    isDragging: Boolean,
    isSelected: Boolean,
    isSelectingMode: Boolean,
    allowReorder: Boolean,
    primaryPdfSource: String?,
    pdfController: PdfDocumentController,
    onTap: () -> Unit,
    onToggleSelect: () -> Unit,
    onMoveLeft: () -> Unit,
    onMoveRight: () -> Unit,
    onRotate: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
    onToggleBookmark: () -> Unit,
) {
    var thumbBitmap by remember(page.id, page.rotation, page.pdfSourcePageIndex) {
        mutableStateOf<Bitmap?>(null)
    }
    val source = page.pdfSourcePath ?: primaryPdfSource
    val pdfIdx = page.pdfSourcePageIndex

    LaunchedEffect(source, pdfIdx, page.rotation) {
        thumbBitmap = if (source != null && pdfIdx != null) {
            pdfController.getOrRenderThumbnail(
                sourceUriOrPath = source,
                pdfPageIndex = pdfIdx,
                rotationDegrees = page.rotation,
                maxDimensionPx = 220,
            )
        } else {
            null
        }
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .border(
                width = if (isSelected || isDragging || isCurrent) 2.5.dp else 1.dp,
                color = when {
                    isSelected -> MaterialTheme.colorScheme.primary
                    isDragging -> MaterialTheme.colorScheme.tertiary
                    isCurrent -> MaterialTheme.colorScheme.secondary
                    else -> MaterialTheme.colorScheme.outlineVariant
                },
                shape = RoundedCornerShape(12.dp),
            )
            .clickable(onClick = onTap),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isSelected) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
            } else {
                MaterialTheme.colorScheme.surface
            },
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = if (isDragging) 8.dp else 2.dp),
    ) {
        Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val previewBg = if (pdfIdx != null) Color.White else Color(page.paperTint.backgroundArgb)
            val previewFg = if (pdfIdx == null && page.paperTint.isDark) Color(0xFFCBD5E1) else Color(0xFF64748B)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(0.75f)
                    .clip(RoundedCornerShape(8.dp))
                    .background(previewBg),
                contentAlignment = Alignment.Center,
            ) {
                val bmp = thumbBitmap
                if (bmp != null && !bmp.isRecycled) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "Page ${pageIndex + 1}",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            imageVector = if (pdfIdx != null) Icons.Filled.PictureAsPdf else Icons.Filled.Description,
                            contentDescription = null,
                            tint = previewFg,
                            modifier = Modifier.size(28.dp),
                        )
                        Text(
                            text = if (pdfIdx != null) "PDF" else page.templateType.displayName,
                            style = MaterialTheme.typography.labelSmall,
                            color = previewFg,
                        )
                    }
                }

                // Selection checkbox + Page number pill (top-start)
                Row(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Surface(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable(onClick = onToggleSelect),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.90f),
                        shape = RoundedCornerShape(6.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Icon(
                                imageVector = if (isSelected) Icons.Filled.CheckBox else Icons.Filled.CheckBoxOutlineBlank,
                                contentDescription = if (isSelected) "Deselect Page ${pageIndex + 1}" else "Select Page ${pageIndex + 1}",
                                tint = if (isSelected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = "${pageIndex + 1}",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            )
                        }
                    }
                }

                // Bookmark icon
                IconButton(
                    onClick = onToggleBookmark,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(32.dp),
                ) {
                    Icon(
                        imageVector = if (page.isBookmarked) Icons.Filled.Bookmark else Icons.Filled.BookmarkBorder,
                        contentDescription = "Bookmark",
                        tint = if (page.isBookmarked) Color(0xFFF59E0B) else Color(0xFF64748B),
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            // Action strip: Reorder, Rotate, Duplicate, Soft-delete (hidden during multi-select to keep cards clean)
            if (!isSelectingMode) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (allowReorder) {
                        IconButton(
                            onClick = onMoveLeft,
                            enabled = pageIndex > 0,
                            modifier = Modifier.size(28.dp),
                        ) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Move Earlier", modifier = Modifier.size(15.dp))
                        }
                        IconButton(
                            onClick = onMoveRight,
                            enabled = pageIndex < totalPages - 1,
                            modifier = Modifier.size(28.dp),
                        ) {
                            Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = "Move Later", modifier = Modifier.size(15.dp))
                        }
                    }
                    IconButton(onClick = onRotate, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.AutoMirrored.Filled.RotateRight, contentDescription = "Rotate 90°", modifier = Modifier.size(16.dp))
                    }
                    IconButton(onClick = onDuplicate, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Filled.ContentCopy, contentDescription = "Duplicate", modifier = Modifier.size(15.dp))
                    }
                    IconButton(
                        onClick = onDelete,
                        enabled = totalPages > 1,
                        modifier = Modifier.size(28.dp),
                    ) {
                        Icon(
                            Icons.Filled.Delete,
                            contentDescription = "Delete Page",
                            tint = if (totalPages > 1) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.25f),
                            modifier = Modifier.size(15.dp),
                        )
                    }
                }
            }
        }
    }
}

private enum class PendingExportAction {
    SAVE,
    SHARE,
}

/**
 * 3-Mode Export Dialog with Vector PDF output, Current Page PNG/JPG output,
 * Save to Storage (SAF), and Share / Open in PdfLab (FileProvider + ACTION_SEND).
 *
 * Strictly validates that any ready [ExportResult] matches the currently selected
 * [com.bodybth.notelab.core.pdf.ExportModeOption] so Full PDF / Pages PDF NEVER output an image.
 */
@Composable
fun ExportDialog(
    isPdfDocument: Boolean,
    currentPageNumber: Int,
    totalPages: Int,
    isExporting: Boolean,
    progressText: String?,
    exportResult: ExportResult?,
    onExportFullPdf: (includeAnnotations: Boolean) -> Unit,
    onExportRangePdf: (range: String, includeAnnotations: Boolean) -> Unit,
    onExportCurrentImage: (ImageExportFormat, scale: Float, includeAnnotations: Boolean) -> Unit,
    onSaveToStorage: (ExportResult) -> Unit,
    onShareToPdfLab: (ExportResult) -> Unit,
    onDismiss: () -> Unit,
    initialPageRange: String? = null,
    onClearExportResult: () -> Unit = {},
) {
    val canSelectPageRange = isPdfDocument || totalPages > 1
    var mode by remember(initialPageRange, totalPages) {
        mutableStateOf(
            com.bodybth.notelab.core.pdf.ExportModeRouter.defaultInitialMode(
                totalPages = if (canSelectPageRange) totalPages else 1,
                initialPageRange = initialPageRange,
            ),
        )
    }
    var rangeInput by remember(initialPageRange, totalPages) {
        mutableStateOf(initialPageRange?.takeIf { it.isNotBlank() } ?: "1-$totalPages")
    }
    var includeAnnotations by remember { mutableStateOf(true) }
    var imageFormat by remember { mutableStateOf(ImageExportFormat.PNG) }
    var imageScale by remember { mutableFloatStateOf(2f) }
    var pendingAction by remember { mutableStateOf<PendingExportAction?>(null) }
    var lastRequestedSpec by remember { mutableStateOf<com.bodybth.notelab.core.pdf.ExportRequestSpec?>(null) }

    val currentSpec = com.bodybth.notelab.core.pdf.ExportRequestSpec(
        mode = mode,
        rangeInput = rangeInput,
        includeAnnotations = includeAnnotations,
        imageFormat = imageFormat,
        imageScale = imageScale,
    )

    fun invalidateStaleResult() {
        pendingAction = null
        lastRequestedSpec = null
        onClearExportResult()
    }

    val rangeValidation = remember(rangeInput, totalPages) {
        PageRangeParser.parse(rangeInput, totalPages)
    }
    val canRunCurrentExport = !isExporting &&
        (mode != com.bodybth.notelab.core.pdf.ExportModeOption.RANGE_PDF || rangeValidation is PageRangeResult.Valid)

    val matchingExportResult = exportResult?.takeIf { result ->
        com.bodybth.notelab.core.pdf.ExportModeRouter.resultMatchesMode(result, mode, imageFormat) &&
            (lastRequestedSpec == null || lastRequestedSpec == currentSpec)
    }

    LaunchedEffect(matchingExportResult, isExporting, pendingAction) {
        val action = pendingAction ?: return@LaunchedEffect
        val ready = matchingExportResult ?: return@LaunchedEffect
        if (isExporting) return@LaunchedEffect
        pendingAction = null
        when (action) {
            PendingExportAction.SAVE -> onSaveToStorage(ready)
            PendingExportAction.SHARE -> onShareToPdfLab(ready)
        }
    }

    fun triggerExportForCurrentMode(followUpAction: PendingExportAction?) {
        if (!canRunCurrentExport) return
        val existing = matchingExportResult
        if (existing != null && followUpAction != null) {
            when (followUpAction) {
                PendingExportAction.SAVE -> onSaveToStorage(existing)
                PendingExportAction.SHARE -> onShareToPdfLab(existing)
            }
            return
        }
        lastRequestedSpec = currentSpec
        pendingAction = followUpAction
        when (mode) {
            com.bodybth.notelab.core.pdf.ExportModeOption.FULL_PDF ->
                onExportFullPdf(includeAnnotations)
            com.bodybth.notelab.core.pdf.ExportModeOption.RANGE_PDF ->
                onExportRangePdf(rangeInput, includeAnnotations)
            com.bodybth.notelab.core.pdf.ExportModeOption.CURRENT_IMAGE ->
                onExportCurrentImage(imageFormat, imageScale, includeAnnotations)
        }
    }

    AlertDialog(
        onDismissRequest = { if (!isExporting) onDismiss() },
        title = { Text(androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.export_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = mode == com.bodybth.notelab.core.pdf.ExportModeOption.FULL_PDF,
                        onClick = {
                            if (mode != com.bodybth.notelab.core.pdf.ExportModeOption.FULL_PDF) {
                                mode = com.bodybth.notelab.core.pdf.ExportModeOption.FULL_PDF
                                invalidateStaleResult()
                            }
                        },
                        label = { Text(androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.export_full_pdf)) },
                    )
                    if (canSelectPageRange && totalPages > 1) {
                        FilterChip(
                            selected = mode == com.bodybth.notelab.core.pdf.ExportModeOption.RANGE_PDF,
                            onClick = {
                                if (mode != com.bodybth.notelab.core.pdf.ExportModeOption.RANGE_PDF) {
                                    mode = com.bodybth.notelab.core.pdf.ExportModeOption.RANGE_PDF
                                    invalidateStaleResult()
                                }
                            },
                            label = { Text(androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.export_pages_pdf)) },
                        )
                    }
                    FilterChip(
                        selected = mode == com.bodybth.notelab.core.pdf.ExportModeOption.CURRENT_IMAGE,
                        onClick = {
                            if (mode != com.bodybth.notelab.core.pdf.ExportModeOption.CURRENT_IMAGE) {
                                mode = com.bodybth.notelab.core.pdf.ExportModeOption.CURRENT_IMAGE
                                invalidateStaleResult()
                            }
                        },
                        label = { Text(androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.export_page_image)) },
                    )
                }

                when (mode) {
                    com.bodybth.notelab.core.pdf.ExportModeOption.FULL_PDF -> {
                        Text(
                            text = "Exports all $totalPages page(s) as a lossless vector PDF preserving margins, rotations, and editable vector ink paths.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    com.bodybth.notelab.core.pdf.ExportModeOption.RANGE_PDF -> {
                        OutlinedTextField(
                            value = rangeInput,
                            onValueChange = {
                                rangeInput = it
                                invalidateStaleResult()
                            },
                            label = { Text(androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.export_page_range_label)) },
                            singleLine = true,
                            isError = rangeValidation is PageRangeResult.Invalid,
                            supportingText = {
                                when (rangeValidation) {
                                    is PageRangeResult.Valid ->
                                        Text("${rangeValidation.zeroBasedIndices.size} page(s) selected")
                                    is PageRangeResult.Invalid ->
                                        Text(rangeValidation.message)
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    com.bodybth.notelab.core.pdf.ExportModeOption.CURRENT_IMAGE -> {
                        Text(
                            text = "Exports Page $currentPageNumber as a crisp raster image.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ImageExportFormat.entries.forEach { fmt ->
                                FilterChip(
                                    selected = imageFormat == fmt,
                                    onClick = {
                                        if (imageFormat != fmt) {
                                            imageFormat = fmt
                                            invalidateStaleResult()
                                        }
                                    },
                                    label = { Text(fmt.name) },
                                )
                            }
                            FilterChip(
                                selected = imageScale == 1f,
                                onClick = {
                                    if (imageScale != 1f) {
                                        imageScale = 1f
                                        invalidateStaleResult()
                                    }
                                },
                                label = { Text("1x") },
                            )
                            FilterChip(
                                selected = imageScale == 2f,
                                onClick = {
                                    if (imageScale != 2f) {
                                        imageScale = 2f
                                        invalidateStaleResult()
                                    }
                                },
                                label = { Text("2x HD") },
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.export_include_annotations),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            text = if (includeAnnotations) "Export with all strokes" else "Original pages only (no ink)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = includeAnnotations,
                        onCheckedChange = {
                            includeAnnotations = it
                            invalidateStaleResult()
                        },
                    )
                }

                if (isExporting) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text(
                            text = progressText ?: "Exporting…",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }

                if (matchingExportResult != null && !isExporting) {
                    HorizontalDivider()
                    Text(
                        text = "Ready: ${matchingExportResult.suggestedFileName}",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.primary,
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        enabled = canRunCurrentExport,
                        onClick = { triggerExportForCurrentMode(PendingExportAction.SAVE) },
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Filled.SaveAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.action_save))
                    }
                    Button(
                        enabled = canRunCurrentExport,
                        onClick = { triggerExportForCurrentMode(PendingExportAction.SHARE) },
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Filled.IosShare, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.export_share_pdflab))
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(enabled = !isExporting, onClick = onDismiss) {
                Text(
                    androidx.compose.ui.res.stringResource(
                        if (matchingExportResult != null) {
                            com.bodybth.notelab.R.string.action_done
                        } else {
                            com.bodybth.notelab.R.string.action_cancel
                        },
                    ),
                )
            }
        },
    )
}

/**
 * Reusable dialog for "Change Template (Current Page)" and "Change New Page Template".
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ChangeTemplateDialog(
    title: String,
    subtitle: String,
    initialTemplate: PageTemplateType,
    initialTint: PaperTint,
    initialSpacing: TemplateSpacing,
    onApply: (PageTemplateType, PaperTint, TemplateSpacing) -> Unit,
    onDismiss: () -> Unit,
) {
    var selectedTemplate by remember { mutableStateOf(initialTemplate) }
    var selectedTint by remember { mutableStateOf(initialTint) }
    var selectedSpacing by remember { mutableStateOf(initialSpacing) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Text(
                    androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.add_page_template),
                    style = MaterialTheme.typography.labelLarge,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    PageTemplateType.entries.forEach { tpl ->
                        FilterChip(
                            selected = selectedTemplate == tpl,
                            onClick = { selectedTemplate = tpl },
                            label = { Text(tpl.displayName) },
                        )
                    }
                }

                Text(
                    androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.add_page_paper_tint),
                    style = MaterialTheme.typography.labelLarge,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    PaperTint.entries.forEach { tint ->
                        FilterChip(
                            selected = selectedTint == tint,
                            onClick = { selectedTint = tint },
                            leadingIcon = {
                                Box(
                                    modifier = Modifier
                                        .size(14.dp)
                                        .clip(CircleShape)
                                        .background(Color(tint.backgroundArgb))
                                        .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape),
                                )
                            },
                            label = { Text(tint.displayName.split(" ").last()) },
                        )
                    }
                }

                if (selectedTemplate != PageTemplateType.BLANK) {
                    Text(
                        androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.add_page_spacing),
                        style = MaterialTheme.typography.labelLarge,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TemplateSpacing.entries.forEach { sp ->
                            FilterChip(
                                selected = selectedSpacing == sp,
                                onClick = { selectedSpacing = sp },
                                label = { Text(sp.displayName) },
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { onApply(selectedTemplate, selectedTint, selectedSpacing) }) {
                Text(androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.action_apply))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.action_cancel))
            }
        },
    )
}

/**
 * Deleted Pages Trash Bin overlay for Notebooks and PDFs:
 * - Shows soft-deleted pages with deletion timestamp and lazy preview
 * - Actions: Restore (to original/nearest index with all ink & margins intact), Delete Permanently, Empty Trash
 */
@Composable
fun DeletedPagesScreen(
    deletedPages: List<VirtualPage>,
    primaryPdfSource: String?,
    pdfController: PdfDocumentController,
    onRestorePage: (String) -> Unit,
    onPermanentDeletePage: (String) -> Unit,
    onEmptyTrash: () -> Unit,
    onClose: () -> Unit,
) {
    var confirmEmptyTrash by remember { mutableStateOf(false) }
    var pendingPermanentDeleteId by remember { mutableStateOf<String?>(null) }
    val dateFmt = remember { SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()) }

    Surface(
        modifier = Modifier
            .fillMaxSize()
            .zIndex(19f),
        color = MaterialTheme.colorScheme.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Deleted Pages",
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                    )
                    Text(
                        text = "${deletedPages.size} trashed page(s) • Ink & margins preserved until permanently deleted",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (deletedPages.isNotEmpty()) {
                        OutlinedButton(
                            onClick = { confirmEmptyTrash = true },
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = MaterialTheme.colorScheme.error,
                            ),
                        ) {
                            Icon(Icons.Filled.DeleteForever, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Empty Trash")
                        }
                    }
                    IconButton(onClick = onClose) {
                        Icon(Icons.Filled.Close, contentDescription = "Close Deleted Pages")
                    }
                }
            }
            HorizontalDivider()

            if (deletedPages.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.DeleteOutline,
                            contentDescription = null,
                            modifier = Modifier.size(48.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                        )
                        Text(
                            text = "Trash is empty",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = "Pages you remove from Document Overview appear here so you can restore them anytime.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 180.dp),
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentPadding = PaddingValues(14.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(deletedPages, key = { it.id }) { page ->
                        var thumbBitmap by remember(page.id, page.rotation) { mutableStateOf<Bitmap?>(null) }
                        val source = page.pdfSourcePath ?: primaryPdfSource
                        val pdfIdx = page.pdfSourcePageIndex
                        LaunchedEffect(source, pdfIdx, page.rotation) {
                            thumbBitmap = if (source != null && pdfIdx != null) {
                                pdfController.getOrRenderThumbnail(
                                    sourceUriOrPath = source,
                                    pdfPageIndex = pdfIdx,
                                    rotationDegrees = page.rotation,
                                    maxDimensionPx = 200,
                                )
                            } else {
                                null
                            }
                        }

                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                val bg = if (pdfIdx != null) Color.White else Color(page.paperTint.backgroundArgb)
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .aspectRatio(0.8f)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(bg),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    val bmp = thumbBitmap
                                    if (bmp != null && !bmp.isRecycled) {
                                        Image(
                                            bitmap = bmp.asImageBitmap(),
                                            contentDescription = null,
                                            contentScale = ContentScale.Fit,
                                            modifier = Modifier.fillMaxSize(),
                                        )
                                    } else {
                                        Text(
                                            text = if (pdfIdx != null) "PDF Page ${pdfIdx + 1}" else page.templateType.displayName,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = if (pdfIdx == null && page.paperTint.isDark) Color(0xFFCBD5E1) else Color(0xFF64748B),
                                        )
                                    }
                                }

                                Text(
                                    text = "Was page ${page.orderIndex + 1}",
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                )
                                Text(
                                    text = page.deletedAt?.let { "Deleted ${dateFmt.format(Date(it))}" } ?: "Deleted",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Button(
                                        onClick = { onRestorePage(page.id) },
                                        modifier = Modifier.weight(1f),
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                                    ) {
                                        Icon(Icons.Filled.RestoreFromTrash, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Restore", style = MaterialTheme.typography.labelMedium)
                                    }
                                    IconButton(
                                        onClick = { pendingPermanentDeleteId = page.id },
                                        modifier = Modifier.size(36.dp),
                                    ) {
                                        Icon(
                                            Icons.Filled.DeleteForever,
                                            contentDescription = "Delete Permanently",
                                            tint = MaterialTheme.colorScheme.error,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (confirmEmptyTrash) {
        AlertDialog(
            onDismissRequest = { confirmEmptyTrash = false },
            title = { Text("Empty Deleted Pages?") },
            text = {
                Text(
                    "This permanently removes ${deletedPages.size} trashed page(s) and their ink files to reclaim storage. Your original external PDF files are never affected.",
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        confirmEmptyTrash = false
                        onEmptyTrash()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                ) {
                    Text("Empty Trash")
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmEmptyTrash = false }) { Text("Cancel") }
            },
        )
    }

    pendingPermanentDeleteId?.let { targetId ->
        AlertDialog(
            onDismissRequest = { pendingPermanentDeleteId = null },
            title = { Text("Delete Page Permanently?") },
            text = {
                Text("This page and its ink annotations cannot be recovered once permanently deleted.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        pendingPermanentDeleteId = null
                        onPermanentDeletePage(targetId)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingPermanentDeleteId = null }) { Text("Cancel") }
            },
        )
    }
}
