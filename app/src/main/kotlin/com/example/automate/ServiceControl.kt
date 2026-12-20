package com.example.automate

import android.content.Context
import android.util.Log

/**
 * The two user actions on the Trinity service (Pause, Restart) plus the automatic start.
 * The service covers WiFi and Bluetooth monitoring, media backup and the daily Garmin sync,
 * so pausing or restarting affects all four.
 */
object ServiceControl {

    private const val TAG = "ServiceControl"

    /**
     * Start the service if it should be running (not paused, not already running) and
     * apply the background jobs. Used on boot, after reinstall and when the app opens.
     */
    fun ensureStarted(context: Context) {
        if (Prefs.isPaused(context)) return
        if (!AutomationService.isRunning) startService(context)
        applyJobs(context, retryFailed = false)
    }

    /** Clear the paused flag, restart the service and (re)start backup and Garmin jobs. */
    fun restart(context: Context) {
        Prefs.setPaused(context, false)
        AutomationService.stop(context)
        startService(context)
        applyJobs(context, retryFailed = true)
        AutomationService.refreshNotification(context)
    }

    /** Stop the service and cancel backup and Garmin jobs. Stays paused across reboots until Restart. */
    fun pause(context: Context) {
        Prefs.setPaused(context, true)
        BackupScheduler.pause(context)
        GarminScheduler.cancel(context)
        AutomationService.stop(context)
    }

    /**
     * Backup (needs media permissions) and the daily Garmin sync (needs a key). Safe to repeat.
     * Files that failed 5 times are retried only when [retryFailed] is set (Restart, service start),
     * otherwise just make sure backup is switched on.
     */
    fun applyJobs(context: Context, retryFailed: Boolean = false) {
        if (Prefs.isPaused(context)) return
        if (ServiceHealth.hasMediaPermissions(context) &&
            (retryFailed || !BackupDb.get(context).autoBackup)
        ) {
            BackupScheduler.start(context)
        }
        GarminScheduler.ensureScheduled(context)
    }

    private fun startService(context: Context) {
        // The service declares location and connectedDevice types; Android throws without these.
        if (!ServiceHealth.canStartService(context)) {
            FileLogger.log(context, TAG, "Not starting service: location/Bluetooth permission missing")
            return
        }
        try {
            AutomationService.start(context)
        } catch (e: Exception) {
            // e.g. ForegroundServiceStartNotAllowedException when started from the background
            Log.w(TAG, "Could not start service", e)
            FileLogger.log(context, TAG, "Could not start service: ${e.javaClass.simpleName}: ${e.message}")
        }
    }
}
