package com.nivela.app.ble.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EarlyStopTrackerTest {

    @Test
    fun `deshabilitado en primera sincronizacion nunca activa corte temprano`() {
        val tracker = EarlyStopTracker(enabled = false, consecutiveDuplicateThreshold = 5)

        repeat(10) {
            assertFalse(tracker.onDuplicateReading())
        }
        assertFalse(tracker.triggered)
        assertEquals(0, tracker.consecutiveDuplicates)
    }

    @Test
    fun `habilitado activa corte temprano exactamente al quinto duplicado consecutivo`() {
        val tracker = EarlyStopTracker(enabled = true, consecutiveDuplicateThreshold = 5)

        // 2 lecturas nuevas seguidas de 4 duplicadas no deben disparar el corte
        assertFalse(tracker.onNewReading())
        assertFalse(tracker.onNewReading())
        repeat(4) { idx ->
            assertFalse("No debe disparar en duplicado ${idx + 1}", tracker.onDuplicateReading())
        }
        assertEquals(4, tracker.consecutiveDuplicates)
        assertFalse(tracker.triggered)

        // El 5to duplicado consecutivo dispara el corte temprano
        assertTrue(tracker.onDuplicateReading())
        assertTrue(tracker.triggered)
        assertEquals(5, tracker.consecutiveDuplicates)
    }

    @Test
    fun `una lectura nueva reinicia el contador de duplicados consecutivos`() {
        val tracker = EarlyStopTracker(enabled = true, consecutiveDuplicateThreshold = 5)

        // 4 duplicados seguidos -> 1 nueva -> reinicia a 0
        repeat(4) { assertFalse(tracker.onDuplicateReading()) }
        assertEquals(4, tracker.consecutiveDuplicates)

        assertFalse(tracker.onNewReading())
        assertEquals(0, tracker.consecutiveDuplicates)
        assertFalse(tracker.triggered)

        // Ahora requiere 5 duplicados consecutivos nuevos para disparar
        repeat(4) { assertFalse(tracker.onDuplicateReading()) }
        assertFalse(tracker.triggered)
        assertTrue(tracker.onDuplicateReading())
        assertTrue(tracker.triggered)
    }
}
