package io.legado.app.help

import android.content.Context
import android.content.Context
import splitties.init.appCtx
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * F10: 阅读时长按自然日累计（热力图数据源），存独立 SharedPreferences，免数据库迁移。
 */
object ReadRecordDailyHelper {

    private const val PREF_NAME = "read_record_daily"
    private val dateFormatter = DateTimeFormatter.ISO_LOCAL_DATE

    private fun prefs() = appCtx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    fun record(readTime: Long, timestamp: Long = System.currentTimeMillis()) {
        if (readTime <= 0L) return
        val dateKey = Instant.ofEpochMilli(timestamp)
            .atZone(ZoneId.systemDefault())
            .toLocalDate()
            .format(dateFormatter)
        synchronized(this) {
            val total = prefs().getLong(dateKey, 0L) + readTime
            prefs().edit().putLong(dateKey, total).apply()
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
}
