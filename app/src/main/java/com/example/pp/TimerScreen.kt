package com.example.pp

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val PipeBlue = Color(0xFF006699)
private val RunningGreen = Color(0xFF087453)

@Composable
internal fun TimerScreen(seconds: Long, running: Boolean, onToggle: () -> Unit) {
    Surface(Modifier.fillMaxSize()) {
        BoxWithConstraints(
            modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing).padding(12.dp),
            contentAlignment = Alignment.Center
        ) {
            val availableHeight = maxHeight
            if (maxWidth >= 480.dp && maxWidth > availableHeight) {
                Row(
                    Modifier.widthIn(max = 1080.dp).fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(if (maxWidth < 620.dp) 12.dp else 24.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    WeldingTable(Modifier.weight(3f), compact = availableHeight < 460.dp)
                    TimerControls(seconds, running, onToggle, Modifier.weight(2f))
                }
            } else {
                Column(
                    Modifier.widthIn(max = 560.dp).fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterVertically)
                ) {
                    WeldingTable(Modifier.weight(1f, fill = false), compact = availableHeight < 660.dp)
                    TimerControls(seconds, running, onToggle, Modifier.heightIn(max = availableHeight * 0.5f))
                }
            }
        }
    }
}

@Composable
private fun TimerControls(
    seconds: Long,
    running: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier
) {
    Column(
        modifier.verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = stringResource(if (running) R.string.timer_running else R.string.timer_paused),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = stringResource(R.string.seconds, seconds),
            style = MaterialTheme.typography.displayLarge,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(top = 4.dp, bottom = 16.dp)
        )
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
                text = stringResource(if (running) R.string.pause else R.string.resume),
                style = MaterialTheme.typography.titleLarge
            )
        }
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
        Text(
            text = stringResource(R.string.table_title),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(bottom = if (compact) 8.dp else 16.dp)
        )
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
