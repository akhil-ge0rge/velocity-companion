package com.example.myapplication.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDefaults
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.unit.dp
import com.example.myapplication.ble.FitCloudProtocol
import com.example.myapplication.ble.WatchSettings
import com.example.myapplication.ui.components.Label
import com.example.myapplication.ui.components.PopButton
import com.example.myapplication.ui.components.PopCard
import com.example.myapplication.ui.theme.Aqua
import com.example.myapplication.ui.theme.Coral
import com.example.myapplication.ui.theme.Danger
import com.example.myapplication.ui.theme.Hairline
import com.example.myapplication.ui.theme.Ink
import com.example.myapplication.ui.theme.Lime
import com.example.myapplication.ui.theme.Surface
import com.example.myapplication.ui.theme.SurfaceRaised
import com.example.myapplication.ui.theme.TextMuted
import com.example.myapplication.ui.theme.TextPrimary
import com.example.myapplication.ui.theme.TextSecondary
import com.example.myapplication.ui.theme.Violet
import kotlinx.coroutines.delay

typealias SaveSchedule = (FitCloudProtocol.Schedule, ByteArray) -> Unit

/** Buzz the watch, and a note on finding the phone from the watch. */
@Composable
fun FindWatchCard(onFindWatch: (onDone: (Boolean) -> Unit) -> Unit) {
    var status by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(status) { if (status != null) { delay(4000); status = null } }
    PopCard {
        Label("Find", dot = Coral)
        Spacer(Modifier.height(12.dp))
        Text(
            when (status) {
                true -> "Your watch is buzzing."
                false -> "The watch didn't respond. Is it nearby?"
                null -> "Make your watch buzz so you can find it."
            },
            style = MaterialTheme.typography.bodyMedium,
            color = if (status == false) Danger else TextSecondary,
        )
        Spacer(Modifier.height(16.dp))
        PopButton("Buzz my watch", { onFindWatch { status = it } }, fullWidth = true, depth = 4.dp)
        Spacer(Modifier.height(12.dp))
        Text(
            "Lost your phone? Use Find phone on the watch and this phone rings, even on silent, while this app is open.",
            style = MaterialTheme.typography.bodySmall,
            color = TextMuted,
        )
    }
}

/** Raise to wake and do not disturb. Hidden parts are ones this watch doesn't offer. */
@Composable
fun DisplayCard(settings: WatchSettings, onSave: SaveSchedule) {
    val wake = settings.raiseToWake
    val dnd = settings.doNotDisturb
    if (settings.loaded && wake == null && dnd == null) return
    PopCard {
        Label("Display", dot = Violet)
        if (!settings.loaded) {
            Spacer(Modifier.height(12.dp))
            Text("Reading your watch's settings…", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            return@PopCard
        }
        wake?.let {
            ScheduleBlock(
                title = "Raise to wake",
                caption = if (it.enabled) "Lifting your wrist turns the screen on between these times." else "Off. Press the button to see the screen.",
                schedule = it,
                saving = settings.saving == it.id,
                onSave = onSave,
            )
        }
        dnd?.let {
            ScheduleBlock(
                title = "Do not disturb",
                caption = if (it.enabled) "No buzzing for notifications or calls between these times." else "Off. Notifications buzz at any time.",
                schedule = it,
                saving = settings.saving == it.id,
                onSave = onSave,
            )
        }
        settings.error?.let { ErrorText(it) }
        Spacer(Modifier.height(12.dp))
        Text(
            "Brightness and how long the screen stays on are set on the watch itself; the watch doesn't let apps change them.",
            style = MaterialTheme.typography.bodySmall,
            color = TextMuted,
        )
    }
}

private val intervals = listOf(5, 10, 15, 30, 60)

/** Automatic heart rate and SpO2 checks through the day. */
@Composable
fun HealthMonitorCard(settings: WatchSettings, onSave: SaveSchedule) {
    val health = settings.healthMonitor ?: return
    val saving = settings.saving == health.id
    PopCard(accent = if (health.enabled) Aqua else null) {
        Label("Automatic health checks", dot = Aqua)
        ScheduleBlock(
            title = "Heart rate & SpO2",
            caption = if (health.enabled) {
                "The watch measures by itself" + (health.interval?.let { " every ${intervalLabel(it)}" } ?: "") +
                    ". More often uses more battery."
            } else {
                "Off. The watch only measures when you ask."
            },
            schedule = health,
            saving = saving,
            onSave = onSave,
            timesLabel = "Active",
        )
        val interval = health.interval
        if (health.enabled && interval != null) {
            Spacer(Modifier.height(12.dp))
            Text("Every", style = MaterialTheme.typography.labelMedium, color = TextSecondary)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                intervals.forEach { minutes ->
                    Chip(intervalLabel(minutes), selected = minutes == interval, enabled = !saving, modifier = Modifier.weight(1f)) {
                        onSave(health, health.edit(interval = minutes))
                    }
                }
            }
        }
        settings.error?.takeIf { settings.raiseToWake == null && settings.doNotDisturb == null }?.let { ErrorText(it) }
    }
}

private fun intervalLabel(minutes: Int) = if (minutes % 60 == 0) "${minutes / 60} h" else "$minutes min"

/** A switch plus a from/to time range for one schedule setting. */
@Composable
private fun ScheduleBlock(
    title: String,
    caption: String,
    schedule: FitCloudProtocol.Schedule,
    saving: Boolean,
    onSave: SaveSchedule,
    timesLabel: String = "From",
) {
    var picking by remember { mutableStateOf<Boolean?>(null) } // true = start, false = end
    Spacer(Modifier.height(16.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = TextPrimary)
            Spacer(Modifier.height(2.dp))
            Text(if (saving) "Saving…" else caption, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        }
        Spacer(Modifier.width(12.dp))
        Switch(
            checked = schedule.enabled,
            onCheckedChange = { onSave(schedule, schedule.edit(enabled = it)) },
            enabled = !saving,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Ink,
                checkedTrackColor = Lime,
                uncheckedThumbColor = TextSecondary,
                uncheckedTrackColor = Surface,
                uncheckedBorderColor = Hairline,
            ),
        )
    }
    if (schedule.enabled) {
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TimeBox(timesLabel, schedule.start, !saving, Modifier.weight(1f)) { picking = true }
            TimeBox("Until", schedule.end, !saving, Modifier.weight(1f)) { picking = false }
        }
    }
    picking?.let { start ->
        TimeDialog(
            title = if (start) "$title starts" else "$title ends",
            minutes = if (start) schedule.start else schedule.end,
            onCancel = { picking = null },
            onPick = { m ->
                picking = null
                onSave(schedule, if (start) schedule.edit(start = m) else schedule.edit(end = m))
            },
        )
    }
}

@Composable
private fun TimeBox(label: String, minutes: Int, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier
            .background(SurfaceRaised)
            .border(1.dp, Hairline)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Text(label.uppercase(), style = MaterialTheme.typography.labelSmall, color = TextMuted)
        Text("%02d:%02d".format(minutes / 60, minutes % 60), style = MaterialTheme.typography.titleLarge, color = TextPrimary)
    }
}

@Composable
private fun Chip(text: String, selected: Boolean, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Text(
        text,
        modifier = modifier
            .background(if (selected) Lime else SurfaceRaised)
            .border(1.dp, if (selected) Lime else Hairline)
            .clickable(enabled = enabled && !selected, onClick = onClick)
            .padding(vertical = 10.dp),
        style = MaterialTheme.typography.labelMedium,
        color = if (selected) Ink else TextPrimary,
        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
    )
}

@Composable
private fun ErrorText(text: String) {
    Spacer(Modifier.height(12.dp))
    Text(text, style = MaterialTheme.typography.bodySmall, color = Danger)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimeDialog(title: String, minutes: Int, onCancel: () -> Unit, onPick: (Int) -> Unit) {
    val state = rememberTimePickerState(minutes / 60, minutes % 60, is24Hour = true)
    AlertDialog(
        onDismissRequest = onCancel,
        shape = RectangleShape,
        containerColor = SurfaceRaised,
        title = { Text(title, color = TextPrimary) },
        text = {
            TimePicker(
                state,
                colors = TimePickerDefaults.colors(
                    clockDialColor = Surface,
                    selectorColor = Lime,
                    clockDialSelectedContentColor = Ink,
                    clockDialUnselectedContentColor = TextPrimary,
                    timeSelectorSelectedContainerColor = Hairline,
                    timeSelectorSelectedContentColor = TextPrimary,
                    timeSelectorUnselectedContainerColor = Surface,
                    timeSelectorUnselectedContentColor = TextSecondary,
                ),
            )
        },
        confirmButton = { SettingsDialogButton("Save", Lime) { onPick(state.hour * 60 + state.minute) } },
        dismissButton = { SettingsDialogButton("Cancel", TextPrimary, onCancel) },
    )
}

/** Shown over everything while the watch is asking to find the phone. */
@Composable
fun FindingPhoneDialog(onStop: () -> Unit) {
    AlertDialog(
        onDismissRequest = onStop,
        shape = RectangleShape,
        containerColor = SurfaceRaised,
        title = { Text("Found it.", style = MaterialTheme.typography.headlineMedium, color = TextPrimary) },
        text = { Text("Your watch asked this phone to ring.", color = TextSecondary) },
        confirmButton = { SettingsDialogButton("Stop ringing", Lime, onStop) },
    )
}

@Composable
private fun SettingsDialogButton(text: String, color: Color, onClick: () -> Unit) {
    TextButton(onClick = onClick, shape = RectangleShape) {
        Text(text.uppercase(), style = MaterialTheme.typography.labelLarge, color = color)
    }
}
