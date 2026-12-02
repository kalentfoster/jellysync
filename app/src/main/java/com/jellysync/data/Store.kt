package com.jellysync.data

import android.content.Context
import android.os.StatFs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Local state: what's on the tablet, watch progress waiting to be sent, and sync status. */
object Store {
    private lateinit var app: Context
    private val lock = Any()

    private val _downloads = MutableStateFlow<List<Download>>(emptyList())
    val downloads: StateFlow<List<Download>> = _downloads.asStateFlow()

    private val _sync = MutableStateFlow(SyncState())
    val sync: StateFlow<SyncState> = _sync.asStateFlow()

    private val _lastSync = MutableStateFlow(LastSync(0L, "", true))
    val lastSync: StateFlow<LastSync> = _lastSync.asStateFlow()

    private var pending: MutableList<PlaybackReport> = mutableListOf()

    private val downloadsFile: File get() = File(app.filesDir, "downloads.json")
    private val pendingFile: File get() = File(app.filesDir, "pending_reports.json")

    val postersDir: File
        get() = File(app.filesDir, "posters").also { it.mkdirs() }

    fun init(context: Context) {
        app = context.applicationContext
        // Anything that was mid-download when the app last stopped goes back in the queue.
        _downloads.value = readList(downloadsFile) { Download.fromJson(it) }.map {
            if (it.status == DownloadStatus.DOWNLOADING) it.copy(status = DownloadStatus.QUEUED) else it
        }
        pending = readList(pendingFile) { PlaybackReport.fromJson(it) }.toMutableList()
        _lastSync.value = LastSync(Prefs.lastSyncTime, Prefs.lastSyncSummary, Prefs.lastSyncOk)
    }

    private fun <T> readList(file: File, parse: (JSONObject) -> T): List<T> {
        if (!file.exists()) return emptyList()
        return try {
            val arr = JSONArray(file.readText())
            val out = ArrayList<T>()
            for (i in 0 until arr.length()) {
                try {
                    out.add(parse(arr.getJSONObject(i)))
                } catch (e: Exception) {
                    // skip a broken entry
                }
            }
            out
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun writeAtomic(file: File, text: String) {
        val tmp = File(file.path + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(file)) {
            file.writeText(text)
            tmp.delete()
        }
    }

    private fun saveDownloads() {
        val arr = JSONArray()
        _downloads.value.forEach { arr.put(it.toJson()) }
        writeAtomic(downloadsFile, arr.toString())
    }

    private fun savePending() {
        val arr = JSONArray()
        pending.forEach { arr.put(it.toJson()) }
        writeAtomic(pendingFile, arr.toString())
    }

    // ---- downloads ----

    fun get(id: String): Download? = _downloads.value.firstOrNull { it.id == id }

    fun upsert(d: Download) {
        synchronized(lock) {
            val list = _downloads.value.toMutableList()
            val i = list.indexOfFirst { it.id == d.id }
            if (i >= 0) list[i] = d else list.add(d)
            _downloads.value = list
            saveDownloads()
        }
    }

    fun update(id: String, persist: Boolean = true, transform: (Download) -> Download) {
        synchronized(lock) {
            val list = _downloads.value.toMutableList()
            val i = list.indexOfFirst { it.id == id }
            if (i < 0) return
            list[i] = transform(list[i])
            _downloads.value = list
            if (persist) saveDownloads()
        }
    }

    fun remove(id: String) {
        synchronized(lock) {
            _downloads.value = _downloads.value.filterNot { it.id == id }
            saveDownloads()
        }
    }

    fun deleteFiles(d: Download) {
        val file = File(d.filePath)
        file.delete()
        File(d.filePath + ".part").delete()
        // Tidy up empty "Season 01" and show folders on a drive
        val season = file.parentFile
        if (d.isEpisode && season != null && season.name.startsWith("Season ")) {
            if (season.list()?.isEmpty() == true && season.delete()) {
                val show = season.parentFile
                if (show != null && show.list()?.isEmpty() == true) show.delete()
            }
        }
    }

    // ---- watch progress ----

    fun recordPlayback(id: String, positionTicks: Long, played: Boolean) {
        synchronized(lock) {
            val wasPlayed = get(id)?.played == true
            update(id) { it.copy(positionTicks = positionTicks, played = it.played || played) }
            pending.removeAll { it.itemId == id }
            pending.add(PlaybackReport(id, positionTicks, played || wasPlayed, System.currentTimeMillis()))
            savePending()
        }
    }

    fun pendingReports(): List<PlaybackReport> = synchronized(lock) { pending.toList() }

    fun clearReport(r: PlaybackReport) {
        synchronized(lock) {
            if (pending.remove(r)) savePending()
        }
    }

    fun hasPending(id: String): Boolean = synchronized(lock) { pending.any { it.itemId == id } }

    // ---- sync status ----

    fun setSync(s: SyncState) {
        _sync.value = s
    }

    fun setLastSync(ls: LastSync) {
        _lastSync.value = ls
        Prefs.lastSyncTime = ls.time
        Prefs.lastSyncSummary = ls.summary
        Prefs.lastSyncOk = ls.ok
    }

    // ---- storage ----

    /** Storage areas this app can write to without extra permissions (main storage, SD card). */
    fun storageRoots(): List<File> = app.getExternalFilesDirs(null).filterNotNull()

    /** Where new downloads go: a picked folder (USB drive…) or the app's own storage. */
    fun downloadDir(): File {
        Prefs.customFolder?.let { return File(it) }
        val custom = Prefs.storageRoot?.let { File(it) }
        val root = if (custom != null && (custom.exists() || custom.mkdirs())) {
            custom
        } else {
            app.getExternalFilesDir(null) ?: app.filesDir
        }
        return File(root, "media").also { it.mkdirs() }
    }

    /** False when a picked folder's drive is unplugged (or no longer writable). */
    fun downloadDirAvailable(): Boolean {
        val custom = Prefs.customFolder ?: return true
        val dir = File(custom)
        if (!dir.exists()) dir.mkdirs() // only succeeds if the drive is mounted
        return dir.isDirectory && dir.canWrite()
    }

    fun freeBytes(dir: File): Long = try {
        StatFs(dir.path).availableBytes
    } catch (e: Exception) {
        0L
    }
}
