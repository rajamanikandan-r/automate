package com.example.automate

import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * Sends start/stop recording commands to OpenTracks via explicit Activity intents.
 *
 * OpenTracks exposes a public Activity API (not a broadcast):
 *   Start: de.dennisguse.opentracks.publicapi.StartRecording
 *   Stop:  de.dennisguse.opentracks.publicapi.StopRecording
 *
 * The Play Store package is de.dennisguse.opentracks.playstore.
 * Both activities are exported=true in OpenTracks' manifest.
 *
 * We use FLAG_ACTIVITY_NEW_TASK because the intent is fired from a Service context.
 */
object OpenTracksController {

    private const val TAG = "OpenTracksController"
    private const val PACKAGE = "de.dennisguse.opentracks.playstore"
    private const val CLASS_START = "de.dennisguse.opentracks.publicapi.StartRecording"
    private const val CLASS_STOP  = "de.dennisguse.opentracks.publicapi.StopRecording"

    fun startRecording(context: Context) {
        sendActivityIntent(context, CLASS_START)
        Log.i(TAG, "Sent StartRecording intent to OpenTracks")
    }

    fun stopRecording(context: Context) {
        sendActivityIntent(context, CLASS_STOP)
        Log.i(TAG, "Sent StopRecording intent to OpenTracks")
    }

    private fun sendActivityIntent(context: Context, className: String) {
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
            // ActivityNotFoundException if OpenTracks is not installed or package name is wrong
            FileLogger.log(context, TAG, "startActivity FAILED for $className: ${e.javaClass.simpleName}: ${e.message}")
        }
    }
}
