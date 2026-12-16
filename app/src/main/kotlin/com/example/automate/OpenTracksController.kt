package com.example.automate

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.core.app.ActivityOptionsCompat
import android.util.Log

/**
 * Sends start/stop recording commands to OpenTracks.
 *
 * OpenTracks exposes exported Activities:
 *   Start: de.dennisguse.opentracks.publicapi.StartRecording
 *   Stop:  de.dennisguse.opentracks.publicapi.StopRecording
 *
 * On Android 10+ background apps cannot start activities freely.
 * We use PendingIntent.send() with setBackgroundActivityStartAllowed(true)
 * (API 33+) which is the documented way to bypass the restriction from a
 * foreground service context.
 */
object OpenTracksController {

    private const val TAG = "OpenTracksController"
    private const val PACKAGE = "de.dennisguse.opentracks.playstore"
    private const val CLASS_START = "de.dennisguse.opentracks.publicapi.StartRecording"
    private const val CLASS_STOP  = "de.dennisguse.opentracks.publicapi.StopRecording"

    fun startRecording(context: Context) {
        sendViaActivityOptions(context, CLASS_START)
        FileLogger.log(context, TAG, "startRecording intent dispatched")
    }

    fun stopRecording(context: Context) {
        sendViaActivityOptions(context, CLASS_STOP)
        FileLogger.log(context, TAG, "stopRecording intent dispatched")
    }

    /**
     * Uses ActivityOptions.setBackgroundActivityStartAllowed(true) (API 33+)
     * to allow a background service to start an activity in another app.
     * Falls back to a plain startActivity on older APIs.
     */
    private fun sendViaActivityOptions(context: Context, className: String) {
        val intent = Intent().apply {
            setClassName(PACKAGE, className)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)
            addFlags(Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
            addFlags(Intent.FLAG_ACTIVITY_NO_HISTORY)
        }

        try {
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                val options = ActivityOptionsCompat
                    .makeBasic()
                    .toBundle()
                    ?.let { bundle ->
                        // Reflect to call setBackgroundActivityStartAllowed on the
                        // underlying ActivityOptions (not exposed in Compat yet)
                        try {
                            val aoClass = android.app.ActivityOptions::class.java
                            val realOptions = android.app.ActivityOptions.fromBundle(bundle)
                                ?: android.app.ActivityOptions.makeBasic()
                            val method = aoClass.getMethod("setBackgroundActivityStartAllowed", Boolean::class.javaPrimitiveType)
                            method.invoke(realOptions, true)
                            realOptions.toBundle()
                        } catch (e: Exception) {
                            FileLogger.log(context, TAG, "setBackgroundActivityStartAllowed reflection failed: ${e.message}")
                            null
                        }
                    }
                context.startActivity(intent, options)
            } else {
                context.startActivity(intent)
            }
            FileLogger.log(context, TAG, "startActivity dispatched: $className")
        } catch (e: Exception) {
            FileLogger.log(context, TAG, "startActivity FAILED for $className: ${e.javaClass.simpleName}: ${e.message}")
        }
    }
}
