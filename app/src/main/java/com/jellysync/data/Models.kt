package com.jellysync.data

import org.json.JSONObject

fun JSONObject.optStringOrNull(key: String): String? =
    if (has(key) && !isNull(key)) getString(key) else null

fun JSONObject.optIntOrNull(key: String): Int? =
    if (has(key) && !isNull(key)) getInt(key) else null

enum class DownloadStatus { QUEUED, DOWNLOADING, DONE, FAILED }

/** Something that is (or is about to be) stored on the tablet. */
data class Download(
    val id: String,
    val type: String,
    val name: String,
    val seriesId: String? = null,
    val seriesName: String? = null,
    val season: Int? = null,
    val episode: Int? = null,
    val year: Int? = null,
    val overview: String = "",
    val runTimeTicks: Long = 0L,
    val sizeBytes: Long = 0L,
    val mediaSourceId: String? = null,
    val filePath: String,
    val posterPath: String? = null,
    val status: DownloadStatus = DownloadStatus.QUEUED,
    val bytesDone: Long = 0L,
    val positionTicks: Long = 0L,
    val played: Boolean = false,
    val addedAt: Long = System.currentTimeMillis(),
    val error: String? = null,
) {
    val isEpisode: Boolean get() = type == "Episode"

    val episodeLabel: String
        get() = if (season != null && episode != null) "S${season}E${episode}" else ""

    val downloadFraction: Float
        get() = if (sizeBytes > 0) (bytesDone.toFloat() / sizeBytes).coerceIn(0f, 1f) else 0f

    val watchedFraction: Float
        get() = if (runTimeTicks > 0) (positionTicks.toFloat() / runTimeTicks).coerceIn(0f, 1f) else 0f

    val displayTitle: String
        get() = if (isEpisode) listOfNotNull(seriesName, episodeLabel.ifBlank { null }, name).joinToString(" · ") else name

    fun toJson(): JSONObject {
        val o = JSONObject()
        o.put("id", id)
        o.put("type", type)
        o.put("name", name)
        o.putOpt("seriesId", seriesId)
        o.putOpt("seriesName", seriesName)
        o.putOpt("season", season)
        o.putOpt("episode", episode)
        o.putOpt("year", year)
        o.put("overview", overview)
        o.put("runTimeTicks", runTimeTicks)
        o.put("sizeBytes", sizeBytes)
        o.putOpt("mediaSourceId", mediaSourceId)
        o.put("filePath", filePath)
        o.putOpt("posterPath", posterPath)
        o.put("status", status.name)
        o.put("bytesDone", bytesDone)
        o.put("positionTicks", positionTicks)
        o.put("played", played)
        o.put("addedAt", addedAt)
        o.putOpt("error", error)
        return o
    }

    companion object {
        fun fromJson(o: JSONObject): Download = Download(
            id = o.getString("id"),
            type = o.optString("type", "Movie"),
            name = o.optString("name", ""),
            seriesId = o.optStringOrNull("seriesId"),
            seriesName = o.optStringOrNull("seriesName"),
            season = o.optIntOrNull("season"),
            episode = o.optIntOrNull("episode"),
            year = o.optIntOrNull("year"),
            overview = o.optString("overview", ""),
            runTimeTicks = o.optLong("runTimeTicks", 0L),
            sizeBytes = o.optLong("sizeBytes", 0L),
            mediaSourceId = o.optStringOrNull("mediaSourceId"),
            filePath = o.getString("filePath"),
            posterPath = o.optStringOrNull("posterPath"),
            status = try {
                DownloadStatus.valueOf(o.optString("status", "QUEUED"))
            } catch (e: Exception) {
                DownloadStatus.QUEUED
            },
            bytesDone = o.optLong("bytesDone", 0L),
            positionTicks = o.optLong("positionTicks", 0L),
            played = o.optBoolean("played", false),
            addedAt = o.optLong("addedAt", System.currentTimeMillis()),
            error = o.optStringOrNull("error"),
        )
    }
}

/** Watch progress made on the tablet that still has to be sent to Jellyfin. */
data class PlaybackReport(
    val itemId: String,
    val positionTicks: Long,
    val played: Boolean,
    val at: Long,
) {
    fun toJson(): JSONObject {
        val o = JSONObject()
        o.put("itemId", itemId)
        o.put("positionTicks", positionTicks)
        o.put("played", played)
        o.put("at", at)
        return o
    }

    companion object {
        fun fromJson(o: JSONObject) = PlaybackReport(
            itemId = o.getString("itemId"),
            positionTicks = o.optLong("positionTicks", 0L),
            played = o.optBoolean("played", false),
            at = o.optLong("at", 0L),
        )
    }
}

/** Live state of a running sync, shown in the app and the notification. progress < 0 = unknown. */
data class SyncState(
    val running: Boolean = false,
    val message: String = "",
    val detail: String = "",
    val progress: Float = -1f,
)

data class LastSync(
    val time: Long,
    val summary: String,
    val ok: Boolean,
    val changed: Boolean = false,
)
