package io.legado.app.ui.main.readrecord

import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import com.bumptech.glide.Glide
import io.legado.app.R
import io.legado.app.base.BaseFragment
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.ReadRecordShow
import io.legado.app.databinding.FragmentReadRecordBinding
import io.legado.app.help.ReadRecordDailyHelper
import io.legado.app.help.book.BookStatus
import io.legado.app.help.book.getReadStatus
import io.legado.app.help.book.isAudio
import io.legado.app.help.book.isImage
import io.legado.app.help.book.isLocal
import io.legado.app.help.book.isVideo
import io.legado.app.help.config.AppConfig
import io.legado.app.lib.theme.ThemeStore
import io.legado.app.model.BookCover
import io.legado.app.ui.book.audio.AudioPlayActivity
import io.legado.app.ui.book.manga.ReadMangaActivity
import io.legado.app.ui.book.read.ReadBookActivity
import io.legado.app.ui.main.MainFragmentInterface
import io.legado.app.ui.widget.ReadAreaChartView
import io.legado.app.ui.widget.ReadCalendarCardView
import io.legado.app.ui.widget.ReadDurationBarChartView
import io.legado.app.ui.widget.ReadHeatmapCell
import io.legado.app.ui.widget.ReadHeatmapView
import io.legado.app.utils.ColorUtils
import io.legado.app.utils.dpToPx
import io.legado.app.ui.video.VideoPlayerActivity
import io.legado.app.utils.viewbindingdelegate.viewBinding
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import kotlin.math.roundToInt

/**
 * F10: Readingo 风格阅读统计（总 / 日 / 周 / 月 / 年）
 * 顶端保留 ARC 风格头像与每日阅读目标；排行显示书架书名并可点击直接进入阅读。
 */
class ReadRecordFragment() : BaseFragment(R.layout.fragment_read_record), MainFragmentInterface {

    constructor(position: Int) : this() {
        arguments = Bundle().apply { putInt("position", position) }
    }

    override val position: Int? get() = arguments?.getInt("position")

    private val binding by viewBinding(FragmentReadRecordBinding::bind)

    private enum class Period { ALL, DAY, WEEK, MONTH, YEAR }

    private var period = Period.ALL
    private var referenceDate: LocalDate = LocalDate.now()
    private var currentData: StatsData? = null
    private var chartShape = 0 // 0=面积曲线, 1=柱状

    private val pickAvatar = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        uri ?: return@registerForActivityResult
        runCatching {
            val out = File(requireContext().filesDir, "read_record_avatar.jpg")
            requireContext().contentResolver.openInputStream(uri)?.use { input ->
                out.outputStream().use { input.copyTo(it) }
            }
            AppConfig.readRecordAvatar = out.absolutePath
            upAvatar()
        }
    }

    override fun onFragmentCreated(view: View, savedInstanceState: Bundle?) {
        setSupportToolbar(binding.titleBar.toolbar)
        initView()
        loadData()
    }

    override fun onResume() {
        super.onResume()
        if (view != null) loadData()
    }

    private fun initView() = binding.run {
        val tabs = listOf(tabAll, tabDay, tabWeek, tabMonth, tabYear)
        val periods = listOf(Period.ALL, Period.DAY, Period.WEEK, Period.MONTH, Period.YEAR)
        val labels = listOf(
            getString(R.string.period_all), getString(R.string.period_day),
            getString(R.string.period_week), getString(R.string.period_month),
            getString(R.string.period_year)
        )
        tabs.forEachIndexed { index, tab ->
            tab.text = labels[index]
            tab.setOnClickListener {
                period = periods[index]
                referenceDate = LocalDate.now()
                renderPeriodTabs()
                render()
            }
        }
        btnPrev.setOnClickListener { shiftDate(-1) }
        btnNext.setOnClickListener { shiftDate(1) }
        llGoal.setOnClickListener { showGoalAlert() }
        ivAvatar.setOnClickListener { pickAvatar.launch("image/*") }
        ivGoalEdit.setOnClickListener { showGoalAlert() }
        upAvatar()
        renderPeriodTabs()
    }

    private fun shiftDate(delta: Int) {
        if (period == Period.ALL) return
        referenceDate = when (period) {
            Period.DAY -> referenceDate.plusDays(delta.toLong())
            Period.WEEK -> referenceDate.plusWeeks(delta.toLong())
            Period.MONTH -> referenceDate.plusMonths(delta.toLong())
            Period.YEAR -> referenceDate.plusYears(delta.toLong())
            Period.ALL -> referenceDate
        }
        render()
    }

    private fun upAvatar() {
        val path = AppConfig.readRecordAvatar
        val avatarFile = if (path.isNullOrBlank()) null else File(path)
        if (avatarFile?.exists() == true) {
            Glide.with(binding.ivAvatar).load(avatarFile).circleCrop().into(binding.ivAvatar)
        } else {
            Glide.with(binding.ivAvatar).load(R.drawable.ic_read_record_default_avatar)
                .circleCrop().into(binding.ivAvatar)
        }
    }

    private fun showGoalAlert() {
        val padding = 16.dpToPx()
        val editView = android.widget.EditText(requireContext()).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            hint = getString(R.string.rr_goal_hint)
            setText(AppConfig.readGoalMinutes.toString())
            setSelection(text.length)
            setPadding(padding, padding / 2, padding, 0)
        }
        AlertDialog.Builder(requireContext())
            .setTitle(R.string.read_goal)
            .setView(editView)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val minutes = editView.text?.toString()?.toIntOrNull() ?: 0
                if (minutes > 0) {
                    AppConfig.readGoalMinutes = minutes
                    render()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun renderPeriodTabs() {
        val accent = ThemeStore.accentColor(requireContext())
        val primary = ContextCompat.getColor(requireContext(), R.color.primaryText)
        val tabs = listOf(binding.tabAll, binding.tabDay, binding.tabWeek, binding.tabMonth, binding.tabYear)
        val periods = listOf(Period.ALL, Period.DAY, Period.WEEK, Period.MONTH, Period.YEAR)
        tabs.forEachIndexed { index, tab ->
            val selected = periods[index] == period
            tab.background = if (selected) {
                GradientDrawable().apply {
                    cornerRadius = 10f.dpToPx()
                    setColor(accent)
                }
            } else {
                null
            }
            tab.setTextColor(if (selected) Color.WHITE else primary)
        }
    }

    private fun upGoalTheme() {
        val accent = ThemeStore.accentColor(requireContext())
        (binding.pbGoal.progressDrawable as? LayerDrawable)
            ?.findDrawableByLayerId(android.R.id.progress)
            ?.setTint(accent)
    }

    private fun loadData() {
        viewLifecycleOwner.lifecycleScope.launch {
            val range = periodRange()
            val data = withContext(IO) {
                val sessionStart = if (period == Period.ALL) {
                    LocalDate.now().minusDays(400)
                } else {
                    maxOf(range.first, LocalDate.now().minusDays(400))
                }
                val sessionEnd = if (period == Period.ALL) LocalDate.now() else range.second
                StatsData(
                    daily = ReadRecordDailyHelper.getAll(),
                    allTime = appDb.readRecordDao.allTime,
                    books = appDb.bookDao.all,
                    readShows = appDb.readRecordDao.allShow,
                    bookDaily = ReadRecordDailyHelper.getBookTimes(range.first, range.second),
                    sessions = ReadRecordDailyHelper.getSessions(sessionStart, sessionEnd)
                )
            }
            currentData = data
            render()
        }
    }

    private fun render() {
        val data = currentData ?: return
        val daily = data.daily
        val range = periodRange()
        val todayTime = daily[LocalDate.now()] ?: 0L
        val goalMs = AppConfig.readGoalMinutes * 60_000L
        val todayMinutes = (todayTime / 60_000f).roundToInt()
        binding.tvGoalProgress.text = getString(
            R.string.rr_goal_progress_format, todayMinutes, AppConfig.readGoalMinutes
        )
        binding.pbGoal.progress = if (goalMs > 0) (todayTime * 100 / goalMs).toInt().coerceIn(0, 100) else 0
        upGoalTheme()

        binding.llDateNav.isVisible = period != Period.ALL
        binding.tvPeriodDate.text = periodTitle(range)
        binding.llContent.removeAllViews()
        if (period == Period.ALL) {
            renderTotalPage(data)
        } else {
            renderPeriodPage(data, range)
        }
    }

    // ==================== 总计页（Readingo frag_stat_total 结构） ====================

    private fun renderTotalPage(data: StatsData) {
        val daily = data.daily
        val books = data.books
        val displayOf = nameMapper(books)

        // 1. 我们相识的第 N 天
        val earliest = daily.keys.minOrNull() ?: LocalDate.now()
        val meetDays = (ChronoUnit.DAYS.between(earliest, LocalDate.now()) + 1).toInt().coerceAtLeast(1)
        val finishedBooks = books.count { it.getReadStatus() == BookStatus.FINISHED }
        val meetText = if (meetDays > 1000) {
            getString(R.string.rg_meet_days_books, meetDays, finishedBooks)
        } else {
            getString(R.string.rg_meet_days, meetDays)
        }
        addCard(null) { it.addView(tv(meetText, 18f, primaryColor(), true)) }

        // 2. 2×2 四宫格（Readingo 四色）
        val ranked = aggregateBookTimes(data, Period.ALL, periodRange(), displayOf)
        addFourGrid(
            formatDurationHMS(data.allTime),
            getString(R.string.rg_n_files, ranked.size),
            getString(R.string.rg_no_data),
            getString(R.string.rg_no_data)
        )

        // 3. 最近7天（曲线 / 柱状切换）
        addRecentDaysCard(daily)

        // 4. 阅读心跳（近30天会话时长，无会话时退化按日）
        addHeartbeatCard(data)

        // 5. 最近30天（30 天柱条）
        addCard(getString(R.string.rg_recent_30_days), getString(R.string.rg_everyday_minutes)) { card ->
            val chart = ReadDurationBarChartView(requireContext())
            chart.layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, 150.dpToPx())
            val start = LocalDate.now().minusDays(29)
            val entries = (0 until 30).map { i ->
                val date = start.plusDays(i.toLong())
                val label = if (i % 7 == 0 || i == 29) date.dayOfMonth.toString() else ""
                label to (daily[date] ?: 0L)
            }
            chart.submit(entries)
            chart.onBarClick = { index, value ->
                toastDuration("${start.plusDays(index.toLong()).format(dateFormatter)}　${formatDuration(value)}")
            }
            card.addView(chart)
        }

        // 6. 阅读时间最长的文件 Top10
        addTopBooksCard(ranked, books, displayOf, getString(R.string.rg_most_time_files),
            getString(R.string.rg_most_time_files_tip))
    }

    private fun addFourGrid(v1: String, v2: String, v3: String, v4: String) {
        val accent = ThemeStore.accentColor(requireContext())
        val colors = listOf(
            Color.parseColor("#FFF09943"), // 橙：阅读时长
            Color.parseColor("#FF00BF3B"), // 绿：文档数
            Color.parseColor("#FF955FD4"), // 紫：翻页次数
            Color.parseColor("#FF459AE2")  // 蓝：阅读字数
        )
        val labels = listOf(
            getString(R.string.rg_total_read_time),
            getString(R.string.rg_total_files),
            getString(R.string.rg_page_turns),
            getString(R.string.rg_word_count)
        )
        val values = listOf(v1, v2, v3, v4)
        val root = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                bottomMargin = 16.dpToPx()
                topMargin = 8.dpToPx()
            }
        }
        for (row in 0..1) {
            val line = LinearLayout(requireContext()).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                    if (row == 1) topMargin = 8.dpToPx()
                }
            }
            for (col in 0..1) {
                val i = row * 2 + col
                val cell = LinearLayout(requireContext()).apply {
                    orientation = LinearLayout.VERTICAL
                    background = roundedBg(colors[i], 12f)
                    setPadding(16.dpToPx(), 16.dpToPx(), 16.dpToPx(), 16.dpToPx())
                    layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                        if (col == 0) marginEnd = 8.dpToPx() else marginStart = 8.dpToPx()
                    }
                }
                cell.addView(tv(labels[i], 12f, Color.WHITE))
                cell.addView(tv(values[i], 19f, Color.WHITE, true, topMarginDp = 4))
                line.addView(cell)
            }
            root.addView(line)
        }
        binding.llContent.addView(root)
    }

    private fun addRecentDaysCard(daily: Map<LocalDate, Long>) {
        val start = LocalDate.now().minusDays(6)
        val mins = (0 until 7).map { ((daily[start.plusDays(it.toLong())] ?: 0L) / 60_000L).toFloat() }
        val labels = (0 until 7).map { start.plusDays(it.toLong()).dayOfMonth.toString() }
        addCard(getString(R.string.rg_recent_7_days), getString(R.string.rg_everyday_minutes)) { card ->
            val header = (card.getChildAt(0) as? LinearLayout)
            val toggle = tv(getString(R.string.rr_time_distribution), 11f, accentColor()).apply {
                gravity = Gravity.CENTER
                setPadding(8.dpToPx(), 4.dpToPx(), 8.dpToPx(), 4.dpToPx())
                background = roundedBg(
                    ColorUtils.blendColors(cardBgColor(), accentColor(), 0.12f), 8f
                )
            }
            header?.addView(toggle, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                marginStart = 8.dpToPx(); gravity = Gravity.END
            })

            val holder = FrameLayout(requireContext())
            holder.layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, 180.dpToPx()).apply {
                topMargin = 12.dpToPx()
            }
            val area = ReadAreaChartView(requireContext()).apply {
                submit(mins, labels)
                onPointClick = { toastDuration(formatDuration((mins[it] * 60_000L).toLong())) }
            }
            val bar = ReadDurationBarChartView(requireContext()).apply {
                submit(labels.mapIndexed { i, l -> l to (mins[i] * 60_000L).toLong() })
                onBarClick = { _, value -> toastDuration(formatDuration(value)) }
            }
            holder.addView(area, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            holder.addView(bar, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            bar.isVisible = chartShape == 1
            area.isVisible = chartShape != 1
            toggle.setOnClickListener {
                chartShape = 1 - chartShape
                bar.isVisible = chartShape == 1
                area.isVisible = chartShape != 1
            }
            card.addView(holder)
        }
    }

    private fun addHeartbeatCard(data: StatsData) {
        val start = LocalDate.now().minusDays(29)
        val sessionMins = (0 until 30).map { i ->
            val date = start.plusDays(i.toLong())
            data.sessions.filter { InstantOf(it.end) == date }.sumOf { it.duration } / 60_000f
        }
        val hasSessions = sessionMins.any { it > 0f }
        val values = if (hasSessions) sessionMins else {
            (0 until 30).map { ((data.daily[start.plusDays(it.toLong())] ?: 0L) / 60_000L).toFloat() }
        }
        val labels = (0 until 30).map { start.plusDays(it.toLong()).dayOfMonth.toString() }
        addCard(getString(R.string.rg_heartbeat), getString(R.string.rg_heartbeat_desc)) { card ->
            val chart = ReadAreaChartView(requireContext())
            chart.layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, 200.dpToPx()).apply {
                topMargin = 12.dpToPx()
            }
            chart.submit(values, labels)
            chart.onPointClick = { toastDuration(formatDuration((values[it] * 60_000L).toLong())) }
            card.addView(chart)
        }
    }

    // ==================== 周期页（Readingo frag_stat_daily/weekly/monthly/yearly） ====================

    private fun renderPeriodPage(data: StatsData, range: Pair<LocalDate, LocalDate>) {
        val daily = data.daily
        val days = periodDays(range)
        val displayOf = nameMapper(data.books)
        val ranked = aggregateBookTimes(data, period, range, displayOf)

        val totalTime = days.sumOf { daily[it] ?: 0L }
        val readDays = days.count { (daily[it] ?: 0L) > 0L }
        val avgDaily = if (readDays > 0) totalTime / readDays else 0L
        val bestDay = days.maxOfOrNull { daily[it] ?: 0L } ?: 0L
        val periodFinished = data.books.count { book ->
            ranked.any { it.first == book.name } &&
                book.getReadStatus() == BookStatus.FINISHED
        }

        val summaryTitle = when (period) {
            Period.DAY -> getString(R.string.rg_daily_overview)
            Period.WEEK -> getString(R.string.rg_weekly_overview)
            Period.MONTH -> getString(R.string.rg_monthly_overview)
            Period.YEAR -> getString(R.string.rg_yearly_overview)
            Period.ALL -> ""
        }
        addCard(summaryTitle, getString(R.string.rr_reading_data)) { card ->
            addSummaryGrid(card, listOf(
                getString(R.string.rg_total_read_time) to formatDuration(totalTime),
                getString(R.string.rg_total_books) to getString(R.string.rr_books_format, ranked.size),
                getString(R.string.rg_reading_days) to getString(R.string.rr_days_format, readDays),
                getString(R.string.rg_avg_daily_time) to formatDuration(avgDaily),
                getString(R.string.rg_finished_books) to getString(R.string.rr_books_format, periodFinished),
                getString(R.string.rg_heartbeat) to formatDuration(bestDay)
            ))
        }

        // 时间分布：凌晨/上午/下午/晚上（Readingo static_time_arrange）
        addTimeDistributionCard(data)

        when (period) {
            Period.DAY -> addHourlyChartCard(data)
            Period.WEEK -> {
                addCard(getString(R.string.rr_time_distribution)) { card ->
                    val chart = ReadDurationBarChartView(requireContext())
                    chart.layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, 150.dpToPx()).apply {
                        topMargin = 8.dpToPx()
                    }
                    chart.submit(days.map { weekdayLabel(it) to (daily[it] ?: 0L) })
                    chart.onBarClick = { _, value -> toastDuration(formatDuration(value)) }
                    card.addView(chart)
                }
            }
            Period.MONTH -> {
                addCard(getString(R.string.rg_activity_heatmap)) { card ->
                    val heat = ReadHeatmapView(requireContext())
                    card.addView(heat)
                    heat.submit(heatmapCells(daily))
                }
                addCard(getString(R.string.rr_calendar)) { card ->
                    val cal = ReadCalendarCardView(requireContext())
                    card.addView(cal)
                    cal.submit(YearMonth.from(referenceDate), daily, referenceDate)
                    cal.onDateClick = { date ->
                        period = Period.DAY
                        referenceDate = date
                        renderPeriodTabs()
                        render()
                    }
                }
            }
            Period.YEAR -> {
                addCard(getString(R.string.rg_yearly_heatmap)) { card ->
                    val heat = ReadHeatmapView(requireContext())
                    card.addView(heat)
                    heat.submit(heatmapCells(daily))
                }
                addCard(getString(R.string.rr_time_distribution)) { card ->
                    val chart = ReadDurationBarChartView(requireContext())
                    chart.layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, 150.dpToPx()).apply {
                        topMargin = 8.dpToPx()
                    }
                    val entries = (1..12).map { m ->
                        "${m}月" to daily.filterKeys { it.year == referenceDate.year && it.monthValue == m }.values.sum()
                    }
                    chart.submit(entries)
                    chart.onBarClick = { _, value -> toastDuration(formatDuration(value)) }
                    card.addView(chart)
                }
            }
            Period.ALL -> Unit
        }

        addTopBooksCard(ranked, data.books, displayOf, getString(R.string.rg_ranking), null)
    }

    private fun addSummaryGrid(card: LinearLayout, items: List<Pair<String, String>>) {
        val accent = accentColor()
        val summary = summaryColor()
        val grid = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                topMargin = 12.dpToPx()
            }
        }
        for (row in 0 until 2) {
            val line = LinearLayout(requireContext()).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                    if (row == 1) topMargin = 16.dpToPx()
                }
            }
            for (col in 0 until 3) {
                val (label, value) = items[row * 3 + col]
                val cell = LinearLayout(requireContext()).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
                }
                cell.addView(tv(label, 11f, summary))
                cell.addView(tv(value, 15f, accent, true, topMarginDp = 4))
                line.addView(cell)
            }
            grid.addView(line)
        }
        card.addView(grid)
    }

    private fun addTimeDistributionCard(data: StatsData) {
        val slots = listOf(
            "凌晨 0:00~6:00" to 0,
            "上午 6:00~12:00" to 1,
            "下午 12:00~18:00" to 2,
            "晚上 18:00~24:00" to 3
        )
        val totals = LongArray(4)
        data.sessions.forEach { s ->
            val hour = java.time.Instant.ofEpochMilli(s.start)
                .atZone(ZoneId.systemDefault()).toLocalTime().hour
            totals[hour / 6] += s.duration
        }
        val sum = totals.sum()
        addCard(getString(R.string.rg_time_distribution), getString(R.string.rg_time_distribution_desc)) { card ->
            val list = LinearLayout(requireContext()).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                    topMargin = 10.dpToPx()
                }
            }
            slots.forEachIndexed { index, (label, _) ->
                val percent = if (sum > 0) (totals[index] * 100f / sum).roundToInt() else 0
                val valueText = if (sum > 0) "$percent% · ${formatDuration(totals[index])}"
                else getString(R.string.rg_no_data)
                val row = LinearLayout(requireContext()).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, 8.dpToPx(), 0, 8.dpToPx())
                }
                row.addView(tv(label, 12f, primaryColor()).apply {
                    layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
                })
                row.addView(tv(valueText, 12f, accentColor(), true))
                list.addView(row)
            }
            card.addView(list)
        }
    }

    private fun addHourlyChartCard(data: StatsData) {
        val hours = LongArray(24)
        data.sessions.forEach { s ->
            val hour = java.time.Instant.ofEpochMilli(s.start)
                .atZone(ZoneId.systemDefault()).toLocalTime().hour
            hours[hour] += s.duration
        }
        addCard(getString(R.string.rg_time_distribution)) { card ->
            val chart = ReadDurationBarChartView(requireContext())
            chart.layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, 150.dpToPx()).apply {
                topMargin = 8.dpToPx()
            }
            chart.submit((0..23).map { h ->
                (if (h % 6 == 0) "${h}时" else "") to hours[h]
            })
            card.addView(chart)
        }
    }

    // ==================== 排行（显示书名 + 点击直接进入阅读） ====================

    private fun addTopBooksCard(
        ranked: List<Pair<String, Long>>,
        books: List<Book>,
        displayOf: (String) -> String,
        title: String,
        subtitle: String?
    ) {
        if (ranked.isEmpty()) return
        val bookByName = books.associateBy { it.name }
        val maxTime = ranked.first().second.coerceAtLeast(1L)
        val accent = accentColor()
        val summary = summaryColor()
        addCard(title, subtitle) { card ->
            val list = LinearLayout(requireContext()).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                    topMargin = 8.dpToPx()
                }
            }
            ranked.take(10).forEachIndexed { index, (displayName, readTime) ->
                val book = bookByName[displayName]
                val row = LinearLayout(requireContext()).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(0, 8.dpToPx(), 0, 8.dpToPx())
                    layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
                }
                val top = LinearLayout(requireContext()).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                top.addView(tv((index + 1).toString(), 14f, if (index < 3) accent else summary, true).apply {
                    layoutParams = LinearLayout.LayoutParams(26.dpToPx(), WRAP_CONTENT)
                })
                val cover = ImageView(requireContext()).apply {
                    layoutParams = LinearLayout.LayoutParams(32.dpToPx(), 44.dpToPx()).apply {
                        marginEnd = 10.dpToPx()
                    }
                    scaleType = ImageView.ScaleType.CENTER_CROP
                }
                if (book != null) {
                    BookCover.load(requireContext(), book.getDisplayCover(), sourceOrigin = book.origin)
                        .into(cover)
                }
                top.addView(cover)
                val info = LinearLayout(requireContext()).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
                }
                info.addView(tv(displayName, 14f, primaryColor(), true))
                info.addView(tv(formatDuration(readTime), 12f, accent, true, topMarginDp = 2))
                val last = book?.let { dateFormatter.format(java.time.Instant.ofEpochMilli(it.durChapterTime).atZone(ZoneId.systemDefault()).toLocalDate()) }
                if (last != null) {
                    info.addView(tv("${getString(R.string.rg_last_read)} $last", 11f, summary, topMarginDp = 2))
                }
                top.addView(info)
                row.addView(top)
                val bar = ProgressBar(requireContext(), null, android.R.attr.progressBarStyleHorizontal).apply {
                    max = 100
                    progress = (readTime * 100 / maxTime).toInt().coerceIn(1, 100)
                    layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, 4.dpToPx()).apply {
                        topMargin = 6.dpToPx()
                    }
                    progressDrawable = roundedProgress(accent)
                }
                row.addView(bar)
                row.setOnClickListener {
                    if (book != null) openBook(book) else toastDuration(formatDuration(readTime))
                }
                list.addView(row)
            }
            card.addView(list)
        }
    }

    private fun openBook(book: Book) {
        val target = when {
            book.isAudio -> AudioPlayActivity::class.java
            book.isVideo -> VideoPlayerActivity::class.java
            !book.isLocal && book.isImage && AppConfig.showMangaUi -> ReadMangaActivity::class.java
            else -> ReadBookActivity::class.java
        }
        startActivity(Intent(requireContext(), target).apply {
            putExtra("bookUrl", book.bookUrl)
            putExtra("inBookshelf", true)
        })
    }

    // ==================== 工具方法 ====================

    private fun nameMapper(books: List<Book>): (String) -> String {
        val map = mutableMapOf<String, String>()
        books.forEach { book ->
            map[book.name] = book.name
            if (book.originName.isNotBlank()) map[book.originName] = book.name
            val urlName = runCatching { File(book.bookUrl).nameWithoutExtension }.getOrNull()
            if (!urlName.isNullOrBlank()) map[urlName] = book.name
        }
        return { raw: String ->
            map[raw] ?: map[raw.substringBeforeLast('.')] ?: raw
        }
    }

    private fun aggregateBookTimes(
        data: StatsData,
        p: Period,
        range: Pair<LocalDate, LocalDate>,
        displayOf: (String) -> String
    ): List<Pair<String, Long>> {
        val source = if (p == Period.ALL) {
            data.readShows.map { it.bookName to it.readTime }
        } else if (data.bookDaily.isNotEmpty()) {
            data.bookDaily.toList()
        } else {
            val startMs = range.first.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
            val endMs = range.second.atTime(LocalTime.MAX).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            data.readShows.filter { it.lastRead in startMs..endMs }.map { it.bookName to it.readTime }
        }
        return source.groupBy { displayOf(it.first) }
            .map { it.key to it.value.sumOf { pair -> pair.second } }
            .sortedByDescending { it.second }
    }

    private fun heatmapCells(daily: Map<LocalDate, Long>): List<ReadHeatmapCell> {
        val sunday = LocalDate.now().with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY))
        val monday = sunday.minusWeeks(25).with(DayOfWeek.MONDAY)
        return (0 until 182).map { i ->
            val date = monday.plusDays(i.toLong())
            ReadHeatmapCell(date, daily[date] ?: 0L)
        }
    }

    private fun addCard(title: String?, subtitle: String? = null, body: (LinearLayout) -> Unit) {
        val ctx = requireContext()
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = ContextCompat.getDrawable(ctx, R.drawable.bg_read_record_card)
            setPadding(16.dpToPx(), 16.dpToPx(), 16.dpToPx(), 16.dpToPx())
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                bottomMargin = 16.dpToPx()
            }
        }
        if (title != null) {
            val header = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            header.addView(tv(title, 16f, primaryColor(), true))
            card.addView(header)
        }
        if (subtitle != null) {
            card.addView(tv(subtitle, 12f, summaryColor(), topMarginDp = 4))
        }
        body(card)
        binding.llContent.addView(card)
    }

    private fun tv(
        text: String,
        sizeSp: Float,
        color: Int,
        bold: Boolean = false,
        topMarginDp: Int = 0
    ): TextView = TextView(requireContext()).apply {
        this.text = text
        textSize = sizeSp
        setTextColor(color)
        if (bold) paint.isFakeBoldText = true
        layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
            topMargin = topMarginDp.dpToPx()
        }
    }

    private fun roundedBg(color: Int, radiusDp: Float): GradientDrawable =
        GradientDrawable().apply {
            cornerRadius = radiusDp.dpToPx()
            setColor(color)
        }

    private fun roundedProgress(color: Int): android.graphics.drawable.Drawable {
        val bg = roundedBg(ColorUtils.blendColors(cardBgColor(), color, 0.15f), 3f)
        val fg = android.graphics.drawable.ClipDrawable(
            roundedBg(color, 3f), Gravity.START, android.graphics.drawable.ClipDrawable.HORIZONTAL
        )
        return android.graphics.drawable.LayerDrawable(arrayOf(bg, fg))
    }

    private fun accentColor() = ThemeStore.accentColor(requireContext())
    private fun primaryColor() = ContextCompat.getColor(requireContext(), R.color.primaryText)
    private fun summaryColor() = ContextCompat.getColor(requireContext(), R.color.tv_text_summary)
    private fun cardBgColor() = ContextCompat.getColor(requireContext(), R.color.background_card)
    private fun toastDuration(text: String) {
        android.widget.Toast.makeText(requireContext(), text, android.widget.Toast.LENGTH_SHORT).show()
    }

    private fun InstantOf(end: Long): LocalDate = java.time.Instant.ofEpochMilli(end)
        .atZone(ZoneId.systemDefault()).toLocalDate()

    private fun periodRange(): Pair<LocalDate, LocalDate> = when (period) {
        Period.DAY -> referenceDate to referenceDate
        Period.WEEK -> referenceDate.with(DayOfWeek.MONDAY) to referenceDate.with(DayOfWeek.SUNDAY)
        Period.MONTH -> referenceDate.withDayOfMonth(1) to referenceDate.withDayOfMonth(referenceDate.lengthOfMonth())
        Period.YEAR -> referenceDate.withDayOfYear(1) to referenceDate.withDayOfYear(referenceDate.lengthOfYear())
        Period.ALL -> LocalDate.MIN to LocalDate.MAX
    }

    private fun periodDays(range: Pair<LocalDate, LocalDate>): List<LocalDate> {
        if (period == Period.ALL) return emptyList()
        val days = mutableListOf<LocalDate>()
        var cursor = range.first
        while (!cursor.isAfter(range.second)) {
            days.add(cursor)
            cursor = cursor.plusDays(1)
        }
        return days
    }

    private fun periodTitle(range: Pair<LocalDate, LocalDate>): String = when (period) {
        Period.DAY -> referenceDate.format(DateTimeFormatter.ofPattern("yyyy年M月d日"))
        Period.WEEK -> "${range.first.monthValue}.${range.first.dayOfMonth} - ${range.second.monthValue}.${range.second.dayOfMonth}"
        Period.MONTH -> referenceDate.format(DateTimeFormatter.ofPattern("yyyy年M月"))
        Period.YEAR -> referenceDate.format(DateTimeFormatter.ofPattern("yyyy年"))
        Period.ALL -> ""
    }

    private fun weekdayLabel(date: LocalDate): String = when (date.dayOfWeek) {
        DayOfWeek.MONDAY -> "一"
        DayOfWeek.TUESDAY -> "二"
        DayOfWeek.WEDNESDAY -> "三"
        DayOfWeek.THURSDAY -> "四"
        DayOfWeek.FRIDAY -> "五"
        DayOfWeek.SATURDAY -> "六"
        DayOfWeek.SUNDAY -> "日"
    }

    private fun formatDuration(ms: Long): String {
        val minutes = ms / 60_000L
        val hours = minutes / 60L
        val rest = minutes % 60L
        return when {
            hours > 0 && rest > 0 -> getString(R.string.rr_hours_minutes_format, hours, rest)
            hours > 0 -> getString(R.string.rr_whole_hours_format, hours)
            else -> getString(R.string.rr_minutes_format, minutes)
        }
    }

    private fun formatDurationHMS(ms: Long): String {
        val totalSec = ms / 1000L
        val hours = totalSec / 3600L
        val minutes = (totalSec % 3600L) / 60L
        val seconds = totalSec % 60L
        return getString(R.string.rg_hours_minutes_seconds, hours, minutes, seconds)
    }

    private data class StatsData(
        val daily: Map<LocalDate, Long>,
        val allTime: Long,
        val books: List<Book>,
        val readShows: List<ReadRecordShow>,
        val bookDaily: Map<String, Long>,
        val sessions: List<ReadRecordDailyHelper.ReadSession>
    )

    companion object {
        private val dateFormatter = DateTimeFormatter.ISO_LOCAL_DATE
        private const val MATCH_PARENT = LinearLayout.LayoutParams.MATCH_PARENT
        private const val WRAP_CONTENT = LinearLayout.LayoutParams.WRAP_CONTENT
    }
}
