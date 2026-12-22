package com.jellysync.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import android.view.ContextThemeWrapper
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.mediarouter.app.MediaRouteButton
import com.google.android.gms.cast.framework.CastButtonFactory
import com.jellysync.cast.CastSupport
import coil.compose.AsyncImage
import com.jellysync.data.Download
import com.jellysync.data.DownloadStatus
import com.jellysync.data.LastSync
import com.jellysync.data.Store
import com.jellysync.data.SyncState
import com.jellysync.player.PlayerActivity
import com.jellysync.sync.SyncEngine
import com.jellysync.sync.SyncScheduler
import java.io.File

@Composable
fun DownloadsScreen() {
    val downloads by Store.downloads.collectAsState()
    val sync by Store.sync.collectAsState()
    val last by Store.lastSync.collectAsState()

    val movies = remember(downloads) {
        downloads.filter { !it.isEpisode }.sortedByDescending { it.addedAt }
    }
    val shows = remember(downloads) {
        downloads.filter { it.isEpisode }
            .groupBy { it.seriesId ?: it.seriesName ?: "" }
            .values
            .map { eps -> eps.sortedWith(compareBy<Download>({ it.season ?: 0 }, { it.episode ?: 0 })) }
            .sortedBy { it.first().seriesName ?: "" }
    }
    val used = downloads.sumOf { if (it.status == DownloadStatus.DONE) it.sizeBytes else it.bytesDone }
    val free = remember(downloads.size, sync.running) { Store.freeBytes(Store.downloadDir()) }
    val episodeCount = downloads.count { it.isEpisode }

    LazyVerticalGrid(
        columns = GridCells.Adaptive(170.dp),
        contentPadding = PaddingValues(24.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    ScreenTitle(
                        "On this tablet",
                        "${movies.size} movies · $episodeCount episodes · ${formatBytes(used)} used · ${formatBytes(free)} free",
                    )
                }
                CastButton()
            }
        }
        item(span = { GridItemSpan(maxLineSpan) }) { SyncCard(sync, last) }
        item(span = { GridItemSpan(maxLineSpan) }) { BackgroundBanner() }

        if (downloads.isEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Text(
                    "Nothing downloaded yet. Set how many movies and episodes you want in the Movies and TV shows tabs, then tap Sync now.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 24.dp),
                )
            }
        }

        if (shows.isNotEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) { SectionHeading("TV shows") }
            shows.forEach { eps ->
                item(key = "show-" + (eps.first().seriesId ?: eps.first().id), span = { GridItemSpan(maxLineSpan) }) {
                    ShowBlock(eps)
                }
            }
        }

        if (movies.isNotEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) { SectionHeading("Movies") }
            items(movies, key = { it.id }) { MovieCard(it) }
        }
    }
}

/** Connect to a TV first; anything you then open plays there. */
@Composable
private fun CastButton() {
    val context = LocalContext.current
    val available = remember { CastSupport.context(context) != null }
    if (!available) return
    AndroidView(
        factory = { ctx ->
            val button = MediaRouteButton(ContextThemeWrapper(ctx, androidx.appcompat.R.style.Theme_AppCompat))
            try {
                CastButtonFactory.setUpMediaRouteButton(ctx.applicationContext, button)
            } catch (e: Exception) {
                // Cast not available
            }
            button
        },
        modifier = Modifier.size(56.dp),
    )
}

@Composable
private fun SectionHeading(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(top = 8.dp),
    )
}

private fun play(context: Context, d: Download) {
    when (d.status) {
        DownloadStatus.DONE -> PlayerActivity.start(context, d.id)
        DownloadStatus.DOWNLOADING -> Toast.makeText(context, "Still downloading", Toast.LENGTH_SHORT).show()
        DownloadStatus.QUEUED -> Toast.makeText(context, "Waiting to download", Toast.LENGTH_SHORT).show()
        DownloadStatus.FAILED -> Toast.makeText(
            context,
            "Download failed: ${d.error ?: "unknown error"}. It will retry at the next sync.",
            Toast.LENGTH_LONG,
        ).show()
    }
}

@Composable
private fun SyncCard(sync: SyncState, last: LastSync) {
    val context = LocalContext.current
    SectionCard {
        if (sync.running) {
            Text(sync.message, style = MaterialTheme.typography.titleMedium)
            if (sync.detail.isNotBlank()) {
                Text(sync.detail, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (sync.progress >= 0f) {
                LinearProgressIndicator(progress = { sync.progress }, modifier = Modifier.fillMaxWidth())
            } else {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            OutlinedButton(onClick = { SyncEngine.requestStop() }) { Text("Stop") }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        if (last.time == 0L) "Not synced yet" else "Last sync ${formatWhen(last.time)}",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    if (last.summary.isNotBlank()) {
                        Text(
                            last.summary,
                            color = if (last.ok) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                        )
                    }
                    Text(nightlyLabel(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Button(onClick = {
                    SyncScheduler.syncNow(context)
                    Toast.makeText(context, "Sync starting…", Toast.LENGTH_SHORT).show()
                }) {
                    Icon(Icons.Filled.Refresh, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Sync now")
                }
            }
        }
    }
}

private fun isBatteryExempt(context: Context): Boolean {
    val pm = context.getSystemService(PowerManager::class.java) ?: return true
    return pm.isIgnoringBatteryOptimizations(context.packageName)
}

fun requestBatteryExemption(context: Context) {
    try {
        val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))
        context.startActivity(intent)
    } catch (e: Exception) {
        try {
            context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        } catch (e2: Exception) {
            Toast.makeText(context, "Open Settings → Apps → JellySync → Battery and allow background use", Toast.LENGTH_LONG).show()
        }
    }
}

/** Android can block overnight downloads unless the app is excluded from battery optimisation. */
@Composable
private fun BackgroundBanner() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var exempt by remember { mutableStateOf(isBatteryExempt(context)) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) exempt = isBatteryExempt(context)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    if (exempt) return
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondary.copy(alpha = 0.18f))) {
        Row(Modifier.fillMaxWidth().padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Allow overnight downloads", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Android may stop the nightly sync to save battery. Let JellySync run in the background.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Button(onClick = { requestBatteryExemption(context) }) { Text("Allow") }
        }
    }
}

@Composable
private fun Poster(path: String?, modifier: Modifier) {
    Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant)) {
        if (path != null) {
            AsyncImage(
                model = File(path),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
private fun StatusLine(d: Download) {
    when (d.status) {
        DownloadStatus.DONE -> {
            val present = File(d.filePath).exists()
            if (!present) {
                Text("File not found. Is the drive plugged in?", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            } else if (d.played) {
                Text("Watched · removed at next sync", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
            } else if (d.positionTicks > 0) {
                LinearProgressIndicator(
                    progress = { d.watchedFraction },
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
        DownloadStatus.DOWNLOADING -> {
            Text(
                "Downloading ${(d.downloadFraction * 100).toInt()}%",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.secondary,
            )
            LinearProgressIndicator(progress = { d.downloadFraction }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
        }
        DownloadStatus.QUEUED -> Text(
            "Queued · ${formatBytes(d.sizeBytes)}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        DownloadStatus.FAILED -> Text(
            "Failed: ${d.error ?: "unknown error"}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun MovieCard(d: Download) {
    val context = LocalContext.current
    Column(Modifier.clip(RoundedCornerShape(12.dp)).clickable { play(context, d) }) {
        Box {
            Poster(d.posterPath, Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(12.dp)))
            if (d.status != DownloadStatus.DONE) {
                Box(
                    Modifier.matchParentSize()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.Black.copy(alpha = 0.45f)),
                )
            }
        }
        Text(
            d.name,
            style = MaterialTheme.typography.titleSmall,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 8.dp),
        )
        Text(
            listOfNotNull(d.year?.toString(), formatRuntime(d.runTimeTicks)).joinToString(" · "),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        StatusLine(d)
    }
}

@Composable
private fun ShowBlock(episodes: List<Download>) {
    val context = LocalContext.current
    val first = episodes.first()
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Row(Modifier.fillMaxWidth().padding(16.dp)) {
            Poster(first.posterPath, Modifier.width(110.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(10.dp)))
            Spacer(Modifier.width(20.dp))
            Column(Modifier.weight(1f)) {
                Text(first.seriesName ?: "Unknown show", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                episodes.forEach { ep ->
                    Row(
                        Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { play(context, ep) }
                            .padding(vertical = 10.dp, horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            ep.episodeLabel,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.width(76.dp),
                        )
                        Column(Modifier.weight(1f)) {
                            Text(ep.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            StatusLine(ep)
                        }
                        Text(
                            formatRuntime(ep.runTimeTicks) ?: "",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 12.dp),
                        )
                    }
                }
            }
        }
    }
}
