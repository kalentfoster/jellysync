package com.jellysync.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.jellysync.BuildConfig
import com.jellysync.data.Prefs
import com.jellysync.data.Store
import com.jellysync.sync.SyncScheduler
import java.io.File

@Composable
fun SettingsScreen(onSignedOut: () -> Unit) {
    val context = LocalContext.current
    var syncHour by remember { mutableIntStateOf(Prefs.syncHour) }
    var wifiOnly by remember { mutableStateOf(Prefs.wifiOnly) }
    var chargingOnly by remember { mutableStateOf(Prefs.chargingOnly) }
    var capGb by remember { mutableIntStateOf(Prefs.capGb) }
    var storageRoot by remember { mutableStateOf(Prefs.storageRoot) }
    var confirmSignOut by remember { mutableStateOf(false) }
    val roots = remember { Store.storageRoots() }

    // Re-check permissions when coming back from system settings
    var batteryExempt by remember { mutableStateOf(false) }
    var notificationsAllowed by remember { mutableStateOf(true) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        fun refresh() {
            val pm = context.getSystemService(PowerManager::class.java)
            batteryExempt = pm?.isIgnoringBatteryOptimizations(context.packageName) ?: true
            notificationsAllowed = Build.VERSION.SDK_INT < 33 ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        }
        refresh()
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) refresh() }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun reschedule() = SyncScheduler.scheduleNightly(context, replace = true)

    LazyColumn(
        contentPadding = PaddingValues(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        item { ScreenTitle("Settings") }

        item {
            SectionCard {
                Text("Nightly sync", style = MaterialTheme.typography.titleLarge)
                SettingRow("Sync time", "Android runs it around this time, once the conditions below are met.") {
                    Stepper(
                        value = syncHour,
                        onChange = {
                            syncHour = it
                            Prefs.syncHour = it
                            reschedule()
                        },
                        min = 0,
                        max = 23,
                        format = { hourLabel(it) },
                    )
                }
                HorizontalDivider()
                SwitchRow("Only on Wi-Fi", "Never download over mobile data.", wifiOnly) {
                    wifiOnly = it
                    Prefs.wifiOnly = it
                    reschedule()
                }
                SwitchRow("Only while charging", null, chargingOnly) {
                    chargingOnly = it
                    Prefs.chargingOnly = it
                    reschedule()
                }
            }
        }

        item {
            SectionCard {
                Text("Storage", style = MaterialTheme.typography.titleLarge)
                SettingRow("Storage limit", "If everything won't fit, the next episode of each show gets space first, then the newest movies.") {
                    Stepper(
                        value = capGb,
                        onChange = {
                            capGb = it
                            Prefs.capGb = it
                        },
                        min = 0,
                        max = 4000,
                        step = 10,
                        bigStep = 100,
                        format = { if (it == 0) "No limit" else "$it GB" },
                    )
                }
                if (roots.size > 1) {
                    HorizontalDivider()
                    Text("Save new downloads to", style = MaterialTheme.typography.titleMedium)
                    roots.forEachIndexed { index, root ->
                        val selected = (storageRoot ?: roots.first().absolutePath) == root.absolutePath
                        val removable = try {
                            Environment.isExternalStorageRemovable(root)
                        } catch (e: Exception) {
                            index > 0
                        }
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                storageRoot = root.absolutePath
                                Prefs.storageRoot = if (index == 0) null else root.absolutePath
                            },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = selected, onClick = null)
                            Column(Modifier.padding(start = 8.dp)) {
                                Text(if (removable) "SD card" else "Tablet storage")
                                Text(
                                    "${formatBytes(Store.freeBytes(root))} free",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    Text(
                        "Existing downloads stay where they are.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    Text(
                        "${formatBytes(Store.freeBytes(File(roots.firstOrNull()?.absolutePath ?: context.filesDir.absolutePath)))} free on this tablet",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        item {
            SectionCard {
                Text("Background permissions", style = MaterialTheme.typography.titleLarge)
                SettingRow(
                    "Run in the background",
                    if (batteryExempt) "Allowed" else "Not allowed: Android may stop overnight downloads",
                ) {
                    if (!batteryExempt) Button(onClick = { requestBatteryExemption(context) }) { Text("Allow") }
                }
                SettingRow(
                    "Notifications",
                    if (notificationsAllowed) "On: you'll get a summary when a sync changes something" else "Off",
                ) {
                    if (!notificationsAllowed) {
                        Button(onClick = {
                            val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                            context.startActivity(intent)
                        }) { Text("Turn on") }
                    }
                }
            }
        }

        item {
            SectionCard {
                Text("Account", style = MaterialTheme.typography.titleLarge)
                Text("Signed in to ${Prefs.serverName.ifBlank { "Jellyfin" }} as ${Prefs.userName}")
                Text(Prefs.serverUrl, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedButton(onClick = { confirmSignOut = true }) { Text("Sign out") }
            }
        }

        item {
            Text(
                "JellySync ${BuildConfig.VERSION_NAME}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }

    if (confirmSignOut) {
        AlertDialog(
            onDismissRequest = { confirmSignOut = false },
            title = { Text("Sign out?") },
            text = { Text("The nightly sync stops. Downloads already on the tablet stay until you sign in again and sync.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmSignOut = false
                    SyncScheduler.cancelAll(context)
                    Prefs.signOut()
                    onSignedOut()
                }) { Text("Sign out") }
            },
            dismissButton = { TextButton(onClick = { confirmSignOut = false }) { Text("Cancel") } },
        )
    }
}
