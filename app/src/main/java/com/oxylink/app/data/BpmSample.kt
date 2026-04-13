package com.oxylink.app.data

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

data class BpmStatsRow(
    val minBpm: Float?,
    val maxBpm: Float?,
    val avgBpm: Double?,
    val count: Int
)

data class DailyBpmRow(
    val bucketLabel: String,
    val minBpm: Float,
    val maxBpm: Float,
    val avgBpm: Double,
    val count: Int
)

data class WeeklyBpmRow(
    val bucketLabel: String,
    val minBpm: Float,
    val maxBpm: Float,
    val avgBpm: Double,
    val count: Int
)

@Dao
interface BpmDao {
    @Query("SELECT * FROM bpm_samples ORDER BY timestamp DESC LIMIT :limit")
    fun latest(limit: Int = 50): Flow<List<BpmSample>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(sample: BpmSample)

    @Query(
        """
        SELECT
            MIN(bpm) AS minBpm,
            MAX(bpm) AS maxBpm,
            AVG(bpm) AS avgBpm,
            COUNT(*) AS count
        FROM bpm_samples
        WHERE timestamp BETWEEN :startMs AND :endMs
          AND confidence >= :minConfidence
        """
    )
    fun statsBetween(startMs: Long, endMs: Long, minConfidence: Float): Flow<BpmStatsRow>

    @Query(
        """
        SELECT
            strftime('%Y-%m-%d', datetime(timestamp / 1000, 'unixepoch', 'localtime')) AS bucketLabel,
            MIN(bpm) AS minBpm,
            MAX(bpm) AS maxBpm,
            AVG(bpm) AS avgBpm,
            COUNT(*) AS count
        FROM bpm_samples
        WHERE timestamp BETWEEN :startMs AND :endMs
          AND confidence >= :minConfidence
        GROUP BY bucketLabel
        ORDER BY bucketLabel ASC
        """
    )
    fun dailyStatsBetween(startMs: Long, endMs: Long, minConfidence: Float): Flow<List<DailyBpmRow>>

    @Query(
        """
        SELECT
            strftime('%Y-W%W', datetime(timestamp / 1000, 'unixepoch', 'localtime')) AS bucketLabel,
            MIN(bpm) AS minBpm,
            MAX(bpm) AS maxBpm,
            AVG(bpm) AS avgBpm,
            COUNT(*) AS count
        FROM bpm_samples
        WHERE timestamp BETWEEN :startMs AND :endMs
          AND confidence >= :minConfidence
        GROUP BY bucketLabel
        ORDER BY bucketLabel ASC
        """
    )
    fun weeklyStatsBetween(startMs: Long, endMs: Long, minConfidence: Float): Flow<List<WeeklyBpmRow>>
}

@Database(entities = [BpmSample::class], version = 2, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun bpmDao(): BpmDao
}