package io.legado.app.help

import android.content.Context
import splitties.init.appCtx
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * F10: 阅读时长按自然日累计（热力图 / MD3 阅读总览数据源），
 * 存独立 SharedPreferences，免数据库迁移。
 */
object ReadRecordDailyHelper {

    private const val PREF_NAME = "read_record_daily"
    private const val BOOK_PREF_NAME = "read_record_book_daily"
    private const val KEY_SEPARATOR = "|"
    private val dateFormatter = DateTimeFormatter.ISO_LOCAL_DATE

    private fun prefs() = appCtx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
    private fun bookPrefs() = appCtx.getSharedPreferences(BOOK_PREF_NAME, Context.MODE_PRIVATE)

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

    private fun dateKey(timestamp: Long): String = Instant.ofEpochMilli(timestamp)
        .atZone(ZoneId.systemDefault())
        .toLocalDate()
        .format(dateFormatter)
}
