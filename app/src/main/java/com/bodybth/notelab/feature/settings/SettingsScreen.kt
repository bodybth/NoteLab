package com.bodybth.notelab.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.DashboardCustomize
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.Whatshot
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.bodybth.notelab.core.engine.MemorySnapshot
import com.bodybth.notelab.core.model.DockEdge
import com.bodybth.notelab.core.model.PdfRenderQuality
import com.bodybth.notelab.core.model.UserSettings
import com.bodybth.notelab.core.model.WristGuardEdge
import kotlin.math.roundToInt

private enum class SettingsSection(
    val title: String,
    val icon: ImageVector,
) {
    TOUCH_STYLUS("Touch & Stylus", Icons.Filled.TouchApp),
    TOOLBAR_LAYOUT("Toolbar & Layout", Icons.Filled.DashboardCustomize),
    DOCUMENT("Document", Icons.Filled.Description),
    PERFORMANCE_DEBUG("Performance & Debug", Icons.Filled.Speed),
}

/**
 * Split-pane Settings screen (left navigation rail + right detail pane on wide screens,
 * smoothly adapting to top scrollable tabs on narrow portrait phones).
 */
@Composable
fun SettingsScreen(
    settings: UserSettings,
    memorySnapshot: MemorySnapshot,
    onUpdateSettings: ((UserSettings) -> UserSettings) -> Unit,
    onRunStressTest: (() -> Unit)? = null,
    onClearTileCache: (() -> Unit)? = null,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var activeSection by remember { mutableStateOf(SettingsSection.TOUCH_STYLUS) }

    Surface(
        modifier = modifier
            .fillMaxSize()
            .zIndex(20f),
        color = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding(),
        ) {
            // Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "Settings",
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                )
                IconButton(onClick = onClose) {
                    Icon(Icons.Filled.Close, contentDescription = "Close Settings")
                }
            }
            HorizontalDivider()

            BoxWithConstraints(modifier = Modifier.weight(1f)) {
                val isWide = maxWidth >= 600.dp

                if (isWide) {
                    Row(modifier = Modifier.fillMaxSize()) {
                        // Left Navigation Rail
                        Column(
                            modifier = Modifier
                                .width(220.dp)
                                .fillMaxHeight()
                                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            SettingsSection.entries.forEach { section ->
                                val selected = section == activeSection
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(
                                            if (selected) MaterialTheme.colorScheme.primaryContainer
                                            else Color.Transparent,
                                        )
                                        .clickable { activeSection = section }
                                        .padding(horizontal = 12.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Icon(
                                        imageVector = section.icon,
                                        contentDescription = null,
                                        tint = if (selected) {
                                            MaterialTheme.colorScheme.onPrimaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        modifier = Modifier.size(20.dp),
                                    )
                                    Text(
                                        text = section.title,
                                        style = MaterialTheme.typography.bodyMedium.copy(
                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                        ),
                                        color = if (selected) {
                                            MaterialTheme.colorScheme.onPrimaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        },
                                    )
                                }
                            }
                        }

                        VerticalDivider()

                        // Right Detail Pane
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .verticalScroll(rememberScrollState())
                                .padding(20.dp),
                        ) {
                            SettingsDetailPane(
                                section = activeSection,
                                settings = settings,
                                memorySnapshot = memorySnapshot,
                                onUpdateSettings = onUpdateSettings,
                                onRunStressTest = onRunStressTest,
                                onClearTileCache = onClearTileCache,
                            )
                        }
                    }
                } else {
                    Column(modifier = Modifier.fillMaxSize()) {
                        ScrollableTabRow(
                            selectedTabIndex = activeSection.ordinal,
                            edgePadding = 12.dp,
                        ) {
                            SettingsSection.entries.forEach { section ->
                                Tab(
                                    selected = section == activeSection,
                                    onClick = { activeSection = section },
                                    text = { Text(section.title) },
                                )
                            }
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState())
                                .padding(16.dp),
                        ) {
                            SettingsDetailPane(
                                section = activeSection,
                                settings = settings,
                                memorySnapshot = memorySnapshot,
                                onUpdateSettings = onUpdateSettings,
                                onRunStressTest = onRunStressTest,
                                onClearTileCache = onClearTileCache,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsDetailPane(
    section: SettingsSection,
    settings: UserSettings,
    memorySnapshot: MemorySnapshot,
    onUpdateSettings: ((UserSettings) -> UserSettings) -> Unit,
    onRunStressTest: (() -> Unit)?,
    onClearTileCache: (() -> Unit)?,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = section.title,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        )

        when (section) {
            SettingsSection.TOUCH_STYLUS -> {
                SettingSliderRow(
                    title = "Anti-Palm-Jump Grace Window",
                    subtitle = "2nd finger within this window switches to Pan/Zoom; after this, palm touches are ignored.",
                    valueLabel = "${settings.antiPalmGraceMs} ms",
                    value = settings.antiPalmGraceMs.toFloat(),
                    range = 30f..200f,
                    onValueChange = { v -> onUpdateSettings { it.copy(antiPalmGraceMs = v.roundToInt().toLong()) } },
                )

                SettingSliderRow(
                    title = "Anti-Palm Commit Distance",
                    subtitle = "Stroke movement threshold before locking out secondary palm pointers.",
                    valueLabel = "${settings.antiPalmDistanceDp.roundToInt()} dp",
                    value = settings.antiPalmDistanceDp,
                    range = 4f..28f,
                    onValueChange = { v -> onUpdateSettings { it.copy(antiPalmDistanceDp = v) } },
                )

                SettingToggleRow(
                    title = "Zoom Lock Also Locks Pan",
                    subtitle = "When enabled, Zoom Lock freezes both zoom scale and viewport panning.",
                    checked = settings.zoomLockBlocksPan,
                    onCheckedChange = { c -> onUpdateSettings { it.copy(zoomLockBlocksPan = c) } },
                )

                SettingToggleRow(
                    title = "Adaptive Stroke Width (Default)",
                    subtitle = "Balances perceived stroke width across zoom levels for drawing tools.",
                    checked = settings.adaptiveStrokeWidthDefault,
                    onCheckedChange = { c ->
                        onUpdateSettings {
                            it.copy(
                                adaptiveStrokeWidthDefault = c,
                                penConfig = it.penConfig.copy(adaptiveWidth = c),
                                pencilConfig = it.pencilConfig.copy(adaptiveWidth = c),
                                highlighterConfig = it.highlighterConfig.copy(adaptiveWidth = c),
                            )
                        }
                    },
                )

                HorizontalDivider()

                Text("Wrist Guard Edge", style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    WristGuardEdge.entries.forEach { edge ->
                        FilterChip(
                            selected = settings.wristGuardEdge == edge,
                            onClick = { onUpdateSettings { it.copy(wristGuardEdge = edge) } },
                            label = { Text(edge.name.lowercase().replaceFirstChar(Char::uppercase)) },
                        )
                    }
                }

                SettingSliderRow(
                    title = "Wrist Guard Opacity",
                    subtitle = "Adjust visibility of the translucent palm shield.",
                    valueLabel = "${(settings.wristGuardOpacity * 100).roundToInt()}%",
                    value = settings.wristGuardOpacity,
                    range = 0.15f..0.75f,
                    onValueChange = { v -> onUpdateSettings { it.copy(wristGuardOpacity = v) } },
                )
            }

            SettingsSection.TOOLBAR_LAYOUT -> {
                Text("Main Toolbar Dock Position", style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DockEdge.entries.forEach { edge ->
                        FilterChip(
                            selected = settings.toolbarEdge == edge,
                            onClick = { onUpdateSettings { it.copy(toolbarEdge = edge) } },
                            label = { Text(edge.name.lowercase().replaceFirstChar(Char::uppercase)) },
                        )
                    }
                }

                SettingToggleRow(
                    title = "Show Floating Pen Dock",
                    subtitle = "Independent draggable capsule that automatically switches Horizontal / Vertical near screen edges.",
                    checked = settings.showFloatingPenDock,
                    onCheckedChange = { c -> onUpdateSettings { it.copy(showFloatingPenDock = c) } },
                )
            }

            SettingsSection.DOCUMENT -> {
                SettingToggleRow(
                    title = "Free movement of paper",
                    subtitle = "When OFF (default), PDF pages fit tightly with straight vertical scrolling and zero sideways drift. Turn ON for free overscroll space around pages.",
                    checked = settings.freeMovementOfPaper,
                    onCheckedChange = { c -> onUpdateSettings { it.copy(freeMovementOfPaper = c) } },
                )

                SettingToggleRow(
                    title = "Dark Canvas Background",
                    subtitle = "Switch infinite canvas between light warm paper and dark charcoal.",
                    checked = settings.darkCanvasBackground,
                    onCheckedChange = { c -> onUpdateSettings { it.copy(darkCanvasBackground = c) } },
                )

                SettingSliderRow(
                    title = "Minimum Zoom",
                    subtitle = "Furthest zoom-out scale allowed on the canvas.",
                    valueLabel = "%.2fx".format(settings.minZoom),
                    value = settings.minZoom,
                    range = 0.15f..0.75f,
                    onValueChange = { v -> onUpdateSettings { it.copy(minZoom = v) } },
                )

                SettingSliderRow(
                    title = "Maximum Zoom",
                    subtitle = "Deepest zoom-in scale allowed on the canvas.",
                    valueLabel = "%.1fx".format(settings.maxZoom),
                    value = settings.maxZoom,
                    range = 3.0f..12.0f,
                    onValueChange = { v -> onUpdateSettings { it.copy(maxZoom = v) } },
                )
            }

            SettingsSection.PERFORMANCE_DEBUG -> {
                SettingToggleRow(
                    title = "Debug Performance Overlay",
                    subtitle = "Display live Input→Draw latency, Frame p50/p95, culling stats, Ink & PDF TileCache RAM.",
                    checked = settings.showPerformanceOverlay,
                    onCheckedChange = { c -> onUpdateSettings { it.copy(showPerformanceOverlay = c) } },
                )

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "PDF Render Quality",
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                    )
                    Text(
                        text = "Compare crisp ARGB_8888 diagrams against lower-RAM RGB_565 tiles on 3GB devices.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = settings.pdfRenderQuality == PdfRenderQuality.HIGH_ARGB_8888,
                            onClick = {
                                onUpdateSettings { it.copy(pdfRenderQuality = PdfRenderQuality.HIGH_ARGB_8888) }
                            },
                            label = { Text("High Quality (ARGB_8888)") },
                        )
                        FilterChip(
                            selected = settings.pdfRenderQuality == PdfRenderQuality.MEMORY_SAVER_RGB_565,
                            onClick = {
                                onUpdateSettings { it.copy(pdfRenderQuality = PdfRenderQuality.MEMORY_SAVER_RGB_565) }
                            },
                            label = { Text("Memory Saver (RGB_565)") },
                        )
                    }
                }

                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                    ),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = "Memory Governor Status",
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        )
                        Text(
                            text = "Device Heap Class: ${memorySnapshot.deviceMemoryClassMb} MB" +
                                if (memorySnapshot.isLowRamDevice) " (Low-RAM Tier)" else "",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text(
                            text = "Java Heap: %.1f / %.0f MB".format(
                                memorySnapshot.heapUsedMb,
                                memorySnapshot.heapMaxMb,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text(
                            text = "Ink TileCache: %.1f / %.0f MB  •  Pooled: ${memorySnapshot.pooledBitmapCount}".format(
                                memorySnapshot.tileCacheUsedMb,
                                memorySnapshot.tileCacheBudgetMb,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text(
                            text = "PDF TileCache: ${memorySnapshot.pdfTileCount} tiles (%.1f / %.0f MB) [%s]".format(
                                memorySnapshot.pdfTileUsedMb,
                                memorySnapshot.pdfTileBudgetMb,
                                memorySnapshot.pdfBitmapConfig,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Button(
                        onClick = { onRunStressTest?.invoke() },
                        enabled = onRunStressTest != null,
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Filled.Whatshot, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Stress Test: 5,000 Strokes")
                    }
                    OutlinedButton(
                        onClick = { onClearTileCache?.invoke() },
                        enabled = onClearTileCache != null,
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Filled.CleaningServices, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Clear Tile Cache")
                    }
                }
                if (onRunStressTest == null) {
                    Text(
                        text = "Open any canvas to run the 5,000-stroke stress test or clear active tiles.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium))
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun SettingSliderRow(
    title: String,
    subtitle: String,
    valueLabel: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium))
            Text(
                valueLabel,
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.primary,
            )
        }
        Text(
            subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(4.dp))
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onValueChange,
            valueRange = range,
        )
    }
}
