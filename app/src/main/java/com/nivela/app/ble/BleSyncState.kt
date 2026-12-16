package com.nivela.app.ble

/**
 * Estados visibles del flujo de sincronización BLE con el GlucoQuick GD50 (RF-02 / RNF-05).
 */
sealed interface BleSyncState {
    data object Idle : BleSyncState
    data object Scanning : BleSyncState
    data object Connecting : BleSyncState
    data object Bonding : BleSyncState
    data class Syncing(val receivedCount: Int = 0) : BleSyncState
    data class Completed(
        val newCount: Int,
        val totalCount: Int,
        val latestReadingId: String? = null,
    ) : BleSyncState
    data object NoNewReadings : BleSyncState
    data class Incomplete(
        val savedCount: Int,
        val reason: String,
    ) : BleSyncState
    data class Error(val reason: String) : BleSyncState
}
