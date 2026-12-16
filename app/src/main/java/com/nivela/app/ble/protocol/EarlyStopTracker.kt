package com.nivela.app.ble.protocol

/**
 * Controla el corte temprano (early-stop) determinista sobre `01 01` cuando el glucómetro
 * transmite en orden descendente por fecha y ya completó al menos una descarga completa previa.
 */
class EarlyStopTracker(
    private val enabled: Boolean,
    private val consecutiveDuplicateThreshold: Int = DEFAULT_THRESHOLD,
) {
    init {
        require(consecutiveDuplicateThreshold > 0) {
            "consecutiveDuplicateThreshold debe ser > 0"
        }
    }

    var consecutiveDuplicates: Int = 0
        private set

    var triggered: Boolean = false
        private set

    fun onNewReading(): Boolean {
        consecutiveDuplicates = 0
        return triggered
    }

    fun onDuplicateReading(): Boolean {
        if (!enabled || triggered) return triggered
        consecutiveDuplicates += 1
        if (consecutiveDuplicates >= consecutiveDuplicateThreshold) {
            triggered = true
        }
        return triggered
    }

    companion object {
        const val DEFAULT_THRESHOLD = 5
    }
}
