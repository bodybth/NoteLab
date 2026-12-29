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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AllInclusive
import androidx.compose.material.icons.filled.Book
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.VerticalSplit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.bodybth.notelab.R
import com.bodybth.notelab.core.model.Document
import com.bodybth.notelab.core.model.DocumentMode
import com.bodybth.notelab.core.model.OpenTab

/**
 * StarNote-inspired slim document tab strip supporting strict tab virtualization & Split Screen.
 * Auto-shown when multiple tabs or Split Screen are active (or when user expands the tab strip).
 */
@Composable
fun EditorTabBar(
    tabs: List<OpenTab>,
    primaryDocId: String?,
    secondaryDocId: String?,
    splitEnabled: Boolean,
    applyStatusBarPadding: Boolean,
    lockedDocIds: Set<String> = emptySet(),
    onSelectTab: (OpenTab) -> Unit,
    onCloseTab: (String) -> Unit,
    onOpenNewTabPicker: () -> Unit,
    onCollapseBar: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.85f),
        tonalElevation = 2.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (applyStatusBarPadding) Modifier.statusBarsPadding().displayCutoutPadding() else Modifier,
                ),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(38.dp)
                    .padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    tabs.forEach { tab ->
                        val isPrimary = tab.documentId == primaryDocId
                        val isSecondary = splitEnabled && tab.documentId == secondaryDocId
                        val isActive = isPrimary || isSecondary
                        val isLocked = tab.documentId in lockedDocIds
                        val bgColor = when {
                            isPrimary -> MaterialTheme.colorScheme.surface
                            isSecondary -> MaterialTheme.colorScheme.secondaryContainer
                            else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                        }
                        val borderColor = when {
                            isPrimary -> MaterialTheme.colorScheme.primary
                            isSecondary -> MaterialTheme.colorScheme.secondary
                            else -> MaterialTheme.colorScheme.outlineVariant
                        }

                        Row(
                            modifier = Modifier
                                .height(30.dp)
                                .widthIn(min = 90.dp, max = 188.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(bgColor)
                                .border(
                                    width = if (isActive) 1.5.dp else 0.75.dp,
                                    color = borderColor,
                                    shape = RoundedCornerShape(8.dp),
                                )
                                .clickable { onSelectTab(tab) }
                                .padding(start = 8.dp, end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(
                                imageVector = if (isLocked) Icons.Filled.Lock else modeIcon(tab.mode),
                                contentDescription = if (isLocked) stringResource(R.string.library_locked_badge) else null,
                                tint = if (isActive || isLocked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = tab.title,
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                                ),
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (isSecondary && !isPrimary) {
                                Text(
                                    text = "R",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.secondary,
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .size(20.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable { onCloseTab(tab.documentId) },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Close,
                                    contentDescription = stringResource(R.string.tab_close),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(13.dp),
                                )
                            }
                        }
                    }
                }

                IconButton(
                    onClick = onOpenNewTabPicker,
                    modifier = Modifier.size(30.dp),
                ) {
                    Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.tab_open), modifier = Modifier.size(18.dp))
                }

                if (tabs.size <= 1 && !splitEnabled) {
                    IconButton(onClick = onCollapseBar, modifier = Modifier.size(26.dp)) {
                        Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.tab_hide_bar), modifier = Modifier.size(14.dp))
                    }
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}

/**
 * Lightweight Library Document Picker used to open a note in a new Tab or into Split Screen
 * (including opening the current document again for side-by-side multi-page viewing).
 * Clearly marks locked documents with a Lock badge; callers MUST authenticate locked documents
 * via [com.bodybth.notelab.core.security.SessionUnlockCache] before opening.
 */
@Composable
fun WorkspaceDocumentPickerDialog(
    title: String,
    documents: List<Document>,
    currentDocument: Document?,
    allowSplitSameDocument: Boolean,
    onPickDocument: (Document) -> Unit,
    onCreateQuickInfiniteCanvas: () -> Unit,
    onDismiss: () -> Unit,
) {
    var search by remember { mutableStateOf("") }
    val filtered = remember(documents, search) {
        val q = search.trim().lowercase()
        if (q.isEmpty()) documents else documents.filter { it.title.lowercase().contains(q) }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    placeholder = { Text(stringResource(R.string.picker_filter_notes)) },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                // Quick actions: Split Same Document or Create Scratch Infinite Canvas
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onCreateQuickInfiniteCanvas() },
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Filled.AllInclusive, contentDescription = null, modifier = Modifier.size(18.dp))
                        Text(
                            text = stringResource(R.string.picker_new_scratch_canvas),
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        )
                    }
                }

                if (allowSplitSameDocument && currentDocument != null) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onPickDocument(currentDocument) },
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(Icons.Filled.VerticalSplit, contentDescription = null, modifier = Modifier.size(18.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.picker_split_current_doc),
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                )
                                Text(
                                    text = currentDocument.title,
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (currentDocument.isLocked) {
                                Icon(
                                    imageVector = Icons.Filled.Lock,
                                    contentDescription = stringResource(R.string.library_locked_badge),
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                }

                HorizontalDivider()

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    items(filtered, key = { it.id }) { doc ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { onPickDocument(doc) }
                                .padding(horizontal = 8.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = if (doc.isLocked) Icons.Filled.Lock else modeIcon(doc.mode),
                                contentDescription = if (doc.isLocked) stringResource(R.string.library_locked_badge) else null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = doc.title,
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = if (doc.isLocked) {
                                        stringResource(R.string.library_locked_preview_hidden)
                                    } else {
                                        when (doc.mode) {
                                            DocumentMode.INFINITE_CANVAS -> stringResource(R.string.library_mode_canvas)
                                            DocumentMode.NOTEBOOK ->
                                                "${stringResource(R.string.library_mode_notebook)} • ${stringResource(R.string.library_pages_count, doc.pageCount)}"
                                            DocumentMode.PDF ->
                                                "${stringResource(R.string.library_mode_pdf)} • ${stringResource(R.string.library_pages_count, doc.pageCount)}"
                                        }
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (doc.isLocked) {
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                ) {
                                    Text(
                                        text = stringResource(R.string.library_locked_badge),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    )
                                }
                            } else {
                                Spacer(Modifier.width(4.dp))
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

private fun modeIcon(mode: DocumentMode) = when (mode) {
    DocumentMode.INFINITE_CANVAS -> Icons.Filled.AllInclusive
    DocumentMode.NOTEBOOK -> Icons.Filled.Book
    DocumentMode.PDF -> Icons.Filled.PictureAsPdf
}
