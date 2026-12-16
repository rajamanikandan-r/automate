package com.example.automate

import android.content.Context
import android.content.Intent

/**
 * Sends start/stop recording commands to OpenTracks.
 *
 * Modelled on GadgetBridge's OpenTracksController implementation:
 * https://codeberg.org/Freeyourgadget/Gadgetbridge/src/branch/master/app/src/main/java/nodomain/freeyourgadget/gadgetbridge/externalevents/opentracks/
 *
 * Key requirements (learned from GadgetBridge source):
 * - Package: de.dennisguse.opentracks.playstore  (Play Store variant)
 * - Class base: always de.dennisguse.opentracks   (regardless of package variant)
 * - Must pass STATS_TARGET_PACKAGE + STATS_TARGET_CLASS extras so OpenTracks
 *   can complete its internal binding and execute the action
 * - Only FLAG_ACTIVITY_NEW_TASK needed
 */
object OpenTracksController {

    private const val TAG = "OpenTracksController"

    // Play Store package — class paths always use the base package name
    private const val PACKAGE    = "de.dennisguse.opentracks.playstore"
    private const val CLASS_BASE = "de.dennisguse.opentracks"
    private const val CLASS_START = "$CLASS_BASE.publicapi.StartRecording"
    private const val CLASS_STOP  = "$CLASS_BASE.publicapi.StopRecording"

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
            // Required: tells OpenTracks where to send back the data URIs.
            // Without these extras OpenTracks may silently skip execution.
            putExtra("STATS_TARGET_PACKAGE", context.packageName)
            putExtra("STATS_TARGET_CLASS", className)
        }
        try {
            context.startActivity(intent)
            FileLogger.log(context, TAG, "startActivity OK: $className")
        } catch (e: Exception) {
            FileLogger.log(context, TAG, "startActivity FAILED: ${e.javaClass.simpleName}: ${e.message}")
        }
    }
}
