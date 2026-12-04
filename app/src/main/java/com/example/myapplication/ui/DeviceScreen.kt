package com.example.myapplication.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.activity.compose.BackHandler
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.example.myapplication.ble.ConnectionState
import com.example.myapplication.ble.FitCloudHistory
import com.example.myapplication.ble.FitCloudProtocol
import com.example.myapplication.ble.GattServiceInfo
import com.example.myapplication.ble.RawPacket
import com.example.myapplication.ble.WatchDevice
import com.example.myapplication.ble.WatchHistory
import com.example.myapplication.ble.WatchInfo
import com.example.myapplication.ble.short
import com.example.myapplication.ui.components.Bar
import com.example.myapplication.ui.components.BarChart
import com.example.myapplication.ui.components.BigValue
import com.example.myapplication.ui.components.LineChart
import com.example.myapplication.ui.components.Point
import com.example.myapplication.ui.components.SleepChart
import com.example.myapplication.ui.components.Sparkline
import com.example.myapplication.ui.components.GhostButton
import com.example.myapplication.ui.components.Label
import com.example.myapplication.ui.components.Meter
import com.example.myapplication.ui.components.PopButton
import com.example.myapplication.ui.components.PopCard
import com.example.myapplication.ui.components.PulseDot
import com.example.myapplication.ui.components.StackedMeter
import com.example.myapplication.ui.components.StatRow
import com.example.myapplication.ui.theme.Amber
import com.example.myapplication.ui.theme.Aqua
import com.example.myapplication.ui.theme.Coral
import com.example.myapplication.ui.theme.Danger
import com.example.myapplication.ui.theme.Hairline
import com.example.myapplication.ui.theme.Ink
import com.example.myapplication.ui.theme.Lime
import com.example.myapplication.ui.theme.MyApplicationTheme
import com.example.myapplication.ui.theme.TextMuted
import com.example.myapplication.ui.theme.TextPrimary
import com.example.myapplication.ui.theme.TextSecondary
import com.example.myapplication.ui.theme.Violet
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val STEP_GOAL = 10_000

@Composable
fun DeviceScreen(
    device: WatchDevice,
    state: ConnectionState,
    info: WatchInfo,
    error: String?,
    onBack: () -> Unit,
    onReconnect: () -> Unit,
    onRefreshHealth: () -> Unit,
    onMeasure: () -> Unit,
    onStopMeasure: () -> Unit,
    onSyncHistory: () -> Unit,
    onSyncTime: () -> Unit,
    onSetManualTime: (Long) -> Unit,
    onSetWatchFace: (Int) -> Unit,
    onFindWatch: (onDone: (Boolean) -> Unit) -> Unit,
    onStopFindingPhone: () -> Unit,
    onSaveSchedule: SaveSchedule,
) {
    if (info.findingPhone) FindingPhoneDialog(onStopFindingPhone)

    var tab by rememberSaveable { mutableStateOf(Tab.Today) }
    // Back goes to Today first, then (via MainActivity) back to the watch list.
    BackHandler(enabled = tab != Tab.Today && state == ConnectionState.Connected) { tab = Tab.Today }

    // Live readings from the current measurement, for the sparkline in the heart tile.
    val liveHeart = remember { mutableStateListOf<Int>() }
    LaunchedEffect(info.isMeasuring) { if (info.isMeasuring) liveHeart.clear() }
    LaunchedEffect(info.measurement) {
        info.measurement?.heartRate?.takeIf { it > 0 }?.let { liveHeart += it }
    }
    val name = (device.name ?: "watch").lowercase()

    Column(
        Modifier
            .fillMaxSize()
            .background(Ink)
            .statusBarsPadding(),
    ) {
        TopBar(state, onBack)

        Box(Modifier.weight(1f)) {
            if (state != ConnectionState.Connected) {
                TabPage("offline") {
                    item { Header("Smartwatch", "$name.", device.address) }
                    item { ConnectionCard(state, error, onReconnect) }
                }
            } else when (tab) {
                Tab.Today -> TabPage("today") {
                    item { Header("Today", "$name.", todayFormat.format(Date())) }
                    item { ActivityCard(info) }
                    item {
                        Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            HeartTile(info, liveHeart, onMeasure, onStopMeasure, Modifier.weight(1f).fillMaxHeight())
                            BatteryTile(info, device.name, onRefreshHealth, Modifier.weight(1f).fillMaxHeight())
                        }
                    }
                    item { VitalsCard(info, onMeasure, onStopMeasure) }
                    item { SleepCard(info.today) }
                }

                Tab.History -> TabPage("history") {
                    item {
                        Header(
                            "Trends",
                            "history.",
                            info.history.lastSync?.let { "Synced ${dayTimeFormat.format(Date(it))}" } ?: "Stored on your watch",
                        )
                    }
                    item { HistoryCard(info.history, onSyncHistory) }
                }

                Tab.Watch -> TabPage("watch") {
                    item { Header("Smartwatch", "settings.", device.address) }
                    item { FindWatchCard(onFindWatch) }
                    item { WatchFaceCard(info.faces, onSetWatchFace) }
                    item { HealthMonitorCard(info.settings, onSaveSchedule) }
                    item { DisplayCard(info.settings, onSaveSchedule) }
                    item { ClockCard(info.clock, onSyncTime, onSetManualTime) }
                    item { AboutCard(device, info, onBack) }
                }
            }
        }

        if (state == ConnectionState.Connected) {
            BottomTabs(tab) { tab = it }
        } else {
            Spacer(Modifier.navigationBarsPadding())
        }
    }
}

private enum class Tab(val label: String) { Today("Today"), History("History"), Watch("Watch") }

/** One scrolling tab. [key] gives each tab its own scroll position. */
@Composable
private fun TabPage(key: String, content: LazyListScope.() -> Unit) {
    androidx.compose.runtime.key(key) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            content = content,
        )
    }
}

/** Bottom tab bar: square, hairline on top, a lime bar over the selected tab. */
@Composable
private fun BottomTabs(selected: Tab, onSelect: (Tab) -> Unit) {
    Column(Modifier.fillMaxWidth().background(Ink)) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(Hairline))
        Row(Modifier.fillMaxWidth().navigationBarsPadding().height(64.dp)) {
            Tab.entries.forEach { t ->
                val on = t == selected
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable(role = Role.Tab) { onSelect(t) },
                    contentAlignment = Alignment.Center,
                ) {
                    if (on) Box(Modifier.align(Alignment.TopCenter).width(40.dp).height(3.dp).background(Lime))
                    Text(t.label.uppercase(), style = MaterialTheme.typography.labelMedium, color = if (on) TextPrimary else TextMuted)
                }
            }
        }
    }
}

@Composable
private fun AboutCard(device: WatchDevice, info: WatchInfo, onDisconnect: () -> Unit) {
    PopCard {
        Label("About this watch")
        Spacer(Modifier.height(4.dp))
        StatRow("Name", device.name)
        StatRow("Model", info.model)
        StatRow("Firmware", info.firmware)
        StatRow("Maker", info.manufacturer)
        StatRow("Paired with phone", if (device.bonded) "Yes" else "No")
        Spacer(Modifier.height(20.dp))
        GhostButton("Disconnect", onDisconnect, Modifier.fillMaxWidth(), color = Danger)
    }
}

// ---------------------------------------------------------------------------- header

@Composable
private fun TopBar(state: ConnectionState, onBack: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(48.dp).clickable(onClick = onBack),
            contentAlignment = Alignment.Center,
        ) {
            Text("←", style = MaterialTheme.typography.headlineMedium, color = TextPrimary)
        }
        Spacer(Modifier.weight(1f))
        val (text, color) = when (state) {
            ConnectionState.Connected -> "Connected" to Lime
            ConnectionState.Connecting -> "Connecting" to Amber
            ConnectionState.Disconnected -> "Offline" to Danger
        }
        Row(Modifier.padding(end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            if (state == ConnectionState.Connecting) PulseDot(color) else Box(Modifier.size(8.dp).background(color))
            Spacer(Modifier.width(8.dp))
            Text(text.uppercase(), style = MaterialTheme.typography.labelMedium, color = color)
        }
    }
}

@Composable
private fun Header(label: String, title: String, subtitle: String) {
    Column(Modifier.padding(bottom = 8.dp)) {
        Label(label)
        Spacer(Modifier.height(10.dp))
        Text(title, style = MaterialTheme.typography.displayLarge, color = TextPrimary)
        Spacer(Modifier.height(6.dp))
        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = TextMuted)
    }
}

@Composable
private fun ConnectionCard(state: ConnectionState, error: String?, onReconnect: () -> Unit) {
    PopCard(accent = if (state == ConnectionState.Connecting) Amber else Danger) {
        if (state == ConnectionState.Connecting) {
            Text("Connecting to your watch…", style = MaterialTheme.typography.titleLarge, color = TextPrimary)
            Spacer(Modifier.height(16.dp))
            Meter(0.35f, Amber)
        } else {
            Text("Not connected", style = MaterialTheme.typography.titleLarge, color = TextPrimary)
            Spacer(Modifier.height(8.dp))
            Text(
                error ?: "The watch may be out of range or connected to another phone.",
                style = MaterialTheme.typography.bodyMedium,
                color = TextSecondary,
            )
            Spacer(Modifier.height(20.dp))
            PopButton("Reconnect", onReconnect, fullWidth = true)
        }
    }
}

// --------------------------------------------------------------------------- metrics

@Composable
private fun ActivityCard(info: WatchInfo) {
    // fea1 updates live as you walk; today's totals arrive on connect / refresh.
    val steps = info.steps ?: info.today?.steps
    val distance = info.distanceMeters ?: info.today?.distance
    val calories = info.calories ?: info.today?.calories
    PopCard(accent = Lime) {
        Label("Steps today", dot = Lime)
        Spacer(Modifier.height(12.dp))
        BigValue(steps?.let { "%,d".format(it) } ?: "—")
        Spacer(Modifier.height(16.dp))
        Meter((steps ?: 0) / STEP_GOAL.toFloat(), Lime)
        Spacer(Modifier.height(8.dp))
        Text(
            "${((steps ?: 0) * 100 / STEP_GOAL)}% of ${"%,d".format(STEP_GOAL)} goal",
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
        )
        Spacer(Modifier.height(20.dp))
        Row {
            MiniStat("Distance", distance?.let { formatDistance(it) }, Modifier.weight(1f))
            MiniStat("Energy", calories?.let { "%.1f kcal".format(it / 1000f) }, Modifier.weight(1f))
        }
    }
}

@Composable
private fun MiniStat(label: String, value: String?, modifier: Modifier = Modifier) {
    Column(modifier) {
        Label(label, color = TextMuted)
        Spacer(Modifier.height(4.dp))
        Text(value ?: "—", style = MaterialTheme.typography.titleLarge, color = TextPrimary)
    }
}

@Composable
private fun HeartTile(info: WatchInfo, recent: List<Int>, onMeasure: () -> Unit, onStop: () -> Unit, modifier: Modifier) {
    val m = info.measurement
    val live = m?.heartRate?.takeIf { it > 0 }
    val oxygen = m?.oxygen?.takeIf { it > 0 }
    val avg = info.today?.heartRate?.takeIf { it > 0 }
    PopCard(modifier, padding = 16.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (info.isMeasuring) PulseDot(Coral, size = 6.dp) else Box(Modifier.size(6.dp).background(Coral))
            Spacer(Modifier.width(8.dp))
            Label("Heart")
        }
        Spacer(Modifier.height(12.dp))
        BigValue(live?.toString() ?: avg?.toString() ?: "—", "bpm", large = false)
        Spacer(Modifier.height(4.dp))
        Text(
            when {
                oxygen != null -> "SpO₂ $oxygen%"
                info.isMeasuring -> "Measuring…"
                live == null && avg != null -> "Today's average"
                else -> "Tap to measure"
            },
            style = MaterialTheme.typography.bodySmall,
            color = if (oxygen != null) Aqua else TextSecondary,
        )
        if (recent.size >= 2) {
            Spacer(Modifier.height(12.dp))
            Sparkline(recent.takeLast(30), Coral, Modifier.fillMaxWidth().height(32.dp))
        }
        Spacer(Modifier.weight(1f))
        Spacer(Modifier.height(16.dp))
        if (info.isMeasuring) {
            GhostButton("Stop", onStop, Modifier.fillMaxWidth(), color = Coral)
        } else {
            PopButton("Measure", onMeasure, color = Coral, contentColor = Ink, fullWidth = true, depth = 4.dp)
        }
    }
}

@Composable
private fun BatteryTile(info: WatchInfo, deviceName: String?, onRefresh: () -> Unit, modifier: Modifier) {
    // The watch's own reading first: it's the one the Cult app uses and the watch screen matches.
    val level = (info.batteryRaw?.takeIf { it.size > 2 }?.let { it[2].toInt() and 0xFF } ?: info.batteryLevel)
        ?.let { FitCloudProtocol.displayedBattery(it, deviceName) }
    val color = if ((level ?: 100) <= 20) Danger else Amber
    PopCard(modifier, padding = 16.dp) {
        Label("Battery", dot = color)
        Spacer(Modifier.height(12.dp))
        BigValue(level?.toString() ?: "—", "%", large = false)
        Spacer(Modifier.height(4.dp))
        Text(
            if (info.charging == true) "Charging" else "On battery",
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
        )
        Spacer(Modifier.height(12.dp))
        // Ten-cell gauge.
        Row(Modifier.fillMaxWidth().height(10.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            val filled = ((level ?: 0) + 5) / 10
            repeat(10) { i ->
                Box(Modifier.weight(1f).fillMaxHeight().background(if (i < filled) color else Hairline))
            }
        }
        Spacer(Modifier.weight(1f))
        Spacer(Modifier.height(16.dp))
        GhostButton("Refresh", onRefresh, Modifier.fillMaxWidth())
    }
}

@Composable
private fun SleepCard(today: FitCloudProtocol.TodayTotals?) {
    PopCard(accent = Violet) {
        Label("Sleep · last night", dot = Violet)
        Spacer(Modifier.height(12.dp))
        val total = today?.let { it.deepSleep + it.lightSleep } ?: 0
        if (today == null || total == 0) {
            BigValue("—", large = false)
            Spacer(Modifier.height(8.dp))
            Text("No sleep recorded yet. Wear the watch to bed.", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        } else {
            BigValue(formatMinutes(total), large = false)
            Spacer(Modifier.height(16.dp))
            StackedMeter(listOf(today.deepSleep.toFloat() to Violet, today.lightSleep.toFloat() to Violet.copy(alpha = 0.45f)))
            Spacer(Modifier.height(12.dp))
            Row {
                Legend("Deep", formatMinutes(today.deepSleep), Violet, Modifier.weight(1f))
                Legend("Light", formatMinutes(today.lightSleep), Violet.copy(alpha = 0.45f), Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun Legend(label: String, value: String, color: Color, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).background(color))
        Spacer(Modifier.width(8.dp))
        Text("$label  ", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        Text(value, style = MaterialTheme.typography.bodySmall, color = TextPrimary)
    }
}

// --------------------------------------------------------------------------- history

@Composable
private fun HistoryCard(history: WatchHistory, onSync: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        PopCard {
            val syncing = history.syncing
            when {
                syncing != null -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        PulseDot(Lime)
                        Spacer(Modifier.width(10.dp))
                        Text("Syncing ${syncing.label}…", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                    }
                    Spacer(Modifier.height(16.dp))
                }
                history.lastSync == null -> {
                    Text(
                        "Download heart rate, sleep, blood oxygen and step history stored on the watch. " +
                            "It stays on the watch for the Cult app too.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary,
                    )
                    Spacer(Modifier.height(20.dp))
                }
            }
            history.message?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = Danger)
                Spacer(Modifier.height(12.dp))
            }
            PopButton(
                if (syncing != null) "Syncing…" else if (history.lastSync == null) "Sync history" else "Sync again",
                onSync,
                enabled = syncing == null,
                fullWidth = true,
            )
        }

        if (history.lastSync != null) {
            StepsWeekCard(history.steps)
            StepsTodayCard(history.steps)
            SleepHistoryCard(history.sleep)
            HeartHistoryCard(history.heartRate)
            OxygenHistoryCard(history.oxygen)
        }
    }
}

@Composable
private fun ChartCard(title: String, color: Color, empty: String?, content: @Composable () -> Unit) {
    PopCard(accent = color) {
        Label(title, dot = color)
        Spacer(Modifier.height(12.dp))
        if (empty != null) {
            Text(empty, style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
        } else {
            content()
        }
    }
}

@Composable
private fun StepsWeekCard(steps: List<FitCloudHistory.StepSample>) {
    val today = FitCloudHistory.dayOf(System.currentTimeMillis())
    val byDay = steps.groupBy { FitCloudHistory.dayOf(it.time) }.mapValues { (_, v) -> v.sumOf { it.steps } }
    // Last seven local days, oldest first. The +2h keeps DST days from landing on the previous day.
    val days = (6 downTo 0).map { FitCloudHistory.dayOf(today - it * FitCloudHistory.DAY + 2 * 3_600_000L) }
    val bars = days.map { day ->
        val n = byDay[day] ?: 0
        Bar(
            label = weekdayFormat.format(Date(day)),
            value = n.toFloat(),
            readout = "%,d steps".format(n),
            caption = "${dayFormat.format(Date(day))} · ${n * 100 / STEP_GOAL}% of goal",
        )
    }
    val total = bars.sumOf { it.value.toInt() }
    val best = bars.maxOf { it.value }
    ChartCard("Steps · last 7 days", Lime, if (total == 0) "No step history on the watch for the last week." else null) {
        BarChart(
            bars = bars,
            color = Lime,
            summary = "%,d avg / day".format(total / 7) to "%,d steps this week · touch a bar for details".format(total),
            reference = STEP_GOAL.toFloat().takeIf { best >= STEP_GOAL / 2 },
        )
    }
}

@Composable
private fun StepsTodayCard(steps: List<FitCloudHistory.StepSample>) {
    val today = FitCloudHistory.dayOf(System.currentTimeMillis())
    val hourly = IntArray(24)
    steps.filter { FitCloudHistory.dayOf(it.time) == today }.forEach {
        val hour = ((it.time - today) / 3_600_000L).toInt().coerceIn(0, 23)
        hourly[hour] += it.steps
    }
    val bars = hourly.mapIndexed { h, n ->
        Bar("%02d".format(h), n.toFloat(), "%,d steps".format(n), "%02d:00 – %02d:00".format(h, (h + 1) % 24))
    }
    val busiest = hourly.indices.maxBy { hourly[it] }
    ChartCard("Steps · today by hour", Lime, if (hourly.sum() == 0) "No steps recorded today yet." else null) {
        BarChart(
            bars = bars,
            color = Lime,
            summary = "%,d steps".format(hourly.sum()) to "Most active %02d:00 – %02d:00".format(busiest, (busiest + 1) % 24),
            labelEvery = 6,
            height = 120.dp,
        )
    }
}

@Composable
private fun SleepHistoryCard(sleep: List<FitCloudHistory.SleepSegment>) {
    val night = FitCloudHistory.nights(sleep).lastOrNull()
    val segments = night?.let { n -> sleep.filter { FitCloudHistory.nightOf(it.start) == n.date } }.orEmpty()
    ChartCard("Sleep · ${night?.let { dayFormat.format(Date(it.date)) } ?: "last night"}", Violet, if (segments.isEmpty()) "No sleep history on the watch yet." else null) {
        night ?: return@ChartCard
        SleepChart(
            segments = segments,
            summary = "${formatMinutes(night.asleep)} asleep" to
                "Deep ${formatMinutes(night.deep)} · light ${formatMinutes(night.light)} · awake ${formatMinutes(night.awake)}",
        )
    }
}

@Composable
private fun HeartHistoryCard(samples: List<FitCloudHistory.Sample>) {
    val now = System.currentTimeMillis()
    val start = now - FitCloudHistory.DAY
    val recent = samples.filter { it.time >= start }
    ChartCard("Heart rate · 24 h", Coral, if (recent.isEmpty()) "No heart-rate readings stored in the last 24 hours." else null) {
        val values = recent.map { it.value }
        LineChart(
            points = recent.map { Point(it.time, it.value.toFloat()) },
            color = Coral,
            start = start,
            end = now,
            summary = "${values.average().toInt()} bpm avg" to "Range ${values.min()}–${values.max()} bpm",
            readout = { "${it.value.toInt()} bpm" to dayTimeFormat.format(Date(it.time)) },
            xLabels = sixHourLabels(start, now),
        )
    }
}

@Composable
private fun OxygenHistoryCard(samples: List<FitCloudHistory.Sample>) {
    val now = System.currentTimeMillis()
    val start = now - FitCloudHistory.DAY
    val recent = samples.filter { it.time >= start }
    ChartCard("Blood oxygen · 24 h", Aqua, if (recent.isEmpty()) "No blood-oxygen readings stored in the last 24 hours." else null) {
        LineChart(
            points = recent.map { Point(it.time, it.value.toFloat()) },
            color = Aqua,
            start = start,
            end = now,
            summary = "${recent.last().value}% latest" to "Lowest ${recent.minOf { it.value }}% · highest ${recent.maxOf { it.value }}%",
            readout = { "${it.value.toInt()}%" to dayTimeFormat.format(Date(it.time)) },
            xLabels = sixHourLabels(start, now),
            maxGap = 3 * 60 * FitCloudHistory.MINUTE,
            ceilValue = 100f,
        )
    }
}

/** Clock labels on the whole six hours inside [start, end]. */
private fun sixHourLabels(start: Long, end: Long): List<Pair<Long, String>> {
    val sixHours = 6 * 3_600_000L
    var t = FitCloudHistory.dayOf(start)
    while (t < start) t += sixHours
    return generateSequence(t) { it + sixHours }.takeWhile { it <= end }.map { it to clockFormat.format(Date(it)) }.toList()
}

private val FitCloudHistory.Type.label
    get() = when (this) {
        FitCloudHistory.Type.STEPS -> "steps"
        FitCloudHistory.Type.SLEEP -> "sleep"
        FitCloudHistory.Type.HEART_RATE, FitCloudHistory.Type.MANUAL_HEART_RATE -> "heart rate"
        FitCloudHistory.Type.OXYGEN, FitCloudHistory.Type.MANUAL_OXYGEN -> "blood oxygen"
    }

// --------------------------------------------------------------------------- helpers

private fun formatMinutes(minutes: Int) = "%dh %02dm".format(minutes / 60, minutes % 60)

private fun formatDistance(meters: Int) =
    if (meters >= 1000) "%.2f km".format(meters / 1000f) else "$meters m"

private val dayFormat = SimpleDateFormat("EEE d MMM", Locale.getDefault())
private val dayTimeFormat = SimpleDateFormat("d MMM, HH:mm", Locale.getDefault())
private val todayFormat = SimpleDateFormat("EEEE d MMMM", Locale.getDefault())
private val weekdayFormat = SimpleDateFormat("EEE", Locale.getDefault())
private val clockFormat = SimpleDateFormat("HH:mm", Locale.getDefault())

@Preview(showBackground = true, backgroundColor = 0xFF0B0B0C, heightDp = 1400)
@Composable
private fun DeviceScreenPreview() {
    MyApplicationTheme {
        DeviceScreen(
            device = WatchDevice("C1:A1:B2:A8:34:07", "Velocity", -58, bonded = true),
            state = ConnectionState.Connected,
            info = WatchInfo(
                steps = 6_482,
                distanceMeters = 4_830,
                calories = 245_000,
                batteryRaw = byteArrayOf(0, 2, 72),
                charging = false,
                today = FitCloudProtocol.TodayTotals(6482, 4830, 245000, 95, 290, 74),
                measurement = FitCloudProtocol.Measurement(78, 98, 72, 118, 14),
                isMeasuring = true,
            ),
            error = null,
            onBack = {},
            onReconnect = {},
            onRefreshHealth = {},
            onMeasure = {},
            onStopMeasure = {},
            onSyncHistory = {},
            onSyncTime = {},
            onSetManualTime = {},
            onSetWatchFace = {},
            onFindWatch = {},
            onStopFindingPhone = {},
            onSaveSchedule = { _, _ -> },
        )
    }
}
