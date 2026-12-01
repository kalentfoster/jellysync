package com.jellysync.ui

import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.jellysync.data.Prefs
import java.util.Locale

private val Purple = Color(0xFFAA5CC3)
private val Blue = Color(0xFF00A4DC)

@Composable
fun JellySyncTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Purple,
            onPrimary = Color.White,
            secondary = Blue,
            onSecondary = Color.White,
            tertiary = Blue,
            background = Color(0xFF101014),
            surface = Color(0xFF17171D),
            surfaceVariant = Color(0xFF26262F),
            surfaceContainer = Color(0xFF1C1C23),
            surfaceContainerHigh = Color(0xFF22222A),
        ),
        content = content,
    )
}

@Composable
fun ScreenTitle(title: String, subtitle: String? = null) {
    Column(Modifier.padding(bottom = 8.dp)) {
        Text(title, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
        if (!subtitle.isNullOrBlank()) {
            Text(subtitle, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun SectionCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            content()
        }
    }
}

/** A setting row: label (and optional hint) on the left, a control on the right. */
@Composable
fun SettingRow(label: String, hint: String? = null, control: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 16.dp)) {
            Text(label, style = MaterialTheme.typography.titleMedium)
            if (!hint.isNullOrBlank()) {
                Text(hint, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        control()
    }
}

@Composable
fun SwitchRow(label: String, hint: String? = null, checked: Boolean, onChange: (Boolean) -> Unit) {
    SettingRow(label, hint) { Switch(checked = checked, onCheckedChange = onChange) }
}

/** − value + control. bigStep adds "−5 / +5" style buttons when > 1. */
@Composable
fun Stepper(
    value: Int,
    onChange: (Int) -> Unit,
    min: Int,
    max: Int,
    step: Int = 1,
    bigStep: Int = 0,
    format: (Int) -> String = { it.toString() },
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (bigStep > 0) {
            FilledTonalButton(
                onClick = { onChange((value - bigStep).coerceAtLeast(min)) },
                enabled = value > min,
            ) { Text("−$bigStep") }
            Spacer(Modifier.width(6.dp))
        }
        FilledTonalButton(onClick = { onChange((value - step).coerceAtLeast(min)) }, enabled = value > min) {
            Text("−")
        }
        Text(
            format(value),
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(min = 96.dp).padding(horizontal = 8.dp),
        )
        FilledTonalButton(onClick = { onChange((value + step).coerceAtMost(max)) }, enabled = value < max) {
            Text("+")
        }
        if (bigStep > 0) {
            Spacer(Modifier.width(6.dp))
            FilledTonalButton(
                onClick = { onChange((value + bigStep).coerceAtMost(max)) },
                enabled = value < max,
            ) { Text("+$bigStep") }
        }
    }
}

// ---- formatting ----

fun formatBytes(bytes: Long): String {
    val gb = bytes / 1_073_741_824.0
    return if (gb >= 1.0) {
        String.format(Locale.US, "%.1f GB", gb)
    } else {
        String.format(Locale.US, "%.0f MB", bytes / 1_048_576.0)
    }
}

fun formatRuntime(ticks: Long): String? {
    if (ticks <= 0L) return null
    val minutes = ticks / 600_000_000L
    return if (minutes >= 60) "${minutes / 60}h ${minutes % 60}m" else "${minutes}m"
}

fun formatWhen(millis: Long): String =
    DateUtils.getRelativeTimeSpanString(millis, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()

fun hourLabel(hour: Int): String {
    val h = if (hour % 12 == 0) 12 else hour % 12
    return "$h:00 ${if (hour < 12) "am" else "pm"}"
}

fun nightlyLabel(): String {
    val conditions = listOfNotNull(
        if (Prefs.wifiOnly) "on Wi-Fi" else null,
        if (Prefs.chargingOnly) "while charging" else null,
    )
    val suffix = if (conditions.isEmpty()) "" else " (${conditions.joinToString(", ")})"
    return "Nightly around ${hourLabel(Prefs.syncHour)}$suffix"
}
