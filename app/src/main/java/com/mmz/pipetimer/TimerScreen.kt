package com.mmz.pipetimer

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val PipeBlue = Color(0xFF006699)
private val RunningGreen = Color(0xFF087453)

internal data class TimerPreset(val seconds: Int? = null, val diameterMm: Int? = null)

@Composable
internal fun TimerScreen(
    seconds: Long,
    running: Boolean,
    completed: Boolean,
    stopped: Boolean,
    preset: TimerPreset,
    voiceEnabled: Boolean,
    voiceStatus: Int?,
    soundUnavailable: Boolean,
    onVoiceToggle: (Boolean) -> Unit,
    onPresetSelected: (TimerPreset) -> Unit,
    darkTheme: Boolean,
    onThemeToggle: () -> Unit,
    onToggle: () -> Unit
) {
    // Keep a single editor across both layouts. A new preset invalidates an old draft.
    var menuOpen by rememberSaveable(preset, running) { mutableStateOf(false) }
    var manualOpen by rememberSaveable(preset, running) { mutableStateOf(false) }
    val settingsControls: @Composable () -> Unit = {
        TimerPresetControl(
            preset, running, menuOpen,
            onMenuChange = { menuOpen = it },
            onManual = { manualOpen = true },
            onSelect = onPresetSelected
        )
        VoiceControl(voiceEnabled, voiceStatus, onVoiceToggle)
    }
    if (manualOpen && !running) {
        ManualTimerDialog(preset, onDismiss = { manualOpen = false }, onSelect = onPresetSelected)
    }
    Surface(Modifier.fillMaxSize()) {
        BoxWithConstraints(
            modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing).padding(12.dp),
            contentAlignment = Alignment.TopCenter
        ) {
            val wideLayout = maxWidth >= 480.dp && maxWidth > maxHeight
            Column(Modifier.widthIn(max = if (wideLayout) 1080.dp else 560.dp).fillMaxSize()) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stringResource(R.string.table_title),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onThemeToggle) {
                        Icon(
                            painterResource(if (darkTheme) R.drawable.ic_light_mode else R.drawable.ic_dark_mode),
                            contentDescription = stringResource(
                                if (darkTheme) R.string.switch_to_light_theme else R.string.switch_to_dark_theme
                            )
                        )
                    }
                }
                if (soundUnavailable) {
                    Text(
                        stringResource(R.string.timer_sound_unavailable),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
                BoxWithConstraints(Modifier.fillMaxWidth().weight(1f).padding(top = 8.dp)) {
                    val availableHeight = maxHeight
                    if (wideLayout) {
                        Row(
                            Modifier.fillMaxSize(),
                            horizontalArrangement = Arrangement.spacedBy(if (maxWidth < 620.dp) 12.dp else 24.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            WeldingTable(Modifier.weight(3f), compact = availableHeight < 460.dp)
                            TimerControls(
                                seconds, running, completed, stopped, Modifier.weight(2f), onToggle, settingsControls
                            )
                        }
                    } else {
                        Column(
                            Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterVertically)
                        ) {
                            WeldingTable(Modifier.weight(1f, fill = false), compact = availableHeight < 660.dp)
                            TimerControls(
                                seconds, running, completed, stopped,
                                Modifier.heightIn(max = availableHeight * 0.58f), onToggle, settingsControls
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TimerControls(
    seconds: Long,
    running: Boolean,
    completed: Boolean,
    stopped: Boolean,
    modifier: Modifier,
    onToggle: () -> Unit,
    settingsControls: @Composable () -> Unit
) {
    Column(
        modifier.verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = stringResource(
                when {
                    running -> R.string.timer_running
                    completed -> R.string.timer_completed
                    stopped -> R.string.timer_stopped
                    else -> R.string.timer_ready
                }
            ),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = stringResource(R.string.seconds, seconds),
            style = MaterialTheme.typography.displayLarge,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(top = 4.dp, bottom = 16.dp)
        )
        // A change of action must cancel a press that is still in progress.
        key(running) {
            Button(
                onClick = onToggle,
                modifier = Modifier.fillMaxWidth().heightIn(min = 60.dp),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (running) RunningGreen else PipeBlue,
                    contentColor = Color.White
                )
            ) {
                Text(
                    text = stringResource(if (running) R.string.timer_stop else R.string.timer_start),
                    style = MaterialTheme.typography.titleLarge
                )
            }
        }
        settingsControls()
    }
}

@Composable
private fun TimerPresetControl(
    preset: TimerPreset,
    running: Boolean,
    menuOpen: Boolean,
    onMenuChange: (Boolean) -> Unit,
    onManual: () -> Unit,
    onSelect: (TimerPreset) -> Unit
) {
    Box(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        FilledTonalButton(
            onClick = { onMenuChange(true) },
            enabled = !running,
            modifier = Modifier.testTag("timerPreset").fillMaxWidth().heightIn(min = 48.dp),
            shape = RoundedCornerShape(16.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)
        ) {
            val icon = when {
                preset.seconds == null -> R.drawable.ic_timer_unlimited
                preset.diameterMm != null -> R.drawable.ic_pipe_diameter
                else -> R.drawable.ic_timer_manual
            }
            val label = when {
                preset.seconds == null -> stringResource(R.string.timer_infinite)
                preset.diameterMm != null -> stringResource(
                    R.string.timer_diameter_option, preset.diameterMm, preset.seconds
                )
                else -> stringResource(R.string.timer_manual_selected, preset.seconds)
            }
            Icon(painterResource(icon), contentDescription = null)
            Text(
                text = label,
                modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            Icon(
                painterResource(R.drawable.ic_expand_more),
                contentDescription = null,
                modifier = Modifier.rotate(if (menuOpen && !running) 180f else 0f)
            )
        }
        DropdownMenu(expanded = menuOpen && !running, onDismissRequest = { onMenuChange(false) }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.timer_infinite)) },
                leadingIcon = { Icon(painterResource(R.drawable.ic_timer_unlimited), contentDescription = null) },
                onClick = {
                    onMenuChange(false)
                    onSelect(TimerPreset())
                }
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.timer_manual)) },
                leadingIcon = { Icon(painterResource(R.drawable.ic_timer_manual), contentDescription = null) },
                onClick = {
                    onMenuChange(false)
                    onManual()
                }
            )
            weldingRows.forEach { row ->
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.timer_diameter_option, row.diameterMm, row.heatSeconds)) },
                    leadingIcon = { Icon(painterResource(R.drawable.ic_pipe_diameter), contentDescription = null) },
                    onClick = {
                        onMenuChange(false)
                        onSelect(TimerPreset(row.heatSeconds, row.diameterMm))
                    }
                )
            }
        }
    }
}

@Composable
private fun ManualTimerDialog(preset: TimerPreset, onDismiss: () -> Unit, onSelect: (TimerPreset) -> Unit) {
    var input by rememberSaveable(preset) { mutableStateOf(preset.seconds?.toString().orEmpty()) }
    val duration = input.toIntOrNull()?.takeIf { it > 0 }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.timer_manual)) },
        text = {
            OutlinedTextField(
                value = input,
                onValueChange = { value ->
                    // Reject the entire edit to avoid applying a truncated duration.
                    if (value.length <= 10 && value.all(Char::isDigit)) input = value
                },
                label = { Text(stringResource(R.string.timer_duration_seconds)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
            )
        },
        confirmButton = {
            TextButton(enabled = duration != null, onClick = {
                duration?.let { onSelect(TimerPreset(it)) }
                onDismiss()
            }) { Text(stringResource(R.string.timer_apply)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) }
        }
    )
}

@Composable
private fun VoiceControl(enabled: Boolean, status: Int?, onToggle: (Boolean) -> Unit) {
    val label = stringResource(R.string.voice_control)
    Row(
        Modifier.fillMaxWidth().padding(top = 8.dp)
            .toggleable(value = enabled, role = Role.Switch, onValueChange = onToggle)
            .heightIn(min = 48.dp)
            .semantics { contentDescription = label },
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked = enabled, onCheckedChange = null)
    }
    if (status != null) {
        Text(
            stringResource(status),
            Modifier.fillMaxWidth(),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

private data class WeldingRow(
    val diameterMm: Int,
    val depthMm: String,
    val heatSeconds: Int,
    val weldSeconds: Int,
    val coolMinutes: Int
)

private val weldingRows = listOf(
    WeldingRow(20, "14", 5, 4, 3),
    WeldingRow(25, "16", 7, 4, 3),
    WeldingRow(32, "20", 8, 4, 4),
    WeldingRow(40, "21", 12, 6, 4),
    WeldingRow(50, "22,5", 18, 6, 5),
    WeldingRow(63, "24", 24, 6, 6),
    WeldingRow(75, "28,5", 30, 8, 8),
    WeldingRow(90, "33", 40, 8, 8),
    WeldingRow(110, "39", 50, 10, 10)
)

@Composable
private fun WeldingTable(modifier: Modifier, compact: Boolean) {
    Column(modifier) {
        BoxWithConstraints(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))) {
            // Measure in units of the header font, including Android's nonlinear font scaling.
            val density = LocalDensity.current
            val smallHeader = maxWidth < with(density) { 12.sp.toDp() * 28 }
            val tableWidth = maxOf(maxWidth, with(density) { 11.sp.toDp() * 23 })
            Column(Modifier.horizontalScroll(rememberScrollState()).width(tableWidth)) {
                TableRow(
                    listOf(
                        stringResource(R.string.diameter), stringResource(R.string.depth),
                        stringResource(R.string.heating), stringResource(R.string.welding),
                        stringResource(R.string.cooling)
                    ),
                    compact, header = true, smallHeader = smallHeader
                )
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    weldingRows.forEachIndexed { index, row ->
                        TableRow(
                            listOf(
                                row.diameterMm.toString(), row.depthMm, row.heatSeconds.toString(),
                                row.weldSeconds.toString(), row.coolMinutes.toString()
                            ),
                            compact, shaded = index % 2 == 0
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TableRow(
    values: List<String>,
    compact: Boolean,
    header: Boolean = false,
    smallHeader: Boolean = false,
    shaded: Boolean = false
) {
    val background = when {
        header -> PipeBlue
        shaded -> MaterialTheme.colorScheme.surfaceContainerHigh
        else -> MaterialTheme.colorScheme.surfaceContainerLow
    }
    Row(
        Modifier.fillMaxWidth().background(background).padding(vertical = if (compact) 3.dp else 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        values.forEachIndexed { index, value ->
            val columnWeight = when (index) {
                0 -> 1.1f
                4 -> 1.3f
                else -> 1f
            }
            Text(
                text = value,
                modifier = Modifier.weight(columnWeight),
                textAlign = TextAlign.Center,
                color = if (header) Color.White else MaterialTheme.colorScheme.onSurface,
                fontWeight = if (header || index == 0) FontWeight.Bold else FontWeight.Normal,
                style = when {
                    !header -> MaterialTheme.typography.bodyLarge
                    smallHeader -> MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.sp)
                    else -> MaterialTheme.typography.labelMedium
                }
            )
        }
    }
}
