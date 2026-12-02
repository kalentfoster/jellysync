package com.jellysync.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import android.provider.Settings
import com.jellysync.api.RemoteItem
import java.io.File

sealed class FolderResult {
    data class Ok(val path: String) : FolderResult()
    data class Error(val message: String) : FolderResult()
}

/** Folder picking for external drives, plus readable file names for what gets saved there. */
object StorageAccess {

    /** Writing to a USB drive with normal file access needs Android 11+ and "All files access". */
    val supportsCustomFolders: Boolean get() = Build.VERSION.SDK_INT >= 30

    fun hasAllFilesAccess(): Boolean =
        Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()

    fun allFilesAccessIntent(context: Context): Intent =
        Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${context.packageName}"))

    /** Turns the folder chosen in Android's picker into a real path we can write to. */
    fun folderFromTree(context: Context, uri: Uri): FolderResult {
        if (uri.authority != "com.android.externalstorage.documents") {
            return FolderResult.Error("Pick a folder on the tablet, SD card or USB drive (not a cloud or Downloads shortcut).")
        }
        val docId = try {
            DocumentsContract.getTreeDocumentId(uri)
        } catch (e: Exception) {
            return FolderResult.Error("Couldn't read that folder.")
        }
        val volumeId = docId.substringBefore(':')
        val relative = docId.substringAfter(':', "")

        val base: File? = if (volumeId.equals("primary", ignoreCase = true)) {
            Environment.getExternalStorageDirectory()
        } else {
            val sm = context.getSystemService(StorageManager::class.java)
            val volume = sm?.storageVolumes?.firstOrNull { it.uuid.equals(volumeId, ignoreCase = true) }
            val fromVolume = if (Build.VERSION.SDK_INT >= 30) volume?.directory else null
            fromVolume ?: File("/storage/$volumeId").takeIf { it.exists() }
        }
        if (base == null) return FolderResult.Error("Couldn't find that drive. Is it still plugged in?")

        val folder = if (relative.isEmpty()) base else File(base, relative)
        return try {
            folder.mkdirs()
            val test = File(folder, ".jellysync-test")
            test.writeText("ok")
            test.delete()
            FolderResult.Ok(folder.absolutePath)
        } catch (e: Exception) {
            FolderResult.Error("JellySync can't write to that folder (${e.message ?: "permission denied"}).")
        }
    }

    /** "USB drive", "SD card", "Internal shared storage"… as Android names the volume. */
    fun describeVolume(context: Context, path: String): String {
        return try {
            val sm = context.getSystemService(StorageManager::class.java)
            sm?.getStorageVolume(File(path))?.getDescription(context) ?: "Drive"
        } catch (e: Exception) {
            "Drive"
        }
    }

    // ---- readable names ----

    private val illegal = Regex("[\\\\/:*?\"<>|\\p{Cntrl}]")
    private val spaces = Regex("\\s+")

    fun clean(s: String, max: Int = 120): String {
        var t = spaces.replace(illegal.replace(s, " "), " ").trim().trimEnd('.', ' ')
        if (t.length > max) t = t.substring(0, max).trimEnd('.', ' ')
        return t.ifBlank { "Untitled" }
    }

    private fun two(n: Int?): String = (n ?: 0).toString().padStart(2, '0')

    /** Movies/Title (Year).mkv or TV/Show/Season 01/Show - S01E02 - Title.mkv */
    fun relativePath(item: RemoteItem): String {
        val ext = item.extension
        return if (item.type == "Episode") {
            val show = clean(item.seriesName ?: "Unknown show")
            val code = "S${two(item.season)}E${two(item.episode)}"
            "TV/$show/Season ${two(item.season)}/${clean("$show - $code - ${item.name}", 150)}.$ext"
        } else {
            val title = if (item.year != null) "${item.name} (${item.year})" else item.name
            "Movies/${clean(title, 150)}.$ext"
        }
    }
}
