package com.bodybth.notelab.feature.security

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.bodybth.notelab.R
import com.bodybth.notelab.core.security.PinLockoutPolicy
import com.bodybth.notelab.core.security.PinSecurityHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class PinDialogMode {
    SETUP_NEW,
    VERIFY_UNLOCK,
    CHANGE_PIN,
}

/**
 * Clean 4–6 digit PIN pad dialog supporting Setup, Verify/Unlock (with optional Biometric trigger),
 * and Change PIN flows. Runs PBKDF2 hashing/verification off the UI thread (`Dispatchers.Default`),
 * enforces persistent brute-force lockout with a live countdown, and transparently upgrades legacy
 * SHA-256 PINs to PBKDF2WithHmacSHA256 upon successful verification.
 */
@Composable
fun PinLockDialog(
    mode: PinDialogMode,
    storedPinHash: String?,
    biometricAvailable: Boolean,
    title: String,
    subtitle: String,
    failedAttempts: Int = 0,
    lockoutUntilEpochMs: Long = 0L,
    onRequestBiometric: (() -> Unit)? = null,
    onFailedAttempt: () -> Unit = {},
    onPinVerified: (upgradedHash: String?) -> Unit = {},
    onUnlocked: () -> Unit = {},
    onPinSaved: (String) -> Unit = {},
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var step by remember(mode) {
        mutableStateOf(
            when (mode) {
                PinDialogMode.SETUP_NEW -> 1 // 1 = enter new, 2 = confirm new
                PinDialogMode.VERIFY_UNLOCK -> 0 // 0 = verify existing
                PinDialogMode.CHANGE_PIN -> if (storedPinHash != null) 0 else 1
            },
        )
    }
    var firstDraft by remember { mutableStateOf("") }
    var pinInput by remember { mutableStateOf("") }
    var errorText by remember { mutableStateOf<String?>(null) }
    var isComputing by remember { mutableStateOf(false) }

    // Live 1-second countdown whenever brute-force lockout is active (persisted across app restarts)
    var remainingLockoutSec by remember(lockoutUntilEpochMs) {
        mutableIntStateOf(PinLockoutPolicy.remainingLockoutSeconds(lockoutUntilEpochMs))
    }
    LaunchedEffect(lockoutUntilEpochMs) {
        var rem = PinLockoutPolicy.remainingLockoutSeconds(lockoutUntilEpochMs)
        remainingLockoutSec = rem
        while (rem > 0) {
            delay(500L)
            rem = PinLockoutPolicy.remainingLockoutSeconds(lockoutUntilEpochMs)
            remainingLockoutSec = rem
        }
    }

    val isLockedOut = step == 0 && remainingLockoutSec > 0
    val keypadEnabled = !isComputing && !isLockedOut

    val activeSubtitle = when (step) {
        0 -> subtitle
        1 -> stringResource(R.string.lock_enter_new_pin)
        else -> stringResource(R.string.lock_confirm_new_pin)
    }

    fun submitCurrentPin() {
        if (isComputing || isLockedOut) return
        if (!PinSecurityHelper.isValidPinFormat(pinInput)) {
            errorText = context.getString(R.string.lock_error_pin_format)
            return
        }
        val candidate = pinInput
        when (step) {
            0 -> {
                isComputing = true
                errorText = null
                scope.launch {
                    val result = withContext(Dispatchers.Default) {
                        PinSecurityHelper.verifyPinWithUpgrade(candidate, storedPinHash)
                    }
                    isComputing = false
                    if (result.isValid) {
                        onPinVerified(result.upgradedHash)
                        if (mode == PinDialogMode.CHANGE_PIN) {
                            pinInput = ""
                            step = 1
                        } else {
                            onUnlocked()
                        }
                    } else {
                        val nextAttempts = failedAttempts + 1
                        val attemptsLeft = PinLockoutPolicy.attemptsRemainingBeforeNextLockout(nextAttempts)
                        onFailedAttempt()
                        pinInput = ""
                        errorText = if (nextAttempts % PinLockoutPolicy.ATTEMPTS_PER_LOCKOUT_BURST == 0) {
                            null // Lockout countdown message will immediately display
                        } else {
                            context.getString(R.string.lock_error_incorrect_attempts_left, attemptsLeft)
                        }
                    }
                }
            }
            1 -> {
                firstDraft = candidate
                pinInput = ""
                errorText = null
                step = 2
            }
            2 -> {
                if (candidate == firstDraft) {
                    isComputing = true
                    errorText = null
                    scope.launch {
                        val hash = withContext(Dispatchers.Default) {
                            PinSecurityHelper.createSaltedHash(candidate)
                        }
                        isComputing = false
                        onPinSaved(hash)
                    }
                } else {
                    errorText = context.getString(R.string.lock_error_pin_mismatch)
                    firstDraft = ""
                    pinInput = ""
                    step = 1
                }
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!isComputing) onDismiss() },
        icon = { Icon(Icons.Filled.Lock, contentDescription = null) },
        title = { Text(title, textAlign = TextAlign.Center) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = activeSubtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )

                // PIN dots indicator (up to 6 digits)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(vertical = 4.dp),
                ) {
                    repeat(6) { idx ->
                        val filled = idx < pinInput.length
                        Box(
                            modifier = Modifier
                                .size(if (filled) 13.dp else 10.dp)
                                .clip(CircleShape)
                                .background(
                                    if (filled) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.outlineVariant
                                    },
                                ),
                        )
                    }
                }

                if (isComputing) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text(
                            text = stringResource(R.string.lock_verifying),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                } else if (isLockedOut) {
                    Text(
                        text = stringResource(R.string.lock_lockout_countdown, remainingLockoutSec),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.error,
                        textAlign = TextAlign.Center,
                    )
                } else {
                    errorText?.let { err ->
                        Text(
                            text = err,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.error,
                            textAlign = TextAlign.Center,
                        )
                    }
                }

                // Compact 3x4 keypad
                val rows = listOf(
                    listOf("1", "2", "3"),
                    listOf("4", "5", "6"),
                    listOf("7", "8", "9"),
                )
                rows.forEach { row ->
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        row.forEach { digit ->
                            FilledTonalButton(
                                enabled = keypadEnabled,
                                onClick = {
                                    if (pinInput.length < 6) {
                                        pinInput += digit
                                        errorText = null
                                    }
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(44.dp),
                                shape = RoundedCornerShape(12.dp),
                            ) {
                                Text(digit, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold))
                            }
                        }
                    }
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (step == 0 && biometricAvailable && onRequestBiometric != null) {
                        OutlinedButton(
                            enabled = !isComputing,
                            onClick = onRequestBiometric,
                            modifier = Modifier
                                .weight(1f)
                                .height(44.dp),
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Icon(
                                Icons.Filled.Fingerprint,
                                contentDescription = stringResource(R.string.lock_biometric),
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    } else {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                    FilledTonalButton(
                        enabled = keypadEnabled,
                        onClick = {
                            if (pinInput.length < 6) {
                                pinInput += "0"
                                errorText = null
                            }
                        },
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text("0", style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold))
                    }
                    OutlinedButton(
                        enabled = keypadEnabled,
                        onClick = {
                            if (pinInput.isNotEmpty()) {
                                pinInput = pinInput.dropLast(1)
                                errorText = null
                            }
                        },
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.Backspace,
                            contentDescription = stringResource(R.string.action_back),
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = keypadEnabled && PinSecurityHelper.isValidPinFormat(pinInput),
                onClick = ::submitCurrentPin,
            ) {
                Text(
                    when (step) {
                        0 -> stringResource(R.string.action_unlock)
                        1 -> stringResource(R.string.action_next)
                        else -> stringResource(R.string.lock_save_pin)
                    },
                )
            }
        },
        dismissButton = {
            TextButton(enabled = !isComputing, onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}
