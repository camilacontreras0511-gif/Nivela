package com.nivela.app.ble

import android.bluetooth.BluetoothDevice
import android.content.Context
import com.nivela.app.ble.protocol.EarlyStopTracker
import com.nivela.app.ble.protocol.Gd50PacketParser
import com.nivela.app.ble.protocol.RacpProtocol
import com.nivela.app.data.GlucoseReadingRepository
import com.nivela.app.data.NivelaDatabase
import java.time.LocalDateTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Orquestador del flujo completo de sincronización BLE con el GlucoQuick GD50:
 * permisos/adaptador -> escaneo -> conexión + suscripción secuencial + bond
 * -> RACP `01 01` (descarga descendente por fecha) con corte temprano determinista
 *    tras 5 duplicados consecutivos cuando el equipo ya completó una descarga previa
 * -> parseo y persistencia incremental en Room -> cierre o conservación parcial.
 */
internal class Gd50SyncCoordinator(
    context: Context,
    private val repository: GlucoseReadingRepository,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {

    private val appContext = context.applicationContext
    private val scanner = Gd50Scanner(appContext)
    private val syncPrefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _state = MutableStateFlow<BleSyncState>(BleSyncState.Idle)
    val state: StateFlow<BleSyncState> = _state.asStateFlow()

    private val syncMutex = Mutex()
    private var activeJob: Job? = null

    fun hasBlePermissions(): Boolean = scanner.hasBlePermissions()

    fun syncedDeviceAddress(): String? =
        syncPrefs.getString(KEY_LAST_DEVICE, null) ?: knownDeviceIds().singleOrNull()

    suspend fun syncDetectedDevice(device: BluetoothDevice): String? {
        if (!scanner.hasBlePermissions() || !syncMutex.tryLock()) return null
        try {
            return transferFrom(device)
        } finally {
            syncMutex.unlock()
        }
    }

    fun reset() {
        cancelSync()
        _state.value = BleSyncState.Idle
    }

    fun cancelSync() {
        activeJob?.cancel()
        activeJob = null
    }

    fun startSync() {
        if (activeJob?.isActive == true) return
        activeJob = scope.launch {
            // Serializa el ciclo de vida: espera a que cualquier Gd50BleManager previo
            // termine su disconnectAndCloseSafely() antes de crear una nueva instancia.
            syncMutex.withLock {
                runSyncFlow()
            }
        }
    }

    private fun hasCompletedFullSync(deviceId: String): Boolean =
        syncPrefs.getBoolean(KEY_FULL_SYNC_PREFIX + deviceId, false)

    private fun markFullSyncCompleted(deviceId: String) {
        syncPrefs.edit().putBoolean(KEY_FULL_SYNC_PREFIX + deviceId, true).apply()
    }

    private fun knownDeviceIds(): Set<String> =
        syncPrefs.all.keys
            .filter { it.startsWith(KEY_FULL_SYNC_PREFIX) }
            .mapTo(hashSetOf()) { it.removePrefix(KEY_FULL_SYNC_PREFIX) }

    private suspend fun runSyncFlow() {
        if (!scanner.hasBlePermissions()) {
            _state.value = BleSyncState.Error("Faltan permisos de Bluetooth para buscar el glucómetro.")
            return
        }
        if (!scanner.isBluetoothEnabled()) {
            _state.value = BleSyncState.Error("Bluetooth está apagado. Enciéndelo para sincronizar.")
            return
        }

        _state.value = BleSyncState.Scanning
        val device = when (val scan = scanner.scanForGd50(SCAN_TIMEOUT_MS, knownDeviceIds())) {
            is Gd50Scanner.ScanOutcome.Found -> scan.device
            Gd50Scanner.ScanOutcome.MissingPermissions -> {
                _state.value = BleSyncState.Error("Faltan permisos de Bluetooth para buscar el glucómetro.")
                return
            }
            Gd50Scanner.ScanOutcome.BluetoothDisabled -> {
                _state.value = BleSyncState.Error("Bluetooth está apagado. Enciéndelo para sincronizar.")
                return
            }
            Gd50Scanner.ScanOutcome.BleNotSupported -> {
                _state.value = BleSyncState.Error("Este dispositivo no soporta Bluetooth Low Energy.")
                return
            }
            Gd50Scanner.ScanOutcome.NotFound -> {
                _state.value = BleSyncState.Error("No se encontró el GlucoQuick GD50 cerca. Enciéndelo e intenta de nuevo.")
                return
            }
            is Gd50Scanner.ScanOutcome.Failed -> {
                _state.value = BleSyncState.Error("No se pudo iniciar el escaneo Bluetooth (código ${scan.errorCode}).")
                return
            }
        }
        transferFrom(device, _state)
    }

    private suspend fun transferFrom(
        device: BluetoothDevice,
        manualState: MutableStateFlow<BleSyncState>? = null,
    ): String? {
        val disconnectSignal = CompletableDeferred<Int>()
        val bleManager = Gd50BleManager(
            context = appContext,
            onBondingStateChanged = { bonding ->
                if (bonding && manualState != null && manualState.value is BleSyncState.Connecting) {
                    manualState.value = BleSyncState.Bonding
                }
            },
            onUnexpectedDisconnect = { reason ->
                disconnectSignal.complete(reason)
            },
        )

        val stats = SyncStats()

        try {
            bleManager.resetChannels()
            manualState?.value = BleSyncState.Connecting

            // Conexión + descubrimiento 0x1808 + suscripciones secuenciales + Bond bajo demanda
            bleManager.connectAndSubscribe(device, CONNECT_TIMEOUT_MS)

            val deviceId = device.address ?: "GD50"
            val fullSyncDone = hasCompletedFullSync(deviceId)
            val earlyStop = EarlyStopTracker(
                enabled = fullSyncDone,
                consecutiveDuplicateThreshold = EARLY_STOP_CONSECUTIVE_DUPLICATES,
            )

            manualState?.value = BleSyncState.Syncing(receivedCount = 0)

            val outcome = executeAllRecordsSync(
                bleManager = bleManager,
                deviceId = deviceId,
                earlyStop = earlyStop,
                disconnectSignal = disconnectSignal,
                stats = stats,
                manualState = manualState,
            )

            when (outcome) {
                TransferOutcome.EarlyStopped -> {
                    // Corte temprano exitoso: enviar `03 00` sin bloquear y cerrar limpio
                    withTimeoutOrNull(ABORT_TIMEOUT_MS) {
                        runCatching { bleManager.abortRacpOperation() }
                    }
                    manualState?.value = successStateFrom(stats)
                    if (manualState != null) rememberDevice(deviceId)
                }

                is TransferOutcome.Racp -> when (val response = outcome.response) {
                    is RacpProtocol.RacpResponse.Success,
                    is RacpProtocol.RacpResponse.NoRecordsFound -> {
                        if (!fullSyncDone) {
                            markFullSyncCompleted(deviceId)
                        }
                        manualState?.value = successStateFrom(stats)
                        if (manualState != null) rememberDevice(deviceId)
                    }

                    is RacpProtocol.RacpResponse.Error -> {
                        val msg = "El glucómetro reportó un error RACP (código ${response.responseCode})."
                        manualState?.value = if (stats.newCount > 0) {
                            BleSyncState.Incomplete(savedCount = stats.newCount, reason = msg)
                        } else {
                            BleSyncState.Error(msg)
                        }
                    }

                    is RacpProtocol.RacpResponse.RecordCount,
                    is RacpProtocol.RacpResponse.Invalid -> {
                        val msg = "Respuesta inesperada del glucómetro durante la transferencia."
                        manualState?.value = if (stats.newCount > 0) {
                            BleSyncState.Incomplete(savedCount = stats.newCount, reason = msg)
                        } else {
                            BleSyncState.Error(msg)
                        }
                    }
                }

                is TransferOutcome.Disconnected -> {
                    val msg = "Se perdió la conexión con el glucómetro antes de completar la sincronización."
                    manualState?.value = if (stats.newCount > 0) {
                        BleSyncState.Incomplete(savedCount = stats.newCount, reason = msg)
                    } else {
                        BleSyncState.Error(msg)
                    }
                }

                TransferOutcome.TimedOut -> {
                    val msg = "Tiempo de espera agotado (60 s) esperando confirmación del glucómetro."
                    manualState?.value = if (stats.newCount > 0) {
                        BleSyncState.Incomplete(savedCount = stats.newCount, reason = msg)
                    } else {
                        BleSyncState.Error(msg)
                    }
                }
            }
        } catch (cancel: CancellationException) {
            manualState?.value = BleSyncState.Idle
            throw cancel
        } catch (_: Exception) {
            val msg = "No se pudo completar la conexión con el glucómetro."
            manualState?.value = if (stats.newCount > 0) {
                BleSyncState.Incomplete(savedCount = stats.newCount, reason = msg)
            } else {
                BleSyncState.Error(msg)
            }
        } finally {
            withContext(NonCancellable) {
                bleManager.closeMeasurementStream()
                bleManager.disconnectAndCloseSafely()
            }
        }
        return stats.latestReadingId
    }

    private fun rememberDevice(deviceId: String) {
        syncPrefs.edit().putString(KEY_LAST_DEVICE, deviceId).apply()
    }

    private fun successStateFrom(stats: SyncStats): BleSyncState =
        if (stats.newCount > 0) {
            BleSyncState.Completed(
                newCount = stats.newCount,
                totalCount = stats.totalCount,
                latestReadingId = stats.latestReadingId,
            )
        } else {
            BleSyncState.NoNewReadings
        }

    private suspend fun executeAllRecordsSync(
        bleManager: Gd50BleManager,
        deviceId: String,
        earlyStop: EarlyStopTracker,
        disconnectSignal: CompletableDeferred<Int>,
        stats: SyncStats,
        manualState: MutableStateFlow<BleSyncState>?,
    ): TransferOutcome {
        val parser = Gd50PacketParser()

        suspend fun processPayload(payload: ByteArray): Boolean {
            val parsed = parser.parse(payload)
            val outcome = repository.importBleResult(deviceId, parsed)
            stats.totalCount += 1
            val shouldEarlyStop = when (outcome) {
                is GlucoseReadingRepository.BleImportOutcome.Inserted -> {
                    stats.newCount += 1
                    val effectiveTime = outcome.reading.effectiveTimestamp?.let {
                        runCatching { LocalDateTime.parse(it) }.getOrNull()
                    }
                    if (effectiveTime != null &&
                        (stats.latestReadingTime == null || effectiveTime.isAfter(stats.latestReadingTime))
                    ) {
                        stats.latestReadingTime = effectiveTime
                        stats.latestReadingId = outcome.reading.id
                    } else if (stats.latestReadingId == null) {
                        stats.latestReadingId = outcome.reading.id
                    }
                    earlyStop.onNewReading()
                }
                is GlucoseReadingRepository.BleImportOutcome.DuplicateIgnored -> {
                    if (parsed is Gd50PacketParser.ParseResult.Valid) {
                        earlyStop.onDuplicateReading()
                    } else {
                        false
                    }
                }
                is GlucoseReadingRepository.BleImportOutcome.ConflictRecorded,
                is GlucoseReadingRepository.BleImportOutcome.NeedsReviewRecorded -> false
            }
            manualState?.value = BleSyncState.Syncing(receivedCount = stats.totalCount)
            return shouldEarlyStop
        }

        bleManager.requestAllStoredRecords()

        var transferOutcome: TransferOutcome? = null
        val completedWithinTimeout = withTimeoutOrNull(TRANSFER_TIMEOUT_MS) {
            while (transferOutcome == null) {
                when (
                    val event = select<BatchEvent> {
                        bleManager.measurements.onReceive { BatchEvent.Packet(it) }
                        bleManager.racpResponses.onReceive { BatchEvent.Racp(it) }
                        disconnectSignal.onAwait { BatchEvent.Disconnected(it) }
                    }
                ) {
                    is BatchEvent.Packet -> {
                        if (processPayload(event.payload)) {
                            transferOutcome = TransferOutcome.EarlyStopped
                        }
                    }

                    is BatchEvent.Racp -> {
                        while (true) {
                            val pending = bleManager.measurements.tryReceive().getOrNull() ?: break
                            if (processPayload(pending)) {
                                transferOutcome = TransferOutcome.EarlyStopped
                                break
                            }
                        }
                        if (transferOutcome == null) {
                            transferOutcome = TransferOutcome.Racp(event.response)
                        }
                    }

                    is BatchEvent.Disconnected -> {
                        while (true) {
                            val pending = bleManager.measurements.tryReceive().getOrNull() ?: break
                            if (processPayload(pending)) {
                                transferOutcome = TransferOutcome.EarlyStopped
                                break
                            }
                        }
                        if (transferOutcome == null) {
                            transferOutcome = TransferOutcome.Disconnected(event.reason)
                        }
                    }
                }
            }
            true
        }

        return if (completedWithinTimeout == null) {
            while (true) {
                val pending = bleManager.measurements.tryReceive().getOrNull() ?: break
                if (processPayload(pending)) {
                    return TransferOutcome.EarlyStopped
                }
            }
            TransferOutcome.TimedOut
        } else {
            transferOutcome ?: TransferOutcome.TimedOut
        }
    }

    private class SyncStats {
        var newCount: Int = 0
        var totalCount: Int = 0
        var latestReadingId: String? = null
        var latestReadingTime: LocalDateTime? = null
    }

    private sealed interface BatchEvent {
        data class Packet(val payload: ByteArray) : BatchEvent
        data class Racp(val response: RacpProtocol.RacpResponse) : BatchEvent
        data class Disconnected(val reason: Int) : BatchEvent
    }

    private sealed interface TransferOutcome {
        data object EarlyStopped : TransferOutcome
        data class Racp(val response: RacpProtocol.RacpResponse) : TransferOutcome
        data class Disconnected(val reason: Int) : TransferOutcome
        data object TimedOut : TransferOutcome
    }

    companion object {
        @Volatile
        private var instance: Gd50SyncCoordinator? = null

        fun getInstance(context: Context): Gd50SyncCoordinator =
            instance ?: synchronized(this) {
                val app = context.applicationContext
                instance ?: Gd50SyncCoordinator(
                    app,
                    GlucoseReadingRepository(NivelaDatabase.getInstance(app).glucoseReadingDao()),
                ).also { instance = it }
            }

        const val EARLY_STOP_CONSECUTIVE_DUPLICATES = EarlyStopTracker.DEFAULT_THRESHOLD
        private const val PREFS_NAME = "nivela_ble_sync_prefs"
        private const val KEY_FULL_SYNC_PREFIX = "full_sync_completed_"
        private const val KEY_LAST_DEVICE = "last_device"
        private const val SCAN_TIMEOUT_MS = 15_000L
        private const val CONNECT_TIMEOUT_MS = 20_000L
        private const val TRANSFER_TIMEOUT_MS = 60_000L
        private const val ABORT_TIMEOUT_MS = 500L
    }
}
