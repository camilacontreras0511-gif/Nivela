package com.nivela.app.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

object ReadingOrigin {
    const val MANUAL = "MANUAL"
    const val GD50 = "GD50"
}

object ReviewStatus {
    const val OK = "OK"
    const val NEEDS_REVIEW = "NEEDS_REVIEW"
    const val CONFLICT = "CONFLICT"
}

/**
 * Entidad Room para glucometrías manuales e importadas por BLE.
 *
 * Usa índice compuesto no-único en `(deviceId, sequenceNumber)` para soportar:
 * - Lecturas manuales con `deviceId = null` y `sequenceNumber = null`.
 * - Preservación del histórico cuando una secuencia BLE presenta conflicto
 *   (mismo `(deviceId, sequenceNumber)` con distinto valor o fecha base).
 */
@Entity(
    tableName = "glucose_readings",
    indices = [Index(value = ["deviceId", "sequenceNumber"])],
)
data class GlucoseReadingEntity(
    @PrimaryKey
    val id: String,
    val deviceId: String? = null,
    val sequenceNumber: Int? = null,
    val valueMgDl: Int? = null,
    /** Fecha/hora ISO-8601 reportada por el glucómetro (inmutable en importaciones BLE). */
    val originalTimestamp: String? = null,
    /** Fecha/hora ISO-8601 efectiva, inicialmente igual a [originalTimestamp] y editable por la usuaria. */
    val effectiveTimestamp: String? = null,
    /** Momento real (epoch ms) en que se descargó o registró la lectura. */
    val importedAt: Long,
    val origin: String = ReadingOrigin.MANUAL,
    val moment: String? = null,
    val note: String = "",
    val mealId: String? = null,
    val mealTitle: String? = null,
    val sampleType: Int? = null,
    val sampleLocation: Int? = null,
    val timeOffsetMinutes: Int? = null,
    val reviewStatus: String = ReviewStatus.OK,
    val reviewReason: String? = null,
)
