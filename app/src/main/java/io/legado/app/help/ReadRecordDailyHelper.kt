package io.legado.app.help

import android.content.Context
import splitties.init.appCtx
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * F10: 阅读时长按自然日累计（热力图 / 统计页数据源），
 * 另记录会话片段用于「阅读心跳 / 时段分布」等 Readingo 风格统计。
 * 存独立 SharedPreferences，免数据库迁移。
 */
object ReadRecordDailyHelper {

    private const val PREF_NAME = "read_record_daily"
    private const val BOOK_PREF_NAME = "read_record_book_daily"
    private const val SESSION_PREF_NAME = "read_record_sessions"
    private const val KEY_SEPARATOR = "|"
    private const val FIELD_SEPARATOR = "\t"
    private val dateFormatter = DateTimeFormatter.ISO_LOCAL_DATE

    data class ReadSession(
        val bookName: String,
        val start: Long,
        val end: Long,
        val duration: Long
    )

    private fun prefs() = appCtx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
    private fun bookPrefs() = appCtx.getSharedPreferences(BOOK_PREF_NAME, Context.MODE_PRIVATE)
    private fun sessionPrefs() = appCtx.getSharedPreferences(SESSION_PREF_NAME, Context.MODE_PRIVATE)

    fun record(readTime: Long, timestamp: Long = System.currentTimeMillis()) {
        val dateKey = dateKey(timestamp)
        synchronized(this) {
            val total = prefs().getLong(dateKey, 0L) + readTime
            prefs().edit().putLong(dateKey, total).apply()
        }
    }

    /** 同时记录按日总时长与「书名 × 日期」时长，供周期排行使用 */
    fun record(bookName: String, readTime: Long, timestamp: Long = System.currentTimeMillis()) {
        if (readTime <= 0L) return
        val dateKey = dateKey(timestamp)
        synchronized(this) {
            val total = prefs().getLong(dateKey, 0L) + readTime
            val bookKey = dateKey + KEY_SEPARATOR + bookName
            val bookTotal = bookPrefs().getLong(bookKey, 0L) + readTime
            prefs().edit().putLong(dateKey, total).apply()
            bookPrefs().edit().putLong(bookKey, bookTotal).apply()
        }
    }

    /** 记录一次阅读会话（由 ReadBook.upReadTime 按片段调用） */
    fun recordSession(bookName: String, start: Long, end: Long, duration: Long) {
        if (duration <= 0L) return
        val cleanName = bookName.replace(FIELD_SEPARATOR, " ").replace("\n", " ")
        val dateKey = dateKey(end)
        synchronized(this) {
            val lines = sessionPrefs().getString(dateKey, "").orEmpty()
                .split("\n").filter { it.isNotBlank() }.toMutableList()
            lines.add(listOf(cleanName, start.toString(), end.toString(), duration.toString())
                .joinToString(FIELD_SEPARATOR))
            // 单日上限 300 条，防止 SharedPreferences 膨胀
            val trimmed = if (lines.size > 300) lines.takeLast(300) else lines
            sessionPrefs().edit().putString(dateKey, trimmed.joinToString("\n")).apply()
            pruneOldSessions()
        }
    }

    fun getSessions(startDate: LocalDate, endDate: LocalDate): List<ReadSession> {
        synchronized(this) {
            val result = mutableListOf<ReadSession>()
            for ((key, value) in sessionPrefs().all) {
                val date = runCatching { LocalDate.parse(key, dateFormatter) }.getOrNull() ?: continue
                if (date < startDate || date > endDate) continue
                val text = value as? String ?: continue
                for (line in text.split("\n")) {
                    val parts = line.split(FIELD_SEPARATOR)
                    if (parts.size != 4) continue
                    val start = parts[1].toLongOrNull() ?: continue
                    val end = parts[2].toLongOrNull() ?: continue
                    val duration = parts[3].toLongOrNull() ?: continue
                    result.add(ReadSession(parts[0], start, end, duration))
                }
            }
            return result.sortedBy { it.end }
        }
    }

    fun getAll(): Map<LocalDate, Long> {
        synchronized(this) {
            val result = mutableMapOf<LocalDate, Long>()
            for ((key, value) in prefs().all) {
                val date = runCatching { LocalDate.parse(key, dateFormatter) }.getOrNull() ?: continue
                if (value is Long && value > 0L) {
                    result[date] = value
                }
            }
            return result
        }
    }

    /** 周期内每本书的累计阅读时长（明细从新版开始积累） */
    fun getBookTimes(start: LocalDate, end: LocalDate): Map<String, Long> {
        synchronized(this) {
            val result = mutableMapOf<String, Long>()
            for ((key, value) in bookPrefs().all) {
                if (value !is Long || value <= 0L) continue
                val sep = key.indexOf(KEY_SEPARATOR)
                if (sep <= 0) continue
                val date = runCatching { LocalDate.parse(key.substring(0, sep), dateFormatter) }.getOrNull()
                    ?: continue
                if (date < start || date > end) continue
                val bookName = key.substring(sep + 1)
                result[bookName] = (result[bookName] ?: 0L) + value
            }
            return result
        }
    }

    private fun pruneOldSessions() {
        val cutoff = LocalDate.now().minusDays(400)
        val removeKeys = sessionPrefs().all.keys.filter { key ->
            runCatching { LocalDate.parse(key, dateFormatter).isBefore(cutoff) }.getOrDefault(false)
        }
        if (removeKeys.isNotEmpty()) {
            sessionPrefs().edit().apply { removeKeys.forEach { remove(it) } }.apply()
        }
    }

    private fun dateKey(timestamp: Long): String = Instant.ofEpochMilli(timestamp)
        .atZone(ZoneId.systemDefault())
        .toLocalDate()
        .format(dateFormatter)
}
