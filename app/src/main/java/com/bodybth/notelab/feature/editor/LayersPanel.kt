package com.bodybth.notelab.feature.editor

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MergeType
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Opacity
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.bodybth.notelab.core.model.Layer
import kotlin.math.roundToInt

/**
 * StarNote-style compact floating Layers panel anchored in the top-right corner of the canvas.
 *
 * Generates lightweight `96×96` live preview bitmaps lazily only while open, and recycles them
 * immediately on dismiss or refresh so zero extra RAM lingers on Tab A7.
 */
@Composable
fun LayersPanel(
    layers: List<Layer>,
    activeLayerId: String,
    refreshTick: Int,
    renderThumbnails: () -> Map<String, Bitmap>,
    onSelectLayer: (String) -> Unit,
    onAddLayer: () -> Unit,
    onRenameLayer: (String, String) -> Unit,
    onToggleVisibility: (String) -> Unit,
    onToggleLock: (String) -> Unit,
    onSetOpacity: (String, Float) -> Unit,
    onMoveLayer: (String, Int) -> Unit,
    onClearLayer: (String) -> Unit,
    onMergeDown: (String) -> Unit,
    onDeleteLayer: (String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // Render 96x96 thumbnails lazily and recycle immediately on dispose/recompute
    val thumbnails = remember(layers, refreshTick) { renderThumbnails() }
    DisposableEffect(thumbnails) {
        onDispose {
            thumbnails.values.forEach { bmp ->
                if (!bmp.isRecycled) bmp.recycle()
            }
        }
    }

    // Visual order: top layer (highest orderIndex) shown first
    val displayLayers = remember(layers) { layers.sortedByDescending { it.orderIndex } }

    var renamingLayer by remember { mutableStateOf<Layer?>(null) }
    var renameDraft by remember { mutableStateOf("") }
    var opacityLayer by remember { mutableStateOf<Layer?>(null) }
    var opacityDraft by remember { mutableFloatStateOf(1f) }

    Surface(
        modifier = modifier.width(278.dp),
        shape = RoundedCornerShape(16.dp),
        tonalElevation = 6.dp,
        shadowElevation = 12.dp,
        color = MaterialTheme.colorScheme.surface,
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "Layers (${layers.size}/${Layer.MAX_LAYERS_PER_PAGE})",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(
                        onClick = onAddLayer,
                        enabled = layers.size < Layer.MAX_LAYERS_PER_PAGE,
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(2.dp))
                        Text("Add", style = MaterialTheme.typography.labelMedium)
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Filled.Close, contentDescription = "Close Layers", modifier = Modifier.size(18.dp))
                    }
                }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(displayLayers, key = { it.id }) { layer ->
                    val isActive = layer.id == activeLayerId
                    val canMoveUp = layer.orderIndex < layers.lastIndex
                    val canMoveDown = layer.orderIndex > 0
                    val canMergeDown = layer.orderIndex > 0
                    val canDelete = layers.size > 1
                    var menuExpanded by remember(layer.id) { mutableStateOf(false) }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                if (isActive) {
                                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                                },
                            )
                            .border(
                                width = if (isActive) 1.5.dp else 1.dp,
                                color = if (isActive) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.outlineVariant
                                },
                                shape = RoundedCornerShape(10.dp),
                            )
                            .clickable { onSelectLayer(layer.id) }
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        // 96x96 thumbnail
                        val bmp = thumbnails[layer.id]
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(6.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (bmp != null && !bmp.isRecycled) {
                                Image(
                                    bitmap = bmp.asImageBitmap(),
                                    contentDescription = layer.name,
                                    modifier = Modifier.size(38.dp),
                                )
                            }
                        }

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = layer.name,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Medium,
                                ),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val opacityPct = (layer.opacity * 100f).roundToInt()
                            val stateTag = buildString {
                                append("$opacityPct%")
                                if (!layer.isVisible) append(" • Hidden")
                                if (layer.isLocked) append(" • Locked")
                            }
                            Text(
                                text = stateTag,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }

                        IconButton(
                            onClick = { onToggleVisibility(layer.id) },
                            modifier = Modifier.size(30.dp),
                        ) {
                            Icon(
                                imageVector = if (layer.isVisible) Icons.Filled.Visibility else Icons.Filled.VisibilityOff,
                                contentDescription = if (layer.isVisible) "Hide layer" else "Show layer",
                                tint = if (layer.isVisible) {
                                    MaterialTheme.colorScheme.onSurface
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                                },
                                modifier = Modifier.size(18.dp),
                            )
                        }

                        IconButton(
                            onClick = { onToggleLock(layer.id) },
                            modifier = Modifier.size(30.dp),
                        ) {
                            Icon(
                                imageVector = if (layer.isLocked) Icons.Filled.Lock else Icons.Filled.LockOpen,
                                contentDescription = if (layer.isLocked) "Unlock layer" else "Lock layer",
                                tint = if (layer.isLocked) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
                                },
                                modifier = Modifier.size(18.dp),
                            )
                        }

                        Box {
                            IconButton(
                                onClick = { menuExpanded = true },
                                modifier = Modifier.size(28.dp),
                            ) {
                                Icon(Icons.Filled.MoreVert, contentDescription = "Layer menu", modifier = Modifier.size(18.dp))
                            }
                            DropdownMenu(
                                expanded = menuExpanded,
                                onDismissRequest = { menuExpanded = false },
                            ) {
                                DropdownMenuItem(
                                    text = { Text(androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.action_rename)) },
                                    leadingIcon = { Icon(Icons.Filled.Edit, contentDescription = null) },
                                    onClick = {
                                        menuExpanded = false
                                        renamingLayer = layer
                                        renameDraft = layer.name
                                    },
                                )
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            androidx.compose.ui.res.stringResource(
                                                com.bodybth.notelab.R.string.layer_opacity_pct,
                                                (layer.opacity * 100).roundToInt(),
                                            ),
                                        )
                                    },
                                    leadingIcon = { Icon(Icons.Filled.Opacity, contentDescription = null) },
                                    onClick = {
                                        menuExpanded = false
                                        opacityLayer = layer
                                        opacityDraft = layer.opacity
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.layer_move_up)) },
                                    leadingIcon = { Icon(Icons.Filled.ArrowUpward, contentDescription = null) },
                                    enabled = canMoveUp,
                                    onClick = {
                                        menuExpanded = false
                                        onMoveLayer(layer.id, +1)
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.layer_move_down)) },
                                    leadingIcon = { Icon(Icons.Filled.ArrowDownward, contentDescription = null) },
                                    enabled = canMoveDown,
                                    onClick = {
                                        menuExpanded = false
                                        onMoveLayer(layer.id, -1)
                                    },
                                )
                                HorizontalDivider()
                                DropdownMenuItem(
                                    text = { Text(androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.layer_clear)) },
                                    leadingIcon = { Icon(Icons.Filled.CleaningServices, contentDescription = null) },
                                    onClick = {
                                        menuExpanded = false
                                        onClearLayer(layer.id)
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.layer_merge_down)) },
                                    leadingIcon = { Icon(Icons.AutoMirrored.Filled.MergeType, contentDescription = null) },
                                    enabled = canMergeDown,
                                    onClick = {
                                        menuExpanded = false
                                        onMergeDown(layer.id)
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.layer_delete)) },
                                    leadingIcon = { Icon(Icons.Filled.DeleteOutline, contentDescription = null) },
                                    enabled = canDelete,
                                    onClick = {
                                        menuExpanded = false
                                        onDeleteLayer(layer.id)
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // Rename Layer Dialog
    renamingLayer?.let { layer ->
        AlertDialog(
            onDismissRequest = { renamingLayer = null },
            title = { Text(androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.layer_rename_title)) },
            text = {
                OutlinedTextField(
                    value = renameDraft,
                    onValueChange = { renameDraft = it },
                    label = { Text(androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.layer_name_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onRenameLayer(layer.id, renameDraft)
                        renamingLayer = null
                    },
                ) {
                    Text(androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.action_save))
                }
            },
            dismissButton = {
                TextButton(onClick = { renamingLayer = null }) {
                    Text(androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.action_cancel))
                }
            },
        )
    }

    // Layer Opacity Dialog
    opacityLayer?.let { layer ->
        AlertDialog(
            onDismissRequest = { opacityLayer = null },
            title = {
                Text(
                    androidx.compose.ui.res.stringResource(
                        com.bodybth.notelab.R.string.layer_opacity_title,
                        layer.name,
                    ),
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "${(opacityDraft * 100).roundToInt()}%",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Slider(
                        value = opacityDraft,
                        onValueChange = { opacityDraft = it },
                        valueRange = 0.05f..1.0f,
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onSetOpacity(layer.id, opacityDraft)
                        opacityLayer = null
                    },
                ) {
                    Text(androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.action_apply))
                }
            },
            dismissButton = {
                TextButton(onClick = { opacityLayer = null }) {
                    Text(androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.action_cancel))
                }
            },
        )
    }
}
