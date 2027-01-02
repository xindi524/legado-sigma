package io.legado.app.ui.main.readrecord

import android.content.res.ColorStateList
import android.net.Uri
import android.os.Bundle
import android.view.View
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.lifecycleScope
import com.bumptech.glide.Glide
import io.legado.app.R
import io.legado.app.base.BaseFragment
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.ReadRecordShow
import io.legado.app.databinding.FragmentReadRecordBinding
import io.legado.app.help.book.BookStatus
import io.legado.app.help.book.getReadStatus
import io.legado.app.help.config.AppConfig
import io.legado.app.lib.theme.ThemeStore
import io.legado.app.ui.main.MainFragmentInterface
import io.legado.app.ui.widget.ReadHeatmapCell
import io.legado.app.utils.viewbindingdelegate.viewBinding
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters

/**
 * F10: 阅读记录总览（MD3 总/年/月/周/日 + 顶部头像阅读目标 + 阅读热力图）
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
        pbGoal.progressTintList = ColorStateList.valueOf(ThemeStore.accentColor(requireContext()))
        rgPeriod.setOnCheckedChangeListener { _, checkedId ->
            period = when (checkedId) {
                R.id.rb_day -> Period.DAY
                R.id.rb_week -> Period.WEEK
                R.id.rb_month -> Period.MONTH
                R.id.rb_year -> Period.YEAR
                else -> Period.ALL
            }
            referenceDate = LocalDate.now()
            loadData()
        }
        tvPrev.setOnClickListener { shiftDate(-1) }
        tvNext.setOnClickListener { shiftDate(1) }
        llGoal.setOnClickListener { showGoalAlert() }
        ivAvatar.setOnClickListener { pickAvatar.launch("image/*") }
        hvRead.onCellClick = { cell ->
            tvHeatmapTip.text = "${cell.date.format(DateTimeFormatter.ISO_LOCAL_DATE)}　${formatDuration(cell.readTime)}"
        }
        upAvatar()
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
        loadData()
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
            hint = "每日阅读目标（分钟）"
            setText(AppConfig.readGoalMinutes.toString())
            setSelection(text.length)
            setPadding(padding, padding / 2, padding, 0)
        }
        AlertDialog.Builder(requireContext())
            .setTitle("阅读目标")
            .setView(editView)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val minutes = editView.text?.toString()?.toIntOrNull() ?: 0
                if (minutes > 0) {
                    AppConfig.readGoalMinutes = minutes
                    loadData()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun loadData() {
        viewLifecycleOwner.lifecycleScope.launch {
            val data = withContext(IO) {
                val daily = appDb.readRecordDailyDao.all.associate {
                    LocalDate.parse(it.date) to it.readTime
                }
                val allTime = appDb.readRecordDao.allTime
                val books = appDb.bookDao.all
                val ranking = appDb.readRecordDao.allShow.take(5)
                RecordData(daily, allTime, books, ranking)
            }
            render(data)
        }
    }

    private fun render(data: RecordData) {
        val daily = data.daily
        val todayTime = daily[LocalDate.now()] ?: 0L
        val goalMs = AppConfig.readGoalMinutes * 60_000L
        val todayMinutes = (todayTime / 60_000f).roundToInt()
        binding.tvGoalProgress.text = "今日 $todayMinutes 分钟 / 目标 ${AppConfig.readGoalMinutes} 分钟"
        binding.pbGoal.progress = if (goalMs > 0) (todayTime * 100 / goalMs).toInt().coerceIn(0, 100) else 0

        val range = periodRange()
        val startTime = if (period == Period.ALL) {
            data.allTime
        } else {
            val (start, end) = range
            daily.filterKeys { it >= start && it <= end }.values.sum()
        }
        val days = if (period == Period.ALL) {
            daily.count { it.value > 0 }
        } else {
            val (start, end) = range
            daily.count { it.key >= start && it.key <= end && it.value > 0 }
        }
        binding.tvPeriodDate.text = periodTitle(range)
        binding.tvPeriodTime.text = formatDuration(startTime)
        binding.tvPeriodDays.text = "阅读天数 $days 天"
        val finished = data.books.count { it.getReadStatus() == BookStatus.FINISHED }
        val reading = data.books.count { it.getReadStatus() == BookStatus.READING }
        binding.tvBooksStat.text = "书架 ${data.books.size} 本 · 已读完 $finished 本 · 在读 $reading 本"

        // 最近 26 周热力图（从本周一起，每列一周共 182 天）
        val sunday = LocalDate.now().with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY))
        val monday = sunday.minusWeeks(25).with(DayOfWeek.MONDAY)
        val cells = (0 until 182).map { i ->
            val date = monday.plusDays(i.toLong())
            ReadHeatmapCell(date, daily[date] ?: 0L)
        }
        binding.hvRead.submit(cells)
        binding.tvHeatmapTip.text = "点击色块查看当天阅读时长"

        binding.tvTopBooks.text = if (data.ranking.isEmpty()) {
            "暂无阅读记录"
        } else {
            data.ranking.joinToString("\n") { "${it.bookName} · ${formatDuration(it.readTime)}" }
        }
        val navAlpha = if (period == Period.ALL) 0.4f else 1f
        binding.tvPrev.alpha = navAlpha
        binding.tvNext.alpha = navAlpha
    }

    private fun periodRange(): Pair<LocalDate, LocalDate> = when (period) {
        Period.DAY -> referenceDate to referenceDate
        Period.WEEK -> referenceDate.with(DayOfWeek.MONDAY) to referenceDate.with(DayOfWeek.SUNDAY)
        Period.MONTH -> referenceDate.withDayOfMonth(1) to referenceDate.withDayOfMonth(referenceDate.lengthOfMonth())
        Period.YEAR -> referenceDate.withDayOfYear(1) to referenceDate.withDayOfYear(referenceDate.lengthOfYear())
        Period.ALL -> LocalDate.MIN to LocalDate.MAX
    }

    private fun periodTitle(range: Pair<LocalDate, LocalDate>): String = when (period) {
        Period.DAY -> referenceDate.format(DateTimeFormatter.ofPattern("yyyy年M月d日"))
        Period.WEEK -> "${range.first.monthValue}月${range.first.dayOfMonth}日 - ${range.second.monthValue}月${range.second.dayOfMonth}日"
        Period.MONTH -> referenceDate.format(DateTimeFormatter.ofPattern("yyyy年M月"))
        Period.YEAR -> referenceDate.format(DateTimeFormatter.ofPattern("yyyy年"))
        Period.ALL -> "全部记录"
    }

    private fun formatDuration(ms: Long): String {
        val minutes = ms / 60_000L
        val hours = minutes / 60L
        val rest = minutes % 60L
        return when {
            hours > 0 && rest > 0 -> "$hours小时$rest分钟"
            hours > 0 -> "$hours小时"
            minutes > 0 -> "$minutes分钟"
            else -> "0分钟"
        }
    }

    private data class RecordData(
        val daily: Map<LocalDate, Long>,
        val allTime: Long,
        val books: List<Book>,
        val ranking: List<ReadRecordShow>
    )
}
