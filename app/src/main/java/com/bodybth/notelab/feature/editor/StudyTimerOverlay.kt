package com.bodybth.notelab.feature.editor

import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

enum class StudyTimerMode {
    STOPWATCH,
    COUNTDOWN,
}

/**
 * Pure-Kotlin state model for NoteLab's built-in Study Timer (Stopwatch & Pomodoro Countdown).
 */
data class StudyTimerState(
    val isVisible: Boolean = false,
    val mode: StudyTimerMode = StudyTimerMode.COUNTDOWN,
    val presetMinutes: Int = 25,
    val elapsedOrRemainingSeconds: Int = 25 * 60,
    val isRunning: Boolean = false,
    val hasCompleted: Boolean = false,
    val gentleAlertEnabled: Boolean = true,
) {
    fun tickOneSecond(): StudyTimerState {
        if (!isRunning) return this
        return when (mode) {
            StudyTimerMode.STOPWATCH -> copy(elapsedOrRemainingSeconds = elapsedOrRemainingSeconds + 1)
            StudyTimerMode.COUNTDOWN -> {
                if (elapsedOrRemainingSeconds <= 1) {
                    copy(elapsedOrRemainingSeconds = 0, isRunning = false, hasCompleted = true)
                } else {
                    copy(elapsedOrRemainingSeconds = elapsedOrRemainingSeconds - 1)
                }
            }
        }
    }

    fun reset(): StudyTimerState = copy(
        elapsedOrRemainingSeconds = if (mode == StudyTimerMode.COUNTDOWN) presetMinutes * 60 else 0,
        isRunning = false,
        hasCompleted = false,
    )

    fun formattedTime(): String = formatSeconds(elapsedOrRemainingSeconds)

    companion object {
        fun formatSeconds(totalSeconds: Int): String {
            val safe = totalSeconds.coerceAtLeast(0)
            val hrs = safe / 3600
            val mins = (safe % 3600) / 60
            val secs = safe % 60
            return if (hrs > 0) {
                "%d:%02d:%02d".format(hrs, mins, secs)
            } else {
                "%02d:%02d".format(mins, secs)
            }
        }
    }
}

/**
 * Compact draggable translucent floating study timer pill (`14:32 ⏸ ↻ ✕`) that stays completely
 * out of the way while studying or solving exam sheets.
 */
@Composable
fun StudyTimerPill(
    state: StudyTimerState,
    containerWidthPx: Float,
    containerHeightPx: Float,
    onTogglePlayPause: () -> Unit,
    onReset: () -> Unit,
    onConfigure: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var offsetX by remember { mutableFloatStateOf(16f) }
    var offsetY by remember { mutableFloatStateOf(64f) }

    // Gentle visual flash + optional subtle vibration & soft chime when countdown finishes
    LaunchedEffect(state.hasCompleted) {
        if (state.hasCompleted && state.gentleAlertEnabled) {
            runCatching {
                val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val vm = context.getSystemService(VibratorManager::class.java)
                    vm?.defaultVibrator
                } else {
                    @Suppress("DEPRECATION")
                    context.getSystemService(Vibrator::class.java)
                }
                vibrator?.vibrate(VibrationEffect.createOneShot(240L, VibrationEffect.DEFAULT_AMPLITUDE))
            }
            runCatching {
                val tone = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 45)
                tone.startTone(ToneGenerator.TONE_PROP_BEEP2, 260)
                delay(320L)
                tone.release()
            }
        }
    }

    val pillColor by animateColorAsState(
        targetValue = if (state.hasCompleted) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surface.copy(alpha = 0.88f)
        },
        label = "timerPillBg",
    )

    val maxX = (containerWidthPx - 220f).coerceAtLeast(16f)
    val maxY = (containerHeightPx - 90f).coerceAtLeast(16f)

    Box(
        modifier = modifier
            .absoluteOffset {
                IntOffset(
                    offsetX.coerceIn(8f, maxX).roundToInt(),
                    offsetY.coerceIn(8f, maxY).roundToInt(),
                )
            }
            .pointerInput(containerWidthPx, containerHeightPx) {
                detectDragGestures { change, dragAmount ->
                    change.consume()
                    offsetX = (offsetX + dragAmount.x).coerceIn(8f, maxX)
                    offsetY = (offsetY + dragAmount.y).coerceIn(8f, maxY)
                }
            },
    ) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = pillColor,
            tonalElevation = 6.dp,
            shadowElevation = 6.dp,
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                IconButton(onClick = onConfigure, modifier = Modifier.size(28.dp)) {
                    Icon(
                        imageVector = Icons.Filled.Timer,
                        contentDescription = "Configure Timer",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp),
                    )
                }
                Text(
                    text = state.formattedTime(),
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                    ),
                    color = if (state.hasCompleted) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                )
                Spacer(Modifier.width(2.dp))
                IconButton(onClick = onTogglePlayPause, modifier = Modifier.size(28.dp)) {
                    Icon(
                        imageVector = if (state.isRunning) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = if (state.isRunning) "Pause" else "Start",
                        modifier = Modifier.size(17.dp),
                    )
                }
                IconButton(onClick = onReset, modifier = Modifier.size(28.dp)) {
                    Icon(
                        imageVector = Icons.Filled.Refresh,
                        contentDescription = "Reset",
                        modifier = Modifier.size(16.dp),
                    )
                }
                IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = "Close Timer",
                        modifier = Modifier.size(15.dp),
                    )
                }
            }
        }
    }
}

/**
 * Compact dialog to configure Study Timer mode (Stopwatch vs Pomodoro Countdown: 25m / 45m / 60m / Custom).
 */
@Composable
fun StudyTimerSetupDialog(
    initialState: StudyTimerState,
    onStartTimer: (StudyTimerState) -> Unit,
    onDismiss: () -> Unit,
) {
    var mode by remember { mutableStateOf(initialState.mode) }
    var minutesText by remember { mutableStateOf(initialState.presetMinutes.toString()) }
    var gentleAlert by remember { mutableStateOf(initialState.gentleAlertEnabled) }

    val parsedMinutes = minutesText.toIntOrNull()?.coerceIn(1, 240) ?: 25

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Filled.Timer, contentDescription = null) },
        title = { Text(androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.timer_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        selected = mode == StudyTimerMode.COUNTDOWN,
                        onClick = { mode = StudyTimerMode.COUNTDOWN },
                        label = { Text(androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.timer_countdown)) },
                        modifier = Modifier.weight(1f),
                    )
                    FilterChip(
                        selected = mode == StudyTimerMode.STOPWATCH,
                        onClick = { mode = StudyTimerMode.STOPWATCH },
                        label = { Text(androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.timer_stopwatch)) },
                        modifier = Modifier.weight(1f),
                    )
                }

                if (mode == StudyTimerMode.COUNTDOWN) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(25, 45, 60).forEach { mins ->
                            FilterChip(
                                selected = parsedMinutes == mins,
                                onClick = { minutesText = mins.toString() },
                                label = { Text("${mins}m") },
                            )
                        }
                    }
                    OutlinedTextField(
                        value = minutesText,
                        onValueChange = { minutesText = it.filter(Char::isDigit).take(3) },
                        label = { Text(androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.timer_custom_minutes)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.timer_gentle_alert),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Switch(checked = gentleAlert, onCheckedChange = { gentleAlert = it })
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val seconds = if (mode == StudyTimerMode.COUNTDOWN) parsedMinutes * 60 else 0
                    onStartTimer(
                        StudyTimerState(
                            isVisible = true,
                            mode = mode,
                            presetMinutes = parsedMinutes,
                            elapsedOrRemainingSeconds = seconds,
                            isRunning = true,
                            hasCompleted = false,
                            gentleAlertEnabled = gentleAlert,
                        ),
                    )
                },
            ) {
                Text(androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.action_start))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(androidx.compose.ui.res.stringResource(com.bodybth.notelab.R.string.action_cancel))
            }
        },
    )
}
