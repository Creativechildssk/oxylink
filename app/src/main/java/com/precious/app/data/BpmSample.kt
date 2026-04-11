package com.precious.app.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow
import java.util.UUID

@Entity(tableName = "bpm_samples")
data class BpmSample(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val bpm: Float,
    val confidence: Float,
    val timestamp: Long,
    val spo2: Float? = null,
    val spo2Confidence: Float? = null,
    val tag: String? = null
)

@Dao
interface BpmDao {
    @Query("SELECT * FROM bpm_samples ORDER BY timestamp DESC LIMIT :limit")
    fun latest(limit: Int = 50): Flow<List<BpmSample>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(sample: BpmSample)
}

@Database(entities = [BpmSample::class], version = 2, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun bpmDao(): BpmDao
}
