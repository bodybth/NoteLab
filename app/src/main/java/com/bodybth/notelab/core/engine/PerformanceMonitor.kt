package com.bodybth.notelab.core.engine

import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.view.FrameMetrics
import android.view.Window
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class PerformanceSnapshot(
    val inputToDrawLatencyMs: Float = 0f,
    val frameP50Ms: Float = 0f,
    val frameP95Ms: Float = 0f,
    val jankPercent: Float = 0f,
    val totalStrokes: Int = 0,
    val visibleStrokes: Int = 0,
    val heapUsedMb: Float = 0f,
    val heapMaxMb: Float = 0f,
    val tileCacheUsedMb: Float = 0f,
    val tileCacheBudgetMb: Float = 0f,
    val deviceMemoryClassMb: Int = 0,
    val pooledBitmapCount: Int = 0,
    val pdfTileCount: Int = 0,
    val pdfTileUsedMb: Float = 0f,
    val pdfTileBudgetMb: Float = 0f,
    val pdfBitmapConfig: String = "ARGB_8888",
    val activePaneCount: Int = 1,
    val imageCacheUsedMb: Float = 0f,
    val imageCacheBudgetMb: Float = 0f,
)

/**
 * Lightweight, toggleable performance telemetry monitor.
 */
class PerformanceMonitor(
    private val memoryGovernor: MemoryGovernor,
) {
    private val _snapshot = MutableStateFlow(PerformanceSnapshot())
    val snapshot: StateFlow<PerformanceSnapshot> = _snapshot.asStateFlow()

    @Volatile
    var isEnabled: Boolean = false
        private set

    private var attachedWindow: Window? = null
    private var metricsThread: HandlerThread? = null
    private var metricsHandler: Handler? = null

    private val frameDurationsMs = FloatArray(RING_CAPACITY)
    private val sortedScratch = FloatArray(RING_CAPACITY)
    private var frameWriteIdx = 0
    private var frameSampleCount = 0

    @Volatile
    private var latestInputLatencyMs = 0f
    private var smoothedInputLatencyMs = 0f
    private var lastPublishUptimeMs = 0L

    private val frameMetricsListener = Window.OnFrameMetricsAvailableListener { _, frameMetrics, _ ->
        if (!isEnabled) return@OnFrameMetricsAvailableListener
        val totalNs = frameMetrics.getMetric(FrameMetrics.TOTAL_DURATION)
        if (totalNs > 0L) {
            val ms = totalNs / 1_000_000f
            synchronized(frameDurationsMs) {
                frameDurationsMs[frameWriteIdx] = ms
                frameWriteIdx = (frameWriteIdx + 1) % RING_CAPACITY
                if (frameSampleCount < RING_CAPACITY) frameSampleCount++
            }
        }
    }

    fun setEnabled(enabled: Boolean, window: Window?) {
        if (this.isEnabled == enabled && this.attachedWindow === window) return
        detachListener()
        this.isEnabled = enabled
        this.attachedWindow = window
        if (enabled && window != null) {
            attachListener(window)
            publishNow(totalStrokes = _snapshot.value.totalStrokes, visibleStrokes = _snapshot.value.visibleStrokes)
        }
    }

    fun recordFrameDrawn(lastInputEventTimeMs: Long, totalStrokes: Int, visibleStrokes: Int) {
        if (!isEnabled) return
        val nowUptime = SystemClock.uptimeMillis()
        if (lastInputEventTimeMs > 0L) {
            val delta = (nowUptime - lastInputEventTimeMs).coerceIn(0L, 500L).toFloat()
            latestInputLatencyMs = delta
            smoothedInputLatencyMs = if (smoothedInputLatencyMs == 0f) {
                delta
            } else {
                smoothedInputLatencyMs * 0.75f + delta * 0.25f
            }
        }
        if (nowUptime - lastPublishUptimeMs >= PUBLISH_INTERVAL_MS) {
            lastPublishUptimeMs = nowUptime
            publishNow(totalStrokes, visibleStrokes)
        }
    }

    fun publishNow(totalStrokes: Int, visibleStrokes: Int) {
        var p50 = 0f
        var p95 = 0f
        var jankPct = 0f

        synchronized(frameDurationsMs) {
            val count = frameSampleCount
            if (count > 0) {
                var janky = 0
                for (i in 0 until count) {
                    val v = frameDurationsMs[i]
                    sortedScratch[i] = v
                    if (v > JANK_THRESHOLD_MS) janky++
                }
                sortedScratch.sort(0, count)
                p50 = sortedScratch[((count - 1) * 0.50f).toInt()]
                p95 = sortedScratch[((count - 1) * 0.95f).toInt()]
                jankPct = (janky * 100f) / count
            }
        }

        val mem = memoryGovernor.snapshot()
        _snapshot.value = PerformanceSnapshot(
            inputToDrawLatencyMs = smoothedInputLatencyMs,
            frameP50Ms = p50,
            frameP95Ms = p95,
            jankPercent = jankPct,
            totalStrokes = totalStrokes,
            visibleStrokes = visibleStrokes,
            heapUsedMb = mem.heapUsedMb,
            heapMaxMb = mem.heapMaxMb,
            tileCacheUsedMb = mem.tileCacheUsedMb,
            tileCacheBudgetMb = mem.tileCacheBudgetMb,
            deviceMemoryClassMb = mem.deviceMemoryClassMb,
            pooledBitmapCount = mem.pooledBitmapCount,
            pdfTileCount = mem.pdfTileCount,
            pdfTileUsedMb = mem.pdfTileUsedMb,
            pdfTileBudgetMb = mem.pdfTileBudgetMb,
            pdfBitmapConfig = mem.pdfBitmapConfig,
            activePaneCount = mem.activePaneCount,
            imageCacheUsedMb = mem.imageCacheUsedMb,
            imageCacheBudgetMb = mem.imageCacheBudgetMb,
        )
    }

    fun release() {
        detachListener()
        isEnabled = false
        attachedWindow = null
    }

    private fun attachListener(window: Window) {
        val thread = HandlerThread("NoteLab-FrameMetrics").apply { start() }
        val handler = Handler(thread.looper)
        metricsThread = thread
        metricsHandler = handler
        runCatching {
            window.addOnFrameMetricsAvailableListener(frameMetricsListener, handler)
        }
    }

    private fun detachListener() {
        attachedWindow?.let { win ->
            runCatching { win.removeOnFrameMetricsAvailableListener(frameMetricsListener) }
        }
        metricsThread?.quitSafely()
        metricsThread = null
        metricsHandler = null
    }

    companion object {
        private const val RING_CAPACITY = 120
        private const val JANK_THRESHOLD_MS = 16.66f
        private const val PUBLISH_INTERVAL_MS = 250L
    }
}
