package com.example.automate

import android.content.Context
import android.content.Intent

/**
 * Sends start/stop recording commands to OpenTracks via explicit Activity intents.
 *
 * OpenTracks exposes exported Activities (Public API):
 *   Start: de.dennisguse.opentracks.publicapi.StartRecording
 *   Stop:  de.dennisguse.opentracks.publicapi.StopRecording
 *
 * Our foreground service context is sufficient to start activities in other
 * apps on Android 10+ — no additional flags needed beyond FLAG_ACTIVITY_NEW_TASK.
 */
object OpenTracksController {

    private const val TAG = "OpenTracksController"
    private const val PACKAGE = "de.dennisguse.opentracks.playstore"
    private const val CLASS_START = "de.dennisguse.opentracks.publicapi.StartRecording"
    private const val CLASS_STOP  = "de.dennisguse.opentracks.publicapi.StopRecording"

    fun startRecording(context: Context) {
        send(context, CLASS_START)
        FileLogger.log(context, TAG, "startRecording dispatched")
    }

    fun stopRecording(context: Context) {
        send(context, CLASS_STOP)
        FileLogger.log(context, TAG, "stopRecording dispatched")
    }

    private fun send(context: Context, className: String) {
        val intent = Intent().apply {
            setClassName(PACKAGE, className)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)
            addFlags(Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
            addFlags(Intent.FLAG_ACTIVITY_NO_HISTORY)
        }
        try {
            context.startActivity(intent)
            FileLogger.log(context, TAG, "startActivity OK: $className")
        } catch (e: Exception) {
            FileLogger.log(context, TAG, "startActivity FAILED: ${e.javaClass.simpleName}: ${e.message}")
        }
    }
}
