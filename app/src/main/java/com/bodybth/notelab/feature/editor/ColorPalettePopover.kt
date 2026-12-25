package com.bodybth.notelab.feature.editor

import android.graphics.Color as AndroidColor
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

private val BASIC_SWATCHES = listOf(
    0xFF000000.toInt(),
    0xFF1A1C1E.toInt(),
    0xFF424242.toInt(),
    0xFF757575.toInt(),
    0xFFBDBDBD.toInt(),
    0xFFFFFFFF.toInt(),
)

private val SHADE_ROWS: List<Pair<String, List<Int>>> = listOf(
    "Red" to listOf(0xFFFFCDD2.toInt(), 0xFFEF9A9A.toInt(), 0xFFE57373.toInt(), 0xFFE53935.toInt(), 0xFFC62828.toInt(), 0xFF8E0000.toInt()),
    "Orange" to listOf(0xFFFFE0B2.toInt(), 0xFFFFCC80.toInt(), 0xFFFFB74D.toInt(), 0xFFFB8C00.toInt(), 0xFFEF6C00.toInt(), 0xFFB53D00.toInt()),
    "Yellow" to listOf(0xFFFFF9C4.toInt(), 0xFFFFF59D.toInt(), 0xFFFFEE58.toInt(), 0xFFFDD835.toInt(), 0xFFF9A825.toInt(), 0xFFC17900.toInt()),
    "Green" to listOf(0xFFC8E6C9.toInt(), 0xFFA5D6A7.toInt(), 0xFF66BB6A.toInt(), 0xFF43A047.toInt(), 0xFF2E7D32.toInt(), 0xFF1B5E20.toInt()),
    "Blue" to listOf(0xFFBBDEFB.toInt(), 0xFF90CAF9.toInt(), 0xFF42A5F5.toInt(), 0xFF1E88E5.toInt(), 0xFF1565C0.toInt(), 0xFF0D47A1.toInt()),
    "Purple" to listOf(0xFFE1BEE7.toInt(), 0xFFCE93D8.toInt(), 0xFFAB47BC.toInt(), 0xFF8E24AA.toInt(), 0xFF6A1B9A.toInt(), 0xFF4A148C.toInt()),
    "Pink" to listOf(0xFFF8BBD0.toInt(), 0xFFF48FB1.toInt(), 0xFFEC407A.toInt(), 0xFFD81B60.toInt(), 0xFFAD1457.toInt(), 0xFF880E4F.toInt()),
)

/**
 * Rich Color Palette Popover featuring:
 * - Basics + 7 full color shade rows (light -> dark)
 * - Interactive HSV 2D Saturation/Value pad + Hue slider + Hex `#RRGGBB` input
 * - Opacity slider (10%-100%)
 * - Persisted Recent Colors & Favorite Colors rows
 */
@Composable
fun ColorPalettePopover(
    currentColorArgb: Int,
    currentOpacity: Float,
    recentColors: List<Int>,
    favoriteColors: List<Int>,
    onSelectColor: (Int) -> Unit,
    onOpacityChange: (Float) -> Unit,
    onToggleFavorite: (Int) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    val opaqueCurrent = currentColorArgb or (0xFF shl 24)
    val isFavorite = favoriteColors.any { (it and 0x00FFFFFF) == (opaqueCurrent and 0x00FFFFFF) }

    val hsvInit = remember(opaqueCurrent) {
        FloatArray(3).also { AndroidColor.colorToHSV(opaqueCurrent, it) }
    }
    var hue by remember { mutableFloatStateOf(hsvInit[0]) }
    var sat by remember { mutableFloatStateOf(hsvInit[1]) }
    var value by remember { mutableFloatStateOf(hsvInit[2]) }
    var hexInput by remember { mutableStateOf(formatHex(opaqueCurrent)) }

    LaunchedEffect(opaqueCurrent) {
        val hsv = FloatArray(3)
        AndroidColor.colorToHSV(opaqueCurrent, hsv)
        hue = hsv[0]
        sat = hsv[1]
        value = hsv[2]
        hexInput = formatHex(opaqueCurrent)
    }

    val selectAndClose: (Int) -> Unit = { argb ->
        onSelectColor(argb)
        onDismiss()
    }

    Surface(
        modifier = modifier.width(340.dp),
        shape = RoundedCornerShape(18.dp),
        tonalElevation = 8.dp,
        shadowElevation = 12.dp,
        color = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .padding(14.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(26.dp)
                            .clip(CircleShape)
                            .background(Color(opaqueCurrent).copy(alpha = currentOpacity))
                            .border(1.5.dp, MaterialTheme.colorScheme.outline, CircleShape),
                    )
                    Text(
                        text = "Color Palette",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = { onToggleFavorite(opaqueCurrent) },
                        modifier = Modifier.size(32.dp),
                    ) {
                        Icon(
                            imageVector = if (isFavorite) Icons.Filled.Star else Icons.Outlined.StarBorder,
                            contentDescription = "Favorite Color",
                            tint = if (isFavorite) Color(0xFFF59E0B) else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Filled.Close, contentDescription = "Close", modifier = Modifier.size(18.dp))
                    }
                }
            }

            TabRow(selectedTabIndex = selectedTab) {
                Tab(selected = selectedTab == 0, onClick = { selectedTab = 0 }, text = { Text("Swatches") })
                Tab(selected = selectedTab == 1, onClick = { selectedTab = 1 }, text = { Text("HSV / Hex") })
            }

            if (selectedTab == 0) {
                Text("Basics", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                SwatchRow(colors = BASIC_SWATCHES, selectedArgb = opaqueCurrent, onSelect = selectAndClose)

                SHADE_ROWS.forEach { (_, rowColors) ->
                    SwatchRow(colors = rowColors, selectedArgb = opaqueCurrent, onSelect = selectAndClose)
                }
            } else {
                // 2D Saturation / Value Picker Pad
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(150.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                        .pointerInput(hue) {
                            detectTapGestures { offset ->
                                val s = (offset.x / size.width).coerceIn(0f, 1f)
                                val v = (1f - offset.y / size.height).coerceIn(0f, 1f)
                                sat = s
                                value = v
                                val argb = AndroidColor.HSVToColor(floatArrayOf(hue, s, v))
                                hexInput = formatHex(argb)
                                onSelectColor(argb)
                            }
                        }
                        .pointerInput(hue) {
                            detectDragGestures { change, _ ->
                                change.consume()
                                val s = (change.position.x / size.width).coerceIn(0f, 1f)
                                val v = (1f - change.position.y / size.height).coerceIn(0f, 1f)
                                sat = s
                                value = v
                                val argb = AndroidColor.HSVToColor(floatArrayOf(hue, s, v))
                                hexInput = formatHex(argb)
                                onSelectColor(argb)
                            }
                        },
                ) {
                    val pureHueColor = Color(AndroidColor.HSVToColor(floatArrayOf(hue, 1f, 1f)))
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        drawRect(brush = Brush.horizontalGradient(listOf(Color.White, pureHueColor)))
                        drawRect(brush = Brush.verticalGradient(listOf(Color.Transparent, Color.Black)))
                        val cx = sat * size.width
                        val cy = (1f - value) * size.height
                        drawCircle(
                            color = Color.White,
                            radius = 9.dp.toPx(),
                            center = Offset(cx, cy),
                            style = Stroke(width = 2.5.dp.toPx()),
                        )
                        drawCircle(
                            color = Color.Black,
                            radius = 10.dp.toPx(),
                            center = Offset(cx, cy),
                            style = Stroke(width = 1.dp.toPx()),
                        )
                    }
                }

                // Hue Slider
                Column {
                    Text("Hue (${hue.roundToInt()}°)", style = MaterialTheme.typography.labelSmall)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(14.dp)
                            .clip(RoundedCornerShape(7.dp))
                            .background(
                                Brush.horizontalGradient(
                                    listOf(
                                        Color.Red,
                                        Color.Yellow,
                                        Color.Green,
                                        Color.Cyan,
                                        Color.Blue,
                                        Color.Magenta,
                                        Color.Red,
                                    ),
                                ),
                            ),
                    )
                    Slider(
                        value = hue,
                        onValueChange = { nextHue ->
                            hue = nextHue
                            val argb = AndroidColor.HSVToColor(floatArrayOf(nextHue, sat, value))
                            hexInput = formatHex(argb)
                            onSelectColor(argb)
                        },
                        valueRange = 0f..360f,
                        modifier = Modifier.height(30.dp),
                    )
                }

                // Hex input + Apply button to confirm & auto-close
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = hexInput,
                        onValueChange = { text ->
                            val cleaned = text.uppercase().take(7)
                            hexInput = cleaned
                            parseHexColor(cleaned)?.let { parsed ->
                                onSelectColor(parsed)
                            }
                        },
                        label = { Text("Hex (#RRGGBB)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    androidx.compose.material3.Button(
                        onClick = {
                            val chosen = parseHexColor(hexInput)
                                ?: AndroidColor.HSVToColor(floatArrayOf(hue, sat, value))
                            selectAndClose(chosen)
                        },
                    ) {
                        Text("Apply")
                    }
                }
            }

            LabeledSlider(
                label = "Opacity",
                valueText = "${(currentOpacity * 100).roundToInt()}%",
                value = currentOpacity.coerceIn(0.10f, 1.0f),
                range = 0.10f..1.0f,
                onValueChange = onOpacityChange,
            )

            if (recentColors.isNotEmpty()) {
                Text("Recent", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                SwatchRow(colors = recentColors.take(8), selectedArgb = opaqueCurrent, onSelect = selectAndClose)
            }

            if (favoriteColors.isNotEmpty()) {
                Text("Favorites", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                SwatchRow(colors = favoriteColors.take(8), selectedArgb = opaqueCurrent, onSelect = selectAndClose)
            }
        }
    }
}

@Composable
private fun SwatchRow(
    colors: List<Int>,
    selectedArgb: Int,
    onSelect: (Int) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        colors.forEach { argb ->
            val selected = (argb and 0x00FFFFFF) == (selectedArgb and 0x00FFFFFF)
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(Color(argb or (0xFF shl 24)))
                    .border(
                        width = if (selected) 2.5.dp else 1.dp,
                        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                        shape = CircleShape,
                    )
                    .clickable { onSelect(argb or (0xFF shl 24)) },
            )
        }
    }
}

private fun formatHex(argb: Int): String =
    "#%06X".format(argb and 0x00FFFFFF)

private fun parseHexColor(text: String): Int? {
    val clean = text.removePrefix("#")
    if (clean.length != 6) return null
    val rgb = clean.toIntOrNull(16) ?: return null
    return rgb or (0xFF shl 24)
}
