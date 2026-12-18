package com.example.automate

import android.util.Log
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Writes completed work sessions to the activity-tracker Firestore project.
 *
 * Collection: activities
 * Document structure (matches the web app's existing schema):
 * {
 *   actionId:  "work",
 *   date:      "2026-12-15",       // YYYY-MM-DD local date of session start
 *   startTime: "09:01",            // HH:mm local time
 *   endTime:   "17:30",            // HH:mm local time
 *   duration:  8.5,                // hours (decimal), e.g. 8h30m -> 8.5
 *   source:    "automate-android", // so you can tell these apart in the web UI
 *   timestamp: 1734300000000       // epoch ms of session start (used for ordering)
 * }
 */
object ActivityTrackerClient {

    private const val TAG = "ActivityTrackerClient"
    private const val COLLECTION = "activities"

    private val dateFmt  = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    private val timeFmt  = SimpleDateFormat("HH:mm", Locale.US)

    /**
     * Log a completed work session. Fire-and-forget — failures are logged but
     * do not throw, so a Firestore outage never crashes the service.
     *
     * @param startMs  Session start time in epoch milliseconds.
     * @param endMs    Session end time in epoch milliseconds.
     */
    fun logWorkSession(startMs: Long, endMs: Long) {
        val startDate  = Date(startMs)
        val durationMinutes = ((endMs - startMs) / 60_000L).toInt()
        // Hours as a decimal, rounded to 2 places (8h30m -> 8.5)
        val durationHours = Math.round(durationMinutes / 60.0 * 100) / 100.0

        val record = hashMapOf(
            "actionId"  to "work",
            "date"      to dateFmt.format(startDate),
            "startTime" to timeFmt.format(startDate),
            "endTime"   to timeFmt.format(Date(endMs)),
            "duration"  to durationHours,
            "source"    to "automate-android",
            "timestamp" to startMs,
        )

        FirebaseFirestore.getInstance()
            .collection(COLLECTION)
            .add(record)
            .addOnSuccessListener { docRef ->
                Log.i(TAG, "Work session logged to Firestore: ${docRef.id} ($durationHours h)")
            }
            .addOnFailureListener { e ->
                Log.e(TAG, "Failed to log work session to Firestore", e)
            }
    }
}
