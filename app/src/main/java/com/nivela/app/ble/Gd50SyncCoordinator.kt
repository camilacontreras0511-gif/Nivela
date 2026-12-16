package com.nivela.app.ble

import android.content.Context
import com.nivela.app.ble.protocol.Gd50PacketParser
import com.nivela.app.ble.protocol.RacpProtocol
import com.nivela.app.data.GlucoseReadingRepository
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
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Orquestador del flujo completo de sincronización BLE con el GlucoQuick GD50:
 * permisos/adaptador -> escaneo -> conexión + suscripción secuencial + bond
 * -> RACP rápido (`<= 30`) con respaldo automático a historial completo (`01 01`)
 * -> parseo y persistencia incremental en Room -> cierre o conservación parcial.
 */
internal class Gd50SyncCoordinator(
    context: Context,
    private val repository: GlucoseReadingRepository,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {

    private val appContext = context.applicationContext
    private val scanner = Gd50Scanner(appContext)

    private val _state = MutableStateFlow<BleSyncState>(BleSyncState.Idle)
    val state: StateFlow<BleSyncState> = _state.asStateFlow()

    private var activeJob: Job? = null

    fun hasBlePermissions(): Boolean = scanner.hasBlePermissions()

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
            runSyncFlow()
        }
    }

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
        val device = when (val scan = scanner.scanForGd50(SCAN_TIMEOUT_MS)) {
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

        val disconnectSignal = CompletableDeferred<Int>()
        val bleManager = Gd50BleManager(
            context = appContext,
            onBondingStateChanged = { bonding ->
                if (bonding && _state.value is BleSyncState.Connecting) {
                    _state.value = BleSyncState.Bonding
                }
            },
            onUnexpectedDisconnect = { reason ->
                disconnectSignal.complete(reason)
            },
        )

        val stats = SyncStats()

        try {
            bleManager.resetChannels()
            _state.value = BleSyncState.Connecting

            // Conexión + descubrimiento 0x1808 + suscripciones secuenciales + Bond bajo demanda
            bleManager.connectAndSubscribe(device, CONNECT_TIMEOUT_MS)

            val deviceId = device.address ?: "GD50"
            val hasPreviousReadings = repository.hasSyncedDevice(deviceId)
            _state.value = BleSyncState.Syncing(receivedCount = 0)

            var finalOutcome: TransferOutcome
            if (!hasPreviousReadings) {
                // Primera sincronización: historial completo (`01 01`)
                finalOutcome = executeRacpBatch(
                    bleManager = bleManager,
                    deviceId = deviceId,
                    command = RacpProtocol.reportAllRecords(),
                    disconnectSignal = disconnectSignal,
                    stats = stats,
                ).outcome
            } else {
                // Sincronizaciones posteriores: lote rápido (`<= 30`)
                val fastBatch = executeRacpBatch(
                    bleManager = bleManager,
                    deviceId = deviceId,
                    command = RacpProtocol.reportUpToSequence(FAST_SYNC_MAX_SEQUENCE),
                    disconnectSignal = disconnectSignal,
                    stats = stats,
                )
                val shouldFallbackToAll = when (val o = fastBatch.outcome) {
                    is TransferOutcome.Racp -> when (o.response) {
                        is RacpProtocol.RacpResponse.Success ->
                            fastBatch.batchValidNew > 0 && fastBatch.batchValidDuplicate == 0
                        is RacpProtocol.RacpResponse.NoRecordsFound -> true
                        is RacpProtocol.RacpResponse.Error ->
                            o.response.responseCode == RacpProtocol.RESPONSE_OPERATOR_NOT_SUPPORTED ||
                                o.response.responseCode == RacpProtocol.RESPONSE_INVALID_OPERATOR
                        else -> false
                    }
                    else -> false
                }

                finalOutcome = if (shouldFallbackToAll) {
                    executeRacpBatch(
                        bleManager = bleManager,
                        deviceId = deviceId,
                        command = RacpProtocol.reportAllRecords(),
                        disconnectSignal = disconnectSignal,
                        stats = stats,
                    ).outcome
                } else {
                    fastBatch.outcome
                }
            }

            when (finalOutcome) {
                is TransferOutcome.Racp -> when (val response = finalOutcome.response) {
                    is RacpProtocol.RacpResponse.Success -> {
                        _state.value = if (stats.newCount > 0) {
                            BleSyncState.Completed(
                                newCount = stats.newCount,
                                totalCount = stats.totalCount,
                                latestReadingId = stats.latestReadingId,
                            )
                        } else {
                            BleSyncState.NoNewReadings
                        }
                    }

                    is RacpProtocol.RacpResponse.NoRecordsFound -> {
                        _state.value = if (stats.newCount > 0) {
                            BleSyncState.Completed(
                                newCount = stats.newCount,
                                totalCount = stats.totalCount,
                                latestReadingId = stats.latestReadingId,
                            )
                        } else {
                            BleSyncState.NoNewReadings
                        }
                    }

                    is RacpProtocol.RacpResponse.Error -> {
                        val msg = "El glucómetro reportó un error RACP (código ${response.responseCode})."
                        _state.value = if (stats.newCount > 0) {
                            BleSyncState.Incomplete(savedCount = stats.newCount, reason = msg)
                        } else {
                            BleSyncState.Error(msg)
                        }
                    }

                    is RacpProtocol.RacpResponse.RecordCount,
                    is RacpProtocol.RacpResponse.Invalid -> {
                        val msg = "Respuesta inesperada del glucómetro durante la transferencia."
                        _state.value = if (stats.newCount > 0) {
                            BleSyncState.Incomplete(savedCount = stats.newCount, reason = msg)
                        } else {
                            BleSyncState.Error(msg)
                        }
                    }
                }

                is TransferOutcome.Disconnected -> {
                    val msg = "Se perdió la conexión con el glucómetro antes de completar la sincronización."
                    _state.value = if (stats.newCount > 0) {
                        BleSyncState.Incomplete(savedCount = stats.newCount, reason = msg)
                    } else {
                        BleSyncState.Error(msg)
                    }
                }

                TransferOutcome.TimedOut -> {
                    val msg = "Tiempo de espera agotado (60 s) esperando confirmación del glucómetro."
                    _state.value = if (stats.newCount > 0) {
                        BleSyncState.Incomplete(savedCount = stats.newCount, reason = msg)
                    } else {
                        BleSyncState.Error(msg)
                    }
                }
            }
        } catch (cancel: CancellationException) {
            _state.value = BleSyncState.Idle
            throw cancel
        } catch (_: Exception) {
            val msg = "No se pudo completar la conexión con el glucómetro."
            _state.value = if (stats.newCount > 0) {
                BleSyncState.Incomplete(savedCount = stats.newCount, reason = msg)
            } else {
                BleSyncState.Error(msg)
            }
        } finally {
            withContext(NonCancellable) {
                bleManager.closeMeasurementStream()
                bleManager.disconnectSafely()
                bleManager.close()
            }
        }
    }

    private suspend fun executeRacpBatch(
        bleManager: Gd50BleManager,
        deviceId: String,
        command: ByteArray,
        disconnectSignal: CompletableDeferred<Int>,
        stats: SyncStats,
    ): BatchResult {
        val parser = Gd50PacketParser()
        var batchValidNew = 0
        var batchValidDuplicate = 0

        suspend fun processPayload(payload: ByteArray) {
            val parsed = parser.parse(payload)
            val outcome = repository.importBleResult(deviceId, parsed)
            stats.totalCount += 1
            when (outcome) {
                is GlucoseReadingRepository.BleImportOutcome.Inserted -> {
                    stats.newCount += 1
                    batchValidNew += 1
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
                }
                is GlucoseReadingRepository.BleImportOutcome.DuplicateIgnored -> {
                    if (parsed is Gd50PacketParser.ParseResult.Valid) {
                        batchValidDuplicate += 1
                    }
                }
                is GlucoseReadingRepository.BleImportOutcome.ConflictRecorded,
                is GlucoseReadingRepository.BleImportOutcome.NeedsReviewRecorded -> Unit
            }
            if (_state.value is BleSyncState.Syncing) {
                _state.value = BleSyncState.Syncing(receivedCount = stats.totalCount)
            }
        }

        bleManager.sendRacpCommand(command)

        var batchOutcome: TransferOutcome? = null
        val completedWithinTimeout = withTimeoutOrNull(TRANSFER_TIMEOUT_MS) {
            while (batchOutcome == null) {
                when (
                    val event = select<BatchEvent> {
                        bleManager.measurements.onReceive { BatchEvent.Packet(it) }
                        bleManager.racpResponses.onReceive { BatchEvent.Racp(it) }
                        disconnectSignal.onAwait { BatchEvent.Disconnected(it) }
                    }
                ) {
                    is BatchEvent.Packet -> processPayload(event.payload)
                    is BatchEvent.Racp -> {
                        // Drenar cualquier notificación 0x2A18 ya encolada antes de la indicación 0x2A52
                        while (true) {
                            val pending = bleManager.measurements.tryReceive().getOrNull() ?: break
                            processPayload(pending)
                        }
                        batchOutcome = TransferOutcome.Racp(event.response)
                    }
                    is BatchEvent.Disconnected -> {
                        while (true) {
                            val pending = bleManager.measurements.tryReceive().getOrNull() ?: break
                            processPayload(pending)
                        }
                        batchOutcome = TransferOutcome.Disconnected(event.reason)
                    }
                }
            }
            true
        }

        val resolvedOutcome = if (completedWithinTimeout == null) {
            while (true) {
                val pending = bleManager.measurements.tryReceive().getOrNull() ?: break
                processPayload(pending)
            }
            TransferOutcome.TimedOut
        } else {
            batchOutcome ?: TransferOutcome.TimedOut
        }

        return BatchResult(
            outcome = resolvedOutcome,
            batchValidNew = batchValidNew,
            batchValidDuplicate = batchValidDuplicate,
        )
    }

    private class SyncStats {
        var newCount: Int = 0
        var totalCount: Int = 0
        var latestReadingId: String? = null
        var latestReadingTime: LocalDateTime? = null
    }

    private data class BatchResult(
        val outcome: TransferOutcome,
        val batchValidNew: Int,
        val batchValidDuplicate: Int,
    )

    private sealed interface BatchEvent {
        data class Packet(val payload: ByteArray) : BatchEvent
        data class Racp(val response: RacpProtocol.RacpResponse) : BatchEvent
        data class Disconnected(val reason: Int) : BatchEvent
    }

    private sealed interface TransferOutcome {
        data class Racp(val response: RacpProtocol.RacpResponse) : TransferOutcome
        data class Disconnected(val reason: Int) : TransferOutcome
        data object TimedOut : TransferOutcome
    }

    companion object {
        const val FAST_SYNC_MAX_SEQUENCE = 30
        private const val SCAN_TIMEOUT_MS = 15_000L
        private const val CONNECT_TIMEOUT_MS = 20_000L
        private const val TRANSFER_TIMEOUT_MS = 60_000L
    }
}
