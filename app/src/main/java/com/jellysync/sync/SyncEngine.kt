package com.jellysync.sync

import com.jellysync.api.JellyfinClient
import com.jellysync.api.JellyfinException
import com.jellysync.api.RemoteItem
import com.jellysync.data.Download
import com.jellysync.data.DownloadStatus
import com.jellysync.data.LastSync
import com.jellysync.data.Prefs
import com.jellysync.data.StorageAccess
import com.jellysync.data.Store
import com.jellysync.data.SyncState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * One sync pass:
 *  1. send watch progress made on the tablet back to Jellyfin
 *  2. work out what should be on the tablet (latest movies + next episodes)
 *  3. delete what's no longer wanted, download what's missing
 */
object SyncEngine {
    private val mutex = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Free space to always leave on the tablet. */
    private const val RESERVE_BYTES = 2L * 1024L * 1024L * 1024L

    @Volatile
    private var stopRequested = false

    val isRunning: Boolean get() = mutex.isLocked

    fun requestStop() {
        stopRequested = true
    }

    private class StoppedException : Exception("Stopped")

    fun client(): JellyfinClient? =
        if (Prefs.isSignedIn) JellyfinClient(Prefs.serverUrl, Prefs.deviceId, Prefs.token) else null

    /** Send pending watch progress. Throws IOException if the server can't be reached. */
    suspend fun flushReports(api: JellyfinClient, userId: String): Int {
        var sent = 0
        for (r in Store.pendingReports()) {
            try {
                if (r.played) api.markPlayed(userId, r.itemId) else api.savePosition(userId, r.itemId, r.positionTicks)
                Store.clearReport(r)
                sent++
            } catch (e: JellyfinException) {
                when (e.code) {
                    401 -> throw e
                    404 -> Store.clearReport(r) // item no longer exists on the server
                    else -> {} // keep it and try again next time
                }
            }
        }
        return sent
    }

    /** Called when the player closes: try to send progress straight away; fine if offline. */
    fun flushInBackground() {
        val api = client() ?: return
        val userId = Prefs.userId ?: return
        scope.launch {
            try {
                flushReports(api, userId)
            } catch (e: Exception) {
                // offline: the nightly sync will send it
            }
        }
    }

    suspend fun run(shouldStop: () -> Boolean = { false }, onProgress: (SyncState) -> Unit = {}): LastSync {
        if (!mutex.tryLock()) return LastSync(System.currentTimeMillis(), "A sync is already running", true)
        stopRequested = false
        try {
            val stop = { stopRequested || shouldStop() }
            val result = doRun(stop) { s ->
                Store.setSync(s)
                onProgress(s)
            }
            Store.setLastSync(result)
            return result
        } finally {
            Store.setSync(SyncState())
            mutex.unlock()
        }
    }

    private suspend fun doRun(shouldStop: () -> Boolean, report: (SyncState) -> Unit): LastSync {
        val now = System.currentTimeMillis()
        val api = client() ?: return LastSync(now, "Not signed in", false)
        val userId = Prefs.userId ?: return LastSync(now, "Not signed in", false)
        val signInMessage = "Jellyfin rejected the sign-in. Sign in again in Settings."

        report(SyncState(true, "Contacting ${Prefs.serverName.ifBlank { "Jellyfin" }}…"))
        try {
            api.publicInfo()
        } catch (e: Exception) {
            return LastSync(now, "Couldn't reach ${api.baseUrl}. Will try again next time.", false)
        }

        report(SyncState(true, "Sending what you've watched…"))
        try {
            flushReports(api, userId)
        } catch (e: JellyfinException) {
            if (e.code == 401) return LastSync(now, signInMessage, false)
        } catch (e: Exception) {
            return LastSync(now, "Lost connection to the server", false)
        }

        // If downloads go to a drive that's unplugged, change nothing.
        if (!Store.downloadDirAvailable()) {
            return LastSync(
                now,
                "Download folder isn't available. Is the drive plugged in? Nothing was changed.",
                false,
            )
        }

        report(SyncState(true, "Working out what to download…"))
        val plan = try {
            SyncPlanner.build(api, userId)
        } catch (e: JellyfinException) {
            return LastSync(now, if (e.code == 401) signInMessage else (e.message ?: "Server error"), false)
        } catch (e: Exception) {
            return LastSync(now, "Couldn't get the lists from the server: ${e.message ?: e.javaClass.simpleName}", false)
        }

        val wantedIds = plan.wanted.map { it.id }.toHashSet()

        // 1. Remove anything that's been watched or dropped off the lists
        var removed = 0
        for (d in Store.downloads.value) {
            if (d.id !in wantedIds) {
                Store.deleteFiles(d)
                Store.remove(d.id)
                removed++
            }
        }

        // 2. Add new items, refresh details of existing ones
        val dir = Store.downloadDir()
        val dirPrefix = dir.absolutePath + File.separator
        for (item in plan.wanted) {
            val existing = Store.get(item.id)
            if (existing == null) {
                Store.upsert(newDownload(item, dir))
                continue
            }
            val keepLocalProgress = Store.hasPending(item.id)
            val replacedOnServer = existing.status == DownloadStatus.DONE && item.sizeBytes > 0 &&
                File(existing.filePath).let { it.exists() && it.length() != item.sizeBytes }
            if (replacedOnServer) Store.deleteFiles(existing)
            // Nothing on disk yet (or its drive is gone) and it lives outside the current
            // download folder: move it to the current folder, e.g. after picking a new drive.
            val moveToCurrentFolder = !existing.filePath.startsWith(dirPrefix) &&
                !File(existing.filePath).exists() && !File(existing.filePath + ".part").exists()
            val newPath = if (moveToCurrentFolder) pathFor(item, dir) else existing.filePath
            val adopted = moveToCurrentFolder && isComplete(newPath, item.sizeBytes)
            val restart = replacedOnServer || (moveToCurrentFolder && !adopted)
            Store.update(item.id) { d ->
                d.copy(
                    filePath = newPath,
                    name = item.name,
                    overview = item.overview,
                    runTimeTicks = if (item.runTimeTicks > 0) item.runTimeTicks else d.runTimeTicks,
                    sizeBytes = if (item.sizeBytes > 0) item.sizeBytes else d.sizeBytes,
                    mediaSourceId = item.mediaSourceId ?: d.mediaSourceId,
                    positionTicks = if (keepLocalProgress) d.positionTicks else item.positionTicks,
                    played = if (keepLocalProgress) d.played else item.played,
                    status = when {
                        adopted -> DownloadStatus.DONE
                        restart -> DownloadStatus.QUEUED
                        else -> d.status
                    },
                    bytesDone = when {
                        adopted -> item.sizeBytes
                        restart -> 0L
                        else -> d.bytesDone
                    },
                )
            }
        }

        // Posters first (small), so queued items show artwork straight away
        for (item in plan.wanted) {
            if (shouldStop()) break
            Store.get(item.id)?.let { fetchPoster(api, it) }
        }

        // 3. Download what's missing, in priority order
        val queue = plan.wanted.mapNotNull { Store.get(it.id) }
            .filter { it.status != DownloadStatus.DONE || !File(it.filePath).exists() }
        var added = 0
        var failed = 0
        var stopped = false
        for ((index, d) in queue.withIndex()) {
            if (shouldStop()) {
                stopped = true
                break
            }
            val label = d.displayTitle
            report(SyncState(true, "Downloading ${index + 1} of ${queue.size}", label, 0f))

            val target = File(d.filePath)
            target.parentFile?.mkdirs() // so the free-space check below has a real folder to look at
            val partBytes = File(d.filePath + ".part").let { if (it.exists()) it.length() else 0L }
            val needed = (d.sizeBytes - partBytes).coerceAtLeast(0L)
            val free = Store.freeBytes(target.parentFile ?: dir)
            if (d.sizeBytes > 0 && free < needed + RESERVE_BYTES) {
                Store.update(d.id) { it.copy(status = DownloadStatus.FAILED, error = "Not enough space on the tablet") }
                failed++
                continue
            }

            Store.update(d.id) { it.copy(status = DownloadStatus.DOWNLOADING, error = null) }
            try {
                downloadFile(api, d, shouldStop) { done, total ->
                    Store.update(d.id, persist = false) {
                        it.copy(bytesDone = done, sizeBytes = if (total > 0) total else it.sizeBytes)
                    }
                    val fraction = if (total > 0) done.toFloat() / total else -1f
                    report(SyncState(true, "Downloading ${index + 1} of ${queue.size}", label, fraction))
                }
                fetchPoster(api, d)
                Store.update(d.id) {
                    it.copy(status = DownloadStatus.DONE, bytesDone = File(it.filePath).length(), error = null)
                }
                added++
            } catch (e: StoppedException) {
                Store.update(d.id) { it.copy(status = DownloadStatus.QUEUED) }
                stopped = true
                break
            } catch (e: Exception) {
                Store.update(d.id) {
                    it.copy(status = DownloadStatus.FAILED, error = e.message ?: "Download failed")
                }
                failed++
                // If the connection has gone, don't burn through the rest of the queue.
                if (e is IOException && !reachable(api)) break
            }
        }

        cleanPosters()

        val parts = ArrayList<String>()
        if (added > 0) parts.add("$added downloaded")
        if (removed > 0) parts.add("$removed removed")
        if (failed > 0) parts.add("$failed failed")
        if (plan.skippedForSpace > 0) parts.add("${plan.skippedForSpace} skipped (storage cap)")
        val remaining = Store.downloads.value.count { it.status == DownloadStatus.QUEUED }
        if (remaining > 0) parts.add("$remaining still to download")
        if (stopped) parts.add("stopped early")
        val summary = if (parts.isEmpty()) {
            "Everything's up to date"
        } else {
            parts.joinToString(" · ").replaceFirstChar { it.uppercase() }
        }
        return LastSync(
            time = now,
            summary = summary,
            ok = failed == 0,
            changed = added > 0 || removed > 0,
        )
    }

    private fun newDownload(item: RemoteItem, dir: File): Download {
        val path = pathFor(item, dir)
        val complete = isComplete(path, item.sizeBytes)
        return buildDownload(item, path).copy(
            status = if (complete) DownloadStatus.DONE else DownloadStatus.QUEUED,
            bytesDone = if (complete) item.sizeBytes else 0L,
        )
    }

    private fun buildDownload(item: RemoteItem, path: String): Download = Download(
        id = item.id,
        type = item.type,
        name = item.name,
        seriesId = item.seriesId,
        seriesName = item.seriesName,
        season = item.season,
        episode = item.episode,
        year = item.year,
        overview = item.overview,
        runTimeTicks = item.runTimeTicks,
        sizeBytes = item.sizeBytes,
        mediaSourceId = item.mediaSourceId,
        filePath = path,
        posterPath = File(Store.postersDir, "${item.seriesId ?: item.id}.jpg").absolutePath,
        positionTicks = item.positionTicks,
        played = item.played,
    )

    /**
     * Readable location like Movies/Title (Year).mkv. Never reuses a name that another
     * download, or a file JellySync didn't create, already has.
     */
    private fun pathFor(item: RemoteItem, dir: File): String {
        var file = File(dir, StorageAccess.relativePath(item))
        val takenByOther = Store.downloads.value.any { it.id != item.id && it.filePath == file.absolutePath }
        val sameFileAlreadyThere = isComplete(file.absolutePath, item.sizeBytes)
        if (takenByOther || (file.exists() && !sameFileAlreadyThere)) {
            val parent = file.parentFile ?: dir
            file = File(parent, "${file.nameWithoutExtension} [${item.id.take(8)}].${item.extension}")
        }
        return file.absolutePath
    }

    /** A file of exactly the expected size is already there (e.g. from an earlier sync to this drive). */
    private fun isComplete(path: String, size: Long): Boolean {
        val f = File(path)
        return size > 0 && f.isFile && f.length() == size
    }

    private suspend fun reachable(api: JellyfinClient): Boolean = try {
        api.publicInfo()
        true
    } catch (e: Exception) {
        false
    }

    /** Downloads to a .part file (resuming if one exists), then renames it into place. */
    private suspend fun downloadFile(
        api: JellyfinClient,
        d: Download,
        shouldStop: () -> Boolean,
        onBytes: (Long, Long) -> Unit,
    ) {
        withContext(Dispatchers.IO) {
            val target = File(d.filePath)
            val part = File(d.filePath + ".part")
            target.parentFile?.mkdirs()
            var existing = if (part.exists()) part.length() else 0L

            val builder = api.newRequest(api.streamUrl(d.id, d.mediaSourceId))
            if (existing > 0) builder.header("Range", "bytes=$existing-")

            JellyfinClient.downloadHttp.newCall(builder.build()).execute().use { resp ->
                if (resp.code == 416) {
                    // Range not satisfiable: the .part is already complete, or the file changed.
                    if (d.sizeBytes > 0 && existing >= d.sizeBytes) {
                        if (!part.renameTo(target)) throw IOException("Couldn't save the file")
                        return@use
                    }
                    part.delete()
                    throw IOException("The file changed on the server; it will restart next sync")
                }
                if (!resp.isSuccessful) throw IOException("Server returned ${resp.code}")
                val body = resp.body ?: throw IOException("Empty response from server")
                val append = resp.code == 206 && existing > 0
                if (!append) existing = 0L
                val length = body.contentLength()
                val total = if (length > 0) existing + length else d.sizeBytes

                var done = existing
                FileOutputStream(part, append).use { out ->
                    body.byteStream().use { input ->
                        val buffer = ByteArray(256 * 1024)
                        var lastReported = done
                        while (true) {
                            if (shouldStop()) throw StoppedException()
                            val n = input.read(buffer)
                            if (n < 0) break
                            out.write(buffer, 0, n)
                            done += n
                            if (done - lastReported >= 8L * 1024L * 1024L) {
                                lastReported = done
                                onBytes(done, total)
                            }
                        }
                    }
                }
                onBytes(done, total)
                if (total > 0 && done < total) throw IOException("Download was cut off; it will resume next sync")
                if (target.exists()) target.delete()
                if (!part.renameTo(target)) throw IOException("Couldn't save the file")
            }
        }
    }

    private suspend fun fetchPoster(api: JellyfinClient, d: Download) {
        val path = d.posterPath ?: return
        val file = File(path)
        if (file.exists() && file.length() > 0) return
        withContext(Dispatchers.IO) {
            try {
                val request = api.newRequest(api.imageUrl(d.seriesId ?: d.id)).build()
                JellyfinClient.http.newCall(request).execute().use { resp ->
                    val body = resp.body
                    if (resp.isSuccessful && body != null) {
                        body.byteStream().use { input ->
                            file.outputStream().use { output -> input.copyTo(output) }
                        }
                    }
                }
            } catch (e: Exception) {
                file.delete()
            }
            Unit
        }
    }

    private fun cleanPosters() {
        val keep = Store.downloads.value.mapNotNull { it.posterPath }.toHashSet()
        Store.postersDir.listFiles()?.forEach { f ->
            if (f.absolutePath !in keep) f.delete()
        }
    }
}
