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
 * F10: 阅读热力图（按周排布，7 行 × N 列，颜色深浅跟随主题强调色）
 */
class ReadHeatmapView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var onCellClick: ((ReadHeatmapCell) -> Unit)? = null

    private val cellPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val cellRect = RectF()
    private val cellGap = 4f.dpToPx()
    private val maxCellSize = 18f.dpToPx()
    private val cornerRadius = 4f.dpToPx()

    private var cells: List<ReadHeatmapCell> = emptyList()
    private var accentColor = 0
    private var surfaceColor = 0
    private var emptyCellColor = 0

    private var originX = 0f
    private var originY = 0f
    private var cellSize = 0f

    fun submit(entries: List<ReadHeatmapCell>) {
        cells = entries
        accentColor = ThemeStore.accentColor(context)
        surfaceColor = ContextCompat.getColor(context, R.color.background_card)
        emptyCellColor = ColorUtils.blendColors(surfaceColor, accentColor, 0.08f)
        requestLayout()
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val columns = ceil(cells.size / 7f).toInt().coerceAtLeast(1)
        val availWidth = (width - paddingLeft - paddingRight).toFloat().coerceAtLeast(0f)
        cellSize = min(
            (availWidth - cellGap * (columns - 1)) / columns,
            maxCellSize
        ).coerceAtLeast(6f.dpToPx())
        val desiredHeight = paddingTop + paddingBottom + cellSize * 7 + cellGap * 6
        setMeasuredDimension(width, desiredHeight.toInt())
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (cells.isEmpty()) return
        val columns = ceil(cells.size / 7f).toInt().coerceAtLeast(1)
        val availWidth = (width - paddingLeft - paddingRight).toFloat()
        val contentWidth = cellSize * columns + cellGap * (columns - 1)
        originX = paddingLeft + (availWidth - contentWidth) / 2f
        originY = paddingTop.toFloat()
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

    private fun resolveCellColor(readTime: Long, maxReadTime: Long): Int {
        if (readTime <= 0L) return emptyCellColor
        val ratio = (readTime.toFloat() / maxReadTime.toFloat()).coerceIn(0f, 1f)
        val fraction = when {
            ratio >= 0.85f -> 0.92f
            ratio >= 0.65f -> 0.78f
            ratio >= 0.4f -> 0.6f
            else -> 0.36f
        }
        return ColorUtils.blendColors(surfaceColor, accentColor, fraction)
    }
}
