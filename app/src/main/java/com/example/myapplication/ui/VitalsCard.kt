package com.example.myapplication.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.example.myapplication.ble.WatchInfo
import com.example.myapplication.ui.components.GhostButton
import com.example.myapplication.ui.components.Label
import com.example.myapplication.ui.components.PopButton
import com.example.myapplication.ui.components.PopCard
import com.example.myapplication.ui.components.PulseDot
import com.example.myapplication.ui.theme.Amber
import com.example.myapplication.ui.theme.Aqua
import com.example.myapplication.ui.theme.Ink
import com.example.myapplication.ui.theme.TextMuted
import com.example.myapplication.ui.theme.TextPrimary
import com.example.myapplication.ui.theme.TextSecondary
import com.example.myapplication.ui.theme.Violet
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val timeFormat = SimpleDateFormat("HH:mm", Locale.getDefault())

/**
 * SpO2, blood pressure and breathing rate from the watch's live measurement (the same one the
 * heart tile starts), falling back to the latest synced SpO2.
 */
@Composable
fun VitalsCard(info: WatchInfo, onMeasure: () -> Unit, onStop: () -> Unit) {
    val m = info.measurement
    val liveOxygen = m?.oxygen?.takeIf { it in 70..100 }
    val syncedOxygen = info.history.oxygen.lastOrNull()
    val oxygen = liveOxygen ?: syncedOxygen?.value
    val pressure = m?.takeIf { it.systolic in 70..250 && it.diastolic in 40..150 }
    val breathing = m?.breathing?.takeIf { it in 4..60 }

    PopCard(accent = if (info.isMeasuring) Aqua else null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (info.isMeasuring) {
                PulseDot(Aqua, size = 6.dp)
                Spacer(Modifier.width(8.dp))
                Label("Vitals")
            } else {
                Label("Vitals", dot = Aqua)
            }
        }
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth()) {
            Vital("SpO₂", oxygen?.toString(), "%", Aqua, Modifier.weight(1f))
            Vital("Blood pressure", pressure?.let { "${it.systolic}/${it.diastolic}" }, "mmHg", Violet, Modifier.weight(1.4f))
            Vital("Breathing", breathing?.toString(), "/min", Amber, Modifier.weight(1f))
        }
        Spacer(Modifier.height(12.dp))
        Text(
            when {
                info.isMeasuring && m?.systolic == 0 -> "Measuring… keep still with the watch snug. Blood pressure comes last."
                info.isMeasuring -> "Measuring… keep still with the watch snug."
                info.measuredAt != null -> "Measured at ${timeFormat.format(Date(info.measuredAt))}"
                syncedOxygen != null -> "SpO₂ from history, ${timeFormat.format(Date(syncedOxygen.time))}. Measure for the rest."
                else -> "Measure to see SpO₂, blood pressure and breathing rate. Takes about a minute."
            },
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
        )
        Spacer(Modifier.height(16.dp))
        if (info.isMeasuring) {
            GhostButton("Stop", onStop, Modifier.fillMaxWidth(), color = Aqua)
        } else {
            PopButton("Measure vitals", onMeasure, color = Aqua, contentColor = Ink, fullWidth = true, depth = 4.dp)
        }
        Spacer(Modifier.height(10.dp))
        Text(
            "Wrist estimates for wellness, not medical readings.",
            style = MaterialTheme.typography.labelSmall,
            color = TextMuted,
        )
    }
}

@Composable
private fun Vital(label: String, value: String?, unit: String, color: Color, modifier: Modifier) {
    Column(modifier) {
        Text(label.uppercase(), style = MaterialTheme.typography.labelSmall, color = color)
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value ?: "—", style = MaterialTheme.typography.headlineSmall, color = TextPrimary)
            if (value != null) {
                Spacer(Modifier.width(3.dp))
                Text(unit, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            }
        }
    }
}
