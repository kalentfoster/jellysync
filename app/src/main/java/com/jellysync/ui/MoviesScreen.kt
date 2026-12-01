package com.jellysync.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.jellysync.api.RemoteItem
import com.jellysync.data.DownloadStatus
import com.jellysync.data.Prefs
import com.jellysync.data.Store
import com.jellysync.sync.SyncEngine
import kotlinx.coroutines.delay

@Composable
fun MoviesScreen() {
    var count by remember { mutableIntStateOf(Prefs.movieCount) }
    var preview by remember { mutableStateOf<List<RemoteItem>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val downloads by Store.downloads.collectAsState()
    val api = remember { SyncEngine.client() }

    LaunchedEffect(count) {
        delay(400) // wait for the user to stop tapping
        val client = api ?: return@LaunchedEffect
        val userId = Prefs.userId ?: return@LaunchedEffect
        try {
            preview = if (count > 0) client.latestMovies(userId, count) else emptyList()
            error = null
        } catch (e: Exception) {
            error = "Couldn't load the list from Jellyfin: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    LazyVerticalGrid(
        columns = GridCells.Adaptive(150.dp),
        contentPadding = PaddingValues(24.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            ScreenTitle("Movies", "Keeps the newest movies added to your server that you haven't watched yet.")
        }
        item(span = { GridItemSpan(maxLineSpan) }) {
            SectionCard {
                SettingRow(
                    "Latest unwatched movies to keep",
                    "When you finish one, it's removed at the next sync and the next newest movie downloads.",
                ) {
                    Stepper(
                        value = count,
                        onChange = {
                            count = it
                            Prefs.movieCount = it
                        },
                        min = 0,
                        max = 100,
                        bigStep = 5,
                        format = { if (it == 0) "Off" else "$it" },
                    )
                }
            }
        }
        item(span = { GridItemSpan(maxLineSpan) }) {
            Text(
                if (count == 0) "Movie downloads are off" else "Tonight's list",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(top = 8.dp),
            )
        }

        val err = error
        val list = preview
        if (err != null) {
            item(span = { GridItemSpan(maxLineSpan) }) { Text(err, color = MaterialTheme.colorScheme.error) }
        } else if (list == null) {
            item(span = { GridItemSpan(maxLineSpan) }) { CircularProgressIndicator() }
        } else {
            items(list, key = { it.id }) { movie ->
                val local = downloads.firstOrNull { it.id == movie.id }
                Column {
                    Box(
                        Modifier.fillMaxWidth()
                            .aspectRatio(2f / 3f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                    ) {
                        if (api != null) {
                            AsyncImage(
                                model = api.imageUrl(movie.id, 300),
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                        val badge = when (local?.status) {
                            DownloadStatus.DONE -> "On tablet"
                            DownloadStatus.DOWNLOADING -> "Downloading"
                            DownloadStatus.QUEUED -> "Queued"
                            DownloadStatus.FAILED -> "Failed"
                            null -> "Downloads tonight"
                        }
                        Text(
                            badge,
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White,
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .padding(8.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(Color.Black.copy(alpha = 0.65f))
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                    Text(
                        movie.name,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    Text(
                        listOfNotNull(movie.year?.toString(), formatRuntime(movie.runTimeTicks), formatBytes(movie.sizeBytes))
                            .joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
