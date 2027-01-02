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
import kotlin.math.ceil
import kotlin.math.min

data class ReadHeatmapCell(
    val date: LocalDate,
    val readTime: Long
)

/**
 * F10: MD3 风格阅读热力图（按周排布，星期/月份标签，颜色深浅跟随主题强调色）
 */
class ReadHeatmapView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var onCellClick: ((ReadHeatmapCell) -> Unit)? = null

    private val cellPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val cellRect = RectF()
    private val cellGap = 4f.dpToPx()
    private val maxCellSize = 16f.dpToPx()
    private val cornerRadius = 4f.dpToPx()
    private val labelWidth = 20f.dpToPx()
    private val monthLabelHeight = 16f.dpToPx()

    private var cells: List<ReadHeatmapCell> = emptyList()
    private var accentColor = 0
    private var surfaceColor = 0
    private var emptyCellColor = 0
    private var labelColor = 0

    private var originX = 0f
    private var originY = 0f
    private var cellSize = 0f

    fun submit(entries: List<ReadHeatmapCell>) {
        cells = entries
        accentColor = ThemeStore.accentColor(context)
        surfaceColor = ContextCompat.getColor(context, R.color.background_card)
        emptyCellColor = ColorUtils.blendColors(surfaceColor, accentColor, 0.08f)
        labelColor = ContextCompat.getColor(context, R.color.tv_text_summary)
        requestLayout()
        invalidate()
    }

    /** 图例 4 档颜色，由 Fragment 同步给图例方块 */
    fun legendColors(): List<Int> = listOf(0.26f, 0.46f, 0.68f, 0.92f).map {
        ColorUtils.blendColors(surfaceColor, accentColor, it)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val columns = ceil(cells.size / 7f).toInt().coerceAtLeast(1)
        val availWidth = (width - paddingLeft - paddingRight - labelWidth).toFloat().coerceAtLeast(0f)
        cellSize = min(
            (availWidth - cellGap * (columns - 1)) / columns,
            maxCellSize
        ).coerceAtLeast(6f.dpToPx())
        val desiredHeight = paddingTop + paddingBottom + monthLabelHeight + cellSize * 7 + cellGap * 6
        setMeasuredDimension(width, desiredHeight.toInt())
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (cells.isEmpty()) return
        val columns = ceil(cells.size / 7f).toInt().coerceAtLeast(1)
        val availWidth = (width - paddingLeft - paddingRight - labelWidth).toFloat()
        val contentWidth = cellSize * columns + cellGap * (columns - 1)
        originX = paddingLeft + labelWidth + (availWidth - contentWidth) / 2f
        originY = paddingTop + monthLabelHeight

        labelPaint.color = labelColor
        labelPaint.textSize = 9f.dpToPx()
        labelPaint.textAlign = Paint.Align.RIGHT
        val weekdays = arrayOf("", "一", "", "三", "", "五", "")
        weekdays.forEachIndexed { row, label ->
            if (label.isEmpty()) return@forEachIndexed
            canvas.drawText(label, originX - 6f.dpToPx(),
                originY + row * (cellSize + cellGap) + cellSize / 2 + 3.5f.dpToPx(), labelPaint)
        }

        labelPaint.textAlign = Paint.Align.LEFT
        var lastMonth = -1
        for (col in 0 until columns) {
            val firstCell = cells.getOrNull(col * 7) ?: break
            val month = firstCell.date.monthValue
            if (month != lastMonth) {
                val text = if (firstCell.date.monthValue == 1 && col == 0) {
                    "${firstCell.date.year}"
                } else {
                    "${month}月"
                }
                canvas.drawText(text, originX + col * (cellSize + cellGap),
                    paddingTop + monthLabelHeight - 4f.dpToPx(), labelPaint)
                lastMonth = month
            }
        }

        val maxReadTime = cells.maxOfOrNull { it.readTime }?.coerceAtLeast(1L) ?: 1L
        cells.forEachIndexed { index, cell ->
            val column = index / 7
            val row = index % 7
            val left = originX + column * (cellSize + cellGap)
            val top = originY + row * (cellSize + cellGap)
            cellRect.set(left, top, left + cellSize, top + cellSize)
            cellPaint.color = resolveCellColor(cell.readTime, maxReadTime)
            canvas.drawRoundRect(cellRect, cornerRadius, cornerRadius, cellPaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_UP && cells.isNotEmpty() && cellSize > 0f) {
            val column = ((event.x - originX) / (cellSize + cellGap)).toInt()
            val row = ((event.y - originY) / (cellSize + cellGap)).toInt()
            if (row in 0..6 && column >= 0) {
                val index = column * 7 + row
                cells.getOrNull(index)?.let { cell ->
                    val left = originX + column * (cellSize + cellGap)
                    val top = originY + row * (cellSize + cellGap)
                    if (event.x in left..(left + cellSize) && event.y in top..(top + cellSize)) {
                        onCellClick?.invoke(cell)
                        performClick()
                    }
                }
            }
        }
        return super.onTouchEvent(event)
    }

    /** 与图例共用同一档位算法 */
    fun levelOf(readTime: Long, maxReadTime: Long): Int {
        if (readTime <= 0L) return 0
        val ratio = (readTime.toFloat() / maxReadTime.toFloat()).coerceIn(0f, 1f)
        return when {
            ratio >= 0.80f -> 4
            ratio >= 0.55f -> 3
            ratio >= 0.30f -> 2
            else -> 1
        }
    }

    private fun resolveCellColor(readTime: Long, maxReadTime: Long): Int {
        val level = levelOf(readTime, maxReadTime)
        return if (level == 0) emptyCellColor else legendColors()[level - 1]
    }
}
