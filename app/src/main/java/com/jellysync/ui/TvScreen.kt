package com.jellysync.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.jellysync.api.JellyfinClient
import com.jellysync.api.RemoteItem
import com.jellysync.data.Prefs
import com.jellysync.data.ShowRule
import com.jellysync.sync.SyncEngine

private data class ShowRow(
    val seriesId: String,
    val name: String,
    val nextUp: RemoteItem?,
    val rule: ShowRule?,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TvScreen() {
    val api = remember { SyncEngine.client() }
    var defaultCount by remember { mutableIntStateOf(Prefs.defaultEpisodes) }
    var useNextUp by remember { mutableStateOf(Prefs.useNextUp) }
    var days by remember { mutableIntStateOf(Prefs.nextUpDays) }
    var rules by remember { mutableStateOf(Prefs.shows) }
    var nextUp by remember { mutableStateOf<List<RemoteItem>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var showPicker by remember { mutableStateOf(false) }

    LaunchedEffect(useNextUp, days) {
        loading = true
        val client = api
        val userId = Prefs.userId
        if (client != null && userId != null && useNextUp) {
            try {
                nextUp = client.nextUp(userId, days)
                error = null
            } catch (e: Exception) {
                error = "Couldn't reach Jellyfin: ${e.message ?: e.javaClass.simpleName}"
            }
        } else {
            nextUp = emptyList()
        }
        loading = false
    }

    val rows = remember(nextUp, rules) {
        val list = ArrayList<ShowRow>()
        val seen = HashSet<String>()
        for (ep in nextUp) {
            val sid = ep.seriesId ?: continue
            if (seen.add(sid)) list.add(ShowRow(sid, ep.seriesName ?: "Unknown show", ep, rules[sid]))
        }
        rules.values.filter { it.pinned && it.seriesId !in seen }
            .sortedBy { it.name }
            .forEach { list.add(ShowRow(it.seriesId, it.name, null, it)) }
        list
    }

    fun saveRule(row: ShowRow, pinned: Boolean, count: Int?) {
        Prefs.setShowRule(ShowRule(row.seriesId, row.name, pinned, count))
        rules = Prefs.shows
    }

    LazyColumn(
        contentPadding = PaddingValues(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        item {
            ScreenTitle("TV shows", "Keeps the next unwatched episodes of each show ready on the tablet.")
        }
        item {
            SectionCard {
                SettingRow("Episodes to keep per show", "You can change this for individual shows below.") {
                    Stepper(
                        value = defaultCount,
                        onChange = {
                            defaultCount = it
                            Prefs.defaultEpisodes = it
                        },
                        min = 1,
                        max = 20,
                    )
                }
                HorizontalDivider()
                SwitchRow(
                    "Include shows I'm watching",
                    "Uses Jellyfin's Next Up list, so a show is added as soon as you start it.",
                    checked = useNextUp,
                    onChange = {
                        useNextUp = it
                        Prefs.useNextUp = it
                    },
                )
                if (useNextUp) {
                    SettingRow("Ignore shows not watched for", "Stops old, abandoned shows from downloading.") {
                        Stepper(
                            value = days,
                            onChange = {
                                days = it
                                Prefs.nextUpDays = it
                            },
                            min = 0,
                            max = 365,
                            step = 15,
                            format = { if (it == 0) "No limit" else "$it days" },
                        )
                    }
                }
            }
        }
        item {
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Shows that will download",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                Button(onClick = { showPicker = true }) {
                    Icon(Icons.Filled.Add, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Pin a show")
                }
            }
        }
        if (loading) {
            item { CircularProgressIndicator() }
        }
        val err = error
        if (err != null) {
            item { Text(err, color = MaterialTheme.colorScheme.error) }
        }
        if (!loading && rows.isEmpty()) {
            item {
                Text(
                    "No shows yet. Start watching something in Jellyfin, or pin a show to download it from the first unwatched episode.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        items(rows, key = { it.seriesId }) { row ->
            ShowRuleCard(
                row = row,
                api = api,
                defaultCount = defaultCount,
                onCount = { saveRule(row, row.rule?.pinned ?: false, it) },
                onPin = { saveRule(row, it, row.rule?.count) },
            )
        }
    }

    if (showPicker) {
        PinShowDialog(
            api = api,
            onDismiss = { showPicker = false },
            onPick = { series ->
                val existing = rules[series.id]
                Prefs.setShowRule(ShowRule(series.id, series.name, true, existing?.count))
                rules = Prefs.shows
                showPicker = false
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ShowRuleCard(
    row: ShowRow,
    api: JellyfinClient?,
    defaultCount: Int,
    onCount: (Int?) -> Unit,
    onPin: (Boolean) -> Unit,
) {
    val count = row.rule?.count ?: defaultCount
    val pinned = row.rule?.pinned ?: false
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(width = 64.dp, height = 96.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
            ) {
                if (api != null) {
                    AsyncImage(
                        model = api.imageUrl(row.seriesId, 200),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(row.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val next = row.nextUp
                Text(
                    if (next != null) {
                        "Next up: ${next.episodeLabel} · ${next.name}"
                    } else {
                        "Pinned: starts at the first unwatched episode"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FilterChip(
                        selected = pinned,
                        onClick = { onPin(!pinned) },
                        label = { Text(if (pinned) "Pinned" else "Pin") },
                    )
                    if (row.rule?.count != null) {
                        Spacer(Modifier.width(8.dp))
                        TextButton(onClick = { onCount(null) }) { Text("Use default ($defaultCount)") }
                    }
                }
            }
            Stepper(
                value = count,
                onChange = { onCount(it) },
                min = 0,
                max = 20,
                format = { if (it == 0) "Skip" else "$it eps" },
            )
        }
    }
}

@Composable
private fun PinShowDialog(api: JellyfinClient?, onDismiss: () -> Unit, onPick: (RemoteItem) -> Unit) {
    var all by remember { mutableStateOf<List<RemoteItem>?>(null) }
    var query by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        val client = api ?: return@LaunchedEffect
        val userId = Prefs.userId ?: return@LaunchedEffect
        try {
            all = client.allSeries(userId)
        } catch (e: Exception) {
            error = e.message ?: "Couldn't load your shows"
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        title = { Text("Pin a show") },
        text = {
            Column {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("Search your shows") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.size(8.dp))
                val list = all
                val err = error
                when {
                    err != null -> Text(err, color = MaterialTheme.colorScheme.error)
                    list == null -> CircularProgressIndicator()
                    else -> {
                        val filtered = list.filter { query.isBlank() || it.name.contains(query.trim(), ignoreCase = true) }
                        LazyColumn(Modifier.heightIn(max = 420.dp)) {
                            items(filtered, key = { it.id }) { series ->
                                Text(
                                    series.name,
                                    style = MaterialTheme.typography.bodyLarge,
                                    modifier = Modifier.fillMaxWidth()
                                        .clickable { onPick(series) }
                                        .padding(vertical = 12.dp, horizontal = 4.dp),
                                )
                            }
                        }
                    }
                }
            }
        },
    )
}
