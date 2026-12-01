package com.jellysync.sync

import android.Manifest
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.jellysync.JellySyncApp
import com.jellysync.R
import com.jellysync.data.LastSync
import com.jellysync.data.SyncState
import com.jellysync.ui.MainActivity

object Notifications {
    const val PROGRESS_ID = 1001
    private const val SUMMARY_ID = 1002

    private fun openApp(context: Context): PendingIntent {
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return PendingIntent.getActivity(
            context, 0, intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    fun progress(context: Context, state: SyncState): Notification {
        val builder = NotificationCompat.Builder(context, JellySyncApp.CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_stat_sync)
            .setContentTitle(state.message.ifBlank { "Syncing with Jellyfin" })
            .setContentText(state.detail)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(openApp(context))
        if (state.progress >= 0f) {
            builder.setProgress(100, (state.progress * 100).toInt(), false)
        } else {
            builder.setProgress(0, 0, true)
        }
        return builder.build()
    }

    /** Morning summary: only when something changed or went wrong. */
    fun showSummary(context: Context, result: LastSync) {
        if (result.ok && !result.changed) return
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val notification = NotificationCompat.Builder(context, JellySyncApp.CHANNEL_SUMMARY)
            .setSmallIcon(R.drawable.ic_stat_sync)
            .setContentTitle(if (result.ok) "JellySync" else "JellySync: sync problem")
            .setContentText(result.summary)
            .setStyle(NotificationCompat.BigTextStyle().bigText(result.summary))
            .setAutoCancel(true)
            .setContentIntent(openApp(context))
            .build()
        try {
            NotificationManagerCompat.from(context).notify(SUMMARY_ID, notification)
        } catch (e: SecurityException) {
            // notifications not allowed
        }
    }
}
