package com.jellysync.sync

import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.jellysync.data.Prefs
import com.jellysync.data.SyncState
import java.time.Duration
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

/** Runs a sync as a long-running background job with a progress notification. */
class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun getForegroundInfo(): ForegroundInfo =
        foregroundInfo(SyncState(true, "Syncing with Jellyfin…"))

    override suspend fun doWork(): Result {
        if (!Prefs.isSignedIn) return Result.success()
        try {
            setForeground(foregroundInfo(SyncState(true, "Starting sync…")))
        } catch (e: Exception) {
            // Android may refuse a foreground job from the background; carry on as a normal job.
        }
        var lastUpdate = 0L
        val result = SyncEngine.run(shouldStop = { isStopped }) { state ->
            val now = System.currentTimeMillis()
            if (now - lastUpdate > 2000L) {
                lastUpdate = now
                try {
                    setForegroundAsync(foregroundInfo(state))
                } catch (e: Exception) {
                    // ignore
                }
            }
        }
        if (!isStopped) Notifications.showSummary(applicationContext, result)
        return Result.success()
    }

    private fun foregroundInfo(state: SyncState): ForegroundInfo {
        val notification = Notifications.progress(applicationContext, state)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(Notifications.PROGRESS_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(Notifications.PROGRESS_ID, notification)
        }
    }
}

object SyncScheduler {
    private const val NIGHTLY = "jellysync-nightly"
    private const val NOW = "jellysync-now"

    /** Nightly sync around Prefs.syncHour, only when the Wi-Fi/charging conditions are met. */
    fun scheduleNightly(context: Context, replace: Boolean) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(if (Prefs.wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
            .setRequiresCharging(Prefs.chargingOnly)
            .build()

        val now = ZonedDateTime.now()
        var next = now.withHour(Prefs.syncHour).withMinute(0).withSecond(0).withNano(0)
        if (!next.isAfter(now)) next = next.plusDays(1)
        val delayMinutes = Duration.between(now, next).toMinutes()

        val request = PeriodicWorkRequestBuilder<SyncWorker>(24, TimeUnit.HOURS)
            .setInitialDelay(delayMinutes, TimeUnit.MINUTES)
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.MINUTES)
            .build()

        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            NIGHTLY,
            if (replace) ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE else ExistingPeriodicWorkPolicy.KEEP,
            request,
        )
    }

    fun syncNow(context: Context) {
        val request = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(NOW, ExistingWorkPolicy.KEEP, request)
    }

    fun cancelAll(context: Context) {
        val wm = WorkManager.getInstance(context)
        wm.cancelUniqueWork(NIGHTLY)
        wm.cancelUniqueWork(NOW)
    }
}
