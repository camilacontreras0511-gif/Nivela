package com.nivela.app.ble.protocol

import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Gd50PacketParserTest {

    private fun hex(hexString: String): ByteArray =
        hexString.trim().split(Regex("\\s+")).map { it.toInt(16).toByte() }.toByteArray()

    @Test
    fun `vector real 1 - seq 131 decodifica 112 mg dL y metadatos exactos`() {
        val parser = Gd50PacketParser()
        val result = parser.parse(hex("03 83 00 EA 07 02 19 0A 0E 00 00 00 70 B0 11"))

        assertTrue(result is Gd50PacketParser.ParseResult.Valid)
        val m = (result as Gd50PacketParser.ParseResult.Valid).measurement
        assertEquals(131, m.sequenceNumber)
        assertEquals(LocalDateTime.of(2026, 2, 25, 10, 14, 0), m.baseTime)
        assertEquals(LocalDateTime.of(2026, 2, 25, 10, 14, 0), m.deviceTime)
        assertEquals(0, m.timeOffsetMinutes)
        assertEquals(112, m.glucoseMgDl)
        assertEquals(SfloatDecoder.GlucoseUnit.KG_PER_L, m.unit)
        assertEquals(1, m.sampleType)
        assertEquals(1, m.sampleLocation)
        assertNull(m.sensorStatusAnnunciation)
        assertFalse(m.contextFollows)
    }

    @Test
    fun `vector real 2 - seq 132 decodifica 272 mg dL`() {
        val parser = Gd50PacketParser()
        val result = parser.parse(hex("03 84 00 EA 07 02 17 16 12 00 00 00 10 B1 11"))

        assertTrue(result is Gd50PacketParser.ParseResult.Valid)
        val m = (result as Gd50PacketParser.ParseResult.Valid).measurement
        assertEquals(132, m.sequenceNumber)
        assertEquals(LocalDateTime.of(2026, 2, 23, 22, 18, 0), m.deviceTime)
        assertEquals(0, m.timeOffsetMinutes)
        assertEquals(272, m.glucoseMgDl)
    }

    @Test
    fun `vector real 3 - seq 133 decodifica 182 mg dL`() {
        val parser = Gd50PacketParser()
        val result = parser.parse(hex("03 85 00 EA 07 02 17 00 30 00 00 00 B6 B0 11"))

        assertTrue(result is Gd50PacketParser.ParseResult.Valid)
        val m = (result as Gd50PacketParser.ParseResult.Valid).measurement
        assertEquals(133, m.sequenceNumber)
        assertEquals(LocalDateTime.of(2026, 2, 23, 0, 48, 0), m.deviceTime)
        assertEquals(0, m.timeOffsetMinutes)
        assertEquals(182, m.glucoseMgDl)
    }

    @Test
    fun `sfloat NaN y otros valores especiales IEEE-11073 retornan NeedsReview`() {
        val parser = Gd50PacketParser()
        val specialHexValues = listOf(
            "FF 07", // 0x07FF NaN
            "00 08", // 0x0800 NRes
            "FE 07", // 0x07FE +INF
            "02 08", // 0x0802 -INF
            "01 08", // 0x0801 RFU
        )

        for (sfloatLe in specialHexValues) {
            val result = parser.parse(hex("03 86 00 EA 07 02 19 0A 0E 00 00 00 $sfloatLe 11"))
            assertTrue("Esperado NeedsReview para $sfloatLe", result is Gd50PacketParser.ParseResult.NeedsReview)
            val review = result as Gd50PacketParser.ParseResult.NeedsReview
            assertEquals(Gd50PacketParser.ReviewReason.INVALID_SFLOAT_SPECIAL, review.reason)
            assertEquals(134, review.sequenceNumber)
        }
    }

    @Test
    fun `glucosa cero o negativa retorna NeedsReview y nunca 0 mg dL`() {
        val parser = Gd50PacketParser()

        // 0 * 10^-5 = 0 -> raw 0xB000 -> LE 00 B0
        val zeroResult = parser.parse(hex("03 87 00 EA 07 02 19 0A 0E 00 00 00 00 B0 11"))
        assertTrue(zeroResult is Gd50PacketParser.ParseResult.NeedsReview)
        assertEquals(
            Gd50PacketParser.ReviewReason.NON_POSITIVE_GLUCOSE,
            (zeroResult as Gd50PacketParser.ParseResult.NeedsReview).reason,
        )

        // -10 * 10^-5 -> mantissa -10 = 0xFF6, exponent -5 = 0xB -> raw 0xBFF6 -> LE F6 BF
        val negativeResult = parser.parse(hex("03 88 00 EA 07 02 19 0A 0E 00 00 00 F6 BF 11"))
        assertTrue(negativeResult is Gd50PacketParser.ParseResult.NeedsReview)
        assertEquals(
            Gd50PacketParser.ReviewReason.NON_POSITIVE_GLUCOSE,
            (negativeResult as Gd50PacketParser.ParseResult.NeedsReview).reason,
        )
    }

    @Test
    fun `paquete truncado menor a 10 bytes o incompleto segun flags retorna NeedsReview`() {
        val parser = Gd50PacketParser()

        // Menor a 10 bytes (9 bytes)
        val tooShort = parser.parse(hex("03 83 00 EA 07 02 19 0A 0E"))
        assertTrue(tooShort is Gd50PacketParser.ParseResult.NeedsReview)
        assertEquals(
            Gd50PacketParser.ReviewReason.TRUNCATED_PACKET,
            (tooShort as Gd50PacketParser.ParseResult.NeedsReview).reason,
        )

        // Flags 0x03 requiere 15 bytes, pero solo llegan 12 (sin bytes de concentración)
        val missingConcentrationBytes = parser.parse(hex("03 83 00 EA 07 02 19 0A 0E 00 00 00"))
        assertTrue(missingConcentrationBytes is Gd50PacketParser.ParseResult.NeedsReview)
        assertEquals(
            Gd50PacketParser.ReviewReason.TRUNCATED_PACKET,
            (missingConcentrationBytes as Gd50PacketParser.ParseResult.NeedsReview).reason,
        )
        assertEquals(131, missingConcentrationBytes.sequenceNumber)

        // Flags 0x0B (con sensor status) requiere 17 bytes, llegan 15
        val missingSensorStatus = parser.parse(hex("0B 83 00 EA 07 02 19 0A 0E 00 00 00 70 B0 11"))
        assertTrue(missingSensorStatus is Gd50PacketParser.ParseResult.NeedsReview)
        assertEquals(
            Gd50PacketParser.ReviewReason.TRUNCATED_PACKET,
            (missingSensorStatus as Gd50PacketParser.ParseResult.NeedsReview).reason,
        )
    }

    @Test
    fun `paquete sin bit de concentracion retorna NeedsReview`() {
        val parser = Gd50PacketParser()
        // Flags 0x01: solo timeOffset, sin concentración
        val result = parser.parse(hex("01 89 00 EA 07 02 19 0A 0E 00 00 00"))

        assertTrue(result is Gd50PacketParser.ParseResult.NeedsReview)
        assertEquals(
            Gd50PacketParser.ReviewReason.MISSING_CONCENTRATION,
            (result as Gd50PacketParser.ParseResult.NeedsReview).reason,
        )
    }

    @Test
    fun `fecha invalida retorna NeedsReview`() {
        val parser = Gd50PacketParser()

        // Mes 13 (0x0D)
        val invalidMonth = parser.parse(hex("03 8A 00 EA 07 0D 19 0A 0E 00 00 00 70 B0 11"))
        assertTrue(invalidMonth is Gd50PacketParser.ParseResult.NeedsReview)
        assertEquals(
            Gd50PacketParser.ReviewReason.INVALID_DATE,
            (invalidMonth as Gd50PacketParser.ParseResult.NeedsReview).reason,
        )

        // Día 32 (0x20)
        val invalidDay = parser.parse(hex("03 8B 00 EA 07 02 20 0A 0E 00 00 00 70 B0 11"))
        assertTrue(invalidDay is Gd50PacketParser.ParseResult.NeedsReview)
        assertEquals(
            Gd50PacketParser.ReviewReason.INVALID_DATE,
            (invalidDay as Gd50PacketParser.ParseResult.NeedsReview).reason,
        )

        // Año 0 (00 00)
        val invalidYear = parser.parse(hex("03 8C 00 00 00 02 19 0A 0E 00 00 00 70 B0 11"))
        assertTrue(invalidYear is Gd50PacketParser.ParseResult.NeedsReview)
        assertEquals(
            Gd50PacketParser.ReviewReason.INVALID_DATE,
            (invalidYear as Gd50PacketParser.ParseResult.NeedsReview).reason,
        )
    }

    @Test
    fun `time offset positivo y negativo se aplican y se heredan en paquetes posteriores de la sesion`() {
        val parser = Gd50PacketParser()

        // Paquete 1: timeOffset = +60 min (0x003C -> LE 3C 00), base 2026-02-25T10:14:00 -> deviceTime 11:14:00
        val p1 = parser.parse(hex("03 01 00 EA 07 02 19 0A 0E 00 3C 00 70 B0 11"))
        val m1 = (p1 as Gd50PacketParser.ParseResult.Valid).measurement
        assertEquals(60, m1.timeOffsetMinutes)
        assertEquals(LocalDateTime.of(2026, 2, 25, 11, 14, 0), m1.deviceTime)

        // Paquete 2: flags = 0x02 (SIN bit 0 de timeOffset), debe heredar +60 min
        val p2 = parser.parse(hex("02 02 00 EA 07 02 19 0A 1E 00 70 B0 11"))
        val m2 = (p2 as Gd50PacketParser.ParseResult.Valid).measurement
        assertEquals(60, m2.timeOffsetMinutes)
        assertEquals(LocalDateTime.of(2026, 2, 25, 11, 30, 0), m2.deviceTime)

        // Paquete 3: timeOffset = -30 min (0xFFE2 -> LE E2 FF), base 2026-02-25T00:15:00 -> 2026-02-24T23:45:00
        val p3 = parser.parse(hex("03 03 00 EA 07 02 19 00 0F 00 E2 FF 70 B0 11"))
        val m3 = (p3 as Gd50PacketParser.ParseResult.Valid).measurement
        assertEquals(-30, m3.timeOffsetMinutes)
        assertEquals(LocalDateTime.of(2026, 2, 24, 23, 45, 0), m3.deviceTime)

        // Paquete 4: flags = 0x02 (SIN bit 0), debe heredar -30 min
        val p4 = parser.parse(hex("02 04 00 EA 07 02 19 08 00 00 70 B0 11"))
        val m4 = (p4 as Gd50PacketParser.ParseResult.Valid).measurement
        assertEquals(-30, m4.timeOffsetMinutes)
        assertEquals(LocalDateTime.of(2026, 2, 25, 7, 30, 0), m4.deviceTime)

        // Tras resetSession(), un paquete sin bit 0 usa offset 0
        parser.resetSession()
        val p5 = parser.parse(hex("02 05 00 EA 07 02 19 08 00 00 70 B0 11"))
        val m5 = (p5 as Gd50PacketParser.ParseResult.Valid).measurement
        assertEquals(0, m5.timeOffsetMinutes)
        assertEquals(LocalDateTime.of(2026, 2, 25, 8, 0, 0), m5.deviceTime)
    }

    @Test
    fun `concentracion en mol L se normaliza correctamente a mg dL`() {
        val parser = Gd50PacketParser()
        // Flags 0x07: timeOffset (0x01) + concentration (0x02) + mol/L (0x04)
        // 5.5 mmol/L = 55 * 10^-4 mol/L -> mantissa 55 (0x037), exponent -4 (0xC) -> 0xC037 -> LE 37 C0
        // 0.0055 * 18_015.6 = 99.0858 -> 99 mg/dL
        val result = parser.parse(hex("07 90 00 EA 07 02 19 0A 0E 00 00 00 37 C0 11"))

        assertTrue(result is Gd50PacketParser.ParseResult.Valid)
        val m = (result as Gd50PacketParser.ParseResult.Valid).measurement
        assertEquals(SfloatDecoder.GlucoseUnit.MOL_PER_L, m.unit)
        assertEquals(99, m.glucoseMgDl)
    }

    @Test
    fun `sensor status annunciation y context follows se decodifican correctamente`() {
        val parser = Gd50PacketParser()
        // Flags 0x1B: timeOffset (0x01) + conc (0x02) + sensorStatus (0x08) + contextFollows (0x10)
        // Sensor status = 0x0004 (LE 04 00)
        val result = parser.parse(hex("1B 91 00 EA 07 02 19 0A 0E 00 00 00 70 B0 21 04 00"))

        assertTrue(result is Gd50PacketParser.ParseResult.Valid)
        val m = (result as Gd50PacketParser.ParseResult.Valid).measurement
        assertEquals(1, m.sampleType)
        assertEquals(2, m.sampleLocation)
        assertEquals(0x0004, m.sensorStatusAnnunciation)
        assertTrue(m.contextFollows)
    }
}
