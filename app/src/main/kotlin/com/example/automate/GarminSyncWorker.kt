package com.example.automate

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.time.LocalDate
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Daily Garmin -> activity-tracker sync. Kotlin port of
 * activity-tracker/scripts/garmin_sync.py (same doc IDs, fields and notes format,
 * so re-runs overwrite the same documents).
 *
 * Steps (total only), sleep (total duration only) and activities are all logged under yesterday.
 * Steps and activities are queried for yesterday; sleep is queried with today (the night that just
 * ended = last night) and stored as yesterday.
 */
class GarminSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    private val db = FirebaseFirestore.getInstance()

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val apiKey = Prefs.getGarminApiKey(applicationContext)
        if (apiKey.isBlank()) return@withContext Result.success()

        try {
            val today = LocalDate.now()
            val date = today.minusDays(1).toString() // everything is logged for yesterday

            val client = GarminClient(apiKey)
            client.authenticate()

            ensureAction("garmin-steps", "Steps (Garmin)", "good", "Fitness", listOf("notes"))
            ensureAction("garmin-sleep", "Sleep (Garmin)", "good", "Recovery", listOf("duration", "notes"))

            val parts = mutableListOf<String>()
            parts += if (syncSteps(client, date)) "steps ok" else "steps none"
            parts += if (syncSleep(client, queryDate = today.toString(), date = date)) "sleep ok" else "sleep none"
            parts += "activities ${syncActivities(client, date)}"

            report("synced ${parts.joinToString(", ")}")
            Result.success()
        } catch (e: GarminAuthException) {
            report("ERROR: ${e.message}")
            Result.failure()
        } catch (e: IOException) {
            report("network/server error, will retry: ${e.message}")
            Result.retry()
        } catch (e: Exception) {
            report("ERROR: ${e.javaClass.simpleName}: ${e.message}")
            Result.failure()
        }
    }

    private fun report(message: String) {
        Prefs.setGarminLastSync(applicationContext, "${System.currentTimeMillis()}|$message")
        FileLogger.log(applicationContext, TAG, message)
    }

    // ── Steps ────────────────────────────────────────────────────────────────

    private fun syncSteps(client: GarminClient, date: String): Boolean {
        val s = client.get("/usersummary-service/usersummary/daily", mapOf("calendarDate" to date)) as? JSONObject
        if (s == null || s.length() == 0) return false

        val steps = s.optLong("totalSteps", 0)
        val notes = String.format(Locale.US, "Steps: %,d", steps)

        upsert("garmin-steps-$date", mapOf(
            "actionId" to "garmin-steps",
            "date" to date,
            "timestamp" to System.currentTimeMillis(),
            "notes" to notes,
            "source" to "garmin",
        ))
        return true
    }

    // ── Sleep ────────────────────────────────────────────────────────────────

    /** Garmin keys sleep by the morning it ended, so [queryDate] is today; the doc is logged under [date] (yesterday). */
    private fun syncSleep(client: GarminClient, queryDate: String, date: String): Boolean {
        val data = client.get("/sleep-service/sleep/dailySleep", mapOf("date" to queryDate)) as? JSONObject
        if (data == null || data.length() == 0) return false
        val dto = data.optJSONObject("dailySleepDTO") ?: data

        val sleepSeconds = dto.optLong("sleepTimeSeconds", 0)
        if (sleepSeconds <= 0) return false

        upsert("garmin-sleep-$date", mapOf(
            "actionId" to "garmin-sleep",
            "date" to date,
            "timestamp" to System.currentTimeMillis(),
            "duration" to (sleepSeconds / 60).toString(), // minutes, as a string (app schema)
            "notes" to "Total: ${hours(sleepSeconds)}h",
            "source" to "garmin",
        ))
        return true
    }

    // ── Activities ───────────────────────────────────────────────────────────

    /** Returns the number of activities written. */
    private fun syncActivities(client: GarminClient, date: String): Int {
        val list = client.get(
            "/activitylist-service/activities/search/activities",
            mapOf("limit" to "10", "start" to "0"),
        ) as? JSONArray ?: return 0

        var written = 0
        for (i in 0 until list.length()) {
            val a = list.optJSONObject(i) ?: continue
            if (a.optString("startTimeLocal").take(10) != date) continue

            val id = a.opt("activityId")?.toString().orEmpty()
            if (id.isEmpty()) continue
            val name = a.optString("activityName", "Unknown")
            val typeKey = a.optJSONObject("activityType")?.optString("typeKey", "unknown") ?: "unknown"
            val durationMin = (a.optDouble("duration", 0.0) / 60).toLong()
            val distanceM = a.optDouble("distance", 0.0)
            val distanceKm = if (distanceM > 0) round(distanceM / 1000, 2) else 0.0
            val avgHr = a.optDouble("averageHR", 0.0)
            val calories = a.optDouble("calories", 0.0)

            val notes = mutableListOf(name)
            if (distanceKm != 0.0) notes += "Distance: ${num(distanceKm)} km"
            if (avgHr != 0.0) notes += "Avg HR: ${num(avgHr)} bpm"
            if (calories != 0.0) notes += "Calories: ${num(calories)} kcal"
            notes += "Garmin ID: $id"

            upsert("garmin-activity-$id", mapOf(
                "actionId" to "exercise",
                "date" to date,
                "timestamp" to System.currentTimeMillis(),
                "exerciseType" to typeKey,
                "duration" to durationMin.toString(),
                "notes" to notes.joinToString(" | "),
                "source" to "garmin",
                "garminId" to id,
            ))
            written++
        }
        return written
    }

    // ── Firestore ────────────────────────────────────────────────────────────

    private fun upsert(docId: String, data: Map<String, Any>) {
        await(db.collection("activities").document(docId).set(data, SetOptions.merge()))
    }

    private fun ensureAction(id: String, name: String, type: String, category: String, fields: List<String>) {
        val ref = db.collection("actions").document(id)
        if (!await(ref.get()).exists()) {
            await(ref.set(mapOf("id" to id, "name" to name, "type" to type, "category" to category, "fields" to fields)))
        }
    }

    /** Firestore queues writes offline and never fails them, so bound the wait. */
    private fun <T> await(task: Task<T>): T = try {
        Tasks.await(task, 30, TimeUnit.SECONDS)
    } catch (e: java.util.concurrent.TimeoutException) {
        throw IOException("Firestore did not respond in 30 s")
    } catch (e: java.util.concurrent.ExecutionException) {
        throw IOException("Firestore error: ${e.cause?.message}", e)
    }

    // ── Formatting (matches the Python script's output) ──────────────────────

    private fun round(v: Double, places: Int): Double {
        val f = Math.pow(10.0, places.toDouble())
        return Math.round(v * f) / f
    }

    private fun hours(seconds: Long): String = round(seconds / 3600.0, 1).toString()

    /** 2345.0 -> "2345", 5.3 -> "5.3". */
    private fun num(v: Double): String = if (v == Math.floor(v) && !v.isInfinite()) v.toLong().toString() else v.toString()

    private companion object {
        const val TAG = "GarminSync"
    }
}
