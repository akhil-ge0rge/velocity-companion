package com.example.myapplication.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDefaults
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.unit.dp
import com.example.myapplication.ble.FitCloudHistory
import com.example.myapplication.ble.FitCloudProtocol
import com.example.myapplication.ble.WatchClock
import com.example.myapplication.ui.components.GhostButton
import com.example.myapplication.ui.components.Label
import com.example.myapplication.ui.components.PopButton
import com.example.myapplication.ui.components.PopCard
import com.example.myapplication.ui.components.Tag
import com.example.myapplication.ui.theme.Amber
import com.example.myapplication.ui.theme.Danger
import com.example.myapplication.ui.theme.Hairline
import com.example.myapplication.ui.theme.Ink
import com.example.myapplication.ui.theme.Lime
import com.example.myapplication.ui.theme.Surface
import com.example.myapplication.ui.theme.SurfaceRaised
import com.example.myapplication.ui.theme.TextPrimary
import com.example.myapplication.ui.theme.TextSecondary
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.GregorianCalendar
import java.util.Locale
import java.util.TimeZone

private enum class ManualStep { Date, Time, Confirm }

private val clockFormat = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
private val shortClock = SimpleDateFormat("HH:mm", Locale.getDefault())
private val longDate = SimpleDateFormat("EEE d MMM yyyy", Locale.getDefault())
private val confirmFormat = SimpleDateFormat("EEE d MMM yyyy, HH:mm", Locale.getDefault())

/** The watch's clock: its estimated current time, phone sync, and a manual override. */
@Composable
fun ClockCard(clock: WatchClock, onSyncWithPhone: () -> Unit, onSetManual: (Long) -> Unit) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000 - System.currentTimeMillis() % 1000)
            now = System.currentTimeMillis()
        }
    }
    val watchTime = now + clock.offsetMillis
    var step by remember { mutableStateOf<ManualStep?>(null) }
    var pickedDay by remember { mutableLongStateOf(0L) }
    var pickedTime by remember { mutableLongStateOf(0L) }

    PopCard(accent = if (clock.manual) Amber else null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Label("Watch clock", modifier = Modifier.weight(1f))
            when {
                clock.manual -> Tag("Manual", Amber)
                clock.setAt != null -> Tag("Synced", Lime)
            }
        }
        Spacer(Modifier.height(12.dp))
        Text(clockFormat.format(Date(watchTime)), style = MaterialTheme.typography.displayMedium, color = TextPrimary)
        Text(longDate.format(Date(watchTime)), style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
        Spacer(Modifier.height(8.dp))
        val (caption, color) = when {
            clock.pending -> "Setting the watch…" to TextSecondary
            clock.error != null -> clock.error to Danger
            clock.manual && clock.setAt == null ->
                "Manual time from an earlier session. The Cult app may have reset it since." to TextSecondary
            clock.manual -> "Phone shows ${shortClock.format(Date(now))}. Auto-sync is off until you go back to phone time." to TextSecondary
            clock.setAt != null -> "Matches your phone · synced at ${shortClock.format(Date(clock.setAt))}" to TextSecondary
            else -> "Not set from this app yet." to TextSecondary
        }
        Text(caption, style = MaterialTheme.typography.bodySmall, color = color)
        Spacer(Modifier.height(20.dp))
        PopButton(
            if (clock.manual) "Back to phone time" else "Sync with phone",
            onSyncWithPhone,
            enabled = !clock.pending,
            fullWidth = true,
            depth = 4.dp,
        )
        Spacer(Modifier.height(12.dp))
        GhostButton("Set time manually", { step = ManualStep.Date }, Modifier.fillMaxWidth())
    }

    when (step) {
        ManualStep.Date -> DateStep(
            initial = watchTime,
            onCancel = { step = null },
            onNext = { pickedDay = it; step = ManualStep.Time },
        )
        ManualStep.Time -> TimeStep(
            initial = watchTime,
            onCancel = { step = null },
            onNext = { hour, minute ->
                // DatePicker reports the day as UTC midnight; rebuild it as a local date and time.
                val day = GregorianCalendar(TimeZone.getTimeZone("UTC")).apply { timeInMillis = pickedDay }
                pickedTime = GregorianCalendar().apply {
                    clear()
                    set(day.get(Calendar.YEAR), day.get(Calendar.MONTH), day.get(Calendar.DAY_OF_MONTH), hour, minute, 0)
                }.timeInMillis
                step = ManualStep.Confirm
            },
        )
        ManualStep.Confirm -> AlertDialog(
            onDismissRequest = { step = null },
            shape = RectangleShape,
            containerColor = SurfaceRaised,
            title = { Text("Set watch to ${confirmFormat.format(Date(pickedTime))}?", color = TextPrimary) },
            text = {
                val otherDay = FitCloudHistory.dayOf(pickedTime) != FitCloudHistory.dayOf(System.currentTimeMillis())
                androidx.compose.foundation.layout.Column {
                    if (otherDay) {
                        // Seen on the Velocity: moving the date makes it start a new day, which zeroes
                        // today's totals and empties the history stored on the watch. Going back doesn't restore it.
                        Text(
                            "This changes the date. The watch will start a new day: today's steps go back to " +
                                "zero and the history stored on the watch is cleared. Setting the date back " +
                                "doesn't bring it back.",
                            color = Danger,
                        )
                        Spacer(Modifier.height(12.dp))
                    }
                    Text(
                        "Everything the watch records from now on is stamped with this time, in this app and " +
                            "the Cult app. This app stops syncing the watch with your phone until you tap " +
                            "Back to phone time. The Cult app on your iPhone resets it the next time it connects.",
                        color = TextSecondary,
                    )
                }
            },
            confirmButton = { DialogButton(if (FitCloudHistory.dayOf(pickedTime) != FitCloudHistory.dayOf(System.currentTimeMillis())) "Change date" else "Set time", Amber) { onSetManual(pickedTime); step = null } },
            dismissButton = { DialogButton("Cancel") { step = null } },
        )
        null -> Unit
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DateStep(initial: Long, onCancel: () -> Unit, onNext: (Long) -> Unit) {
    val local = GregorianCalendar().apply { timeInMillis = initial }
    val utcDay = GregorianCalendar(TimeZone.getTimeZone("UTC")).apply {
        clear()
        set(local.get(Calendar.YEAR), local.get(Calendar.MONTH), local.get(Calendar.DAY_OF_MONTH))
    }.timeInMillis
    val state = rememberDatePickerState(initialSelectedDateMillis = utcDay, yearRange = 2000..FitCloudProtocol.MAX_YEAR)
    val colors = DatePickerDefaults.colors(containerColor = SurfaceRaised)
    DatePickerDialog(
        onDismissRequest = onCancel,
        shape = RectangleShape,
        colors = colors,
        confirmButton = { DialogButton("Next") { state.selectedDateMillis?.let(onNext) } },
        dismissButton = { DialogButton("Cancel", onClick = onCancel) },
    ) {
        DatePicker(state, colors = colors, showModeToggle = false)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimeStep(initial: Long, onCancel: () -> Unit, onNext: (hour: Int, minute: Int) -> Unit) {
    val local = GregorianCalendar().apply { timeInMillis = initial }
    val state = rememberTimePickerState(local.get(Calendar.HOUR_OF_DAY), local.get(Calendar.MINUTE), is24Hour = true)
    AlertDialog(
        onDismissRequest = onCancel,
        shape = RectangleShape,
        containerColor = SurfaceRaised,
        title = { Text("Watch time", color = TextPrimary) },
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
        confirmButton = { DialogButton("Next") { onNext(state.hour, state.minute) } },
        dismissButton = { DialogButton("Cancel", onClick = onCancel) },
    )
}

@Composable
private fun DialogButton(text: String, color: Color = TextPrimary, onClick: () -> Unit) {
    TextButton(onClick = onClick, shape = RectangleShape) {
        Text(text.uppercase(), style = MaterialTheme.typography.labelLarge, color = color)
    }
}
