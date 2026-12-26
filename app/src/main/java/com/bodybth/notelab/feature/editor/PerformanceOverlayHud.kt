package com.bodybth.notelab.feature.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bodybth.notelab.core.engine.PerformanceSnapshot
import java.util.Locale

/**
 * Lightweight, toggleable real-time Performance Measurement HUD (off by default).
 * Displays latency, frame p50/p95 & jank %, culled strokes, Java Heap, Ink TileCache,
 * and active PDF TileCache count/bytes + Bitmap.Config (`ARGB_8888` / `RGB_565`).
 */
@Composable
fun PerformanceOverlayHud(
    snapshot: PerformanceSnapshot,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        color = Color(0xCC0D1117),
        shadowElevation = 4.dp,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = "NoteLab Perf HUD",
                color = Color(0xFF58A6FF),
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
            )
            PerfLine("Input→Draw", String.format(Locale.US, "%.1f ms", snapshot.inputToDrawLatencyMs))
            PerfLine(
                "Frame p50/p95",
                String.format(
                    Locale.US,
                    "%.1f / %.1f ms (jank %.1f%%)",
                    snapshot.frameP50Ms,
                    snapshot.frameP95Ms,
                    snapshot.jankPercent,
                ),
            )
            PerfLine(
                "Strokes",
                "${snapshot.visibleStrokes} vis / ${snapshot.totalStrokes} total",
            )
            PerfLine(
                "Active Panes",
                "${snapshot.activePaneCount} / 2" + if (snapshot.activePaneCount == 2) " (50/50 split)" else "",
            )
            PerfLine(
                "Heap RAM",
                String.format(Locale.US, "%.1f / %.0f MB", snapshot.heapUsedMb, snapshot.heapMaxMb),
            )
            PerfLine(
                "Ink Tiles",
                String.format(
                    Locale.US,
                    "%.1f / %.0f MB (pool %d)",
                    snapshot.tileCacheUsedMb,
                    snapshot.tileCacheBudgetMb,
                    snapshot.pooledBitmapCount,
                ),
            )
            PerfLine(
                "Image Cache",
                String.format(
                    Locale.US,
                    "%.1f / %.0f MB",
                    snapshot.imageCacheUsedMb,
                    snapshot.imageCacheBudgetMb,
                ),
            )
            PerfLine(
                "PDF Tiles",
                String.format(
                    Locale.US,
                    "%d (%.1f / %.0f MB) [%s]",
                    snapshot.pdfTileCount,
                    snapshot.pdfTileUsedMb,
                    snapshot.pdfTileBudgetMb,
                    snapshot.pdfBitmapConfig,
                ),
            )
        }
    }
}

@Composable
private fun PerfLine(label: String, value: String) {
    Text(
        text = "$label: $value",
        color = Color(0xFFE6EDF3),
        fontSize = 10.5.sp,
        fontFamily = FontFamily.Monospace,
    )
}
