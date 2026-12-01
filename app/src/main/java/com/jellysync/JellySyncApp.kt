package com.jellysync

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import com.jellysync.data.Prefs
import com.jellysync.data.Store
import com.jellysync.sync.SyncScheduler

class JellySyncApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Prefs.init(this)
        Store.init(this)
        createChannels()
        if (Prefs.isSignedIn) SyncScheduler.scheduleNightly(this, replace = false)
    }

    private fun createChannels() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_PROGRESS, "Sync progress", NotificationManager.IMPORTANCE_LOW)
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_SUMMARY, "Sync results", NotificationManager.IMPORTANCE_DEFAULT)
        )
    }

    companion object {
        const val CHANNEL_PROGRESS = "sync_progress"
        const val CHANNEL_SUMMARY = "sync_summary"
    }
}
