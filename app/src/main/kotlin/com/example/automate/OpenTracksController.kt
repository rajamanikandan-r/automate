package com.example.automate

import android.app.PendingIntent
import android.content.Context
import android.content.Intent

/**
 * Sends start/stop recording commands to OpenTracks.
 *
 * Direct startActivity() from a background service is blocked on Android 10+
 * even with a foreground service running. Using PendingIntent.send() is the
 * documented workaround — the system executes it with elevated privileges.
 */
object OpenTracksController {

    private const val TAG = "OpenTracksController"
    private const val PACKAGE = "de.dennisguse.opentracks.playstore"
    private const val CLASS_START = "de.dennisguse.opentracks.publicapi.StartRecording"
    private const val CLASS_STOP  = "de.dennisguse.opentracks.publicapi.StopRecording"

    // Use different request codes so the PendingIntents are distinct
    private const val RC_START = 100
    private const val RC_STOP  = 101

    fun startRecording(context: Context) {
        send(context, CLASS_START, RC_START)
        FileLogger.log(context, TAG, "startRecording dispatched via PendingIntent")
    }

    fun stopRecording(context: Context) {
        send(context, CLASS_STOP, RC_STOP)
        FileLogger.log(context, TAG, "stopRecording dispatched via PendingIntent")
    }

    private fun send(context: Context, className: String, requestCode: Int) {
        val intent = Intent().apply {
            setClassName(PACKAGE, className)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)
            addFlags(Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
            addFlags(Intent.FLAG_ACTIVITY_NO_HISTORY)
        }
        try {
            val pendingIntent = PendingIntent.getActivity(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            pendingIntent.send()
            FileLogger.log(context, TAG, "PendingIntent.send() OK: $className")
        } catch (e: PendingIntent.CanceledException) {
            FileLogger.log(context, TAG, "PendingIntent cancelled for $className: ${e.message}")
        } catch (e: Exception) {
            FileLogger.log(context, TAG, "PendingIntent FAILED for $className: ${e.javaClass.simpleName}: ${e.message}")
        }
    }
}
