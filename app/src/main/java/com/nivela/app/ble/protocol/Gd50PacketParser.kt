package com.nivela.app.ble.protocol

import java.time.DateTimeException
import java.time.LocalDateTime

/**
 * Parser de paquetes Glucose Measurement (`0x2A18`) del glucómetro GlucoQuick GD50.
 *
 * Mantiene el último `timeOffset` recibido durante la misma sesión de transferencia BLE
 * para aplicarlo a paquetes posteriores que no incluyan el bit 0 (`Time Offset Present`).
 * Llamar a [resetSession] al iniciar una nueva transferencia.
 */
class Gd50PacketParser {

    companion object {
        private const val FLAG_TIME_OFFSET_PRESENT = 0x01
        private const val FLAG_CONCENTRATION_TYPE_LOCATION_PRESENT = 0x02
        private const val FLAG_CONCENTRATION_UNIT_MOL_PER_L = 0x04
        private const val FLAG_SENSOR_STATUS_PRESENT = 0x08
        private const val FLAG_CONTEXT_FOLLOWS = 0x10

        private const val MIN_HEADER_BYTES = 10 // flags (1) + sequenceNumber (2) + baseTime (7)
    }

    /**
     * Último `timeOffset` (en minutos) recibido en la sesión actual de transferencia.
     */
    var lastTimeOffsetMinutes: Int = 0
        private set

    fun resetSession() {
        lastTimeOffsetMinutes = 0
    }

    data class ParsedGlucoseMeasurement(
        val sequenceNumber: Int,
        val baseTime: LocalDateTime,
        val deviceTime: LocalDateTime,
        val timeOffsetMinutes: Int,
        val glucoseMgDl: Int,
        val unit: SfloatDecoder.GlucoseUnit,
        val sampleType: Int,
        val sampleLocation: Int,
        val sensorStatusAnnunciation: Int?,
        val contextFollows: Boolean,
    )

    enum class ReviewReason {
        TRUNCATED_PACKET,
        INVALID_DATE,
        MISSING_CONCENTRATION,
        INVALID_SFLOAT_SPECIAL,
        NON_POSITIVE_GLUCOSE,
    }

    sealed interface ParseResult {
        data class Valid(val measurement: ParsedGlucoseMeasurement) : ParseResult
        data class NeedsReview(
            val reason: ReviewReason,
            val sequenceNumber: Int? = null,
            val detail: String,
        ) : ParseResult
    }

    fun parse(payload: ByteArray): ParseResult {
        if (payload.size < MIN_HEADER_BYTES) {
            return ParseResult.NeedsReview(
                reason = ReviewReason.TRUNCATED_PACKET,
                detail = "Paquete demasiado corto: ${payload.size} bytes (mínimo $MIN_HEADER_BYTES).",
            )
        }

        val flags = payload[0].toInt() and 0xFF
        val sequenceNumber = readUInt16Le(payload, 1)

        val hasTimeOffset = (flags and FLAG_TIME_OFFSET_PRESENT) != 0
        val hasConcentration = (flags and FLAG_CONCENTRATION_TYPE_LOCATION_PRESENT) != 0
        val unit = if ((flags and FLAG_CONCENTRATION_UNIT_MOL_PER_L) != 0) {
            SfloatDecoder.GlucoseUnit.MOL_PER_L
        } else {
            SfloatDecoder.GlucoseUnit.KG_PER_L
        }
        val hasSensorStatus = (flags and FLAG_SENSOR_STATUS_PRESENT) != 0
        val contextFollows = (flags and FLAG_CONTEXT_FOLLOWS) != 0

        val expectedMinLength = MIN_HEADER_BYTES +
            (if (hasTimeOffset) 2 else 0) +
            (if (hasConcentration) 3 else 0) +
            (if (hasSensorStatus) 2 else 0)

        if (payload.size < expectedMinLength) {
            return ParseResult.NeedsReview(
                reason = ReviewReason.TRUNCATED_PACKET,
                sequenceNumber = sequenceNumber,
                detail = "Paquete truncado para flags=0x${flags.toString(16)}: " +
                    "${payload.size} bytes (esperado >= $expectedMinLength).",
            )
        }

        val baseTime = parseBaseTime(payload, offset = 3)
            ?: return ParseResult.NeedsReview(
                reason = ReviewReason.INVALID_DATE,
                sequenceNumber = sequenceNumber,
                detail = "Fecha base inválida en paquete.",
            )

        var cursor = MIN_HEADER_BYTES

        val timeOffsetMinutes = if (hasTimeOffset) {
            val parsedOffset = readInt16Le(payload, cursor)
            cursor += 2
            lastTimeOffsetMinutes = parsedOffset
            parsedOffset
        } else {
            lastTimeOffsetMinutes
        }

        val deviceTime = try {
            baseTime.plusMinutes(timeOffsetMinutes.toLong())
        } catch (_: DateTimeException) {
            return ParseResult.NeedsReview(
                reason = ReviewReason.INVALID_DATE,
                sequenceNumber = sequenceNumber,
                detail = "Desbordamiento de fecha al aplicar timeOffset=$timeOffsetMinutes.",
            )
        }

        if (!hasConcentration) {
            return ParseResult.NeedsReview(
                reason = ReviewReason.MISSING_CONCENTRATION,
                sequenceNumber = sequenceNumber,
                detail = "El paquete no incluye concentración de glucosa (bit 1 inactivo).",
            )
        }

        val sfloatRaw = readUInt16Le(payload, cursor)
        cursor += 2

        val typeAndLocation = payload[cursor].toInt() and 0xFF
        cursor += 1
        val sampleType = typeAndLocation and 0x0F
        val sampleLocation = (typeAndLocation ushr 4) and 0x0F

        val sensorStatus = if (hasSensorStatus) {
            readUInt16Le(payload, cursor)
        } else {
            null
        }

        val decodedValue = when (val sfloatResult = SfloatDecoder.decode(sfloatRaw)) {
            is SfloatDecoder.DecodeResult.Special -> {
                return ParseResult.NeedsReview(
                    reason = ReviewReason.INVALID_SFLOAT_SPECIAL,
                    sequenceNumber = sequenceNumber,
                    detail = "Valor SFLOAT especial ${sfloatResult.reason} (0x${sfloatResult.raw.toString(16)}).",
                )
            }
            is SfloatDecoder.DecodeResult.Value -> sfloatResult.value
        }

        val glucoseMgDl = SfloatDecoder.normalizeToMgDl(decodedValue, unit)
            ?: return ParseResult.NeedsReview(
                reason = ReviewReason.NON_POSITIVE_GLUCOSE,
                sequenceNumber = sequenceNumber,
                detail = "Concentración normalizada inválida (<= 0 o no finita).",
            )

        return ParseResult.Valid(
            ParsedGlucoseMeasurement(
                sequenceNumber = sequenceNumber,
                baseTime = baseTime,
                deviceTime = deviceTime,
                timeOffsetMinutes = timeOffsetMinutes,
                glucoseMgDl = glucoseMgDl,
                unit = unit,
                sampleType = sampleType,
                sampleLocation = sampleLocation,
                sensorStatusAnnunciation = sensorStatus,
                contextFollows = contextFollows,
            ),
        )
    }

    private fun parseBaseTime(payload: ByteArray, offset: Int): LocalDateTime? {
        val year = readUInt16Le(payload, offset)
        val month = payload[offset + 2].toInt() and 0xFF
        val day = payload[offset + 3].toInt() and 0xFF
        val hour = payload[offset + 4].toInt() and 0xFF
        val minute = payload[offset + 5].toInt() and 0xFF
        val second = payload[offset + 6].toInt() and 0xFF

        if (year == 0) return null

        return try {
            LocalDateTime.of(year, month, day, hour, minute, second)
        } catch (_: DateTimeException) {
            null
        }
    }

    private fun readUInt16Le(bytes: ByteArray, offset: Int): Int {
        val low = bytes[offset].toInt() and 0xFF
        val high = bytes[offset + 1].toInt() and 0xFF
        return low or (high shl 8)
    }

    private fun readInt16Le(bytes: ByteArray, offset: Int): Int {
        val unsigned = readUInt16Le(bytes, offset)
        return if (unsigned >= 0x8000) unsigned - 0x10000 else unsigned
    }
}
