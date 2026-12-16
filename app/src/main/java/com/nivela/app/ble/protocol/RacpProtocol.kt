package com.nivela.app.ble.protocol

/**
 * Protocolo Record Access Control Point (RACP, característica `0x2A52`) en Kotlin puro.
 *
 * Nunca construye comandos de borrado (`0x02`) para preservar la memoria del glucómetro.
 */
object RacpProtocol {

    // OpCodes de solicitud
    private const val OP_REPORT_STORED_RECORDS: Byte = 0x01
    private const val OP_ABORT_OPERATION: Byte = 0x03
    private const val OP_REPORT_NUMBER_OF_STORED_RECORDS: Byte = 0x04

    // OpCodes de respuesta (Indicate en 0x2A52)
    private const val OP_NUMBER_OF_STORED_RECORDS_RESPONSE = 0x05
    private const val OP_RESPONSE_CODE = 0x06

    // Operadores
    private const val OPERATOR_NULL = 0x00
    private const val OPERATOR_ALL_RECORDS: Byte = 0x01
    private const val OPERATOR_LESS_THAN_OR_EQUAL: Byte = 0x02
    private const val OPERATOR_GREATER_THAN_OR_EQUAL: Byte = 0x03
    private const val OPERATOR_LAST_RECORD: Byte = 0x06

    // Filtros
    private const val FILTER_TYPE_SEQUENCE_NUMBER: Byte = 0x01

    // Códigos de respuesta estándar RACP
    const val RESPONSE_SUCCESS = 0x01
    const val RESPONSE_OP_CODE_NOT_SUPPORTED = 0x02
    const val RESPONSE_INVALID_OPERATOR = 0x03
    const val RESPONSE_OPERATOR_NOT_SUPPORTED = 0x04
    const val RESPONSE_INVALID_OPERAND = 0x05
    const val RESPONSE_NO_RECORDS_FOUND = 0x06
    const val RESPONSE_ABORT_UNSUCCESSFUL = 0x07
    const val RESPONSE_PROCEDURE_NOT_COMPLETED = 0x08
    const val RESPONSE_OPERAND_NOT_SUPPORTED = 0x09

    /**
     * `01 06`: Solicita únicamente la última lectura almacenada (útil para pruebas).
     */
    fun reportLastRecord(): ByteArray = byteArrayOf(
        OP_REPORT_STORED_RECORDS,
        OPERATOR_LAST_RECORD,
    )

    /**
     * `01 01`: Solicita el historial completo almacenado (estrategia MVP).
     */
    fun reportAllRecords(): ByteArray = byteArrayOf(
        OP_REPORT_STORED_RECORDS,
        OPERATOR_ALL_RECORDS,
    )

    /**
     * `01 02 01 LL HH`: Solicita registros hasta [maxSequence] inclusive (`<=`).
     */
    fun reportUpToSequence(maxSequence: Int): ByteArray {
        require(maxSequence in 0..0xFFFF) {
            "maxSequence debe estar en 0..65535 (recibido: $maxSequence)."
        }
        val low = (maxSequence and 0xFF).toByte()
        val high = ((maxSequence ushr 8) and 0xFF).toByte()
        return byteArrayOf(
            OP_REPORT_STORED_RECORDS,
            OPERATOR_LESS_THAN_OR_EQUAL,
            FILTER_TYPE_SEQUENCE_NUMBER,
            low,
            high,
        )
    }

    /**
     * `01 03 01 LL HH`: Solicita registros desde [sequenceNumber] inclusive (`>=`).
     */
    fun reportFromSequence(sequenceNumber: Int): ByteArray {
        require(sequenceNumber in 0..0xFFFF) {
            "sequenceNumber debe estar en 0..65535 (recibido: $sequenceNumber)."
        }
        val low = (sequenceNumber and 0xFF).toByte()
        val high = ((sequenceNumber ushr 8) and 0xFF).toByte()
        return byteArrayOf(
            OP_REPORT_STORED_RECORDS,
            OPERATOR_GREATER_THAN_OR_EQUAL,
            FILTER_TYPE_SEQUENCE_NUMBER,
            low,
            high,
        )
    }

    /**
     * `04 01`: Solicita el conteo total de registros almacenados.
     */
    fun countAllRecords(): ByteArray = byteArrayOf(
        OP_REPORT_NUMBER_OF_STORED_RECORDS,
        OPERATOR_ALL_RECORDS,
    )

    /**
     * `03 00`: Solicita abortar la operación RACP en curso (corte temprano).
     */
    fun abortOperation(): ByteArray = byteArrayOf(
        OP_ABORT_OPERATION,
        OPERATOR_NULL.toByte(),
    )

    sealed interface RacpResponse {
        /** `06 00 <reqOpCode> 01` */
        data class Success(val requestOpCode: Int) : RacpResponse

        /** `06 00 <reqOpCode> 06` */
        data class NoRecordsFound(val requestOpCode: Int) : RacpResponse

        /** `05 00 LL HH` */
        data class RecordCount(val count: Int) : RacpResponse

        /** `06 00 <reqOpCode> <errorCode>` distinto de Success/NoRecordsFound */
        data class Error(
            val requestOpCode: Int,
            val responseCode: Int,
        ) : RacpResponse

        /** Indicación malformada, truncada o con OpCode/operador inesperado */
        data class Invalid(val detail: String) : RacpResponse
    }

    /**
     * Parsea una indicación recibida en la característica `0x2A52`.
     */
    fun parseResponse(payload: ByteArray): RacpResponse {
        if (payload.size < 4) {
            return RacpResponse.Invalid(
                "Respuesta RACP truncada: ${payload.size} bytes (esperado >= 4).",
            )
        }

        val opCode = payload[0].toInt() and 0xFF
        val operator = payload[1].toInt() and 0xFF
        if (operator != OPERATOR_NULL) {
            return RacpResponse.Invalid(
                "Operador RACP inesperado en respuesta: 0x${operator.toString(16)}.",
            )
        }

        return when (opCode) {
            OP_NUMBER_OF_STORED_RECORDS_RESPONSE -> {
                val low = payload[2].toInt() and 0xFF
                val high = payload[3].toInt() and 0xFF
                RacpResponse.RecordCount(count = low or (high shl 8))
            }

            OP_RESPONSE_CODE -> {
                val requestOpCode = payload[2].toInt() and 0xFF
                val responseCode = payload[3].toInt() and 0xFF
                when (responseCode) {
                    RESPONSE_SUCCESS -> RacpResponse.Success(requestOpCode)
                    RESPONSE_NO_RECORDS_FOUND -> RacpResponse.NoRecordsFound(requestOpCode)
                    else -> RacpResponse.Error(requestOpCode, responseCode)
                }
            }

            else -> RacpResponse.Invalid(
                "OpCode RACP desconocido en respuesta: 0x${opCode.toString(16)}.",
            )
        }
    }
}
