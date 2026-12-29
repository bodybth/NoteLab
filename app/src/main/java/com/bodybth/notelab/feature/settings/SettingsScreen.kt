package com.bodybth.notelab.feature.settings

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DashboardCustomize
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Gesture
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.Whatshot
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.bodybth.notelab.R
import com.bodybth.notelab.core.engine.MemorySnapshot
import com.bodybth.notelab.core.model.AppLanguage
import com.bodybth.notelab.core.model.DockEdge
import com.bodybth.notelab.core.model.HandDoubleTapAction
import com.bodybth.notelab.core.model.PageTemplateType
import com.bodybth.notelab.core.model.PaperSize
import com.bodybth.notelab.core.model.PaperTint
import com.bodybth.notelab.core.model.PdfRenderQuality
import com.bodybth.notelab.core.model.TemplateSpacing
import com.bodybth.notelab.core.model.ThreeFingerTapAction
import com.bodybth.notelab.core.model.ToolbarShortcut
import com.bodybth.notelab.core.model.TwoFingerTapAction
import com.bodybth.notelab.core.model.UserSettings
import com.bodybth.notelab.core.model.WristGuardEdge
import com.bodybth.notelab.core.security.BiometricUnlockHelper
import com.bodybth.notelab.core.storage.backup.BackupInspection
import com.bodybth.notelab.core.storage.backup.BackupProgress
import com.bodybth.notelab.core.storage.backup.LocalBackupEngine
import com.bodybth.notelab.core.storage.backup.LocalBackupManager
import com.bodybth.notelab.core.storage.backup.RestoreMode
import com.bodybth.notelab.feature.security.PinDialogMode
import com.bodybth.notelab.feature.security.PinLockDialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

private enum class SettingsSection(
    val titleRes: Int,
    val icon: ImageVector,
) {
    TOUCH_STYLUS(R.string.settings_section_touch, Icons.Filled.TouchApp),
    GESTURES_SHORTCUTS(R.string.settings_section_gestures, Icons.Filled.Gesture),
    TOOLBAR_LAYOUT(R.string.settings_section_tools, Icons.Filled.DashboardCustomize),
    DOCUMENT(R.string.settings_section_document, Icons.Filled.Description),
    PRIVACY_SECURITY(R.string.settings_section_security, Icons.Filled.Lock),
    LANGUAGE(R.string.settings_section_language, Icons.Filled.Language),
    LOCAL_BACKUP(R.string.settings_section_backup, Icons.Filled.Backup),
    PERFORMANCE_DEBUG(R.string.settings_section_perf, Icons.Filled.Speed),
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
    localBackupManager: LocalBackupManager? = null,
    onBackupRestored: (() -> Unit)? = null,
    onRunStressTest: (() -> Unit)? = null,
    onClearTileCache: (() -> Unit)? = null,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var activeSection by remember { mutableStateOf(SettingsSection.TOUCH_STYLUS) }
    val scope = rememberCoroutineScope()

    // Local Backup & Restore state
    var includeCopiedPdfs by remember { mutableStateOf(true) }
    var activeBackupJob by remember { mutableStateOf<Job?>(null) }
    var backupProgress by remember { mutableStateOf<BackupProgress?>(null) }
    var backupStatusMessage by remember { mutableStateOf<String?>(null) }
    var backupErrorMessage by remember { mutableStateOf<String?>(null) }

    var pendingRestoreUri by remember { mutableStateOf<Uri?>(null) }
    var pendingRestoreInspection by remember { mutableStateOf<BackupInspection?>(null) }
    var selectedRestoreMode by remember { mutableStateOf(RestoreMode.MERGE) }
    var pinDialogMode by remember { mutableStateOf<PinDialogMode?>(null) }
    var pendingDisablePinVerify by remember { mutableStateOf(false) }

    val createBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip"),
    ) { destUri ->
        val mgr = localBackupManager ?: return@rememberLauncherForActivityResult
        if (destUri == null) return@rememberLauncherForActivityResult
        backupStatusMessage = null
        backupErrorMessage = null
        activeBackupJob?.cancel()
        activeBackupJob = scope.launch {
            try {
                val res = mgr.createBackupToUri(
                    destUri = destUri,
                    includeCopiedPdfs = includeCopiedPdfs,
                    onProgress = { p -> backupProgress = p },
                )
                res.onSuccess { summary ->
                    backupStatusMessage = "Backup saved: ${summary.documentCount} notes, ${summary.pageCount} pages, " +
                        "${summary.folderCount} folders, ${summary.pdfFileCount} PDFs."
                }.onFailure { err ->
                    if (err is CancellationException) {
                        backupStatusMessage = "Backup cancelled"
                    } else {
                        backupErrorMessage = err.message ?: "Backup failed"
                    }
                }
            } finally {
                backupProgress = null
                activeBackupJob = null
            }
        }
    }

    val openRestoreLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { sourceUri ->
        val mgr = localBackupManager ?: return@rememberLauncherForActivityResult
        if (sourceUri == null) return@rememberLauncherForActivityResult
        backupStatusMessage = null
        backupErrorMessage = null
        activeBackupJob?.cancel()
        activeBackupJob = scope.launch {
            backupProgress = BackupProgress("Inspecting backup archive…", 0, 1)
            try {
                val res = mgr.inspectBackupUri(sourceUri)
                res.onSuccess { inspection ->
                    pendingRestoreUri = sourceUri
                    pendingRestoreInspection = inspection
                    selectedRestoreMode = RestoreMode.MERGE
                }.onFailure { err ->
                    backupErrorMessage = err.message ?: "Invalid backup archive"
                }
            } finally {
                backupProgress = null
                activeBackupJob = null
            }
        }
    }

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
                    text = stringResource(R.string.settings_title),
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                )
                IconButton(onClick = onClose) {
                    Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.action_close))
                }
            }
            HorizontalDivider()

            BoxWithConstraints(modifier = Modifier.weight(1f)) {
                val isWide = maxWidth >= 600.dp

                val detailContent: @Composable () -> Unit = {
                    SettingsDetailPane(
                        section = activeSection,
                        settings = settings,
                        memorySnapshot = memorySnapshot,
                        onUpdateSettings = onUpdateSettings,
                        includeCopiedPdfs = includeCopiedPdfs,
                        onToggleIncludeCopiedPdfs = { includeCopiedPdfs = it },
                        backupSupported = localBackupManager != null,
                        backupProgress = backupProgress,
                        backupStatusMessage = backupStatusMessage,
                        backupErrorMessage = backupErrorMessage,
                        onCreateBackup = {
                            createBackupLauncher.launch(LocalBackupEngine.defaultBackupFileName())
                        },
                        onRestoreBackup = {
                            openRestoreLauncher.launch(arrayOf("application/zip", "application/octet-stream", "*/*"))
                        },
                        onCancelBackupJob = {
                            activeBackupJob?.cancel()
                            activeBackupJob = null
                            backupProgress = null
                            backupStatusMessage = "Operation cancelled"
                        },
                        onRequestSetPin = {
                            pendingDisablePinVerify = false
                            pinDialogMode = PinDialogMode.SETUP_NEW
                        },
                        onRequestChangePin = {
                            pendingDisablePinVerify = false
                            pinDialogMode = PinDialogMode.CHANGE_PIN
                        },
                        onRequestDisablePin = {
                            pendingDisablePinVerify = true
                            pinDialogMode = PinDialogMode.VERIFY_UNLOCK
                        },
                        onRunStressTest = onRunStressTest,
                        onClearTileCache = onClearTileCache,
                    )
                }

                if (isWide) {
                    Row(modifier = Modifier.fillMaxSize()) {
                        Column(
                            modifier = Modifier
                                .width(220.dp)
                                .fillMaxHeight()
                                .verticalScroll(rememberScrollState())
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
                                        text = stringResource(section.titleRes),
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

                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .verticalScroll(rememberScrollState())
                                .padding(20.dp),
                        ) {
                            detailContent()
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
                                    text = { Text(stringResource(section.titleRes)) },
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
                            detailContent()
                        }
                    }
                }
            }
        }
    }

    // Restore Confirmation & Mode Selection Dialog (Merge vs Replace All)
    val restoreUri = pendingRestoreUri
    val inspection = pendingRestoreInspection
    if (restoreUri != null && inspection != null && localBackupManager != null) {
        val dateFmt = remember { SimpleDateFormat("MMM d, yyyy HH:mm", Locale.getDefault()) }
        AlertDialog(
            onDismissRequest = {
                pendingRestoreUri = null
                pendingRestoreInspection = null
            },
            title = { Text(stringResource(R.string.backup_restore)) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "Archive verified (schema v${inspection.schemaVersion}, created ${dateFmt.format(Date(inspection.createdAt))})",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = "${inspection.documentCount} notes • ${inspection.pageCount} pages • " +
                            "${inspection.folderCount} folders • ${inspection.tagCount} tags • " +
                            "${inspection.bundledPdfCount} bundled PDFs",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    HorizontalDivider()

                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { selectedRestoreMode = RestoreMode.MERGE },
                        colors = CardDefaults.cardColors(
                            containerColor = if (selectedRestoreMode == RestoreMode.MERGE) {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                            },
                        ),
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                selected = selectedRestoreMode == RestoreMode.MERGE,
                                onClick = { selectedRestoreMode = RestoreMode.MERGE },
                            )
                            Column(modifier = Modifier.padding(start = 6.dp)) {
                                Text(
                                    stringResource(R.string.backup_restore_merge),
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                )
                                Text(
                                    stringResource(R.string.backup_restore_merge_desc),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }

                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { selectedRestoreMode = RestoreMode.REPLACE_ALL },
                        colors = CardDefaults.cardColors(
                            containerColor = if (selectedRestoreMode == RestoreMode.REPLACE_ALL) {
                                MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f)
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                            },
                        ),
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                selected = selectedRestoreMode == RestoreMode.REPLACE_ALL,
                                onClick = { selectedRestoreMode = RestoreMode.REPLACE_ALL },
                            )
                            Column(modifier = Modifier.padding(start = 6.dp)) {
                                Text(
                                    stringResource(R.string.backup_restore_replace),
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                )
                                Text(
                                    stringResource(R.string.backup_restore_replace_desc),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val chosenUri = restoreUri
                        val chosenMode = selectedRestoreMode
                        pendingRestoreUri = null
                        pendingRestoreInspection = null
                        backupStatusMessage = null
                        backupErrorMessage = null
                        activeBackupJob?.cancel()
                        activeBackupJob = scope.launch {
                            try {
                                val res = localBackupManager.restoreBackupFromUri(
                                    sourceUri = chosenUri,
                                    mode = chosenMode,
                                    onProgress = { p -> backupProgress = p },
                                )
                                res.onSuccess { summary ->
                                    backupStatusMessage = "Restored ${summary.documentCount} notes, " +
                                        "${summary.pageCount} pages, ${summary.folderCount} folders."
                                    onBackupRestored?.invoke()
                                }.onFailure { err ->
                                    if (err is CancellationException) {
                                        backupStatusMessage = "Restore cancelled"
                                    } else {
                                        backupErrorMessage = err.message ?: "Restore failed"
                                    }
                                }
                            } finally {
                                backupProgress = null
                                activeBackupJob = null
                            }
                        }
                    },
                    colors = if (selectedRestoreMode == RestoreMode.REPLACE_ALL) {
                        ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                    } else {
                        ButtonDefaults.buttonColors()
                    },
                ) {
                    Text(
                        stringResource(
                            if (selectedRestoreMode == RestoreMode.MERGE) {
                                R.string.backup_merge_button
                            } else {
                                R.string.backup_restore_replace
                            },
                        ),
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        pendingRestoreUri = null
                        pendingRestoreInspection = null
                    },
                ) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }

    pinDialogMode?.let { activePinMode ->
        PinLockDialog(
            mode = activePinMode,
            storedPinHash = settings.pinHash,
            biometricAvailable = false,
            title = when {
                pendingDisablePinVerify -> stringResource(R.string.lock_disable_pin)
                activePinMode == PinDialogMode.SETUP_NEW -> stringResource(R.string.lock_title_setup)
                activePinMode == PinDialogMode.CHANGE_PIN -> stringResource(R.string.lock_title_change)
                else -> stringResource(R.string.lock_title_unlock)
            },
            subtitle = stringResource(R.string.lock_subtitle_verify),
            failedAttempts = settings.failedPinAttempts,
            lockoutUntilEpochMs = settings.pinLockoutUntilEpochMs,
            onFailedAttempt = {
                onUpdateSettings { cur ->
                    val upd = com.bodybth.notelab.core.security.PinLockoutPolicy.onFailedAttempt(cur.failedPinAttempts)
                    cur.copy(
                        failedPinAttempts = upd.failedAttempts,
                        pinLockoutUntilEpochMs = upd.lockoutUntilEpochMs,
                    )
                }
            },
            onPinVerified = { upgradedHash ->
                onUpdateSettings { cur ->
                    cur.copy(
                        pinHash = upgradedHash ?: cur.pinHash,
                        failedPinAttempts = 0,
                        pinLockoutUntilEpochMs = 0L,
                    )
                }
            },
            onUnlocked = {
                if (pendingDisablePinVerify) {
                    onUpdateSettings { it.copy(pinHash = null, failedPinAttempts = 0, pinLockoutUntilEpochMs = 0L) }
                }
                pendingDisablePinVerify = false
                pinDialogMode = null
            },
            onPinSaved = { newHash ->
                onUpdateSettings { it.copy(pinHash = newHash, failedPinAttempts = 0, pinLockoutUntilEpochMs = 0L) }
                pendingDisablePinVerify = false
                pinDialogMode = null
            },
            onDismiss = {
                pendingDisablePinVerify = false
                pinDialogMode = null
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SettingsDetailPane(
    section: SettingsSection,
    settings: UserSettings,
    memorySnapshot: MemorySnapshot,
    onUpdateSettings: ((UserSettings) -> UserSettings) -> Unit,
    includeCopiedPdfs: Boolean,
    onToggleIncludeCopiedPdfs: (Boolean) -> Unit,
    backupSupported: Boolean,
    backupProgress: BackupProgress?,
    backupStatusMessage: String?,
    backupErrorMessage: String?,
    onCreateBackup: () -> Unit,
    onRestoreBackup: () -> Unit,
    onCancelBackupJob: () -> Unit,
    onRequestSetPin: () -> Unit,
    onRequestChangePin: () -> Unit,
    onRequestDisablePin: () -> Unit,
    onRunStressTest: (() -> Unit)?,
    onClearTileCache: (() -> Unit)?,
) {
    val context = LocalContext.current
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = stringResource(section.titleRes),
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        )

        when (section) {
            SettingsSection.GESTURES_SHORTCUTS -> {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.gesture_two_finger_tap),
                        style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        TwoFingerTapAction.entries.forEach { action ->
                            val labelRes = when (action) {
                                TwoFingerTapAction.UNDO -> R.string.gesture_action_undo
                                TwoFingerTapAction.REDO -> R.string.gesture_action_redo
                                TwoFingerTapAction.TOGGLE_HAND_MODE -> R.string.gesture_action_hand
                                TwoFingerTapAction.DISABLED -> R.string.gesture_action_disabled
                            }
                            FilterChip(
                                selected = settings.twoFingerTapAction == action,
                                onClick = { onUpdateSettings { it.copy(twoFingerTapAction = action) } },
                                label = { Text(stringResource(labelRes)) },
                            )
                        }
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.gesture_three_finger_tap),
                        style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        ThreeFingerTapAction.entries.forEach { action ->
                            val labelRes = when (action) {
                                ThreeFingerTapAction.REDO -> R.string.gesture_action_redo
                                ThreeFingerTapAction.TOGGLE_WRIST_GUARD -> R.string.gesture_action_wrist_guard
                                ThreeFingerTapAction.TOGGLE_FULLSCREEN -> R.string.gesture_action_fullscreen
                                ThreeFingerTapAction.DISABLED -> R.string.gesture_action_disabled
                            }
                            FilterChip(
                                selected = settings.threeFingerTapAction == action,
                                onClick = { onUpdateSettings { it.copy(threeFingerTapAction = action) } },
                                label = { Text(stringResource(labelRes)) },
                            )
                        }
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.gesture_hand_double_tap),
                        style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        HandDoubleTapAction.entries.forEach { action ->
                            val labelRes = when (action) {
                                HandDoubleTapAction.FIT_PAGE_WIDTH -> R.string.gesture_action_fit_width
                                HandDoubleTapAction.RESET_ZOOM_100 -> R.string.gesture_action_reset_zoom
                                HandDoubleTapAction.DISABLED -> R.string.gesture_action_disabled
                            }
                            FilterChip(
                                selected = settings.handDoubleTapAction == action,
                                onClick = { onUpdateSettings { it.copy(handDoubleTapAction = action) } },
                                label = { Text(stringResource(labelRes)) },
                            )
                        }
                    }
                }

                HorizontalDivider()

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(R.string.tool_customize_toolbar),
                        style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                    )
                    ToolbarShortcut.entries.forEach { shortcut ->
                        val labelRes = when (shortcut) {
                            ToolbarShortcut.SHAPES -> R.string.tool_shapes
                            ToolbarShortcut.TEXT -> R.string.tool_text
                            ToolbarShortcut.PDF_SELECT -> R.string.tool_pdf_select
                            ToolbarShortcut.LASER -> R.string.tool_laser
                            ToolbarShortcut.INSERT_IMAGE -> R.string.tool_insert_image
                            ToolbarShortcut.ZOOM_LOCK -> R.string.tool_zoom_lock
                            ToolbarShortcut.WRIST_GUARD -> R.string.tool_wrist_guard
                            ToolbarShortcut.TIMER -> R.string.tool_timer
                            ToolbarShortcut.FULLSCREEN_FOCUS -> R.string.tool_fullscreen
                        }
                        val checked = shortcut in settings.visibleToolbarShortcuts
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    onUpdateSettings { cur ->
                                        val next = if (shortcut in cur.visibleToolbarShortcuts) {
                                            cur.visibleToolbarShortcuts - shortcut
                                        } else {
                                            cur.visibleToolbarShortcuts + shortcut
                                        }
                                        cur.copy(visibleToolbarShortcuts = next)
                                    }
                                }
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = { isChecked ->
                                    onUpdateSettings { cur ->
                                        val next = if (isChecked) {
                                            cur.visibleToolbarShortcuts + shortcut
                                        } else {
                                            cur.visibleToolbarShortcuts - shortcut
                                        }
                                        cur.copy(visibleToolbarShortcuts = next)
                                    }
                                },
                            )
                            Text(stringResource(labelRes), style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }

            SettingsSection.PRIVACY_SECURITY -> {
                val hasPin = !settings.pinHash.isNullOrBlank()
                val biometricCapable = remember(context) { BiometricUnlockHelper.canUseBiometrics(context) }

                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    ),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = if (hasPin) {
                                stringResource(R.string.lock_status_enabled)
                            } else {
                                stringResource(R.string.lock_status_disabled)
                            },
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        )
                        Text(
                            text = stringResource(R.string.lock_ui_privacy_notice),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (!hasPin) {
                                Button(onClick = onRequestSetPin) {
                                    Text(stringResource(R.string.lock_set_pin))
                                }
                            } else {
                                Button(onClick = onRequestChangePin) {
                                    Text(stringResource(R.string.lock_change_pin))
                                }
                                OutlinedButton(onClick = onRequestDisablePin) {
                                    Text(stringResource(R.string.lock_disable_pin))
                                }
                            }
                        }
                    }
                }

                SettingToggleRow(
                    title = stringResource(R.string.lock_biometric),
                    subtitle = if (biometricCapable) {
                        "Use enrolled fingerprint or face unlock alongside your PIN."
                    } else {
                        "No biometric hardware enrolled on this device — PIN pad will be used automatically."
                    },
                    checked = settings.biometricUnlockEnabled && biometricCapable,
                    onCheckedChange = { enabled ->
                        if (biometricCapable) {
                            onUpdateSettings { it.copy(biometricUnlockEnabled = enabled) }
                        }
                    },
                )

                SettingToggleRow(
                    title = stringResource(R.string.lock_auto_relock),
                    subtitle = "Automatically relock protected notes whenever NoteLab moves to the background.",
                    checked = settings.autoRelockOnBackground,
                    onCheckedChange = { enabled ->
                        onUpdateSettings { it.copy(autoRelockOnBackground = enabled) }
                    },
                )
            }

            SettingsSection.LANGUAGE -> {
                Text(
                    text = stringResource(R.string.language_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AppLanguage.entries.forEach { lang ->
                        val labelRes = when (lang) {
                            AppLanguage.SYSTEM -> R.string.language_system
                            AppLanguage.ENGLISH -> R.string.language_english
                            AppLanguage.ARABIC -> R.string.language_arabic
                        }
                        FilterChip(
                            selected = settings.appLanguage == lang,
                            onClick = { onUpdateSettings { it.copy(appLanguage = lang) } },
                            label = { Text(stringResource(labelRes)) },
                        )
                    }
                }
            }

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

                SettingToggleRow(
                    title = "Auto Shape Snap (Hold-to-Snap)",
                    subtitle = "Hold the stylus stationary at the end of a rough line, arrow, double arrow, arc, semicircle, box, diamond, parallelogram, triangle, circle, or XY axes to snap into crisp vector geometry.",
                    checked = settings.autoShapeSnapEnabled,
                    onCheckedChange = { c -> onUpdateSettings { it.copy(autoShapeSnapEnabled = c) } },
                )

                if (settings.autoShapeSnapEnabled) {
                    SettingSliderRow(
                        title = "Shape Snap Hold Delay",
                        subtitle = "How long to hold still before snapping into a vector shape.",
                        valueLabel = "${settings.autoShapeSnapHoldMs} ms",
                        value = settings.autoShapeSnapHoldMs.toFloat(),
                        range = 250f..700f,
                        onValueChange = { v -> onUpdateSettings { it.copy(autoShapeSnapHoldMs = v.roundToInt().toLong()) } },
                    )
                }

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

                SettingToggleRow(
                    title = "Hide System Navigation Bar",
                    subtitle = "Automatically hides Android's bottom navigation buttons across NoteLab (default ON). Swipe up from the bottom edge to reveal temporarily.",
                    checked = settings.editorImmersiveMode,
                    onCheckedChange = { c -> onUpdateSettings { it.copy(editorImmersiveMode = c) } },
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
                    subtitle = "When OFF (default), Notebook and PDF pages fit tightly with straight vertical scrolling and zero sideways drift.",
                    checked = settings.freeMovementOfPaper,
                    onCheckedChange = { c -> onUpdateSettings { it.copy(freeMovementOfPaper = c) } },
                )

                SettingToggleRow(
                    title = "Slide to add a new page",
                    subtitle = "Pulling past the bottom of the last page in a Notebook automatically appends a fresh page.",
                    checked = settings.slideToAddNewPage,
                    onCheckedChange = { c -> onUpdateSettings { it.copy(slideToAddNewPage = c) } },
                )

                SettingToggleRow(
                    title = "Auto Add Page",
                    subtitle = "Automatically append a new page when writing near the bottom of the last page in a Notebook.",
                    checked = settings.autoAddPageAtBottom,
                    onCheckedChange = { c -> onUpdateSettings { it.copy(autoAddPageAtBottom = c) } },
                )

                HorizontalDivider()

                Text(
                    text = "Quick Note Default Template",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                )
                Text(
                    text = "Pre-selected size, paper tint, and vector template when creating a new Notebook.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Text("Page Size", style = MaterialTheme.typography.labelLarge)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    PaperSize.entries.forEach { sz ->
                        FilterChip(
                            selected = settings.quickNotePaperSize == sz,
                            onClick = { onUpdateSettings { it.copy(quickNotePaperSize = sz) } },
                            label = { Text(sz.displayName) },
                        )
                    }
                }

                Text("Template", style = MaterialTheme.typography.labelLarge)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    PageTemplateType.entries.forEach { tpl ->
                        FilterChip(
                            selected = settings.quickNoteTemplate == tpl,
                            onClick = { onUpdateSettings { it.copy(quickNoteTemplate = tpl) } },
                            label = { Text(tpl.displayName) },
                        )
                    }
                }

                Text("Paper Tint", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PaperTint.entries.forEach { tint ->
                        FilterChip(
                            selected = settings.quickNotePaperTint == tint,
                            onClick = { onUpdateSettings { it.copy(quickNotePaperTint = tint) } },
                            leadingIcon = {
                                Box(
                                    modifier = Modifier
                                        .size(14.dp)
                                        .clip(CircleShape)
                                        .background(Color(tint.backgroundArgb))
                                        .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape),
                                )
                            },
                            label = { Text(tint.displayName) },
                        )
                    }
                }

                Text("Line / Grid Spacing", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TemplateSpacing.entries.forEach { sp ->
                        FilterChip(
                            selected = settings.quickNoteSpacing == sp,
                            onClick = { onUpdateSettings { it.copy(quickNoteSpacing = sp) } },
                            label = { Text(sp.displayName) },
                        )
                    }
                }

                HorizontalDivider()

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

            SettingsSection.LOCAL_BACKUP -> {
                Text(
                    text = "Create an offline ZIP backup containing your folders, tags, notebooks, annotations, bookmarks, and pen presets. Streaming 32 KB I/O keeps RAM flat even on large libraries.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                SettingToggleRow(
                    title = "Include copied PDF files",
                    subtitle = "Default ON. Turn OFF for a compact notes & annotations-only backup archive.",
                    checked = includeCopiedPdfs,
                    onCheckedChange = onToggleIncludeCopiedPdfs,
                )

                if (backupProgress != null) {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
                        ),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = backupProgress.message,
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                            )
                            LinearProgressIndicator(
                                progress = { backupProgress.fraction },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedButton(onClick = onCancelBackupJob) {
                                Text(stringResource(R.string.action_cancel))
                            }
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Button(
                            onClick = onCreateBackup,
                            enabled = backupSupported,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Filled.SaveAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.backup_create))
                        }
                        OutlinedButton(
                            onClick = onRestoreBackup,
                            enabled = backupSupported,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Filled.Restore, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.backup_restore))
                        }
                    }
                }

                if (!backupSupported) {
                    Text(
                        text = "Open Settings from the Library screen to run Local Backup & Restore.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                backupStatusMessage?.let { msg ->
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f),
                        ),
                    ) {
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                }

                backupErrorMessage?.let { err ->
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer,
                        ),
                    ) {
                        Text(
                            text = err,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                }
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

                SettingToggleRow(
                    title = stringResource(R.string.perf_front_buffered_title),
                    subtitle = stringResource(R.string.perf_front_buffered_subtitle),
                    checked = settings.useFrontBufferedRenderer,
                    onCheckedChange = { enabled ->
                        onUpdateSettings { it.copy(useFrontBufferedRenderer = enabled) }
                    },
                )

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
