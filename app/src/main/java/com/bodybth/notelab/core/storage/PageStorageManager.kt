package com.bodybth.notelab.core.storage

import android.util.Log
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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Explicit outcome of loading a per-page binary file (`page_{pageId}.nl`) and optional WAL (`page_{pageId}.wal`).
 * Never silently hides disk corruption behind an empty page.
 */
sealed class PageLoadResult {
    data class Success(
        val snapshot: PageSnapshot,
        val recoveredFromWal: Boolean = false,
    ) : PageLoadResult()

    /** Neither a `.nl` snapshot nor a `.wal` journal exists yet (genuinely new page). */
    data object NotFound : PageLoadResult()

    /**
     * Deserialization failed on an existing page file.
     * The untouched original file(s) have been copied to [backupPath] under `corrupt_backups/`,
     * and the page is quarantined from automatic background compaction until the user chooses recovery.
     */
    data class Corrupted(
        val pageId: String,
        val backupPath: String,
        val cause: String,
    ) : PageLoadResult()
}

/**
 * Manages crash-safe per-page persistence:
 * 1. Immediate `.wal` append + `fd.sync()` on a dedicated single-threaded IO dispatcher.
 * 2. Atomic snapshot compaction: serialize -> `page_{id}.nl.tmp` -> `fd.sync()` -> atomic rename to
 *    `page_{id}.nl` -> delete `.wal` ONLY after atomic rename succeeds.
 * 3. Crash recovery & corruption quarantine: reads `page_{id}.nl` then replays valid checksummed
 *    records from `page_{id}.wal`. If an existing page file is corrupted, copies the untouched
 *    original(s) to `corrupt_backups/` and blocks auto-compaction until explicitly acknowledged.
 */
class PageStorageManager(
    private val pagesDir: File,
    private val compactionDebounceMs: Long = DEFAULT_COMPACTION_DEBOUNCE_MS,
    val corruptBackupsDir: File = File(pagesDir.parentFile ?: pagesDir, "corrupt_backups"),
) {
    private val ioExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "NoteLab-PageIO").apply { isDaemon = true }
    }
    val ioDispatcher = ioExecutor.asCoroutineDispatcher()
    private val ioScope = CoroutineScope(SupervisorJob() + ioDispatcher)

    private val pendingCompactions = HashMap<String, Job>()
    private val quarantinedPageIds = ConcurrentHashMap.newKeySet<String>()

    init {
        pagesDir.mkdirs()
    }

    fun snapshotFile(pageId: String): File = File(pagesDir, "page_$pageId.nl")
    fun tempSnapshotFile(pageId: String): File = File(pagesDir, "page_$pageId.nl.tmp")
    fun walFile(pageId: String): File = File(pagesDir, "page_$pageId.wal")

    fun isPageQuarantined(pageId: String): Boolean = quarantinedPageIds.contains(pageId)

    /**
     * Loads a page with explicit corruption detection and quarantine protection.
     */
    suspend fun loadPageResult(pageId: String): PageLoadResult = withContext(ioDispatcher) {
        loadPageResultDirect(pageId)
    }

    /**
     * Convenience read-only loader for non-editor consumers (e.g., export, page duplication).
     * Never overwrites a corrupt file on disk (corruption is still quarantined cleanly).
     */
    suspend fun loadPage(pageId: String): PageSnapshot = when (val res = loadPageResult(pageId)) {
        is PageLoadResult.Success -> res.snapshot
        PageLoadResult.NotFound, is PageLoadResult.Corrupted -> PageSnapshot(
            pageId = pageId,
            layers = listOf(Layer.createDefault(pageId)),
            elements = emptyList(),
        )
    }

    /**
     * Explicitly clears quarantine after the user chooses "Start Fresh (Keep Backup)".
     * Preserves the backup copy in [corruptBackupsDir] and replaces the broken live file with a clean page.
     */
    suspend fun acknowledgeCorruptPageStartFresh(pageId: String): PageSnapshot = withContext(ioDispatcher) {
        pendingCompactions.remove(pageId)?.cancel()
        quarantinedPageIds.remove(pageId)
        snapshotFile(pageId).delete()
        tempSnapshotFile(pageId).delete()
        walFile(pageId).delete()
        val fresh = PageSnapshot(
            pageId = pageId,
            layers = listOf(Layer.createDefault(pageId)),
            elements = emptyList(),
        )
        compactPageInternal(fresh)
        fresh
    }

    /**
     * Enqueues an immediate WAL record append + fsync on the single-threaded IO dispatcher.
     * Refuses to write into a quarantined corrupt page so the original file stays untouched.
     */
    fun appendWalAsync(pageId: String, record: WalRecord) {
        if (isPageQuarantined(pageId)) {
            safeLogWarn("Skipped WAL append for quarantined corrupt page $pageId")
            return
        }
        ioScope.launch {
            if (isPageQuarantined(pageId)) return@launch
            WalJournal.appendRecord(walFile(pageId), record)
        }
    }

    suspend fun appendWalSync(pageId: String, record: WalRecord) = withContext(ioDispatcher) {
        if (isPageQuarantined(pageId)) {
            safeLogWarn("Skipped sync WAL append for quarantined corrupt page $pageId")
            return@withContext
        }
        WalJournal.appendRecord(walFile(pageId), record)
    }

    /**
     * Schedules an atomic compaction after [compactionDebounceMs] of drawing inactivity.
     *
     * Safety guarantees:
     * - [snapshotProvider] is nullable and `suspend`, allowing callers to capture an immutable
     *   [PageSnapshot] strictly on the Main Thread.
     * - If [snapshotProvider] returns `null` (page unloaded/missing) OR the page is quarantined,
     *   compaction aborts immediately and leaves existing `.nl` and `.wal` files untouched.
     */
    fun scheduleCompaction(pageId: String, snapshotProvider: suspend () -> PageSnapshot?) {
        ioScope.launch {
            pendingCompactions.remove(pageId)?.cancel()
            val job = launch {
                delay(compactionDebounceMs)
                try {
                    if (isPageQuarantined(pageId)) {
                        safeLogWarn("Aborted debounced compaction: page $pageId is quarantined")
                        return@launch
                    }
                    val snapshot = snapshotProvider()
                    if (snapshot == null) {
                        safeLogWarn("Aborted debounced compaction: page $pageId is no longer loaded in memory; preserving .nl and .wal")
                        return@launch
                    }
                    compactPageInternal(snapshot)
                } finally {
                    pendingCompactions.remove(pageId)
                }
            }
            pendingCompactions[pageId] = job
        }
    }

    /**
     * Immediately cancels any debounced compaction for [snapshot.pageId] and compacts atomically.
     * Never overwrites a quarantined corrupt page.
     */
    suspend fun compactNow(snapshot: PageSnapshot) = withContext(ioDispatcher) {
        pendingCompactions.remove(snapshot.pageId)?.cancel()
        if (isPageQuarantined(snapshot.pageId)) {
            safeLogWarn("Blocked compactNow on quarantined corrupt page ${snapshot.pageId}")
            return@withContext
        }
        compactPageInternal(snapshot)
    }

    fun compactNowAsync(snapshot: PageSnapshot) {
        if (isPageQuarantined(snapshot.pageId)) {
            safeLogWarn("Blocked compactNowAsync on quarantined corrupt page ${snapshot.pageId}")
            return
        }
        ioScope.launch {
            pendingCompactions.remove(snapshot.pageId)?.cancel()
            if (isPageQuarantined(snapshot.pageId)) return@launch
            compactPageInternal(snapshot)
        }
    }

    val rootDir: File get() = pagesDir

    suspend fun deletePageFiles(pageId: String) = withContext(ioDispatcher) {
        pendingCompactions.remove(pageId)?.cancel()
        quarantinedPageIds.remove(pageId)
        snapshotFile(pageId).delete()
        tempSnapshotFile(pageId).delete()
        walFile(pageId).delete()
    }

    /**
     * Forces compaction of every pending `.wal` journal in [pagesDir] so all `.nl` snapshots
     * on disk are 100% up-to-date before creating a backup archive.
     * Corrupted pages are quarantined and NEVER overwritten with empty snapshots.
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
            if (pageId.isBlank() || isPageQuarantined(pageId)) continue
            when (val res = loadPageResultDirect(pageId)) {
                is PageLoadResult.Success -> {
                    compactPageInternal(res.snapshot)
                    compacted++
                }
                PageLoadResult.NotFound -> {
                    wal.delete()
                }
                is PageLoadResult.Corrupted -> {
                    safeLogWarn("Skipped flushing WAL for corrupted page $pageId (backed up at ${res.backupPath})")
                }
            }
        }
        compacted
    }

    private fun loadPageResultDirect(pageId: String): PageLoadResult {
        val snapFile = snapshotFile(pageId)
        val wal = walFile(pageId)
        val hasSnapshot = snapFile.exists() && snapFile.length() > 0L
        val hasWal = wal.exists() && wal.length() > 0L

        if (!hasSnapshot && !hasWal) {
            return PageLoadResult.NotFound
        }

        val layers = mutableListOf(Layer.createDefault(pageId))
        val orderedElements = LinkedHashMap<String, Element>()

        if (hasSnapshot) {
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
            } catch (err: Exception) {
                val backupFile = quarantineCorruptFiles(pageId, snapFile, wal)
                quarantinedPageIds.add(pageId)
                val causeMsg = err.message?.takeIf { it.isNotBlank() } ?: err.javaClass.simpleName
                safeLogWarn("Corrupted snapshot for page $pageId ($causeMsg); quarantined copy at ${backupFile.absolutePath}")
                return PageLoadResult.Corrupted(
                    pageId = pageId,
                    backupPath = backupFile.absolutePath,
                    cause = causeMsg,
                )
            }
        }

        var recoveredFromWal = false
        if (hasWal) {
            val applied = try {
                WalJournal.replayInto(wal, orderedElements, layers)
            } catch (err: Exception) {
                val backupFile = quarantineCorruptFiles(pageId, snapFile.takeIf { hasSnapshot }, wal)
                quarantinedPageIds.add(pageId)
                val causeMsg = err.message?.takeIf { it.isNotBlank() } ?: err.javaClass.simpleName
                safeLogWarn("Corrupted WAL for page $pageId ($causeMsg); quarantined copy at ${backupFile.absolutePath}")
                return PageLoadResult.Corrupted(
                    pageId = pageId,
                    backupPath = backupFile.absolutePath,
                    cause = causeMsg,
                )
            }
            if (applied > 0) {
                recoveredFromWal = true
            } else if (!hasSnapshot) {
                // Non-empty WAL with zero valid records and no snapshot -> file header/data is corrupt.
                val backupFile = quarantineCorruptFiles(pageId, null, wal)
                quarantinedPageIds.add(pageId)
                val causeMsg = "Invalid or unreadable WAL journal header"
                safeLogWarn("Corrupted WAL-only page $pageId; quarantined copy at ${backupFile.absolutePath}")
                return PageLoadResult.Corrupted(
                    pageId = pageId,
                    backupPath = backupFile.absolutePath,
                    cause = causeMsg,
                )
            }
        }

        return PageLoadResult.Success(
            snapshot = PageSnapshot(
                pageId = pageId,
                layers = layers.toList(),
                elements = orderedElements.values.toList(),
            ),
            recoveredFromWal = recoveredFromWal,
        )
    }

    private fun quarantineCorruptFiles(
        pageId: String,
        snapFile: File?,
        walFile: File?,
    ): File {
        corruptBackupsDir.mkdirs()
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val safePageId = pageId.replace(Regex("[^a-zA-Z0-9._-]"), "_")

        var primaryBackup: File? = null
        if (snapFile != null && snapFile.exists() && snapFile.length() > 0L) {
            val dst = uniqueBackupFile("${safePageId}_$timestamp", ".nl.bak")
            runCatching { snapFile.copyTo(dst, overwrite = false) }
            primaryBackup = dst
        }
        if (walFile != null && walFile.exists() && walFile.length() > 0L) {
            val walDst = uniqueBackupFile("${safePageId}_$timestamp", ".wal.bak")
            runCatching { walFile.copyTo(walDst, overwrite = false) }
            if (primaryBackup == null) {
                primaryBackup = walDst
            }
        }
        return primaryBackup ?: File(corruptBackupsDir, "${safePageId}_$timestamp.nl.bak")
    }

    private fun uniqueBackupFile(baseName: String, suffix: String): File {
        var candidate = File(corruptBackupsDir, "$baseName$suffix")
        var idx = 1
        while (candidate.exists()) {
            candidate = File(corruptBackupsDir, "${baseName}_$idx$suffix")
            idx++
        }
        return candidate
    }

    private fun safeLogWarn(msg: String) {
        runCatching { Log.w(TAG, msg) }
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
        private const val TAG = "PageStorageManager"
        const val DEFAULT_COMPACTION_DEBOUNCE_MS = 1_500L
    }
}
