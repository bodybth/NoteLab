package com.bodybth.notelab.core.storage

import com.bodybth.notelab.core.model.Element
import com.bodybth.notelab.core.model.Layer
import com.bodybth.notelab.core.model.PageSnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.Executors

/**
 * Manages crash-safe per-page persistence:
 * 1. Immediate `.wal` append + `fd.sync()` on a dedicated single-threaded IO dispatcher.
 * 2. Debounced (~1.5s inactivity), page-switch, and `onPause` atomic snapshot compaction:
 *    serialize -> `page_{id}.nl.tmp` -> `fd.sync()` -> atomic rename to `page_{id}.nl` -> delete `.wal`.
 * 3. Crash recovery on load: read `page_{id}.nl` then replay any valid records from `page_{id}.wal`.
 */
class PageStorageManager(
    private val pagesDir: File,
    private val compactionDebounceMs: Long = DEFAULT_COMPACTION_DEBOUNCE_MS,
) {
    private val ioExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "NoteLab-PageIO").apply { isDaemon = true }
    }
    val ioDispatcher = ioExecutor.asCoroutineDispatcher()
    private val ioScope = CoroutineScope(SupervisorJob() + ioDispatcher)

    private val pendingCompactions = HashMap<String, Job>()

    init {
        pagesDir.mkdirs()
    }

    fun snapshotFile(pageId: String): File = File(pagesDir, "page_$pageId.nl")
    fun tempSnapshotFile(pageId: String): File = File(pagesDir, "page_$pageId.nl.tmp")
    fun walFile(pageId: String): File = File(pagesDir, "page_$pageId.wal")

    suspend fun loadPage(pageId: String): PageSnapshot = withContext(ioDispatcher) {
        val snapFile = snapshotFile(pageId)
        val wal = walFile(pageId)

        val layers = mutableListOf(Layer.createDefault(pageId))
        val orderedElements = LinkedHashMap<String, Element>()

        if (snapFile.exists() && snapFile.length() > 0L) {
            try {
                FileInputStream(snapFile).use { fis ->
                    val loaded = PageBinarySerializer.readSnapshot(fis)
                    if (loaded.layers.isNotEmpty()) {
                        layers.clear()
                        layers.addAll(loaded.layers)
                    }
                    for (element in loaded.elements) {
                        orderedElements[element.id] = element
                    }
                }
            } catch (_: IOException) {
                // If main snapshot is somehow corrupt, fall through to WAL replay or empty page.
            }
        }

        if (wal.exists() && wal.length() > 0L) {
            WalJournal.replayInto(wal, orderedElements, layers)
        }

        PageSnapshot(
            pageId = pageId,
            layers = layers.toList(),
            elements = orderedElements.values.toList(),
        )
    }

    /**
     * Enqueues an immediate WAL record append + fsync on the single-threaded IO dispatcher.
     * Fire-and-forget safe from the UI thread without blocking drawing.
     */
    fun appendWalAsync(pageId: String, record: WalRecord) {
        ioScope.launch {
            WalJournal.appendRecord(walFile(pageId), record)
        }
    }

    suspend fun appendWalSync(pageId: String, record: WalRecord) = withContext(ioDispatcher) {
        WalJournal.appendRecord(walFile(pageId), record)
    }

    /**
     * Schedules an atomic compaction after [compactionDebounceMs] of drawing inactivity.
     */
    fun scheduleCompaction(pageId: String, snapshotProvider: () -> PageSnapshot) {
        ioScope.launch {
            pendingCompactions.remove(pageId)?.cancel()
            val job = launch {
                delay(compactionDebounceMs)
                val snapshot = snapshotProvider()
                compactPageInternal(snapshot)
                pendingCompactions.remove(pageId)
            }
            pendingCompactions[pageId] = job
        }
    }

    /**
     * Immediately cancels any debounced compaction for [snapshot.pageId] and compacts atomically.
     */
    suspend fun compactNow(snapshot: PageSnapshot) = withContext(ioDispatcher) {
        pendingCompactions.remove(snapshot.pageId)?.cancel()
        compactPageInternal(snapshot)
    }

    fun compactNowAsync(snapshot: PageSnapshot) {
        ioScope.launch {
            pendingCompactions.remove(snapshot.pageId)?.cancel()
            compactPageInternal(snapshot)
        }
    }

    val rootDir: File get() = pagesDir

    suspend fun deletePageFiles(pageId: String) = withContext(ioDispatcher) {
        pendingCompactions.remove(pageId)?.cancel()
        snapshotFile(pageId).delete()
        tempSnapshotFile(pageId).delete()
        walFile(pageId).delete()
    }

    /**
     * Forces compaction of every pending `.wal` journal in [pagesDir] so all `.nl` snapshots
     * on disk are 100% up-to-date before creating a backup archive.
     */
    suspend fun flushAllPendingWals(): Int = withContext(ioDispatcher) {
        val pendingJobs = pendingCompactions.values.toList()
        pendingCompactions.clear()
        for (job in pendingJobs) {
            job.cancel()
        }
        val walFiles = pagesDir.listFiles { _, name ->
            name.startsWith("page_") && name.endsWith(".wal")
        } ?: return@withContext 0

        var compacted = 0
        for (wal in walFiles) {
            if (!wal.exists() || wal.length() == 0L) {
                wal.delete()
                continue
            }
            val pageId = wal.name.removePrefix("page_").removeSuffix(".wal")
            if (pageId.isBlank()) continue
            val snap = loadPageDirect(pageId)
            compactPageInternal(snap)
            compacted++
        }
        compacted
    }

    private fun loadPageDirect(pageId: String): PageSnapshot {
        val snapFile = snapshotFile(pageId)
        val wal = walFile(pageId)
        val layers = mutableListOf(Layer.createDefault(pageId))
        val orderedElements = LinkedHashMap<String, Element>()

        if (snapFile.exists() && snapFile.length() > 0L) {
            try {
                FileInputStream(snapFile).use { fis ->
                    val loaded = PageBinarySerializer.readSnapshot(fis)
                    if (loaded.layers.isNotEmpty()) {
                        layers.clear()
                        layers.addAll(loaded.layers)
                    }
                    for (element in loaded.elements) {
                        orderedElements[element.id] = element
                    }
                }
            } catch (_: IOException) {
            }
        }
        if (wal.exists() && wal.length() > 0L) {
            WalJournal.replayInto(wal, orderedElements, layers)
        }
        return PageSnapshot(
            pageId = pageId,
            layers = layers.toList(),
            elements = orderedElements.values.toList(),
        )
    }

    fun close() {
        ioExecutor.shutdown()
    }

    private fun compactPageInternal(snapshot: PageSnapshot) {
        pagesDir.mkdirs()
        val tmpFile = tempSnapshotFile(snapshot.pageId)
        val finalFile = snapshotFile(snapshot.pageId)
        val wal = walFile(snapshot.pageId)

        FileOutputStream(tmpFile, false).use { fos ->
            PageBinarySerializer.writeSnapshot(snapshot, fos)
            fos.flush()
            fos.fd.sync()
        }

        try {
            Files.move(
                tmpFile.toPath(),
                finalFile.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (_: Exception) {
            if (!tmpFile.renameTo(finalFile)) {
                finalFile.delete()
                if (!tmpFile.renameTo(finalFile)) {
                    throw IOException("Failed to atomically rename ${tmpFile.name} to ${finalFile.name}")
                }
            }
        }

        if (wal.exists()) {
            wal.delete()
        }
    }

    companion object {
        const val DEFAULT_COMPACTION_DEBOUNCE_MS = 1_500L
    }
}
