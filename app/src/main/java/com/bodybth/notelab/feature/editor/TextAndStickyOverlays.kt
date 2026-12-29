package com.bodybth.notelab.feature.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.FormatAlignLeft
import androidx.compose.material.icons.automirrored.filled.FormatAlignRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.FormatAlignCenter
import androidx.compose.material.icons.filled.FormatBold
import androidx.compose.material.icons.filled.FormatItalic
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.UnfoldLess
import androidx.compose.material.icons.filled.UnfoldMore
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalIconToggleButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.bodybth.notelab.core.model.StickyNoteElement
import com.bodybth.notelab.core.model.TextAlignment
import com.bodybth.notelab.core.model.TextElement
import kotlin.math.roundToInt

/**
 * Compact floating editor for rich [TextElement] text boxes (Arabic & English supported).
 * Provides font size (10–48 pt), Bold, Italic, Alignment (Left/Center/Right), Text Color
 * (connected to full [ColorPalettePopover]), optional translucent box fill, and wrap width.
 */
@Composable
fun TextBoxEditorDialog(
    initialElement: TextElement,
    recentColors: List<Int>,
    favoriteColors: List<Int>,
    onToggleFavoriteColor: (Int) -> Unit,
    onRecordRecentColor: (Int) -> Unit,
    onSave: (TextElement) -> Unit,
    onDelete: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    var draftText by remember(initialElement.id) { mutableStateOf(initialElement.text) }
    var fontSize by remember(initialElement.id) { mutableFloatStateOf(initialElement.fontSizeWorld.coerceIn(10f, 48f)) }
    var boxWidth by remember(initialElement.id) { mutableFloatStateOf(initialElement.widthWorld.coerceIn(100f, 640f)) }
    var colorArgb by remember(initialElement.id) { mutableIntStateOf(initialElement.colorArgb) }
    var isBold by remember(initialElement.id) { mutableStateOf(initialElement.isBold) }
    var isItalic by remember(initialElement.id) { mutableStateOf(initialElement.isItalic) }
    var alignment by remember(initialElement.id) { mutableStateOf(initialElement.alignment) }
    var backgroundColorArgb by remember(initialElement.id) { mutableIntStateOf(initialElement.backgroundColorArgb) }
    var showColorPicker by remember { mutableStateOf(false) }

    val boxTintSwatches = remember {
        listOf(
            0, // None
            0xB8FFFFFF.toInt(), // Soft White
            0xB8FFF9C4.toInt(), // Soft Yellow
            0xB8E3F2FD.toInt(), // Soft Blue
            0xB8E8F5E9.toInt(), // Soft Mint
            0xB8FCE4EC.toInt(), // Soft Rose
            0xB81E293B.toInt(), // Soft Dark
        )
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            tonalElevation = 8.dp,
            shadowElevation = 12.dp,
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .padding(16.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Text Box",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    )
                    IconButton(onClick = onDismiss, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Filled.Close, contentDescription = "Close", modifier = Modifier.size(18.dp))
                    }
                }

                OutlinedTextField(
                    value = draftText,
                    onValueChange = { draftText = it },
                    label = { Text("Text (English / العربية)") },
                    minLines = 3,
                    maxLines = 7,
                    modifier = Modifier.fillMaxWidth(),
                )

                // Formatting strip: Bold, Italic, Alignment, Color Picker
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FilledTonalIconToggleButton(
                        checked = isBold,
                        onCheckedChange = { isBold = it },
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(Icons.Filled.FormatBold, contentDescription = "Bold", modifier = Modifier.size(18.dp))
                    }
                    FilledTonalIconToggleButton(
                        checked = isItalic,
                        onCheckedChange = { isItalic = it },
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(Icons.Filled.FormatItalic, contentDescription = "Italic", modifier = Modifier.size(18.dp))
                    }
                    Spacer(Modifier.width(4.dp))
                    FilledTonalIconToggleButton(
                        checked = alignment == TextAlignment.LEFT,
                        onCheckedChange = { if (it) alignment = TextAlignment.LEFT },
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(Icons.AutoMirrored.Filled.FormatAlignLeft, contentDescription = "Align Left", modifier = Modifier.size(18.dp))
                    }
                    FilledTonalIconToggleButton(
                        checked = alignment == TextAlignment.CENTER,
                        onCheckedChange = { if (it) alignment = TextAlignment.CENTER },
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(Icons.Filled.FormatAlignCenter, contentDescription = "Align Center", modifier = Modifier.size(18.dp))
                    }
                    FilledTonalIconToggleButton(
                        checked = alignment == TextAlignment.RIGHT,
                        onCheckedChange = { if (it) alignment = TextAlignment.RIGHT },
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(Icons.AutoMirrored.Filled.FormatAlignRight, contentDescription = "Align Right", modifier = Modifier.size(18.dp))
                    }
                    Spacer(Modifier.weight(1f))
                    Surface(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { showColorPicker = true },
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(16.dp)
                                    .clip(CircleShape)
                                    .background(Color(colorArgb))
                                    .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape),
                            )
                            Icon(Icons.Filled.Palette, contentDescription = "Text Color", modifier = Modifier.size(16.dp))
                        }
                    }
                }

                // Font Size slider (10–48 pt)
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.text_font_size),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text(
                            "${fontSize.roundToInt()} pt",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Slider(
                        value = fontSize,
                        onValueChange = { fontSize = it },
                        valueRange = 10f..48f,
                        modifier = Modifier.height(30.dp),
                    )
                }

                // Wrap Width slider
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.text_box_width),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text(
                            "${boxWidth.roundToInt()} pt",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Slider(
                        value = boxWidth,
                        onValueChange = { boxWidth = it },
                        valueRange = 100f..640f,
                        modifier = Modifier.height(30.dp),
                    )
                }

                // Optional Background Box Fill swatches
                Text(
                    androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.text_bg_fill),
                    style = MaterialTheme.typography.bodySmall,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    boxTintSwatches.forEach { swatch ->
                        val selected = backgroundColorArgb == swatch
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(if (swatch == 0) Color.Transparent else Color(swatch))
                                .border(
                                    width = if (selected) 2.5.dp else 1.dp,
                                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                                    shape = CircleShape,
                                )
                                .clickable { backgroundColorArgb = swatch },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (swatch == 0) {
                                Text("∅", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }

                HorizontalDivider()

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (onDelete != null) {
                        TextButton(onClick = onDelete) {
                            Icon(
                                Icons.Filled.DeleteOutline,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                " ${androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.action_delete)}",
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    } else {
                        Spacer(Modifier.width(1.dp))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = onDismiss) {
                            Text(androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.action_cancel))
                        }
                        Button(
                            onClick = {
                                val updated = initialElement.withFormatting(
                                    text = draftText.trim(),
                                    fontSizeWorld = fontSize,
                                    widthWorld = boxWidth,
                                    colorArgb = colorArgb,
                                    isBold = isBold,
                                    isItalic = isItalic,
                                    alignment = alignment,
                                    backgroundColorArgb = backgroundColorArgb,
                                )
                                onSave(updated)
                            },
                        ) {
                            Text(androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.action_apply))
                        }
                    }
                }
            }
        }
    }

    if (showColorPicker) {
        Dialog(onDismissRequest = { showColorPicker = false }) {
            ColorPalettePopover(
                currentColorArgb = colorArgb,
                currentOpacity = 1f,
                recentColors = recentColors,
                favoriteColors = favoriteColors,
                onSelectColor = { picked ->
                    colorArgb = picked or (0xFF shl 24)
                    onRecordRecentColor(colorArgb)
                    showColorPicker = false
                },
                onOpacityChange = {},
                onToggleFavorite = onToggleFavoriteColor,
                onDismiss = { showColorPicker = false },
            )
        }
    }
}

/**
 * Floating colored sticky-note card opened via the on-canvas Edit (`✎`) button or double-tap.
 * Supports editing title/body, switching pastel note color, picking custom **Text Color**
 * (quick high-contrast swatches + full [ColorPalettePopover]), collapsing to pin, or deleting.
 */
@Composable
fun StickyNoteEditorDialog(
    note: StickyNoteElement,
    recentColors: List<Int> = emptyList(),
    favoriteColors: List<Int> = emptyList(),
    onToggleFavoriteColor: (Int) -> Unit = {},
    onRecordRecentColor: (Int) -> Unit = {},
    onSave: (StickyNoteElement) -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    var title by remember(note.id) { mutableStateOf(note.title) }
    var body by remember(note.id) { mutableStateOf(note.body) }
    var colorArgb by remember(note.id) { mutableIntStateOf(note.noteColorArgb) }
    var textColorArgb by remember(note.id) { mutableIntStateOf(note.textColorArgb) }
    var isCollapsed by remember(note.id) { mutableStateOf(note.isCollapsed) }
    var showTextColorPicker by remember { mutableStateOf(false) }

    val activeTextColor = Color(textColorArgb)
    val labelMutedColor = Color(0xFF334155)

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = Color(colorArgb),
            shadowElevation = 12.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .padding(16.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.tool_sticky_note),
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = activeTextColor,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        IconButton(
                            onClick = { isCollapsed = !isCollapsed },
                            modifier = Modifier.size(32.dp),
                        ) {
                            Icon(
                                imageVector = if (isCollapsed) Icons.Filled.UnfoldMore else Icons.Filled.UnfoldLess,
                                contentDescription = if (isCollapsed) "Expand on Canvas" else "Collapse to Pin",
                                tint = labelMutedColor,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                            Icon(
                                Icons.Filled.Close,
                                contentDescription = androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.action_close),
                                tint = labelMutedColor,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }

                // Pastel Note Background swatches
                Text(
                    androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.sticky_note_color),
                    style = MaterialTheme.typography.labelSmall,
                    color = labelMutedColor,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    StickyNoteElement.PRESET_COLORS.forEach { (_, swatch) ->
                        val selected = colorArgb == swatch
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(Color(swatch))
                                .border(
                                    width = if (selected) 2.5.dp else 1.dp,
                                    color = if (selected) Color(0xFF1F2328) else Color(0x661F2328),
                                    shape = CircleShape,
                                )
                                .clickable { colorArgb = swatch },
                        )
                    }
                }

                // High-contrast Text Color swatches + full ColorPalettePopover button
                Text(
                    androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.sticky_text_color),
                    style = MaterialTheme.typography.labelSmall,
                    color = labelMutedColor,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    StickyNoteElement.QUICK_TEXT_COLORS.forEach { (_, swatch) ->
                        val selected = (textColorArgb and 0x00FFFFFF) == (swatch and 0x00FFFFFF)
                        Box(
                            modifier = Modifier
                                .size(26.dp)
                                .clip(CircleShape)
                                .background(Color(swatch))
                                .border(
                                    width = if (selected) 2.5.dp else 1.dp,
                                    color = if (selected) MaterialTheme.colorScheme.primary else Color(0x881F2328),
                                    shape = CircleShape,
                                )
                                .clickable { textColorArgb = swatch },
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    Surface(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { showTextColorPicker = true },
                        color = Color(0x22000000),
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(14.dp)
                                    .clip(CircleShape)
                                    .background(activeTextColor)
                                    .border(1.dp, Color(0x881F2328), CircleShape),
                            )
                            Icon(
                                Icons.Filled.Palette,
                                contentDescription = androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.sticky_colors),
                                tint = Color(0xFF1F2328),
                                modifier = Modifier.size(15.dp),
                            )
                            Text(
                                androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.sticky_colors),
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFF1F2328),
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = {
                        Text(
                            androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.sticky_title_label),
                            color = labelMutedColor,
                        )
                    },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        color = activeTextColor,
                        fontWeight = FontWeight.SemiBold,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )

                OutlinedTextField(
                    value = body,
                    onValueChange = { body = it },
                    label = {
                        Text(
                            androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.sticky_notes_label),
                            color = labelMutedColor,
                        )
                    },
                    minLines = 4,
                    maxLines = 8,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = activeTextColor),
                    modifier = Modifier.fillMaxWidth(),
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onDelete) {
                        Icon(
                            Icons.Filled.DeleteOutline,
                            contentDescription = null,
                            tint = Color(0xFFB91C1C),
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            " ${androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.action_delete)}",
                            color = Color(0xFFB91C1C),
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                onSave(
                                    note.withContent(
                                        title = title.trim().ifBlank { "Note" },
                                        body = body,
                                        noteColorArgb = colorArgb,
                                        textColorArgb = textColorArgb,
                                        isCollapsed = true,
                                    ),
                                )
                            },
                        ) {
                            Text(
                                androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.sticky_collapse_pin),
                                color = Color(0xFF1F2328),
                            )
                        }
                        Button(
                            onClick = {
                                onSave(
                                    note.withContent(
                                        title = title.trim().ifBlank { "Note" },
                                        body = body,
                                        noteColorArgb = colorArgb,
                                        textColorArgb = textColorArgb,
                                        isCollapsed = isCollapsed,
                                    ),
                                )
                            },
                        ) {
                            Text(androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.action_save))
                        }
                    }
                }
            }
        }
    }

    if (showTextColorPicker) {
        Dialog(onDismissRequest = { showTextColorPicker = false }) {
            ColorPalettePopover(
                currentColorArgb = textColorArgb,
                currentOpacity = 1f,
                recentColors = recentColors,
                favoriteColors = favoriteColors,
                onSelectColor = { picked ->
                    textColorArgb = picked or (0xFF shl 24)
                    onRecordRecentColor(textColorArgb)
                    showTextColorPicker = false
                },
                onOpacityChange = {},
                onToggleFavorite = onToggleFavoriteColor,
                onDismiss = { showTextColorPicker = false },
            )
        }
    }
}
