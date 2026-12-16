package com.example.automate

import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * Sends start/stop recording commands to OpenTracks.
 *
 * OpenTracks exposes exported Activities:
 *   Start: de.dennisguse.opentracks.publicapi.StartRecording
 *   Stop:  de.dennisguse.opentracks.publicapi.StopRecording
 *
 * On Android 10+ background apps cannot freely start activities in other apps.
 * On API 33+ we use setBackgroundActivityStartAllowed(true) via reflection
 * (not yet in AndroidX Compat) to grant our foreground service the privilege.
 */
object OpenTracksController {

    private const val TAG = "OpenTracksController"
    private const val PACKAGE = "de.dennisguse.opentracks.playstore"
    private const val CLASS_START = "de.dennisguse.opentracks.publicapi.StartRecording"
    private const val CLASS_STOP  = "de.dennisguse.opentracks.publicapi.StopRecording"

    fun startRecording(context: Context) {
        send(context, CLASS_START)
        FileLogger.log(context, TAG, "startRecording intent dispatched")
    }

    fun stopRecording(context: Context) {
        send(context, CLASS_STOP)
        FileLogger.log(context, TAG, "stopRecording intent dispatched")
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
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                // setBackgroundActivityStartAllowed is not in AndroidX Compat yet —
                // call it via reflection on ActivityOptions.makeBasic().
                val options = ActivityOptions.makeBasic()
                try {
                    val method = ActivityOptions::class.java
                        .getMethod("setBackgroundActivityStartAllowed", Boolean::class.javaPrimitiveType)
                    method.invoke(options, true)
                    FileLogger.log(context, TAG, "setBackgroundActivityStartAllowed=true applied")
                } catch (e: Exception) {
                    FileLogger.log(context, TAG, "setBackgroundActivityStartAllowed reflection failed: ${e.message}")
                }
                context.startActivity(intent, options.toBundle())
            } else {
                context.startActivity(intent)
            }
            FileLogger.log(context, TAG, "startActivity dispatched: $className")
        } catch (e: Exception) {
            FileLogger.log(context, TAG, "startActivity FAILED for $className: ${e.javaClass.simpleName}: ${e.message}")
        }
    }
}
