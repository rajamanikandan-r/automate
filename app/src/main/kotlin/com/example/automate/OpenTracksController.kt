package com.example.automate

import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * Sends start/stop recording intents to OpenTracks.
 *
 * OpenTracks exposes a public intent API:
 *   Start: de.dennisguse.opentracks.startRecording
 *   Stop:  de.dennisguse.opentracks.stopRecording
 *
 * OpenTracks must be installed; if it isn't the intent is simply dropped.
 */
object OpenTracksController {

    private const val TAG = "OpenTracksController"
    private const val ACTION_START = "de.dennisguse.opentracks.startRecording"
    private const val ACTION_STOP  = "de.dennisguse.opentracks.stopRecording"
    private const val PACKAGE      = "de.dennisguse.opentracks"

    fun startRecording(context: Context) {
        sendIntent(context, ACTION_START)
        Log.i(TAG, "Sent startRecording to OpenTracks")
    }

    fun stopRecording(context: Context) {
        sendIntent(context, ACTION_STOP)
        Log.i(TAG, "Sent stopRecording to OpenTracks")
    }

    private fun sendIntent(context: Context, action: String) {
        val intent = Intent(action).apply {
            `package` = PACKAGE
        }
        try {
            context.sendBroadcast(intent)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to send intent $action", e)
        }
    }
}
