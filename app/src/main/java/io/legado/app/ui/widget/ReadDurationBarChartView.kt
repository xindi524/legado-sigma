package io.legado.app.ui.widget

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat
import io.legado.app.R
import io.legado.app.lib.theme.ThemeStore
import io.legado.app.utils.ColorUtils
import io.legado.app.utils.dpToPx
import kotlin.math.min

/**
 * F10: MD3 阅读时长分布柱状图（按周期展示日/月柱，主题色圆角柱 + 取整刻度）
 */
class ReadDurationBarChartView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var onBarClick: ((Int, Long) -> Unit)? = null

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val barRect = RectF()

    private val yAxisWidth = 34f.dpToPx()
    private val yAxisGap = 6f.dpToPx()
    private val labelHeight = 20f.dpToPx()
    private val maxBarWidth = 16f.dpToPx()
    private val topRadius = 4f.dpToPx()

    private var entries: List<Pair<String, Long>> = emptyList()
    private var accentColor = 0
    private var surfaceColor = 0
    private var emptyBarColor = 0
    private var textColor = 0
    private var maxValue = 1L
    private var chartLeft = 0f
    private var chartTop = 0f
    private var chartHeight = 0f
    private var slotWidth = 0f

    fun submit(data: List<Pair<String, Long>>) {
        entries = data
        accentColor = ThemeStore.accentColor(context)
        surfaceColor = ContextCompat.getColor(context, R.color.background_card)
        emptyBarColor = ColorUtils.blendColors(surfaceColor, accentColor, 0.14f)
        textColor = ContextCompat.getColor(context, R.color.tv_text_summary)
        maxValue = roundedMax(data.maxOfOrNull { it.second }?.coerceAtLeast(1L) ?: 1L)
        requestLayout()
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = MeasureSpec.getSize(heightMeasureSpec)
        setMeasuredDimension(width, height)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (entries.isEmpty()) return
        chartLeft = paddingLeft + yAxisWidth + yAxisGap
        chartTop = paddingTop.toFloat()
        chartHeight = (height - paddingTop - paddingBottom - labelHeight).coerceAtLeast(1f)
        val chartWidth = (width - paddingRight - chartLeft).coerceAtLeast(1f)

        textPaint.color = textColor
        textPaint.textSize = 9f.dpToPx()
        textPaint.textAlign = Paint.Align.RIGHT
        canvas.drawText(formatAxis(maxValue), chartLeft - yAxisGap, chartTop + 9f.dpToPx(), textPaint)
        canvas.drawText("0", chartLeft - yAxisGap, chartTop + chartHeight, textPaint)

        slotWidth = chartWidth / entries.size
        val barWidth = min(maxBarWidth, slotWidth * if (entries.size > 20) 0.8f else 0.6f)

        entries.forEachIndexed { index, (label, value) ->
            val centerX = chartLeft + slotWidth * (index + 0.5f)
            val ratio = (value.toFloat() / maxValue.toFloat()).coerceIn(0f, 1f)
            val barHeight = if (value > 0) (chartHeight * ratio).coerceAtLeast(3f.dpToPx()) else 0f
            if (barHeight > 0f) {
                barRect.set(centerX - barWidth / 2, chartTop + chartHeight - barHeight,
                    centerX + barWidth / 2, chartTop + chartHeight)
                barPaint.color = accentColor
                canvas.drawRoundRect(barRect, topRadius, topRadius, barPaint)
                // 盖平底部圆角，只保留顶部圆角（MD3 效果）
                barRect.set(centerX - barWidth / 2, chartTop + chartHeight - topRadius,
                    centerX + barWidth / 2, chartTop + chartHeight)
                canvas.drawRect(barRect, barPaint)
            } else {
                barRect.set(centerX - barWidth / 2, chartTop + chartHeight - 2f.dpToPx(),
                    centerX + barWidth / 2, chartTop + chartHeight)
                barPaint.color = emptyBarColor
                canvas.drawRoundRect(barRect, 1f.dpToPx(), 1f.dpToPx(), barPaint)
            }
            if (label.isNotEmpty()) {
                textPaint.textAlign = Paint.Align.CENTER
                canvas.drawText(label, centerX, chartTop + chartHeight + 14f.dpToPx(), textPaint)
            }
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_UP && entries.isNotEmpty() && slotWidth > 0f) {
            val index = ((event.x - chartLeft) / slotWidth).toInt()
            entries.getOrNull(index)?.let { (_, value) ->
                onBarClick?.invoke(index, value)
                performClick()
            }
        }
        return super.onTouchEvent(event)
    }

    private fun roundedMax(raw: Long): Long = when {
        raw < 60_000 -> 60_000L
        raw < 10 * 60_000 -> ((raw + 59_999) / 60_000) * 60_000L
        raw < 60 * 60_000 -> ((raw + 5 * 60_000 - 1) / (5 * 60_000)) * 5 * 60_000L
        raw < 12 * 3600_000 -> ((raw + 3600_000 - 1) / 3600_000) * 3600_000L
        else -> ((raw + 4 * 3600_000 - 1) / (4 * 3600_000)) * 4 * 3600_000L
    }

    private fun formatAxis(ms: Long): String {
        val minutes = ms / 60_000L
        return if (minutes >= 60L) "${minutes / 60L}h" else "${minutes}m"
    }
}
