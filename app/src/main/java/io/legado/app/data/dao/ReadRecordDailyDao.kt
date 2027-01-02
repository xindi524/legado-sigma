package io.legado.app.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import io.legado.app.data.entities.ReadRecordDaily

@Dao
interface ReadRecordDailyDao {

    @Query("SELECT * FROM readRecordDaily WHERE date = :date")
    fun get(date: String): ReadRecordDaily?

    @Query("SELECT * FROM readRecordDaily WHERE date >= :start AND date <= :end ORDER BY date")
    fun getBetween(start: String, end: String): List<ReadRecordDaily>

    @get:Query("SELECT * FROM readRecordDaily ORDER BY date")
    val all: List<ReadRecordDaily>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insert(vararg record: ReadRecordDaily)

    @Query("delete from readRecordDaily")
    fun clear()
}
