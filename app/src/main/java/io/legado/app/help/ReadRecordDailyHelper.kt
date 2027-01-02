package io.legado.app.help

import io.legado.app.data.appDb
import io.legado.app.data.entities.ReadRecordDaily
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** F10: 阅读时长按自然日累计，供阅读热力图与周期统计使用 */
object ReadRecordDailyHelper {

    private val dateFormatter = DateTimeFormatter.ISO_LOCAL_DATE

    fun record(readTime: Long, timestamp: Long = System.currentTimeMillis()) {
        if (readTime <= 0L) return
        val dateKey = Instant.ofEpochMilli(timestamp)
            .atZone(ZoneId.systemDefault())
            .toLocalDate()
            .format(dateFormatter)
        val current = appDb.readRecordDailyDao.get(dateKey)
        val total = (current?.readTime ?: 0L) + readTime
        appDb.readRecordDailyDao.insert(
            ReadRecordDaily(
                date = dateKey,
                readTime = total,
                updatedAt = timestamp
            )
        )
    }
}
