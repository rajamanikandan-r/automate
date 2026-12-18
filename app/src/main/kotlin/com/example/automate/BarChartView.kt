package com.example.automate

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat

/**
 * Minimal bar chart in Matrix green. One bar per entry, null = no data (drawn as a dim tick).
 * Tapping a bar selects it and reports the index via [onSelect].
 */
class BarChartView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null,
) : View(context, attrs) {

    var values: List<Double?> = emptyList()
        set(v) { field = v; invalidate() }
    var labels: List<String> = emptyList()
        set(v) { field = v; invalidate() }
    var goal: Double = 0.0
        set(v) { field = v; invalidate() }
    var selectedIndex: Int = -1
        set(v) { field = v; invalidate() }
    var formatter: (Double) -> String = { "%.1f".format(it) }
    var onSelect: ((Int) -> Unit)? = null

    private fun sp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)
    private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics)

    private val bright = ContextCompat.getColor(context, R.color.matrix_green)
    private val mid = ContextCompat.getColor(context, R.color.matrix_green_mid)
    private val dark = ContextCompat.getColor(context, R.color.matrix_green_dark)

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val goalPaint = Paint().apply { color = dark; strokeWidth = dp(1f) }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = android.graphics.Typeface.MONOSPACE
        textSize = sp(10f)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(
            resolveSize(suggestedMinimumWidth, widthMeasureSpec),
            dp(120f).toInt(),
        )
    }

    override fun onDraw(canvas: Canvas) {
        val n = values.size
        if (n == 0) return
        val slot = width.toFloat() / n
        val labelH = sp(14f)
        val valueH = sp(14f)
        val chartTop = valueH
        val chartBottom = height - labelH - dp(2f)
        val chartH = chartBottom - chartTop
        val max = maxOf(goal, values.filterNotNull().maxOrNull() ?: 0.0).takeIf { it > 0 } ?: 1.0

        if (goal > 0) {
            val gy = chartBottom - (goal / max * chartH).toFloat()
            canvas.drawLine(0f, gy, width.toFloat(), gy, goalPaint)
        }

        for (i in 0 until n) {
            val cx = slot * i + slot / 2
            val selected = i == selectedIndex
            val v = values[i]

            val barW = slot * 0.5f
            if (v == null) {
                barPaint.color = dark
                canvas.drawRect(cx - barW / 2, chartBottom - dp(2f), cx + barW / 2, chartBottom, barPaint)
            } else {
                val h = maxOf((v / max * chartH).toFloat(), dp(2f))
                barPaint.color = if (selected) bright else mid
                canvas.drawRect(RectF(cx - barW / 2, chartBottom - h, cx + barW / 2, chartBottom), barPaint)
                textPaint.color = if (selected) bright else mid
                canvas.drawText(formatter(v), cx, chartBottom - h - dp(3f), textPaint)
            }

            textPaint.color = if (selected) bright else mid
            labels.getOrNull(i)?.let { canvas.drawText(it, cx, height - dp(2f), textPaint) }
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> return true
            MotionEvent.ACTION_UP -> {
                if (values.isNotEmpty()) {
                    val idx = (event.x / (width.toFloat() / values.size)).toInt().coerceIn(0, values.size - 1)
                    onSelect?.invoke(idx)
                    performClick()
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean = super.performClick()
}
