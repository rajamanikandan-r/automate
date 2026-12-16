package com.example.automate

import android.content.Context
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Appends timestamped diagnostic lines to debug.log in the app's files directory.
 * Pull with: adb pull /data/data/com.example.automate/files/debug.log
 */
object FileLogger {

    private const val TAG = "FileLogger"
    private const val LOG_FILE = "debug.log"
    private val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)

    fun log(context: Context, tag: String, message: String) {
        val line = "${fmt.format(Date())} [$tag] $message\n"
        Log.i(tag, message) // also keep logcat output
        try {
            File(context.filesDir, LOG_FILE).appendText(line)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to write to debug.log", e)
        }
    }

    fun logFilePath(context: Context): String =
        File(context.filesDir, LOG_FILE).absolutePath
}
