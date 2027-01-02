package io.legado.app.ui.widget

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat
import io.legado.app.R
import io.legado.app.lib.theme.ThemeStore
import io.legado.app.utils.ColorUtils
import io.legado.app.utils.dpToPx
import kotlin.math.max

/**
 * Readingo 风格阅读曲线/面积图（最近7天、阅读心跳）
 */
class ReadAreaChartView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var onPointClick: ((Int) -> Unit)? = null

    private val areaPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()

    private var values: List<Float> = emptyList()
    private var labels: List<String> = emptyList()
    private var accentColor = 0
    private var surfaceColor = 0
    private var labelColor = 0
    private var points: List<Pair<Float, Float>> = emptyList()
    private var chartLeft = 0f
    private var chartTop = 0f
    private var chartWidth = 0f
    private var chartHeight = 0f

    fun submit(data: List<Float>, xLabels: List<String> = emptyList()) {
        values = data
        labels = xLabels
        accentColor = ThemeStore.accentColor(context)
        surfaceColor = ContextCompat.getColor(context, R.color.background_card)
        labelColor = ContextCompat.getColor(context, R.color.tv_text_summary)
        requestLayout()
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.getSize(heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (values.isEmpty()) return
        chartLeft = paddingLeft + 8f.dpToPx()
        chartTop = paddingTop + 16f.dpToPx()
        chartWidth = (width - paddingRight - chartLeft - 8f.dpToPx()).coerceAtLeast(1f)
        chartHeight = (height - paddingTop - paddingBottom - 34f.dpToPx()).coerceAtLeast(1f)

        val maxValue = values.maxOrNull()?.coerceAtLeast(1f) ?: 1f
        val count = values.size
        val step = if (count > 1) chartWidth / (count - 1) else 0f
        points = values.mapIndexed { i, v ->
            val x = if (count > 1) chartLeft + i * step else chartLeft + chartWidth / 2
            val y = chartTop + chartHeight - (v / maxValue) * chartHeight
            x to y
        }

        linePaint.color = accentColor
        linePaint.strokeWidth = 2.5f.dpToPx()
        linePaint.style = Paint.Style.STROKE
        linePaint.strokeCap = Paint.Cap.ROUND
        linePaint.strokeJoin = Paint.Join.ROUND

        dotPaint.color = accentColor
        dotPaint.style = Paint.Style.FILL

        textPaint.color = labelColor
        textPaint.textSize = 10f.dpToPx()
        textPaint.textAlign = Paint.Align.CENTER

        if (points.isNotEmpty()) {
            path.reset()
            path.moveTo(points.first().first, chartTop + chartHeight)
            path.lineTo(points.first().first, points.first().second)
            for (i in 1 until points.size) {
                val prev = points[i - 1]
                val curr = points[i]
                val midX = (prev.first + curr.first) / 2f
                path.cubicTo(midX, prev.second, midX, curr.second, curr.first, curr.second)
            }
            path.lineTo(points.last().first, chartTop + chartHeight)
            path.close()
            areaPaint.shader = LinearGradient(
                0f, chartTop, 0f, chartTop + chartHeight,
                ColorUtils.blendColors(surfaceColor, accentColor, 0.38f),
                ColorUtils.blendColors(surfaceColor, accentColor, 0.02f),
                Shader.TileMode.CLAMP
            )
            canvas.drawPath(path, areaPaint)

            val linePath = Path()
            linePath.moveTo(points.first().first, points.first().second)
            for (i in 1 until points.size) {
                val prev = points[i - 1]
                val curr = points[i]
                val midX = (prev.first + curr.first) / 2f
                linePath.cubicTo(midX, prev.second, midX, curr.second, curr.first, curr.second)
            }
            canvas.drawPath(linePath, linePaint)

            val maxIndex = values.indexOf(maxOrNullValue())
            points.forEachIndexed { i, (x, y) ->
                val radius = if (i == maxIndex) 4f.dpToPx() else 2.5f.dpToPx()
                dotPaint.color = if (i == maxIndex) accentColor else ColorUtils.blendColors(surfaceColor, accentColor, 0.75f)
                canvas.drawCircle(x, y, radius, dotPaint)
            }
        }

        if (labels.isNotEmpty()) {
            val stride = max(1, labels.size / 7)
            points.forEachIndexed { i, (x, _) ->
                labels.getOrNull(i)?.takeIf { i % stride == 0 || i == labels.lastIndex }?.let {
                    canvas.drawText(it, x, chartTop + chartHeight + 18f.dpToPx(), textPaint)
                }
            }
        }
    }

    private fun maxOrNullValue(): Float = values.maxOrNull() ?: 0f

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_UP && points.isNotEmpty()) {
            val index = points.indices.minByOrNull { kotlin.math.abs(points[it].first - event.x) }
            if (index != null && kotlin.math.abs(points[index].first - event.x) < 32f.dpToPx()) {
                onPointClick?.invoke(index)
                performClick()
            }
        }
        return super.onTouchEvent(event)
    }
}
