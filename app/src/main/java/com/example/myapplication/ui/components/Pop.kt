package com.example.myapplication.ui.components

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.myapplication.ui.theme.Hairline
import com.example.myapplication.ui.theme.Ink
import com.example.myapplication.ui.theme.Surface
import com.example.myapplication.ui.theme.SurfaceRaised
import com.example.myapplication.ui.theme.TextMuted
import com.example.myapplication.ui.theme.TextPrimary
import com.example.myapplication.ui.theme.TextSecondary

/**
 * A raised, square-cornered button with visible right and bottom faces. Pressing it slides
 * the face down into its edges, like a physical key.
 */
@Composable
fun PopButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    color: Color = TextPrimary,
    contentColor: Color = Ink,
    enabled: Boolean = true,
    fullWidth: Boolean = false,
    depth: Dp = 5.dp,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val travel by animateDpAsState(if (pressed && enabled) depth else 0.dp, tween(80), label = "press")
    val face = if (enabled) color else SurfaceRaised
    val ink = if (enabled) contentColor else TextMuted
    val rightEdge = lerp(face, Color.Black, 0.25f)
    val bottomEdge = lerp(face, Color.Black, 0.5f)

    Box(
        modifier
            .then(if (fullWidth) Modifier.fillMaxWidth() else Modifier)
            .drawBehind {
                val d = depth.toPx()
                val p = travel.toPx()
                val w = size.width - d
                val h = size.height - d
                // Right face: from the button's right edge to the fixed base.
                drawPath(Path().apply {
                    moveTo(p + w, p); lineTo(w + d, d); lineTo(w + d, h + d); lineTo(p + w, p + h); close()
                }, rightEdge)
                // Bottom face.
                drawPath(Path().apply {
                    moveTo(p, p + h); lineTo(p + w, p + h); lineTo(w + d, h + d); lineTo(d, h + d); close()
                }, bottomEdge)
            }
            .padding(end = depth, bottom = depth),
    ) {
        Box(
            Modifier
                .offset(travel, travel)
                .then(if (fullWidth) Modifier.fillMaxWidth() else Modifier)
                .background(face)
                .clickable(interaction, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
                .padding(horizontal = 20.dp, vertical = 14.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(text.uppercase(), style = MaterialTheme.typography.labelLarge, color = ink, textAlign = TextAlign.Center)
        }
    }
}

/** A quieter outlined button for secondary actions. */
@Composable
fun GhostButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, color: Color = TextPrimary) {
    Box(
        modifier
            .border(1.dp, color.copy(alpha = 0.6f))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text.uppercase(), style = MaterialTheme.typography.labelMedium, color = color)
    }
}

/** Flat, square card with a hairline border and an optional accent strip on the left. */
@Composable
fun PopCard(
    modifier: Modifier = Modifier,
    accent: Color? = null,
    padding: Dp = 20.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier
            .fillMaxWidth()
            .background(Surface)
            .border(1.dp, Hairline)
            .drawBehind {
                // Drawn rather than laid out so it always spans the card's full height.
                if (accent != null) drawRect(accent, size = androidx.compose.ui.geometry.Size(3.dp.toPx(), size.height))
            }
            .padding(padding),
        content = content,
    )
}

/** Small uppercase label, optionally led by a coloured dot. */
@Composable
fun Label(text: String, modifier: Modifier = Modifier, color: Color = TextSecondary, dot: Color? = null) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        if (dot != null) {
            Box(Modifier.size(6.dp).background(dot, CircleShape))
            Spacer(Modifier.width(8.dp))
        }
        Text(text.uppercase(), style = MaterialTheme.typography.labelMedium, color = color)
    }
}

/** A large serif number with a small unit beside it. */
@Composable
fun BigValue(value: String, unit: String? = null, color: Color = TextPrimary, large: Boolean = true) {
    Row(verticalAlignment = Alignment.Bottom) {
        Text(
            value,
            style = if (large) MaterialTheme.typography.displayLarge else MaterialTheme.typography.displayMedium,
            color = color,
        )
        if (unit != null) {
            Spacer(Modifier.width(6.dp))
            Text(unit, style = MaterialTheme.typography.bodyMedium, color = TextSecondary, modifier = Modifier.padding(bottom = 8.dp))
        }
    }
}

/** Thin square-ended progress bar. */
@Composable
fun Meter(progress: Float, color: Color, modifier: Modifier = Modifier, height: Dp = 4.dp) {
    Box(modifier.fillMaxWidth().height(height).background(Hairline)) {
        Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).height(height).background(color))
    }
}

/** A bar split into coloured parts, e.g. deep / light / awake sleep. */
@Composable
fun StackedMeter(parts: List<Pair<Float, Color>>, modifier: Modifier = Modifier, height: Dp = 8.dp) {
    val total = parts.sumOf { it.first.toDouble() }.toFloat()
    Row(modifier.fillMaxWidth().height(height).background(Hairline), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        if (total > 0f) parts.filter { it.first > 0f }.forEach { (value, color) ->
            Box(Modifier.weight(value / total).fillMaxHeight().background(color))
        }
    }
}

/** Label on the left, value on the right, hairline underneath. */
@Composable
fun StatRow(label: String, value: String?, valueColor: Color = TextPrimary) {
    Column {
        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.bodyMedium, color = TextSecondary, modifier = Modifier.weight(1f))
            Text(value ?: "—", style = MaterialTheme.typography.titleMedium, color = valueColor)
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Hairline))
    }
}

/** Four signal bars for an RSSI value. */
@Composable
fun SignalBars(rssi: Int?, color: Color = TextPrimary) {
    val level = when {
        rssi == null -> 0
        rssi >= -60 -> 4
        rssi >= -70 -> 3
        rssi >= -80 -> 2
        else -> 1
    }
    Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.Bottom) {
        (1..4).forEach { i ->
            Box(Modifier.width(4.dp).height((4 + i * 4).dp).background(if (i <= level) color else Hairline))
        }
    }
}

/** A dot that gently pulses, for "live" states. */
@Composable
fun PulseDot(color: Color, modifier: Modifier = Modifier, size: Dp = 8.dp) {
    val transition = rememberInfiniteTransition(label = "pulse")
    val a by transition.animateFloat(
        initialValue = 1f, targetValue = 0.25f,
        animationSpec = infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "alpha",
    )
    Box(modifier.size(size).alpha(a).background(color, CircleShape))
}

/** Bordered uppercase tag. */
@Composable
fun Tag(text: String, color: Color) {
    Text(
        text.uppercase(),
        style = MaterialTheme.typography.labelSmall,
        color = color,
        modifier = Modifier.border(1.dp, color).padding(horizontal = 6.dp, vertical = 3.dp),
    )
}
