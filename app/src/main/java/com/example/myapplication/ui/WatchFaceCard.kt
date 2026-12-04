package com.example.myapplication.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.myapplication.ble.WatchFaces
import com.example.myapplication.ui.components.Label
import com.example.myapplication.ui.components.PopCard
import com.example.myapplication.ui.components.PulseDot
import com.example.myapplication.ui.theme.Danger
import com.example.myapplication.ui.theme.Hairline
import com.example.myapplication.ui.theme.Ink
import com.example.myapplication.ui.theme.Lime
import com.example.myapplication.ui.theme.SurfaceRaised
import com.example.myapplication.ui.theme.TextMuted
import com.example.myapplication.ui.theme.TextPrimary
import com.example.myapplication.ui.theme.TextSecondary

/** The faces installed on the watch; tapping one shows it on the watch. */
@Composable
fun WatchFaceCard(faces: WatchFaces, onSelect: (Int) -> Unit) {
    val info = faces.info
    PopCard {
        Label("Watch face")
        Spacer(Modifier.height(12.dp))
        if (info == null) {
            Text(
                faces.error ?: "Reading the faces on your watch…",
                style = MaterialTheme.typography.bodySmall,
                color = if (faces.error != null) Danger else TextSecondary,
            )
            return@PopCard
        }
        info.slots.chunked(3).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { slot ->
                    val current = slot.position == info.currentPosition
                    val switching = faces.switchingTo == slot.position
                    Column(
                        Modifier
                            .weight(1f)
                            .aspectRatio(0.85f)
                            .background(if (current) Lime else SurfaceRaised)
                            .border(1.dp, if (current) Lime else Hairline)
                            .clickable(enabled = !current && faces.switchingTo == null) { onSelect(slot.position) }
                            .padding(12.dp),
                    ) {
                        Text(
                            "%02d".format(slot.position + 1),
                            style = MaterialTheme.typography.headlineMedium,
                            color = if (current) Ink else TextPrimary,
                        )
                        Spacer(Modifier.weight(1f))
                        Box(Modifier.height(16.dp), contentAlignment = Alignment.CenterStart) {
                            when {
                                switching -> PulseDot(TextPrimary)
                                else -> Text(
                                    when {
                                        current -> "SHOWING"
                                        slot.builtIn -> "BUILT-IN"
                                        else -> "INSTALLED"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (current) Ink else TextMuted,
                                )
                            }
                        }
                    }
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
            Spacer(Modifier.height(8.dp))
        }
        Spacer(Modifier.height(4.dp))
        Text(
            when {
                faces.error != null -> faces.error
                faces.switchingTo != null -> "Switching to face ${faces.switchingTo + 1}…"
                else -> "Tap a face to show it on the watch. The watch doesn't send previews, so faces are numbered in the order it lists them."
            },
            style = MaterialTheme.typography.bodySmall,
            color = if (faces.error != null) Danger else TextSecondary,
        )
    }
}
