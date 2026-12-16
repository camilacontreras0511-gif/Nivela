package com.nivela.app.ble.protocol

import java.util.UUID

/**
 * Constantes GATT del glucómetro GlucoQuick GD50 (Kotlin puro).
 */
object GattUuids {
    const val GD50_DEVICE_NAME = "GLUCOQUICK GD50"

    val GLUCOSE_SERVICE: UUID = UUID.fromString("00001808-0000-1000-8000-00805f9b34fb")
    val GLUCOSE_MEASUREMENT: UUID = UUID.fromString("00002a18-0000-1000-8000-00805f9b34fb")
    val GLUCOSE_MEASUREMENT_CONTEXT: UUID = UUID.fromString("00002a34-0000-1000-8000-00805f9b34fb")
    val GLUCOSE_FEATURE: UUID = UUID.fromString("00002a51-0000-1000-8000-00805f9b34fb")
    val RACP: UUID = UUID.fromString("00002a52-0000-1000-8000-00805f9b34fb")
    val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
}
