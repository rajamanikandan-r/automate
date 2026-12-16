package com.example.automate

import android.content.Context
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Tracks a single work session (WiFi connect → disconnect).
 * On stop, appends a CSV line to work_log.csv in the app's files directory.
 *
 * Log format: start_datetime,end_datetime,duration_minutes
 */
object WorkTimer {

    private const val TAG = "WorkTimer"
    private const val LOG_FILE = "work_log.csv"
    private val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)

    @Volatile private var sessionStart: Long = 0L
    @Volatile var isRunning: Boolean = false
        private set

    fun start() {
        if (isRunning) return
        sessionStart = System.currentTimeMillis()
        isRunning = true
        Log.i(TAG, "Work session started at ${fmt.format(Date(sessionStart))}")
    }

    /**
     * Stops the current session, writes it to the local CSV log, and
     * asynchronously records it in the activity-tracker Firestore project.
     * Returns the elapsed minutes, or 0 if no session was active.
     */
    fun stop(context: Context): Long {
        if (!isRunning) return 0L
        val end = System.currentTimeMillis()
        val start = sessionStart          // capture before clearing state
        val elapsedMs = end - start
        val elapsedMinutes = elapsedMs / 60_000L
        isRunning = false

        val startStr = fmt.format(Date(start))
        val endStr = fmt.format(Date(end))
        Log.i(TAG, "Work session ended. Duration: $elapsedMinutes min")

        // 1. Local CSV log
        appendLog(context, startStr, endStr, elapsedMinutes)

        // 2. Remote Firestore write (fire-and-forget, non-blocking)
        ActivityTrackerClient.logWorkSession(startMs = start, endMs = end)

        return elapsedMinutes
    }

    fun elapsedMinutes(): Long {
        if (!isRunning) return 0L
        return (System.currentTimeMillis() - sessionStart) / 60_000L
    }

    private fun appendLog(context: Context, start: String, end: String, minutes: Long) {
        try {
            val file = File(context.filesDir, LOG_FILE)
            if (!file.exists()) {
                file.writeText("start,end,duration_minutes\n")
            }
            file.appendText("$start,$end,$minutes\n")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to write work log", e)
        }
    }

    /** Returns the path to the log file for display in the UI. */
    fun logFilePath(context: Context): String =
        File(context.filesDir, LOG_FILE).absolutePath
}
