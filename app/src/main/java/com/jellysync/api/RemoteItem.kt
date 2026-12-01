package com.jellysync.api

import com.jellysync.data.optIntOrNull
import com.jellysync.data.optStringOrNull
import org.json.JSONObject

/** A movie, episode or series as Jellyfin describes it. */
data class RemoteItem(
    val id: String,
    val name: String,
    val type: String,
    val seriesId: String?,
    val seriesName: String?,
    val season: Int?,
    val episode: Int?,
    val year: Int?,
    val overview: String,
    val runTimeTicks: Long,
    val played: Boolean,
    val positionTicks: Long,
    val isVirtual: Boolean,
    val mediaSourceId: String?,
    val sizeBytes: Long,
    val extension: String,
) {
    val episodeLabel: String
        get() = if (season != null && episode != null) "S${season}E${episode}" else ""

    companion object {
        fun from(o: JSONObject): RemoteItem {
            val userData = o.optJSONObject("UserData")
            val source = o.optJSONArray("MediaSources")?.optJSONObject(0)
            val path = source?.optStringOrNull("Path") ?: o.optStringOrNull("Path")
            val fromPath = path?.substringAfterLast('.', "")?.lowercase()
                ?.takeIf { it.length in 2..5 && it.all { c -> c.isLetterOrDigit() } }
            val fromContainer = source?.optStringOrNull("Container")
                ?.substringBefore(',')?.trim()?.takeIf { it.isNotEmpty() }
            val id = o.getString("Id")
            return RemoteItem(
                id = id,
                name = o.optString("Name", "Untitled"),
                type = o.optString("Type", ""),
                seriesId = o.optStringOrNull("SeriesId"),
                seriesName = o.optStringOrNull("SeriesName"),
                season = o.optIntOrNull("ParentIndexNumber"),
                episode = o.optIntOrNull("IndexNumber"),
                year = o.optIntOrNull("ProductionYear"),
                overview = o.optString("Overview", ""),
                runTimeTicks = o.optLong("RunTimeTicks", 0L),
                played = userData?.optBoolean("Played", false) ?: false,
                positionTicks = userData?.optLong("PlaybackPositionTicks", 0L) ?: 0L,
                isVirtual = o.optString("LocationType", "") == "Virtual",
                mediaSourceId = source?.optStringOrNull("Id") ?: id,
                sizeBytes = source?.optLong("Size", 0L) ?: 0L,
                extension = fromPath ?: fromContainer ?: "mkv",
            )
        }
    }
}
