package com.nivela.app.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface GlucoseReadingDao {

    @Query("SELECT * FROM glucose_readings ORDER BY importedAt DESC")
    fun observeAll(): Flow<List<GlucoseReadingEntity>>

    @Query("SELECT * FROM glucose_readings WHERE id = :id LIMIT 1")
    suspend fun findById(id: String): GlucoseReadingEntity?

    @Query(
        """
        SELECT * FROM glucose_readings
        WHERE deviceId = :deviceId
          AND originalTimestamp = :originalTimestamp
          AND valueMgDl = :valueMgDl
        LIMIT 1
        """,
    )
    suspend fun findByDeviceAndMeasurement(
        deviceId: String,
        originalTimestamp: String,
        valueMgDl: Int,
    ): GlucoseReadingEntity?

    @Query(
        """
        SELECT * FROM glucose_readings
        WHERE deviceId = :deviceId
          AND reviewStatus = 'NEEDS_REVIEW'
          AND reviewReason = :reviewReason
        LIMIT 1
        """,
    )
    suspend fun findNeedsReviewByReason(
        deviceId: String,
        reviewReason: String,
    ): GlucoseReadingEntity?

    @Query(
        """
        SELECT EXISTS(
            SELECT 1 FROM glucose_readings
            WHERE deviceId = :deviceId AND reviewStatus = 'OK'
        )
        """,
    )
    suspend fun hasValidReadingsForDevice(deviceId: String): Boolean

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(reading: GlucoseReadingEntity)

    /**
     * Actualiza únicamente los campos editables por la usuaria.
     * Nunca modifica `originalTimestamp`, `deviceId`, `sequenceNumber` ni `importedAt`.
     */
    @Query(
        """
        UPDATE glucose_readings
        SET effectiveTimestamp = :effectiveTimestamp,
            moment = :moment,
            note = :note,
            mealId = :mealId,
            mealTitle = :mealTitle
        WHERE id = :id
        """,
    )
    suspend fun updateUserFields(
        id: String,
        effectiveTimestamp: String?,
        moment: String?,
        note: String,
        mealId: String?,
        mealTitle: String?,
    ): Int

    @Query("SELECT MAX(sequenceNumber) FROM glucose_readings WHERE deviceId = :deviceId")
    suspend fun getMaxSequenceNumber(deviceId: String): Int?
}
