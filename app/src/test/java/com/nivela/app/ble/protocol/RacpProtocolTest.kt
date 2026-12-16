package com.nivela.app.ble.protocol

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RacpProtocolTest {

    private fun hex(hexString: String): ByteArray =
        hexString.trim().split(Regex("\\s+")).map { it.toInt(16).toByte() }.toByteArray()

    @Test
    fun `constructores de comandos RACP generan bytes exactos segun spec`() {
        assertArrayEquals(hex("01 06"), RacpProtocol.reportLastRecord())
        assertArrayEquals(hex("01 01"), RacpProtocol.reportAllRecords())
        assertArrayEquals(hex("01 02 01 1E 00"), RacpProtocol.reportUpToSequence(30))
        assertArrayEquals(hex("01 02 01 34 12"), RacpProtocol.reportUpToSequence(0x1234))
        assertArrayEquals(hex("01 03 01 83 00"), RacpProtocol.reportFromSequence(131))
        assertArrayEquals(hex("01 03 01 34 12"), RacpProtocol.reportFromSequence(0x1234))
        assertArrayEquals(hex("04 01"), RacpProtocol.countAllRecords())
        assertArrayEquals(hex("03 00"), RacpProtocol.abortOperation())
    }

    @Test(expected = IllegalArgumentException::class)
    fun `reportUpToSequence rechaza secuencia negativa`() {
        RacpProtocol.reportUpToSequence(-1)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `reportUpToSequence rechaza secuencia mayor a uint16`() {
        RacpProtocol.reportUpToSequence(65536)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `reportFromSequence rechaza secuencia negativa`() {
        RacpProtocol.reportFromSequence(-1)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `reportFromSequence rechaza secuencia mayor a uint16`() {
        RacpProtocol.reportFromSequence(65536)
    }

    @Test
    fun `parseResponse reconoce Success y NoRecordsFound`() {
        val success = RacpProtocol.parseResponse(hex("06 00 01 01"))
        assertEquals(RacpProtocol.RacpResponse.Success(requestOpCode = 0x01), success)

        val noRecords = RacpProtocol.parseResponse(hex("06 00 01 06"))
        assertEquals(RacpProtocol.RacpResponse.NoRecordsFound(requestOpCode = 0x01), noRecords)
    }

    @Test
    fun `parseResponse reconoce conteo de registros en Little-Endian`() {
        val count131 = RacpProtocol.parseResponse(hex("05 00 83 00"))
        assertEquals(RacpProtocol.RacpResponse.RecordCount(131), count131)

        val count450 = RacpProtocol.parseResponse(hex("05 00 C2 01"))
        assertEquals(RacpProtocol.RacpResponse.RecordCount(450), count450)
    }

    @Test
    fun `parseResponse reconoce codigos de error RACP`() {
        val unsupported = RacpProtocol.parseResponse(hex("06 00 01 02"))
        assertEquals(
            RacpProtocol.RacpResponse.Error(
                requestOpCode = 0x01,
                responseCode = RacpProtocol.RESPONSE_OP_CODE_NOT_SUPPORTED,
            ),
            unsupported,
        )

        val incomplete = RacpProtocol.parseResponse(hex("06 00 01 08"))
        assertEquals(
            RacpProtocol.RacpResponse.Error(
                requestOpCode = 0x01,
                responseCode = RacpProtocol.RESPONSE_PROCEDURE_NOT_COMPLETED,
            ),
            incomplete,
        )
    }

    @Test
    fun `parseResponse marca respuestas truncadas o malformadas como Invalid`() {
        assertTrue(RacpProtocol.parseResponse(hex("06 00 01")) is RacpProtocol.RacpResponse.Invalid)
        assertTrue(RacpProtocol.parseResponse(hex("06 01 01 01")) is RacpProtocol.RacpResponse.Invalid)
        assertTrue(RacpProtocol.parseResponse(hex("07 00 01 01")) is RacpProtocol.RacpResponse.Invalid)
    }
}
