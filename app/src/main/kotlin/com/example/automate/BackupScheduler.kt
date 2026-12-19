package com.example.automate

import android.content.Context
import androidx.lifecycle.LiveData
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

/** Starts and stops the one-time full media backup. Runs on Wi-Fi (unmetered) only. */
object BackupScheduler {

    private const val WORK_NAME = "trinity_media_backup"

    /** User tapped Start: back up everything now and keep backing up new media. */
    fun start(context: Context) {
        val db = BackupDb.get(context)
        db.resetFailed()
        db.autoBackup = true
        enqueue(context)
    }

    /** New photo/video detected (or service started). Does nothing unless backup was started and not paused. */
    fun onNewMedia(context: Context) {
        if (BackupDb.get(context).autoBackup) enqueue(context)
    }

    private fun enqueue(context: Context) {
        val request = OneTimeWorkRequestBuilder<BackupWorker>()
            .setConstraints(
                Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).build()
            )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(context)
            .enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.KEEP, request)
    }

    fun pause(context: Context) {
        BackupDb.get(context).autoBackup = false
        WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
    }

    fun workInfos(context: Context): LiveData<List<WorkInfo>> =
        WorkManager.getInstance(context).getWorkInfosForUniqueWorkLiveData(WORK_NAME)

    /** Human-readable state of the backup job. */
    fun describe(info: WorkInfo?): String = when (info?.state) {
        WorkInfo.State.RUNNING -> "RUNNING"
        WorkInfo.State.ENQUEUED -> "WAITING (Wi-Fi needed or retrying)"
        WorkInfo.State.SUCCEEDED -> "FINISHED"
        WorkInfo.State.CANCELLED -> "PAUSED"
        WorkInfo.State.FAILED -> "FAILED"
        WorkInfo.State.BLOCKED -> "WAITING"
        null -> "NOT STARTED"
    }
}
