package com.nivela.app.data

import com.nivela.app.Moment
import com.nivela.app.PreviewOrigin
import com.nivela.app.PreviewReading
import com.nivela.app.ble.protocol.Gd50PacketParser
import java.time.LocalDateTime
import java.time.format.DateTimeParseException
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

internal class GlucoseReadingRepository(
    private val dao: GlucoseReadingDao,
    private val clockMillis: () -> Long = { System.currentTimeMillis() },
    private val idGenerator: () -> String = { UUID.randomUUID().toString() },
) {

    sealed interface BleImportOutcome {
        data class Inserted(val reading: GlucoseReadingEntity) : BleImportOutcome
        data class DuplicateIgnored(val existingId: String) : BleImportOutcome
        data class ConflictRecorded(
            val reading: GlucoseReadingEntity,
            val existingId: String,
        ) : BleImportOutcome
        data class NeedsReviewRecorded(val reading: GlucoseReadingEntity) : BleImportOutcome
    }

    /**
     * Observa únicamente lecturas válidas (`ReviewStatus.OK` con valor > 0 y fechas válidas)
     * mapeadas de forma segura a [PreviewReading].
     */
    fun observeValidReadings(): Flow<List<PreviewReading>> =
        dao.observeAll().map { entities ->
            entities.mapNotNull(::toPreviewReadingOrNull)
        }

    /**
     * Observa lecturas en revisión (`NEEDS_REVIEW`, `CONFLICT`) o que no cumplen
     * los requisitos de mapeo seguro, separadas del listado normal.
     */
    fun observeReadingsNeedingReview(): Flow<List<GlucoseReadingEntity>> =
        dao.observeAll().map { entities ->
            entities.filter { entity ->
                entity.reviewStatus != ReviewStatus.OK || toPreviewReadingOrNull(entity) == null
            }
        }

    suspend fun insertManual(
        valueMgDl: Int,
        recordedAt: LocalDateTime,
        moment: Moment? = null,
        note: String = "",
        mealId: String? = null,
        mealTitle: String? = null,
    ): PreviewReading {
        require(valueMgDl > 0) { "El valor de glucosa debe ser mayor que cero." }
        val isoTime = recordedAt.toString()
        val entity = GlucoseReadingEntity(
            id = idGenerator(),
            deviceId = null,
            sequenceNumber = null,
            valueMgDl = valueMgDl,
            originalTimestamp = isoTime,
            effectiveTimestamp = isoTime,
            importedAt = clockMillis(),
            origin = ReadingOrigin.MANUAL,
            moment = moment?.name,
            note = note,
            mealId = mealId,
            mealTitle = mealTitle,
            reviewStatus = ReviewStatus.OK,
        )
        dao.insert(entity)
        return requireNotNull(toPreviewReadingOrNull(entity))
    }

    /**
     * Importa el resultado de [Gd50PacketParser.parse] aplicando:
     * - Deduplicación idempotente por `(deviceId, sequenceNumber)` cuando valor y fecha base coinciden.
     * - Detección de conflicto sin sobrescribir el registro original cuando difieren valor o fecha base.
     * - Registro separado en `NEEDS_REVIEW` cuando el paquete BLE es inválido (nunca 0 mg/dL ni hora actual).
     */
    suspend fun importBleResult(
        deviceId: String,
        parseResult: Gd50PacketParser.ParseResult,
    ): BleImportOutcome {
        return when (parseResult) {
            is Gd50PacketParser.ParseResult.NeedsReview -> {
                val reasonText = "${parseResult.reason.name}: ${parseResult.detail}"
                if (parseResult.sequenceNumber != null) {
                    val existing = dao.findByDeviceAndSequence(deviceId, parseResult.sequenceNumber)
                    val sameReview = existing.firstOrNull {
                        it.reviewStatus == ReviewStatus.NEEDS_REVIEW && it.reviewReason == reasonText
                    }
                    if (sameReview != null) {
                        return BleImportOutcome.DuplicateIgnored(sameReview.id)
                    }
                }
                val reviewEntity = GlucoseReadingEntity(
                    id = idGenerator(),
                    deviceId = deviceId,
                    sequenceNumber = parseResult.sequenceNumber,
                    valueMgDl = null,
                    originalTimestamp = null,
                    effectiveTimestamp = null,
                    importedAt = clockMillis(),
                    origin = ReadingOrigin.GD50,
                    reviewStatus = ReviewStatus.NEEDS_REVIEW,
                    reviewReason = reasonText,
                )
                dao.insert(reviewEntity)
                BleImportOutcome.NeedsReviewRecorded(reviewEntity)
            }

            is Gd50PacketParser.ParseResult.Valid -> {
                val m = parseResult.measurement
                val isoOriginal = m.deviceTime.toString()
                val existing = dao.findByDeviceAndSequence(deviceId, m.sequenceNumber)

                val identical = existing.firstOrNull {
                    it.valueMgDl == m.glucoseMgDl && it.originalTimestamp == isoOriginal
                }
                if (identical != null) {
                    return BleImportOutcome.DuplicateIgnored(identical.id)
                }

                val existingValidOrOther = existing.firstOrNull()
                if (existingValidOrOther != null) {
                    val conflictEntity = GlucoseReadingEntity(
                        id = idGenerator(),
                        deviceId = deviceId,
                        sequenceNumber = m.sequenceNumber,
                        valueMgDl = m.glucoseMgDl,
                        originalTimestamp = isoOriginal,
                        effectiveTimestamp = isoOriginal,
                        importedAt = clockMillis(),
                        origin = ReadingOrigin.GD50,
                        sampleType = m.sampleType,
                        sampleLocation = m.sampleLocation,
                        timeOffsetMinutes = m.timeOffsetMinutes,
                        reviewStatus = ReviewStatus.CONFLICT,
                        reviewReason = "Conflicto de secuencia con registro existente (${existingValidOrOther.id}).",
                    )
                    dao.insert(conflictEntity)
                    return BleImportOutcome.ConflictRecorded(
                        reading = conflictEntity,
                        existingId = existingValidOrOther.id,
                    )
                }

                val entity = GlucoseReadingEntity(
                    id = idGenerator(),
                    deviceId = deviceId,
                    sequenceNumber = m.sequenceNumber,
                    valueMgDl = m.glucoseMgDl,
                    originalTimestamp = isoOriginal,
                    effectiveTimestamp = isoOriginal,
                    importedAt = clockMillis(),
                    origin = ReadingOrigin.GD50,
                    sampleType = m.sampleType,
                    sampleLocation = m.sampleLocation,
                    timeOffsetMinutes = m.timeOffsetMinutes,
                    reviewStatus = ReviewStatus.OK,
                )
                dao.insert(entity)
                BleImportOutcome.Inserted(entity)
            }
        }
    }

    /**
     * Actualiza campos editables por la usuaria sin modificar nunca `originalTimestamp`.
     */
    suspend fun updateUserFields(
        id: String,
        effectiveAt: LocalDateTime,
        moment: Moment?,
        note: String,
        mealId: String?,
        mealTitle: String?,
    ): Boolean {
        val updatedRows = dao.updateUserFields(
            id = id,
            effectiveTimestamp = effectiveAt.toString(),
            moment = moment?.name,
            note = note,
            mealId = mealId,
            mealTitle = mealTitle,
        )
        return updatedRows > 0
    }

    suspend fun getMaxSequenceNumber(deviceId: String): Int? =
        dao.getMaxSequenceNumber(deviceId)

    companion object {
        internal fun toPreviewReadingOrNull(entity: GlucoseReadingEntity): PreviewReading? {
            if (entity.reviewStatus != ReviewStatus.OK) return null
            val value = entity.valueMgDl?.takeIf { it > 0 } ?: return null
            val originalAt = entity.originalTimestamp?.let(::parseLocalDateTimeOrNull) ?: return null
            val effectiveAt = entity.effectiveTimestamp?.let(::parseLocalDateTimeOrNull) ?: return null

            val origin = when (entity.origin) {
                ReadingOrigin.GD50 -> PreviewOrigin.GD50
                else -> PreviewOrigin.MANUAL
            }
            val moment = entity.moment?.let { name ->
                Moment.entries.firstOrNull { it.name == name }
            }

            return PreviewReading(
                id = entity.id,
                value = value,
                originalAt = originalAt,
                effectiveAt = effectiveAt,
                moment = moment,
                origin = origin,
                note = entity.note,
                mealId = entity.mealId,
                mealTitle = entity.mealTitle,
            )
        }

        private fun parseLocalDateTimeOrNull(raw: String): LocalDateTime? =
            try {
                LocalDateTime.parse(raw)
            } catch (_: DateTimeParseException) {
                null
            }
    }
}
