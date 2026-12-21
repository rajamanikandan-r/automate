package com.example.automate

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.appcompat.app.AppCompatActivity
import com.example.automate.databinding.ActivityDashboardBinding
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/**
 * Home screen. Shows YESTERDAY's work / steps / sleep as cards plus a 7-day
 * history (also ending yesterday). Tap a bar to see another day's cards.
 */
class DashboardActivity : AppCompatActivity() {

    private companion object {
        const val GOAL_WORK_H = 8.0
        const val GOAL_STEPS = 10_000.0
        const val GOAL_SLEEP_H = 8.0
    }

    private lateinit var b: ActivityDashboardBinding
    private var days: List<DayStats> = emptyList()
    private var selected = DashboardRepository.DAYS - 1 // yesterday

    private val handler = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() {
            updateWorking()
            handler.postDelayed(this, 30_000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityDashboardBinding.inflate(layoutInflater)
        setContentView(b.root)
        b.root.applySystemBarPadding()

        b.btnSettings.setOnClickListener { startActivity(Intent(this, MainActivity::class.java)) }
        b.btnRefresh.setOnClickListener { load() }

        b.chartWork.apply { goal = GOAL_WORK_H; formatter = { "%.1f".format(it) } }
        b.chartSteps.apply { goal = GOAL_STEPS; formatter = { "%.1fk".format(it / 1000) } }
        b.chartSleep.apply { goal = GOAL_SLEEP_H; formatter = { "%.1f".format(it) } }
        listOf(b.chartWork, b.chartSteps, b.chartSleep).forEach { it.onSelect = ::select }

        b.tvWorkGoal.text = "goal ${GOAL_WORK_H.toInt()} h"
        b.tvStepsGoal.text = "goal ${"%,d".format(GOAL_STEPS.toInt())}"
        b.tvSleepGoal.text = "goal ${GOAL_SLEEP_H.toInt()} h"

        // First launch after install: open settings so the permissions get requested.
        if (savedInstanceState == null && ServiceHealth.missingPermissions(this).isNotEmpty()) {
            startActivity(
                Intent(this, MainActivity::class.java)
                    .putExtra(MainActivity.EXTRA_REQUEST_PERMISSIONS, true)
            )
        }
    }

    override fun onResume() {
        super.onResume()
        ServiceControl.ensureStarted(this) // starts Trinity if it is not paused and not running
        load()
        handler.post(ticker)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(ticker)
    }

    private fun load() {
        b.tvStatus.text = "loading..."
        DashboardRepository.load { result, error ->
            if (result == null) {
                b.tvStatus.text = "error: $error"
            } else {
                days = result
                selected = DashboardRepository.DAYS - 1
                render()
                b.tvStatus.text = "updated ${LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))}"
            }
        }
    }

    private fun select(index: Int) {
        if (days.isEmpty()) return
        selected = index
        render()
    }

    private fun render() {
        if (days.isEmpty()) return
        val labels = days.map { it.date.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault()) }
        listOf(b.chartWork, b.chartSteps, b.chartSleep).forEach { it.labels = labels; it.selectedIndex = selected }
        b.chartWork.values = days.map { it.workHours }
        b.chartSteps.values = days.map { it.steps?.toDouble() }
        b.chartSleep.values = days.map { it.sleepHours }

        b.tvWorkAvg.text = "avg " + avg(days.map { it.workHours }, "h") { "%.1f".format(it) }
        b.tvStepsAvg.text = "avg " + avg(days.map { it.steps?.toDouble() }, "") { "%,d".format(it.toInt()) }
        b.tvSleepAvg.text = "avg " + avg(days.map { it.sleepHours }, "h") { "%.1f".format(it) }

        val d = days[selected]
        val isYesterday = d.date == LocalDate.now().minusDays(1)
        b.tvSelectedTitle.text = (if (isYesterday) "YESTERDAY  " else "") +
            d.date.format(DateTimeFormatter.ofPattern("EEE d MMM"))

        b.tvWorkValue.text = d.workHours?.let { "%.1f h".format(it) } ?: "--"
        b.pbWork.progress = pct(d.workHours, GOAL_WORK_H)
        b.tvStepsValue.text = d.steps?.let { "%,d".format(it) } ?: "--"
        b.pbSteps.progress = pct(d.steps?.toDouble(), GOAL_STEPS)
        b.tvSleepValue.text = d.sleepHours?.let { "%.1f h".format(it) } ?: "--"
        b.pbSleep.progress = pct(d.sleepHours, GOAL_SLEEP_H)

        b.tvDetail.text = listOfNotNull(
            d.distanceKm?.let { "Steps   $it km" + (d.calories?.let { c -> " · $c kcal" } ?: "") },
            sleepDetail(d),
        ).joinToString("\n").ifEmpty { "No Garmin details for this day." }
    }

    private fun sleepDetail(d: DayStats): String? {
        val parts = listOfNotNull(
            d.deepHours?.let { "Deep $it h" },
            d.remHours?.let { "REM $it h" },
            d.sleepScore?.let { "Score $it" },
        )
        return if (parts.isEmpty()) null else "Sleep   " + parts.joinToString(" · ")
    }

    private fun pct(value: Double?, goal: Double): Int =
        if (value == null) 0 else (value / goal * 100).toInt().coerceIn(0, 100)

    private fun avg(values: List<Double?>, unit: String, fmt: (Double) -> String): String {
        val present = values.filterNotNull()
        if (present.isEmpty()) return "--"
        return fmt(present.average()) + if (unit.isEmpty()) "" else " $unit"
    }

    /** Live indicator, only while the office WiFi session is running. */
    private fun updateWorking() {
        if (WorkTimer.isRunning) {
            val m = WorkTimer.elapsedMinutes()
            b.tvWorking.text = "● working now · ${m / 60}h ${m % 60}m"
            b.tvWorking.visibility = android.view.View.VISIBLE
        } else {
            b.tvWorking.visibility = android.view.View.GONE
        }
    }
}
