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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.bodybth.notelab.core.security.PinSecurityHelper

enum class PinDialogMode {
    SETUP_NEW,
    VERIFY_UNLOCK,
    CHANGE_PIN,
}

/**
 * Clean 4–6 digit PIN pad dialog supporting Setup, Verify/Unlock (with optional Biometric trigger),
 * and Change PIN flows with zero third-party UI dependencies.
 */
@Composable
fun PinLockDialog(
    mode: PinDialogMode,
    storedPinHash: String?,
    biometricAvailable: Boolean,
    title: String,
    subtitle: String,
    onRequestBiometric: (() -> Unit)? = null,
    onUnlocked: () -> Unit = {},
    onPinSaved: (String) -> Unit = {},
    onDismiss: () -> Unit,
) {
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

    val activeSubtitle = when (step) {
        0 -> subtitle
        1 -> "Enter a 4 to 6 digit PIN"
        else -> "Confirm your new PIN"
    }

    fun submitCurrentPin() {
        if (!PinSecurityHelper.isValidPinFormat(pinInput)) {
            errorText = "Enter 4 to 6 digits"
            return
        }
        when (step) {
            0 -> {
                if (PinSecurityHelper.verifyPin(pinInput, storedPinHash)) {
                    errorText = null
                    if (mode == PinDialogMode.CHANGE_PIN) {
                        pinInput = ""
                        step = 1
                    } else {
                        onUnlocked()
                    }
                } else {
                    errorText = "Incorrect PIN"
                    pinInput = ""
                }
            }
            1 -> {
                firstDraft = pinInput
                pinInput = ""
                errorText = null
                step = 2
            }
            2 -> {
                if (pinInput == firstDraft) {
                    val hash = PinSecurityHelper.createSaltedHash(pinInput)
                    onPinSaved(hash)
                } else {
                    errorText = "PINs do not match — try again"
                    firstDraft = ""
                    pinInput = ""
                    step = 1
                }
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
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

                errorText?.let { err ->
                    Text(
                        text = err,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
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
                            onClick = onRequestBiometric,
                            modifier = Modifier
                                .weight(1f)
                                .height(44.dp),
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Icon(Icons.Filled.Fingerprint, contentDescription = "Biometric", modifier = Modifier.size(20.dp))
                        }
                    } else {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                    FilledTonalButton(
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
                            contentDescription = "Backspace",
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = PinSecurityHelper.isValidPinFormat(pinInput),
                onClick = ::submitCurrentPin,
            ) {
                Text(
                    when (step) {
                        0 -> "Unlock"
                        1 -> "Next"
                        else -> "Save PIN"
                    },
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}
