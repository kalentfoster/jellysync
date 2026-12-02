package com.jellysync.data

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Per-show setting. count == null means "use the default", 0 means "skip this show". */
data class ShowRule(
    val seriesId: String,
    val name: String,
    val pinned: Boolean,
    val count: Int?,
)

object Prefs {
    private lateinit var sp: SharedPreferences

    fun init(context: Context) {
        sp = context.getSharedPreferences("jellysync", Context.MODE_PRIVATE)
        if (sp.getString("device_id", null) == null) {
            sp.edit().putString("device_id", UUID.randomUUID().toString()).apply()
        }
    }

    val deviceId: String get() = sp.getString("device_id", null) ?: "jellysync-device"

    // Account
    var serverUrl: String
        get() = sp.getString("server_url", "") ?: ""
        set(v) = sp.edit().putString("server_url", v).apply()
    var token: String?
        get() = sp.getString("token", null)
        set(v) = sp.edit().putString("token", v).apply()
    var userId: String?
        get() = sp.getString("user_id", null)
        set(v) = sp.edit().putString("user_id", v).apply()
    var userName: String
        get() = sp.getString("user_name", "") ?: ""
        set(v) = sp.edit().putString("user_name", v).apply()
    var serverName: String
        get() = sp.getString("server_name", "") ?: ""
        set(v) = sp.edit().putString("server_name", v).apply()

    val isSignedIn: Boolean
        get() = !token.isNullOrEmpty() && !userId.isNullOrEmpty() && serverUrl.isNotEmpty()

    fun signOut() {
        sp.edit().remove("token").remove("user_id").apply()
    }

    // What to download
    var movieCount: Int
        get() = sp.getInt("movie_count", 20)
        set(v) = sp.edit().putInt("movie_count", v).apply()
    var defaultEpisodes: Int
        get() = sp.getInt("default_episodes", 3)
        set(v) = sp.edit().putInt("default_episodes", v).apply()
    var useNextUp: Boolean
        get() = sp.getBoolean("use_next_up", true)
        set(v) = sp.edit().putBoolean("use_next_up", v).apply()
    /** Shows not watched within this many days drop out of Next Up. 0 = no limit. */
    var nextUpDays: Int
        get() = sp.getInt("next_up_days", 60)
        set(v) = sp.edit().putInt("next_up_days", v).apply()

    // Sync
    var syncHour: Int
        get() = sp.getInt("sync_hour", 2)
        set(v) = sp.edit().putInt("sync_hour", v).apply()
    var wifiOnly: Boolean
        get() = sp.getBoolean("wifi_only", true)
        set(v) = sp.edit().putBoolean("wifi_only", v).apply()
    var chargingOnly: Boolean
        get() = sp.getBoolean("charging_only", true)
        set(v) = sp.edit().putBoolean("charging_only", v).apply()

    // Storage
    /** 0 = no cap */
    var capGb: Int
        get() = sp.getInt("cap_gb", 0)
        set(v) = sp.edit().putInt("cap_gb", v).apply()
    /** Root folder for new downloads; null = the tablet's main storage. */
    var storageRoot: String?
        get() = sp.getString("storage_root", null)
        set(v) = sp.edit().putString("storage_root", v).apply()
    /** A folder the user picked (e.g. on a USB drive). Takes priority over storageRoot. */
    var customFolder: String?
        get() = sp.getString("custom_folder", null)
        set(v) = sp.edit().putString("custom_folder", v).apply()

    // Last sync
    var lastSyncTime: Long
        get() = sp.getLong("last_sync_time", 0L)
        set(v) = sp.edit().putLong("last_sync_time", v).apply()
    var lastSyncSummary: String
        get() = sp.getString("last_sync_summary", "") ?: ""
        set(v) = sp.edit().putString("last_sync_summary", v).apply()
    var lastSyncOk: Boolean
        get() = sp.getBoolean("last_sync_ok", true)
        set(v) = sp.edit().putBoolean("last_sync_ok", v).apply()

    // Per-show rules
    var shows: Map<String, ShowRule>
        get() {
            val raw = sp.getString("shows", null) ?: return emptyMap()
            return try {
                val arr = JSONArray(raw)
                val map = LinkedHashMap<String, ShowRule>()
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val rule = ShowRule(
                        seriesId = o.getString("seriesId"),
                        name = o.optString("name", ""),
                        pinned = o.optBoolean("pinned", false),
                        count = if (o.has("count") && !o.isNull("count")) o.getInt("count") else null,
                    )
                    map[rule.seriesId] = rule
                }
                map
            } catch (e: Exception) {
                emptyMap()
            }
        }
        set(v) {
            val arr = JSONArray()
            v.values.forEach { r ->
                val o = JSONObject()
                o.put("seriesId", r.seriesId)
                o.put("name", r.name)
                o.put("pinned", r.pinned)
                o.put("count", r.count ?: JSONObject.NULL)
                arr.put(o)
            }
            sp.edit().putString("shows", arr.toString()).apply()
        }

    fun setShowRule(rule: ShowRule) {
        val m = shows.toMutableMap()
        if (!rule.pinned && rule.count == null) m.remove(rule.seriesId) else m[rule.seriesId] = rule
        shows = m
    }
}
