package com.nivela.app.ble.protocol

import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Decodificador IEEE-11073 SFLOAT de 16 bits (Kotlin puro, sin dependencias de Android).
 */
object SfloatDecoder {

    private const val SPECIAL_POSITIVE_INFINITY = 0x07FE
    private const val SPECIAL_NAN = 0x07FF
    private const val SPECIAL_NRES = 0x0800
    private const val SPECIAL_RFU = 0x0801
    private const val SPECIAL_NEGATIVE_INFINITY = 0x0802

    private const val KG_PER_L_TO_MG_PER_DL = 100_000.0
    private const val MOL_PER_L_TO_MG_PER_DL = 18_015.6

    enum class GlucoseUnit {
        KG_PER_L,
        MOL_PER_L,
    }

    sealed interface DecodeResult {
        data class Value(val value: Double) : DecodeResult
        data class Special(val reason: SpecialReason, val raw: Int) : DecodeResult
    }

    enum class SpecialReason {
        NAN,
        NRES,
        POSITIVE_INFINITY,
        NEGATIVE_INFINITY,
        RFU,
    }

    /**
     * Decodifica un entero de 16 bits (unsigned, 0..0xFFFF) en formato IEEE-11073 SFLOAT.
     */
    fun decode(raw16: Int): DecodeResult {
        val raw = raw16 and 0xFFFF
        when (raw) {
            SPECIAL_NAN -> return DecodeResult.Special(SpecialReason.NAN, raw)
            SPECIAL_NRES -> return DecodeResult.Special(SpecialReason.NRES, raw)
            SPECIAL_POSITIVE_INFINITY -> return DecodeResult.Special(SpecialReason.POSITIVE_INFINITY, raw)
            SPECIAL_NEGATIVE_INFINITY -> return DecodeResult.Special(SpecialReason.NEGATIVE_INFINITY, raw)
            SPECIAL_RFU -> return DecodeResult.Special(SpecialReason.RFU, raw)
        }

        val rawMantissa = raw and 0x0FFF
        val mantissa = if (rawMantissa >= 0x0800) rawMantissa - 0x1000 else rawMantissa

        val rawExponent = (raw ushr 12) and 0x0F
        val exponent = if (rawExponent >= 0x08) rawExponent - 0x10 else rawExponent

        val value = mantissa * 10.0.pow(exponent)
        return DecodeResult.Value(value)
    }

    /**
     * Normaliza un valor decodificado de glucosa a mg/dL redondeado a entero.
     * Devuelve `null` si el resultado no es finito o es `<= 0`.
     */
    fun normalizeToMgDl(value: Double, unit: GlucoseUnit): Int? {
        if (!value.isFinite() || value <= 0.0) return null
        val factor = when (unit) {
            GlucoseUnit.KG_PER_L -> KG_PER_L_TO_MG_PER_DL
            GlucoseUnit.MOL_PER_L -> MOL_PER_L_TO_MG_PER_DL
        }
        val normalized = value * factor
        if (!normalized.isFinite()) return null
        val rounded = normalized.roundToInt()
        return rounded.takeIf { it > 0 }
    }
}
