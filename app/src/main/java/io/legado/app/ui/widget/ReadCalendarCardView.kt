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
import java.time.LocalDate
import java.time.YearMonth

/**
 * F10: MD3 阅读日历（月历按当日阅读时长着色，点击日期切换日期视角）
 */
class ReadCalendarCardView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var onDateClick: ((LocalDate) -> Unit)? = null

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val cellRect = RectF()

    private val weekHeight = 24f.dpToPx()
    private val cellHeight = 38f.dpToPx()
    private val cellGap = 3f.dpToPx()
    private val cornerRadius = 8f.dpToPx()

    private var yearMonth: YearMonth = YearMonth.now()
    private var daily: Map<LocalDate, Long> = emptyMap()
    private var selectedDate: LocalDate? = null
    private var accentColor = 0
    private var surfaceColor = 0
    private var textPrimary = 0
    private var textSecondary = 0

    private var cellWidth = 0f
    private var startX = 0f
    private var rows = 0
    private var dayCells: List<Pair<LocalDate, RectF>> = emptyList()

    fun submit(month: YearMonth, dailyTimes: Map<LocalDate, Long>, selected: LocalDate?) {
        yearMonth = month
        daily = dailyTimes
        selectedDate = selected
        accentColor = ThemeStore.accentColor(context)
        surfaceColor = ContextCompat.getColor(context, R.color.background_card)
        textPrimary = ContextCompat.getColor(context, R.color.primaryText)
        textSecondary = ContextCompat.getColor(context, R.color.tv_text_summary)
        requestLayout()
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        cellWidth = (width - paddingLeft - paddingRight - cellGap * 6) / 7f
        val firstDow = yearMonth.atDay(1).dayOfWeek.value % 7
        rows = (firstDow + yearMonth.lengthOfMonth() + 6) / 7
        val desiredHeight = paddingTop + paddingBottom + weekHeight + (cellHeight + cellGap) * rows
        setMeasuredDimension(width, desiredHeight.toInt())
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        startX = paddingLeft.toFloat()
        val centerX = width / 2f
        textPaint.textAlign = Paint.Align.CENTER
        textPaint.textSize = 11f.dpToPx()
        textPaint.color = textSecondary
        val weekdays = arrayOf("日", "一", "二", "三", "四", "五", "六")
        weekdays.forEachIndexed { i, label ->
            canvas.drawText(label, startX + i * (cellWidth + cellGap) + cellWidth / 2,
                paddingTop + weekHeight - 6f.dpToPx(), textPaint)
        }

        val maxTime = daily.values.maxOrNull()?.coerceAtLeast(1L) ?: 1L
        val firstDow = yearMonth.atDay(1).dayOfWeek.value % 7
        val daysInMonth = yearMonth.lengthOfMonth()
        val cells = mutableListOf<Pair<LocalDate, RectF>>()
        for (i in 0 until rows * 7) {
            val day = i - firstDow + 1
            if (day !in 1..daysInMonth) continue
            val date = yearMonth.atDay(day)
            val col = i % 7
            val row = i / 7
            val left = startX + col * (cellWidth + cellGap)
            val top = paddingTop + weekHeight + row * (cellHeight + cellGap)
            cellRect.set(left, top, left + cellWidth, top + cellHeight)
            cells.add(date to RectF(cellRect))

            val time = daily[date] ?: 0L
            bgPaint.color = if (time > 0) {
                val ratio = (time.toFloat() / maxTime.toFloat()).coerceIn(0f, 1f)
                val fraction = when {
                    ratio >= 0.8f -> 0.85f
                    ratio >= 0.5f -> 0.62f
                    ratio >= 0.25f -> 0.42f
                    else -> 0.26f
                }
                ColorUtils.blendColors(surfaceColor, accentColor, fraction)
            } else {
                ColorUtils.blendColors(surfaceColor, accentColor, 0.04f)
            }
            canvas.drawRoundRect(cellRect, cornerRadius, cornerRadius, bgPaint)

            if (date == selectedDate) {
                strokePaint.color = accentColor
                strokePaint.style = Paint.Style.STROKE
                strokePaint.strokeWidth = 2f.dpToPx()
                canvas.drawRoundRect(cellRect, cornerRadius, cornerRadius, strokePaint)
            }

            textPaint.color = if (time > 0 && ratioIsBright(time, maxTime)) {
                ContextCompat.getColor(context, android.R.color.white)
            } else {
                textPrimary
            }
            textPaint.textSize = 12f.dpToPx()
            canvas.drawText(day.toString(), left + cellWidth / 2,
                top + cellHeight / 2 + 4.5f.dpToPx(), textPaint)
        }
        dayCells = cells
    }

    private fun ratioIsBright(time: Long, maxTime: Long): Boolean =
        time.toFloat() / maxTime.toFloat() >= 0.5f

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_UP) {
            val hit = dayCells.firstOrNull { (_, rect) ->
                event.x in rect.left..rect.right && event.y in rect.top..rect.bottom
            }
            if (hit != null) {
                onDateClick?.invoke(hit.first)
                performClick()
            }
        }
        return super.onTouchEvent(event)
    }
}
