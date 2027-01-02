package io.legado.app.ui.main.readrecord

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.view.setPadding
import androidx.lifecycle.lifecycleScope
import com.bumptech.glide.Glide
import io.legado.app.R
import io.legado.app.base.BaseFragment
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.ReadRecordShow
import io.legado.app.databinding.FragmentReadRecordBinding
import io.legado.app.databinding.ItemReadRecordRankingBinding
import io.legado.app.help.ReadRecordDailyHelper
import io.legado.app.help.book.BookStatus
import io.legado.app.help.book.getReadStatus
import io.legado.app.help.config.AppConfig
import io.legado.app.lib.theme.ThemeStore
import io.legado.app.model.BookCover
import io.legado.app.ui.book.info.BookInfoActivity
import io.legado.app.ui.main.MainFragmentInterface
import io.legado.app.ui.widget.ReadHeatmapCell
import io.legado.app.utils.ColorUtils
import io.legado.app.utils.dpToPx
import io.legado.app.utils.startActivity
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
import java.time.temporal.TemporalAdjusters
import kotlin.math.roundToInt

/**
 * F10: MD3 阅读总览（日/周/月/年/总 + 柱状图 + 5 项阅读数据 + 热力图 + 排行 + 日历）
 * 顶端保留 ARC 风格头像与每日阅读目标。
 */
class ReadRecordFragment() : BaseFragment(R.layout.fragment_read_record), MainFragmentInterface {

    constructor(position: Int) : this() {
        arguments = Bundle().apply { putInt("position", position) }
    }

    override val position: Int? get() = arguments?.getInt("position")

    private val binding by viewBinding(FragmentReadRecordBinding::bind)

    private enum class Period { DAY, WEEK, MONTH, YEAR, ALL }

    private var period = Period.DAY
    private var referenceDate: LocalDate = LocalDate.now()
    private var currentData: RecordData? = null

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
        val tabs = listOf(tabDay, tabWeek, tabMonth, tabYear, tabAll)
        val periods = listOf(Period.DAY, Period.WEEK, Period.MONTH, Period.YEAR, Period.ALL)
        tabs.forEachIndexed { index, tab ->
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
        hvRead.onCellClick = { cell ->
            tvHeatmapTip.text = "${cell.date.format(dateFormatter)}　${formatDuration(cell.readTime)}"
        }
        barchart.onBarClick = { _, value ->
            tvHeatmapTip.text = formatDuration(value)
        }
        rcvCalendar.onDateClick = { date ->
            period = Period.DAY
            referenceDate = date
            renderPeriodTabs()
            render()
        }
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

    private fun upTheme() {
        val accent = ThemeStore.accentColor(requireContext())
        binding.run {
            (pbGoal.progressDrawable as? LayerDrawable)
                ?.findDrawableByLayerId(android.R.id.progress)
                ?.setTint(accent)
            listOf(icChart, icStats, icHeatmap, icRanking, icCalendar).forEach {
                it.setColorFilter(accent, android.graphics.PorterDuff.Mode.SRC_IN)
            }
            listOf(tvStatTime, tvStatDays, tvStatBooks, tvStatFinished, tvStatReading).forEach {
                it.setTextColor(accent)
            }
            val legends = listOf(legend0, legend1, legend2, legend3)
            hvRead.legendColors().forEachIndexed { index, color ->
                legends.getOrNull(index)?.setBackgroundColor(color)
            }
        }
        renderPeriodTabs()
    }

    private fun renderPeriodTabs() {
        val accent = ThemeStore.accentColor(requireContext())
        val primary = ContextCompat.getColor(requireContext(), R.color.primaryText)
        val tabs = listOf(binding.tabDay, binding.tabWeek, binding.tabMonth, binding.tabYear, binding.tabAll)
        val periods = listOf(Period.DAY, Period.WEEK, Period.MONTH, Period.YEAR, Period.ALL)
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

    private fun upAvatar() {
        val path = AppConfig.readRecordAvatar
        val avatarFile = if (path.isNullOrBlank()) null else File(path)
        if (avatarFile?.exists() == true) {
            Glide.with(binding.ivAvatar)
                .load(avatarFile)
                .circleCrop()
                .into(binding.ivAvatar)
        } else {
            Glide.with(binding.ivAvatar)
                .load(R.drawable.ic_read_record_default_avatar)
                .circleCrop()
                .into(binding.ivAvatar)
        }
    }

    private fun showGoalAlert() {
        val padding = (16 * resources.displayMetrics.density).toInt()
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

    private fun loadData() {
        viewLifecycleOwner.lifecycleScope.launch {
            val range = periodRange()
            val data = withContext(IO) {
                RecordData(
                    daily = ReadRecordDailyHelper.getAll(),
                    allTime = appDb.readRecordDao.allTime,
                    books = appDb.bookDao.all,
                    readShows = appDb.readRecordDao.allShow,
                    bookDaily = ReadRecordDailyHelper.getBookTimes(range.first, range.second)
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

        // MD3 日期导航与标题
        binding.tvPeriodDate.text = periodTitle(range)
        binding.btnPrev.isVisible = period != Period.ALL
        binding.btnNext.isVisible = period != Period.ALL

        // MD3 卡片 1：阅读时长分布（ALL 模式隐藏，与 MD3 一致）
        binding.cardChart.isVisible = period != Period.ALL
        if (period != Period.ALL) {
            binding.barchart.submit(chartEntries(range, daily))
        }

        // MD3 卡片 2：阅读数据 5 项
        val totalTime = if (period == Period.ALL) {
            data.allTime
        } else {
            periodDays(range).sumOf { daily[it] ?: 0L }
        }
        val readingDays = if (period == Period.ALL) {
            daily.count { it.value > 0L }
        } else {
            periodDays(range).count { (daily[it] ?: 0L) > 0L }
        }
        val bookNames = periodBookNames(data, range)
        val periodShelfBooks = data.books.filter { it.name in bookNames }
        val finishedCount = periodShelfBooks.count { it.getReadStatus() == BookStatus.FINISHED }
        val readingCount = periodShelfBooks.count { it.getReadStatus() == BookStatus.READING }
        binding.tvStatTime.text = formatDuration(totalTime)
        binding.tvStatDays.text = getString(R.string.rr_days_format, readingDays)
        binding.tvStatBooks.text = getString(R.string.rr_books_format, bookNames.size)
        binding.tvStatFinished.text = getString(R.string.rr_books_format, finishedCount)
        binding.tvStatReading.text = getString(R.string.rr_books_format, readingCount)

        // MD3 卡片 3：热力图（最近 26 周）
        val sunday = LocalDate.now().with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY))
        val monday = sunday.minusWeeks(25).with(DayOfWeek.MONDAY)
        val cells = (0 until 182).map { i ->
            val date = monday.plusDays(i.toLong())
            ReadHeatmapCell(date, daily[date] ?: 0L)
        }
        binding.hvRead.submit(cells)
        binding.tvHeatmapTip.text = getString(R.string.rr_heatmap_tip)

        // MD3 卡片 4：书籍阅读时长排行 Top 10
        renderRanking(data, range)

        // MD3 卡片 5：阅读日历（跟随当前参考日期所在月份）
        binding.rcvCalendar.submit(YearMonth.from(referenceDate), daily, referenceDate)
        upTheme()
    }

    private fun renderRanking(data: RecordData, range: Pair<LocalDate, LocalDate>) {
        val ranking = rankingEntries(data, range)
        binding.llRanking.removeAllViews()
        if (ranking.isEmpty()) {
            binding.cardRanking.isVisible = false
            return
        }
        binding.cardRanking.isVisible = true
        val booksByName = data.books.associateBy { it.name }
        val accent = ThemeStore.accentColor(requireContext())
        val secondary = ContextCompat.getColor(requireContext(), R.color.tv_text_summary)
        val inflater = LayoutInflater.from(requireContext())
        ranking.forEachIndexed { index, (bookName, readTime) ->
            val item = ItemReadRecordRankingBinding.inflate(inflater, binding.llRanking, false)
            item.tvRank.text = (index + 1).toString()
            item.tvRank.setTextColor(if (index < 3) accent else secondary)
            item.tvTime.text = formatDuration(readTime)
            item.tvTime.setTextColor(accent)
            val book = booksByName[bookName]
            item.tvName.text = bookName
            item.tvAuthor.text = book?.author.orEmpty()
            if (book != null) {
                BookCover.load(requireContext(), book.getDisplayCover(), sourceOrigin = book.origin)
                    .into(item.ivCover)
            }
            item.root.setOnClickListener {
                if (book != null) {
                    startActivity<BookInfoActivity> {
                        putExtra("name", book.name)
                        putExtra("author", book.author)
                    }
                } else {
                    binding.tvHeatmapTip.text = "${bookName}　${formatDuration(readTime)}"
                }
            }
            binding.llRanking.addView(item.root)
        }
    }

    private fun periodBookNames(data: RecordData, range: Pair<LocalDate, LocalDate>): Set<String> {
        if (period == Period.ALL) {
            return data.readShows.map { it.bookName }.toSet()
        }
        if (data.bookDaily.isNotEmpty()) {
            return data.bookDaily.keys
        }
        val startMs = range.first.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val endMs = range.second.atTime(LocalTime.MAX).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        return data.readShows.filter { it.lastRead in startMs..endMs }.map { it.bookName }.toSet()
    }

    private fun rankingEntries(data: RecordData, range: Pair<LocalDate, LocalDate>): List<Pair<String, Long>> {
        val source = if (period == Period.ALL) {
            data.readShows.map { it.bookName to it.readTime }
        } else if (data.bookDaily.isNotEmpty()) {
            data.bookDaily.toList()
        } else {
            val startMs = range.first.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
            val endMs = range.second.atTime(LocalTime.MAX).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            data.readShows.filter { it.lastRead in startMs..endMs }.map { it.bookName to it.readTime }
        }
        return source.sortedByDescending { it.second }.take(10)
    }

    private fun chartEntries(
        range: Pair<LocalDate, LocalDate>,
        daily: Map<LocalDate, Long>
    ): List<Pair<String, Long>> {
        val entries = mutableListOf<Pair<String, Long>>()
        if (period == Period.YEAR) {
            for (month in 1..12) {
                val sum = daily.filterKeys {
                    it.year == referenceDate.year && it.monthValue == month
                }.values.sum()
                entries.add("${month}月" to sum)
            }
            return entries
        }
        var cursor = range.first
        while (!cursor.isAfter(range.second)) {
            val label = when (period) {
                Period.DAY -> cursor.dayOfMonth.toString()
                Period.WEEK -> weekdayLabel(cursor)
                Period.MONTH -> if (cursor.dayOfMonth == 1 || cursor.dayOfMonth == 15 || cursor == range.second) {
                    cursor.dayOfMonth.toString()
                } else {
                    ""
                }
                else -> ""
            }
            entries.add(label to (daily[cursor] ?: 0L))
            cursor = cursor.plusDays(1)
        }
        return entries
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
        Period.ALL -> getString(R.string.period_all)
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

    private data class RecordData(
        val daily: Map<LocalDate, Long>,
        val allTime: Long,
        val books: List<Book>,
        val readShows: List<ReadRecordShow>,
        val bookDaily: Map<String, Long>
    )

    companion object {
        private val dateFormatter = DateTimeFormatter.ISO_LOCAL_DATE
    }
}
