package com.example.automate

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.time.Duration
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.concurrent.TimeUnit

/** Schedules the daily Garmin sync (about 08:00 local time, any network) and manual runs. */
object GarminScheduler {

    private const val DAILY_NAME = "trinity_garmin_daily"
    private const val NOW_NAME = "trinity_garmin_now"
    private val RUN_AT = LocalTime.of(8, 0)

    private val constraints = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.CONNECTED)
        .build()

    /**
     * Ensures the daily job exists. Safe to call often (KEEP leaves an existing
     * schedule alone). Does nothing until an API key is saved.
     */
    fun ensureScheduled(context: Context) {
        if (Prefs.getGarminApiKey(context).isBlank()) return
        val now = LocalDateTime.now()
        var next = now.toLocalDate().atTime(RUN_AT)
        if (!next.isAfter(now)) next = next.plusDays(1)
        val delay = Duration.between(now, next)

        val request = PeriodicWorkRequestBuilder<GarminSyncWorker>(24, TimeUnit.HOURS)
            .setInitialDelay(delay)
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(context)
            .enqueueUniquePeriodicWork(DAILY_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    /** Run one sync right away. */
    fun syncNow(context: Context) {
        val request = OneTimeWorkRequestBuilder<GarminSyncWorker>()
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(context)
            .enqueueUniqueWork(NOW_NAME, ExistingWorkPolicy.REPLACE, request)
    }

    /** Stop the daily job (API key removed). */
    fun cancel(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(DAILY_NAME)
    }
}
