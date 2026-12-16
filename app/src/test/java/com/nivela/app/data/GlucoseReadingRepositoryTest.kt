package com.nivela.app.data

import com.nivela.app.Moment
import com.nivela.app.PreviewOrigin
import com.nivela.app.ble.protocol.Gd50PacketParser
import com.nivela.app.ble.protocol.SfloatDecoder
import java.time.LocalDateTime
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GlucoseReadingRepositoryTest {

    private class FakeGlucoseReadingDao : GlucoseReadingDao {
        private val items = MutableStateFlow<List<GlucoseReadingEntity>>(emptyList())

        override fun observeAll(): Flow<List<GlucoseReadingEntity>> =
            items.map { list -> list.sortedByDescending { it.importedAt } }

        override suspend fun findById(id: String): GlucoseReadingEntity? =
            items.value.firstOrNull { it.id == id }

        override suspend fun findByDeviceAndSequence(
            deviceId: String,
            sequenceNumber: Int,
        ): List<GlucoseReadingEntity> =
            items.value
                .filter { it.deviceId == deviceId && it.sequenceNumber == sequenceNumber }
                .sortedBy { it.importedAt }

        override suspend fun insert(reading: GlucoseReadingEntity) {
            check(items.value.none { it.id == reading.id }) { "Duplicate PK ${reading.id}" }
            items.value = items.value + reading
        }

        override suspend fun updateUserFields(
            id: String,
            effectiveTimestamp: String?,
            moment: String?,
            note: String,
            mealId: String?,
            mealTitle: String?,
        ): Int {
            var updated = 0
            items.value = items.value.map { current ->
                if (current.id == id) {
                    updated += 1
                    current.copy(
                        effectiveTimestamp = effectiveTimestamp,
                        moment = moment,
                        note = note,
                        mealId = mealId,
                        mealTitle = mealTitle,
                    )
                } else {
                    current
                }
            }
            return updated
        }

        override suspend fun getMaxSequenceNumber(deviceId: String): Int? =
            items.value.filter { it.deviceId == deviceId }.mapNotNull { it.sequenceNumber }.maxOrNull()
    }

    private fun validResult(
        seq: Int,
        glucoseMgDl: Int,
        time: LocalDateTime,
    ): Gd50PacketParser.ParseResult.Valid =
        Gd50PacketParser.ParseResult.Valid(
            Gd50PacketParser.ParsedGlucoseMeasurement(
                sequenceNumber = seq,
                baseTime = time,
                deviceTime = time,
                timeOffsetMinutes = 0,
                glucoseMgDl = glucoseMgDl,
                unit = SfloatDecoder.GlucoseUnit.KG_PER_L,
                sampleType = 1,
                sampleLocation = 1,
                sensorStatusAnnunciation = null,
                contextFollows = false,
            ),
        )

    @Test
    fun `insercion manual y updateUserFields preservan originalTimestamp inmutable`() = runBlocking {
        val dao = FakeGlucoseReadingDao()
        var now = 1_000L
        val repo = GlucoseReadingRepository(dao, clockMillis = { now++ })

        val original = LocalDateTime.of(2026, 2, 25, 10, 14, 0)
        val created = repo.insertManual(valueMgDl = 115, recordedAt = original)

        val editedTime = LocalDateTime.of(2026, 2, 25, 10, 30, 0)
        val updated = repo.updateUserFields(
            id = created.id,
            effectiveAt = editedTime,
            moment = Moment.AFTER_BREAKFAST,
            note = "Arepa con queso",
            mealId = "meal-1",
            mealTitle = "Desayuno",
        )
        assertTrue(updated)

        val valid = repo.observeValidReadings().first()
        assertEquals(1, valid.size)
        val reading = valid.first()
        assertEquals(115, reading.value)
        assertEquals(original, reading.originalAt)
        assertEquals(editedTime, reading.effectiveAt)
        assertEquals(Moment.AFTER_BREAKFAST, reading.moment)
        assertEquals("Arepa con queso", reading.note)
        assertEquals(PreviewOrigin.MANUAL, reading.origin)
    }

    @Test
    fun `importacion BLE deduplica por deviceId y sequenceNumber cuando valor y fecha coinciden`() = runBlocking {
        val dao = FakeGlucoseReadingDao()
        var now = 2_000L
        val repo = GlucoseReadingRepository(dao, clockMillis = { now += 100; now })
        val device = "C0:26:DA:3E:FF:65"
        val time = LocalDateTime.of(2026, 2, 25, 10, 14, 0)

        val first = repo.importBleResult(device, validResult(seq = 131, glucoseMgDl = 112, time = time))
        assertTrue(first is GlucoseReadingRepository.BleImportOutcome.Inserted)

        val duplicate = repo.importBleResult(device, validResult(seq = 131, glucoseMgDl = 112, time = time))
        assertTrue(duplicate is GlucoseReadingRepository.BleImportOutcome.DuplicateIgnored)

        assertEquals(1, repo.observeValidReadings().first().size)
        assertEquals(0, repo.observeReadingsNeedingReview().first().size)
    }

    @Test
    fun `conflicto en misma secuencia guarda CONFLICT sin sobrescribir el registro original`() = runBlocking {
        val dao = FakeGlucoseReadingDao()
        var now = 3_000L
        val repo = GlucoseReadingRepository(dao, clockMillis = { now += 100; now })
        val device = "C0:26:DA:3E:FF:65"
        val time = LocalDateTime.of(2026, 2, 25, 10, 14, 0)

        val first = repo.importBleResult(device, validResult(seq = 131, glucoseMgDl = 112, time = time))
        val originalId = (first as GlucoseReadingRepository.BleImportOutcome.Inserted).reading.id

        // Misma secuencia 131 pero valor distinto (140 mg/dL)
        val conflict = repo.importBleResult(device, validResult(seq = 131, glucoseMgDl = 140, time = time))
        assertTrue(conflict is GlucoseReadingRepository.BleImportOutcome.ConflictRecorded)
        assertEquals(originalId, (conflict as GlucoseReadingRepository.BleImportOutcome.ConflictRecorded).existingId)

        // El registro original sigue intacto en lecturas válidas
        val valid = repo.observeValidReadings().first()
        assertEquals(1, valid.size)
        assertEquals(112, valid.first().value)

        // El conflicto queda expuesto por separado en revisión
        val review = repo.observeReadingsNeedingReview().first()
        assertEquals(1, review.size)
        assertEquals(ReviewStatus.CONFLICT, review.first().reviewStatus)
        assertEquals(140, review.first().valueMgDl)
    }

    @Test
    fun `lectura BLE NeedsReview nunca se convierte a 0 ni a fecha actual y se separa de PreviewReading`() = runBlocking {
        val dao = FakeGlucoseReadingDao()
        val repo = GlucoseReadingRepository(dao, clockMillis = { 5_000L })
        val device = "C0:26:DA:3E:FF:65"

        val needsReview = Gd50PacketParser.ParseResult.NeedsReview(
            reason = Gd50PacketParser.ReviewReason.INVALID_SFLOAT_SPECIAL,
            sequenceNumber = 134,
            detail = "SFLOAT NaN",
        )

        val outcome = repo.importBleResult(device, needsReview)
        assertTrue(outcome is GlucoseReadingRepository.BleImportOutcome.NeedsReviewRecorded)

        // No debe aparecer en PreviewReading
        assertEquals(0, repo.observeValidReadings().first().size)

        // Debe aparecer en revisión con valor y fechas nulos (nunca 0 ni hora actual)
        val reviewList = repo.observeReadingsNeedingReview().first()
        assertEquals(1, reviewList.size)
        val item = reviewList.first()
        assertEquals(ReviewStatus.NEEDS_REVIEW, item.reviewStatus)
        assertNull(item.valueMgDl)
        assertNull(item.originalTimestamp)
        assertNull(item.effectiveTimestamp)
        assertEquals(5_000L, item.importedAt)
    }
}
