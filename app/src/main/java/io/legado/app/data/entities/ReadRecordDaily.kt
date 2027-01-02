package io.legado.app.data.entities

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/** F10: 按日累计阅读时长（热力图数据源） */
@Entity(tableName = "readRecordDaily")
data class ReadRecordDaily(
    @PrimaryKey
    var date: String = "",
    @ColumnInfo(defaultValue = "0")
    var readTime: Long = 0L,
    @ColumnInfo(defaultValue = "0")
    var updatedAt: Long = System.currentTimeMillis()
)
