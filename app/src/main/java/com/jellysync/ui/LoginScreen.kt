package com.jellysync.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jellysync.api.AuthResult
import com.jellysync.api.JellyfinClient
import com.jellysync.data.Prefs
import com.jellysync.sync.SyncScheduler
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun LoginScreen(onSignedIn: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var url by remember { mutableStateOf(Prefs.serverUrl) }
    var client by remember { mutableStateOf<JellyfinClient?>(null) }
    var serverName by remember { mutableStateOf("") }
    var quickConnectAvailable by remember { mutableStateOf(false) }
    var quickConnectCode by remember { mutableStateOf<String?>(null) }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    fun finish(c: JellyfinClient, auth: AuthResult) {
        Prefs.serverUrl = c.baseUrl
        Prefs.token = auth.token
        Prefs.userId = auth.userId
        Prefs.userName = auth.userName
        Prefs.serverName = serverName
        SyncScheduler.scheduleNightly(context, replace = true)
        onSignedIn()
    }

    Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.Center) {
        Card(
            modifier = Modifier.widthIn(max = 560.dp).padding(24.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Column(
                Modifier.padding(32.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text("JellySync", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.SemiBold)
                Text(
                    "Keeps your newest movies and the next episodes of your shows on this tablet, ready to watch offline.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                val c = client
                if (c == null) {
                    OutlinedTextField(
                        value = url,
                        onValueChange = { url = it },
                        label = { Text("Jellyfin server address") },
                        placeholder = { Text("http://192.168.1.20:8096") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(
                        enabled = !busy && url.isNotBlank(),
                        onClick = {
                            scope.launch {
                                busy = true
                                message = null
                                try {
                                    val candidate = JellyfinClient(url, Prefs.deviceId)
                                    val info = candidate.publicInfo()
                                    serverName = info.optString("ServerName", "Jellyfin")
                                    quickConnectAvailable = candidate.quickConnectEnabled()
                                    client = candidate
                                } catch (e: Exception) {
                                    message = "Couldn't connect: ${e.message ?: e.javaClass.simpleName}"
                                }
                                busy = false
                            }
                        },
                    ) { Text("Connect") }
                } else {
                    Text("Connected to $serverName", style = MaterialTheme.typography.titleMedium)

                    if (quickConnectAvailable) {
                        val code = quickConnectCode
                        if (code == null) {
                            OutlinedButton(
                                enabled = !busy,
                                onClick = {
                                    scope.launch {
                                        message = null
                                        try {
                                            val (secret, newCode) = c.quickConnectInitiate()
                                            quickConnectCode = newCode
                                            var tries = 0
                                            while (tries < 150) {
                                                delay(2000)
                                                if (c.quickConnectAuthorized(secret)) {
                                                    val auth = c.authenticateWithQuickConnect(secret)
                                                    finish(c, auth)
                                                    return@launch
                                                }
                                                tries++
                                            }
                                            message = "The Quick Connect code expired. Try again."
                                            quickConnectCode = null
                                        } catch (e: Exception) {
                                            message = "Quick Connect failed: ${e.message ?: e.javaClass.simpleName}"
                                            quickConnectCode = null
                                        }
                                    }
                                },
                            ) { Text("Sign in with Quick Connect") }
                        } else {
                            Text(
                                "On your phone or computer, open Jellyfin → your profile → Quick Connect, and enter:",
                                style = MaterialTheme.typography.bodyLarge,
                            )
                            Text(code, fontSize = 44.sp, fontWeight = FontWeight.Bold, letterSpacing = 8.sp)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(12.dp))
                                Text("Waiting for approval…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        HorizontalDivider()
                        Text("Or sign in with your password", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }

                    OutlinedTextField(
                        value = username,
                        onValueChange = { username = it },
                        label = { Text("Username") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text("Password") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Button(
                            enabled = !busy && username.isNotBlank(),
                            onClick = {
                                scope.launch {
                                    busy = true
                                    message = null
                                    try {
                                        finish(c, c.authenticateByName(username.trim(), password))
                                    } catch (e: Exception) {
                                        message = "Sign-in failed: ${e.message ?: e.javaClass.simpleName}"
                                    }
                                    busy = false
                                }
                            },
                        ) { Text("Sign in") }
                        Spacer(Modifier.width(12.dp))
                        TextButton(onClick = {
                            client = null
                            quickConnectCode = null
                            message = null
                        }) { Text("Change server") }
                    }
                }

                if (busy) CircularProgressIndicator()
                val m = message
                if (m != null) Text(m, color = MaterialTheme.colorScheme.error)
            }
        }
    }
}
