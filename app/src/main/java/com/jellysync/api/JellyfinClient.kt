package com.jellysync.api

import android.os.Build
import com.jellysync.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

class JellyfinException(message: String, val code: Int = -1) : Exception(message)

data class AuthResult(val token: String, val userId: String, val userName: String)

/** Talks to the Jellyfin REST API. Works with both the newer (10.9+) and older endpoint layouts. */
class JellyfinClient(baseUrl: String, private val deviceId: String, var token: String? = null) {

    val baseUrl: String = normalize(baseUrl)

    companion object {
        private val JSON_TYPE = "application/json; charset=utf-8".toMediaType()

        val http: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()

        /** Big files from a NAS can take a while to start streaming. */
        val downloadHttp: OkHttpClient = http.newBuilder()
            .readTimeout(5, TimeUnit.MINUTES)
            .build()

        fun normalize(url: String): String {
            var u = url.trim().trimEnd('/')
            if (!u.startsWith("http://", ignoreCase = true) && !u.startsWith("https://", ignoreCase = true)) {
                u = "http://$u"
            }
            return u
        }
    }

    private val fields = "MediaSources,Path,Overview,DateCreated"

    fun authHeader(): String {
        val device = Build.MODEL.replace("\"", "").ifBlank { "Android" }
        val sb = StringBuilder()
        sb.append("MediaBrowser Client=\"JellySync\", Device=\"").append(device)
            .append("\", DeviceId=\"").append(deviceId)
            .append("\", Version=\"").append(BuildConfig.VERSION_NAME).append("\"")
        val t = token
        if (!t.isNullOrEmpty()) sb.append(", Token=\"").append(t).append("\"")
        return sb.toString()
    }

    fun newRequest(url: String): Request.Builder {
        val auth = authHeader()
        return Request.Builder()
            .url(url)
            .header("Authorization", auth)
            .header("X-Emby-Authorization", auth)
    }

    fun url(path: String, params: Map<String, String?> = emptyMap()): String {
        val b = (baseUrl + path).toHttpUrl().newBuilder()
        for ((k, v) in params) {
            if (v != null) b.addQueryParameter(k, v)
        }
        return b.build().toString()
    }

    private suspend fun exec(
        method: String,
        path: String,
        params: Map<String, String?> = emptyMap(),
        body: String? = null,
    ): String = withContext(Dispatchers.IO) {
        val rb = newRequest(url(path, params)).header("Accept", "application/json")
        when (method) {
            "POST" -> rb.post((body ?: "").toRequestBody(JSON_TYPE))
            "DELETE" -> rb.delete()
            else -> rb.get()
        }
        http.newCall(rb.build()).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw JellyfinException("Jellyfin returned ${resp.code} for $path", resp.code)
            }
            text
        }
    }

    private suspend fun getJson(path: String, params: Map<String, String?> = emptyMap()): JSONObject =
        JSONObject(exec("GET", path, params))

    private fun parseItems(o: JSONObject): List<RemoteItem> {
        val arr = o.optJSONArray("Items") ?: return emptyList()
        val out = ArrayList<RemoteItem>(arr.length())
        for (i in 0 until arr.length()) out.add(RemoteItem.from(arr.getJSONObject(i)))
        return out
    }

    private fun parseAuth(text: String): AuthResult {
        val o = JSONObject(text)
        val user = o.getJSONObject("User")
        return AuthResult(o.getString("AccessToken"), user.getString("Id"), user.optString("Name", ""))
    }

    // ---- server + sign-in ----

    suspend fun publicInfo(): JSONObject = getJson("/System/Info/Public")

    suspend fun authenticateByName(user: String, password: String): AuthResult {
        val body = JSONObject().put("Username", user).put("Pw", password).toString()
        return parseAuth(exec("POST", "/Users/AuthenticateByName", body = body))
    }

    suspend fun quickConnectEnabled(): Boolean = try {
        exec("GET", "/QuickConnect/Enabled").trim().equals("true", ignoreCase = true)
    } catch (e: Exception) {
        false
    }

    /** Returns (secret, code). The code is what the user types into Jellyfin. */
    suspend fun quickConnectInitiate(): Pair<String, String> {
        val text = try {
            exec("POST", "/QuickConnect/Initiate")
        } catch (e: JellyfinException) {
            if (e.code == 404 || e.code == 405) exec("GET", "/QuickConnect/Initiate") else throw e
        }
        val o = JSONObject(text)
        return Pair(o.getString("Secret"), o.getString("Code"))
    }

    suspend fun quickConnectAuthorized(secret: String): Boolean =
        JSONObject(exec("GET", "/QuickConnect/Connect", mapOf("secret" to secret)))
            .optBoolean("Authenticated", false)

    suspend fun authenticateWithQuickConnect(secret: String): AuthResult {
        val body = JSONObject().put("Secret", secret).toString()
        return parseAuth(exec("POST", "/Users/AuthenticateWithQuickConnect", body = body))
    }

    // ---- library ----

    private suspend fun queryItems(userId: String, params: Map<String, String?>): List<RemoteItem> {
        return try {
            parseItems(getJson("/Items", params + ("userId" to userId)))
        } catch (e: JellyfinException) {
            if (e.code == 404) parseItems(getJson("/Users/$userId/Items", params)) else throw e
        }
    }

    /** Newest unwatched movies, by date added to the server. */
    suspend fun latestMovies(userId: String, limit: Int): List<RemoteItem> = queryItems(
        userId,
        mapOf(
            "IncludeItemTypes" to "Movie",
            "Recursive" to "true",
            "SortBy" to "DateCreated",
            "SortOrder" to "Descending",
            "Filters" to "IsUnplayed",
            "IsMissing" to "false",
            "Limit" to limit.toString(),
            "Fields" to fields,
            "EnableUserData" to "true",
        ),
    ).filter { !it.isVirtual }

    suspend fun allSeries(userId: String): List<RemoteItem> = queryItems(
        userId,
        mapOf(
            "IncludeItemTypes" to "Series",
            "Recursive" to "true",
            "SortBy" to "SortName",
            "SortOrder" to "Ascending",
        ),
    )

    /** One "next" episode per show the user is part-way through. */
    suspend fun nextUp(userId: String, cutoffDays: Int): List<RemoteItem> {
        val cutoff = if (cutoffDays > 0) {
            ZonedDateTime.now().minusDays(cutoffDays.toLong()).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)
        } else {
            null
        }
        return parseItems(
            getJson(
                "/Shows/NextUp",
                mapOf(
                    "userId" to userId,
                    "Limit" to "100",
                    "Fields" to fields,
                    "NextUpDateCutoff" to cutoff,
                    "EnableResumable" to "true",
                    "EnableRewatching" to "false",
                    "EnableUserData" to "true",
                ),
            ),
        )
    }

    /** All real (non-missing) episodes of a show, in watching order, specials excluded. */
    suspend fun episodes(userId: String, seriesId: String): List<RemoteItem> =
        parseItems(
            getJson(
                "/Shows/$seriesId/Episodes",
                mapOf("userId" to userId, "Fields" to fields, "EnableUserData" to "true"),
            ),
        )
            .filter { !it.isVirtual && it.season != 0 }
            .sortedWith(compareBy<RemoteItem>({ it.season ?: Int.MAX_VALUE }, { it.episode ?: Int.MAX_VALUE }))

    // ---- watch state ----

    suspend fun markPlayed(userId: String, itemId: String) {
        try {
            exec("POST", "/UserPlayedItems/$itemId", mapOf("userId" to userId))
        } catch (e: JellyfinException) {
            if (e.code == 404 || e.code == 405) exec("POST", "/Users/$userId/PlayedItems/$itemId") else throw e
        }
    }

    suspend fun savePosition(userId: String, itemId: String, ticks: Long) {
        val body = JSONObject().put("PlaybackPositionTicks", ticks).toString()
        try {
            exec("POST", "/UserItems/$itemId/UserData", mapOf("userId" to userId), body)
        } catch (e: JellyfinException) {
            if (e.code != 404 && e.code != 405) throw e
            // Older servers: report a stopped playback session at that position instead.
            val stopped = JSONObject()
                .put("ItemId", itemId)
                .put("MediaSourceId", itemId)
                .put("PositionTicks", ticks)
                .toString()
            exec("POST", "/Sessions/Playing/Stopped", body = stopped)
        }
    }

    // ---- files ----

    /** The original file, byte for byte (supports resuming with a Range header). */
    fun streamUrl(itemId: String, mediaSourceId: String?): String =
        url("/Videos/$itemId/stream", mapOf("static" to "true", "mediaSourceId" to (mediaSourceId ?: itemId)))

    fun imageUrl(itemId: String, maxWidth: Int = 400): String =
        url(
            "/Items/$itemId/Images/Primary",
            mapOf("maxWidth" to maxWidth.toString(), "quality" to "90", "api_key" to token),
        )
}
