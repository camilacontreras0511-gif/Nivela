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
import org.junit.Assert.assertFalse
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

        override suspend fun findByDeviceAndMeasurement(
            deviceId: String,
            originalTimestamp: String,
            valueMgDl: Int,
        ): GlucoseReadingEntity? =
            items.value.firstOrNull {
                it.deviceId == deviceId &&
                    it.originalTimestamp == originalTimestamp &&
                    it.valueMgDl == valueMgDl
            }

        override suspend fun findNeedsReviewByReason(
            deviceId: String,
            reviewReason: String,
        ): GlucoseReadingEntity? =
            items.value.firstOrNull {
                it.deviceId == deviceId &&
                    it.reviewStatus == ReviewStatus.NEEDS_REVIEW &&
                    it.reviewReason == reviewReason
            }

        override suspend fun hasValidReadingsForDevice(deviceId: String): Boolean =
            items.value.any { it.deviceId == deviceId && it.reviewStatus == ReviewStatus.OK }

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
    fun `desplazamiento de sequenceNumber +1 en GD50 inserta solo la toma nueva sin falsos conflictos ni duplicados`() = runBlocking {
        val dao = FakeGlucoseReadingDao()
        var now = 2_000L
        val repo = GlucoseReadingRepository(dao, clockMillis = { now += 100; now })
        val device = "C0:26:DA:3E:FF:65"

        val t1 = LocalDateTime.of(2026, 2, 25, 10, 14, 0) // seq 131 -> luego 132
        val t2 = LocalDateTime.of(2026, 2, 23, 22, 18, 0) // seq 132 -> luego 133
        val t3 = LocalDateTime.of(2026, 2, 23, 0, 48, 0)  // seq 133 -> luego 134
        val tNew = LocalDateTime.of(2026, 2, 25, 14, 30, 0) // nueva toma en seq 131

        assertFalse(repo.hasSyncedDevice(device))

        // Primera sincronización: 3 lecturas iniciales
        assertTrue(repo.importBleResult(device, validResult(131, 112, t1)) is GlucoseReadingRepository.BleImportOutcome.Inserted)
        assertTrue(repo.importBleResult(device, validResult(132, 272, t2)) is GlucoseReadingRepository.BleImportOutcome.Inserted)
        assertTrue(repo.importBleResult(device, validResult(133, 182, t3)) is GlucoseReadingRepository.BleImportOutcome.Inserted)
        assertTrue(repo.hasSyncedDevice(device))

        // Segunda sincronización tras tomar 1 lectura nueva:
        // todas las lecturas previas se desplazaron +1 en sequenceNumber.
        val sync2Outcomes = listOf(
            repo.importBleResult(device, validResult(131, 128, tNew)), // nueva en índice bajo
            repo.importBleResult(device, validResult(132, 112, t1)),   // desplazada (antes 131)
            repo.importBleResult(device, validResult(133, 272, t2)),   // desplazada (antes 132)
            repo.importBleResult(device, validResult(134, 182, t3)),   // desplazada (antes 133)
        )

        val inserted = sync2Outcomes.filterIsInstance<GlucoseReadingRepository.BleImportOutcome.Inserted>()
        val duplicates = sync2Outcomes.filterIsInstance<GlucoseReadingRepository.BleImportOutcome.DuplicateIgnored>()
        val conflicts = sync2Outcomes.filterIsInstance<GlucoseReadingRepository.BleImportOutcome.ConflictRecorded>()

        assertEquals(1, inserted.size)
        assertEquals(128, inserted.first().reading.valueMgDl)
        assertEquals(tNew.toString(), inserted.first().reading.originalTimestamp)
        assertEquals(3, duplicates.size)
        assertEquals(0, conflicts.size)

        val allValid = repo.observeValidReadings().first()
        assertEquals(4, allValid.size)
        assertEquals(0, repo.observeReadingsNeedingReview().first().size)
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

        // Reimportar el mismo error es idempotente
        val duplicateReview = repo.importBleResult(device, needsReview)
        assertTrue(duplicateReview is GlucoseReadingRepository.BleImportOutcome.DuplicateIgnored)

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
