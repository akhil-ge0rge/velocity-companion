package com.example.myapplication.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.example.myapplication.ble.WatchDevice
import com.example.myapplication.ui.components.Label
import com.example.myapplication.ui.components.PopButton
import com.example.myapplication.ui.components.PulseDot
import com.example.myapplication.ui.components.SignalBars
import com.example.myapplication.ui.components.Tag
import com.example.myapplication.ui.theme.Hairline
import com.example.myapplication.ui.theme.Ink
import com.example.myapplication.ui.theme.Lime
import com.example.myapplication.ui.theme.MyApplicationTheme
import com.example.myapplication.ui.theme.Surface
import com.example.myapplication.ui.theme.TextMuted
import com.example.myapplication.ui.theme.TextPrimary
import com.example.myapplication.ui.theme.TextSecondary

@Composable
fun ScanScreen(
    devices: List<WatchDevice>,
    isScanning: Boolean,
    onScan: () -> Unit,
    onStop: () -> Unit,
    onDeviceClick: (WatchDevice) -> Unit,
) {
    // Only Cult Velocity watches; everything else nearby is hidden.
    val named = devices.filter { it.isVelocity }

    Column(
        Modifier
            .fillMaxSize()
            .background(Ink)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Column(Modifier.padding(start = 24.dp, end = 24.dp, top = 32.dp, bottom = 16.dp)) {
            Label("Watch manager")
            Spacer(Modifier.height(12.dp))
            Text("your\nwatches.", style = MaterialTheme.typography.displayLarge, color = TextPrimary)
            Spacer(Modifier.height(16.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (isScanning) {
                    PulseDot(Lime)
                    Spacer(Modifier.width(10.dp))
                    Text("Searching nearby…", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
                } else {
                    Text(
                        if (named.isEmpty()) "Wake your Velocity's screen, then scan."
                        else if (named.size == 1) "1 Velocity found" else "${named.size} Velocity watches found",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary,
                    )
                }
            }
        }

        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(named, key = { it.address }) { device ->
                DeviceRow(device, onClick = { onDeviceClick(device) })
            }
        }

        Box(Modifier.padding(24.dp)) {
            PopButton(
                text = if (isScanning) "Stop scanning" else "Scan for watches",
                onClick = if (isScanning) onStop else onScan,
                fullWidth = true,
            )
        }
    }
}

private val WatchDevice.isVelocity get() = name?.contains("velocity", ignoreCase = true) == true

@Composable
private fun DeviceRow(device: WatchDevice, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(Surface)
            .border(1.dp, Hairline)
            .clickable(onClick = onClick)
            .padding(20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(device.name ?: "Unnamed", style = MaterialTheme.typography.titleLarge, color = TextPrimary)
                if (device.bonded) {
                    Spacer(Modifier.width(10.dp))
                    Tag("Paired", Lime)
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                device.address,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = TextMuted,
            )
        }
        Column(horizontalAlignment = Alignment.End) {
            device.rssi?.let {
                SignalBars(it)
                Spacer(Modifier.height(6.dp))
                Text("$it dBm", style = MaterialTheme.typography.labelSmall, color = TextMuted)
            }
        }
        Spacer(Modifier.width(16.dp))
        Text("→", style = MaterialTheme.typography.titleLarge, color = TextSecondary)
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF0B0B0C)
@Composable
private fun ScanScreenPreview() {
    MyApplicationTheme {
        ScanScreen(
            devices = listOf(
                WatchDevice("C1:A1:B2:A8:34:07", "Velocity", -58, bonded = true),
                WatchDevice("4D:5C:62:F2:37:01", "OnePlus Nord Buds 3 Pro", -79, bonded = false),
                WatchDevice("AA:BB:CC:DD:EE:02", null, -90, bonded = false),
            ),
            isScanning = true,
            onScan = {},
            onStop = {},
            onDeviceClick = {},
        )
    }
}
