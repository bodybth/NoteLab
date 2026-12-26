package com.bodybth.notelab.feature.library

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Home
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.bodybth.notelab.core.model.Folder
import com.bodybth.notelab.core.model.LibraryQueryHelper
import com.bodybth.notelab.core.model.PageTemplateType
import com.bodybth.notelab.core.model.PaperSize
import com.bodybth.notelab.core.model.PaperTint
import com.bodybth.notelab.core.model.Tag
import com.bodybth.notelab.core.model.TemplateSpacing

private val FolderTagPalette = listOf(
    0xFF3B82F6.toInt(),
    0xFF10B981.toInt(),
    0xFFF59E0B.toInt(),
    0xFFEF4444.toInt(),
    0xFF8B5CF6.toInt(),
    0xFFEC4899.toInt(),
    0xFF06B6D4.toInt(),
    0xFF64748B.toInt(),
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NewNotebookDialog(
    defaultSize: PaperSize,
    defaultTemplate: PageTemplateType,
    defaultTint: PaperTint,
    defaultSpacing: TemplateSpacing,
    onConfirm: (
        title: String,
        size: PaperSize,
        template: PageTemplateType,
        tint: PaperTint,
        spacing: TemplateSpacing,
    ) -> Unit,
    onDismiss: () -> Unit,
) {
    var title by remember { mutableStateOf("") }
    var selectedSize by remember { mutableStateOf(defaultSize) }
    var selectedTemplate by remember { mutableStateOf(defaultTemplate) }
    var selectedTint by remember { mutableStateOf(defaultTint) }
    var selectedSpacing by remember { mutableStateOf(defaultSpacing) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New Notebook") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Notebook Title") },
                    placeholder = { Text("e.g. Thermal Physics Notes") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                Text("Page Size", style = MaterialTheme.typography.labelLarge)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    PaperSize.entries.forEach { sz ->
                        FilterChip(
                            selected = selectedSize == sz,
                            onClick = { selectedSize = sz },
                            label = { Text(sz.displayName) },
                        )
                    }
                }

                Text("Vector Template", style = MaterialTheme.typography.labelLarge)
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
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onConfirm(
                        title.ifBlank { "Untitled Notebook" },
                        selectedSize,
                        selectedTemplate,
                        selectedTint,
                        selectedSpacing,
                    )
                },
            ) {
                Text("Create")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
fun CreateFolderDialog(
    parentFolderName: String?,
    onConfirm: (name: String, colorArgb: Int) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var colorArgb by remember { mutableIntStateOf(FolderTagPalette.first()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(if (parentFolderName != null) "New Subfolder in $parentFolderName" else "New Folder")
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Folder Name") },
                    placeholder = { Text("e.g. Level 2") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                ColorDotPickerRow(selectedArgb = colorArgb, onSelect = { colorArgb = it })
            }
        },
        confirmButton = {
            Button(
                enabled = name.isNotBlank(),
                onClick = { onConfirm(name.trim(), colorArgb) },
            ) {
                Text("Create")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
fun CreateTagDialog(
    onConfirm: (name: String, colorArgb: Int) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var colorArgb by remember { mutableIntStateOf(FolderTagPalette[1]) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New Tag") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Tag Name") },
                    placeholder = { Text("e.g. Exam Review") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                ColorDotPickerRow(selectedArgb = colorArgb, onSelect = { colorArgb = it })
            }
        },
        confirmButton = {
            Button(
                enabled = name.isNotBlank(),
                onClick = { onConfirm(name.trim(), colorArgb) },
            ) {
                Text("Create")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
fun ManageDocumentTagsDialog(
    documentTitle: String,
    allTags: List<Tag>,
    initialSelectedTagIds: Set<String>,
    onCreateTag: (name: String, colorArgb: Int) -> Unit,
    onSave: (Set<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    var selectedIds by remember(initialSelectedTagIds) { mutableStateOf(initialSelectedTagIds) }
    var quickNewTagName by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Manage Tags") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = documentTitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    OutlinedTextField(
                        value = quickNewTagName,
                        onValueChange = { quickNewTagName = it },
                        label = { Text("Quick add tag") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(
                        enabled = quickNewTagName.isNotBlank(),
                        onClick = {
                            onCreateTag(quickNewTagName.trim(), FolderTagPalette[allTags.size % FolderTagPalette.size])
                            quickNewTagName = ""
                        },
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = "Add Tag")
                    }
                }

                HorizontalDivider()

                if (allTags.isEmpty()) {
                    Text(
                        text = "No tags yet. Create one above to organize your study notes.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    allTags.forEach { tag ->
                        val checked = selectedIds.contains(tag.id)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    selectedIds = if (checked) selectedIds - tag.id else selectedIds + tag.id
                                }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = {
                                    selectedIds = if (checked) selectedIds - tag.id else selectedIds + tag.id
                                },
                            )
                            Box(
                                modifier = Modifier
                                    .size(10.dp)
                                    .clip(CircleShape)
                                    .background(Color(tag.colorArgb)),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(tag.name, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { onSave(selectedIds) }) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
fun MoveToFolderDialog(
    documentTitle: String,
    currentFolderId: String?,
    allFolders: List<Folder>,
    onSelectFolder: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    // Flatten folder hierarchy with depth for clean tree display
    val flattened = remember(allFolders) {
        buildList {
            fun visit(parentId: String?, depth: Int) {
                for (child in LibraryQueryHelper.childFolders(allFolders, parentId)) {
                    add(child to depth)
                    visit(child.id, depth + 1)
                }
            }
            visit(null, 0)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Move to Folder") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = documentTitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 6.dp),
                )

                // Root (No Folder)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(
                            if (currentFolderId == null) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
                            else Color.Transparent,
                        )
                        .clickable { onSelectFolder(null) }
                        .padding(horizontal = 10.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Filled.Home, contentDescription = null, modifier = Modifier.size(18.dp))
                    Text(
                        "All Notes (Root)",
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                        modifier = Modifier.weight(1f),
                    )
                    if (currentFolderId == null) {
                        Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                }

                flattened.forEach { (folder, depth) ->
                    val isCurrent = currentFolderId == folder.id
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(
                                if (isCurrent) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
                                else Color.Transparent,
                            )
                            .clickable { onSelectFolder(folder.id) }
                            .padding(start = (10 + depth * 18).dp, end = 10.dp, top = 10.dp, bottom = 10.dp),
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
                            modifier = Modifier.weight(1f),
                        )
                        if (isCurrent) {
                            Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                        }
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

@Composable
private fun ColorDotPickerRow(
    selectedArgb: Int,
    onSelect: (Int) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        FolderTagPalette.forEach { argb ->
            val selected = argb == selectedArgb
            Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(Color(argb))
                    .border(
                        width = if (selected) 2.5.dp else 1.dp,
                        color = if (selected) MaterialTheme.colorScheme.onSurface else Color.Transparent,
                        shape = CircleShape,
                    )
                    .clickable { onSelect(argb) },
                contentAlignment = Alignment.Center,
            ) {
                if (selected) {
                    Icon(
                        Icons.Filled.Check,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        }
    }
}
