package com.example.automate

import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime

/** One day of data, assembled from the activity-tracker `activities` collection. Null = no data. */
data class DayStats(
    val date: LocalDate,
    val workHours: Double?,
    val steps: Int?,
    val distanceKm: Double?,
    val calories: Int?,
    val sleepHours: Double?,
    val deepHours: Double?,
    val remHours: Double?,
    val sleepScore: Int?,
)

/**
 * Reads the last [DAYS] days ending YESTERDAY (today is excluded on purpose:
 * Garmin steps for today are incomplete and are only synced the next day).
 *
 * Query uses a single-field range on `date`, so no composite index is needed;
 * actionId filtering happens on the client. Firestore's offline cache means the
 * last result is still returned without a connection.
 *
 * Data sources (see activity-tracker):
 *  - work:          actionId "work", hours computed from startTime/endTime
 *                   (same as the web app, so old minute-based and new hour-based
 *                   `duration` values don't matter). Several sessions per day are summed.
 *  - garmin-steps:  only free text in `notes`: "Steps: 8,123 | Calories: 410 kcal | Distance: 5.9 km | ..."
 *  - garmin-sleep:  `duration` = minutes (string); `notes` has "Deep: 1.4h | REM: 1.8h | Score: 82"
 */
object DashboardRepository {

    const val DAYS = 7

    fun yesterday(): LocalDate = LocalDate.now().minusDays(1)

    fun load(onResult: (days: List<DayStats>?, error: String?) -> Unit) {
        val last = yesterday()
        val first = last.minusDays((DAYS - 1).toLong())

        FirebaseFirestore.getInstance()
            .collection("activities")
            .whereGreaterThanOrEqualTo("date", first.toString())
            .get()
            .addOnSuccessListener { snap ->
                val docs = snap.documents.filter { (it.getString("date") ?: "") <= last.toString() }
                val days = (0 until DAYS).map { i -> build(first.plusDays(i.toLong()), docs) }
                onResult(days, null)
            }
            .addOnFailureListener { e -> onResult(null, e.message ?: "Failed to load data") }
    }

    private fun build(date: LocalDate, all: List<DocumentSnapshot>): DayStats {
        val docs = all.filter { it.getString("date") == date.toString() }

        // Work: sum of all sessions that day
        var work: Double? = null
        for (d in docs.filter { it.getString("actionId") == "work" }) {
            val h = workHours(d.getString("startTime"), d.getString("endTime")) ?: continue
            work = (work ?: 0.0) + h
        }

        // Steps (parsed from notes)
        val stepsNotes = docs.lastOrNull { it.getString("actionId") == "garmin-steps" }?.getString("notes")
        val steps = stepsNotes?.let { num(it, "Steps:") }?.toInt()
        val distance = stepsNotes?.let { num(it, "Distance:") }
        val calories = stepsNotes?.let { num(it, "Calories:") }?.toInt()

        // Sleep
        val sleepDoc = docs.lastOrNull { it.getString("actionId") == "garmin-sleep" }
        val sleepMinutes = sleepDoc?.get("duration")?.toString()?.toDoubleOrNull()
        val sleepNotes = sleepDoc?.getString("notes")

        return DayStats(
            date = date,
            workHours = work,
            steps = steps,
            distanceKm = distance,
            calories = calories,
            sleepHours = sleepMinutes?.let { it / 60.0 },
            deepHours = sleepNotes?.let { num(it, "Deep:") },
            remHours = sleepNotes?.let { num(it, "REM:") },
            sleepScore = sleepNotes?.let { num(it, "Score:") }?.toInt(),
        )
    }

    private fun workHours(start: String?, end: String?): Double? = try {
        if (start.isNullOrBlank() || end.isNullOrBlank()) null
        else {
            val minutes = Duration.between(LocalTime.parse(start), LocalTime.parse(end)).toMinutes()
            if (minutes > 0) minutes / 60.0 else null
        }
    } catch (e: Exception) {
        null
    }

    /** Extracts the number after [label], tolerating thousands separators ("8,123"). */
    private fun num(text: String, label: String): Double? =
        Regex(Regex.escape(label) + """\s*([\d,]+(?:\.\d+)?)""")
            .find(text)?.groupValues?.get(1)?.replace(",", "")?.toDoubleOrNull()
}
