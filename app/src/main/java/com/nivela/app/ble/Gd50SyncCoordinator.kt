package com.nivela.app.ble

import android.content.Context
import com.nivela.app.ble.protocol.Gd50PacketParser
import com.nivela.app.ble.protocol.RacpProtocol
import com.nivela.app.data.GlucoseReadingRepository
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
 * permisos/adaptador -> escaneo -> conexión + suscripción secuencial + bond -> RACP `01 01`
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

        var newCount = 0
        var totalCount = 0
        var latestReadingId: String? = null
        val parser = Gd50PacketParser()
        var collectorJob: Job? = null

        try {
            bleManager.resetChannels()
            _state.value = BleSyncState.Connecting

            // Conexión + descubrimiento 0x1808 + suscripciones secuenciales + Bond bajo demanda
            bleManager.connectAndSubscribe(device, CONNECT_TIMEOUT_MS)

            val deviceId = device.address ?: "GD50"
            _state.value = BleSyncState.Syncing(receivedCount = 0)

            // Recolección y persistencia incremental en Room conforme llegan paquetes 0x2A18
            collectorJob = scope.launch {
                for (payload in bleManager.measurements) {
                    val parsed = parser.parse(payload)
                    val outcome = repository.importBleResult(deviceId, parsed)
                    totalCount += 1
                    when (outcome) {
                        is GlucoseReadingRepository.BleImportOutcome.Inserted -> {
                            newCount += 1
                            latestReadingId = outcome.reading.id
                        }
                        is GlucoseReadingRepository.BleImportOutcome.ConflictRecorded -> {
                            // Conflicto preservado en Room para revisión.
                        }
                        is GlucoseReadingRepository.BleImportOutcome.NeedsReviewRecorded -> {
                            // Paquete inválido preservado en revisión sin convertir a 0 mg/dL.
                        }
                        is GlucoseReadingRepository.BleImportOutcome.DuplicateIgnored -> Unit
                    }
                    if (_state.value is BleSyncState.Syncing) {
                        _state.value = BleSyncState.Syncing(receivedCount = totalCount)
                    }
                }
            }

            // Solicitar historial completo (`01 01`) automáticamente sin esperar al usuario
            bleManager.requestAllStoredRecords()

            // Esperar respuesta de cierre en 0x2A52, desconexión inesperada o timeout de 60s
            val transferOutcome = withTimeoutOrNull(TRANSFER_TIMEOUT_MS) {
                select<TransferOutcome> {
                    bleManager.racpResponses.onReceive { response ->
                        TransferOutcome.Racp(response)
                    }
                    disconnectSignal.onAwait { reason ->
                        TransferOutcome.Disconnected(reason)
                    }
                }
            } ?: TransferOutcome.TimedOut

            // Drenar todos los paquetes ya recibidos en el canal antes de emitir el estado final
            bleManager.closeMeasurementStream()
            collectorJob.join()

            when (transferOutcome) {
                is TransferOutcome.Racp -> when (val response = transferOutcome.response) {
                    is RacpProtocol.RacpResponse.Success -> {
                        _state.value = if (newCount > 0) {
                            BleSyncState.Completed(
                                newCount = newCount,
                                totalCount = totalCount,
                                latestReadingId = latestReadingId,
                            )
                        } else {
                            BleSyncState.NoNewReadings
                        }
                    }

                    is RacpProtocol.RacpResponse.NoRecordsFound -> {
                        _state.value = BleSyncState.NoNewReadings
                    }

                    is RacpProtocol.RacpResponse.Error -> {
                        val msg = "El glucómetro reportó un error RACP (código ${response.responseCode})."
                        _state.value = if (newCount > 0) {
                            BleSyncState.Incomplete(savedCount = newCount, reason = msg)
                        } else {
                            BleSyncState.Error(msg)
                        }
                    }

                    is RacpProtocol.RacpResponse.RecordCount,
                    is RacpProtocol.RacpResponse.Invalid -> {
                        val msg = "Respuesta inesperada del glucómetro durante la transferencia."
                        _state.value = if (newCount > 0) {
                            BleSyncState.Incomplete(savedCount = newCount, reason = msg)
                        } else {
                            BleSyncState.Error(msg)
                        }
                    }
                }

                is TransferOutcome.Disconnected -> {
                    val msg = "Se perdió la conexión con el glucómetro antes de completar la sincronización."
                    _state.value = if (newCount > 0) {
                        BleSyncState.Incomplete(savedCount = newCount, reason = msg)
                    } else {
                        BleSyncState.Error(msg)
                    }
                }

                TransferOutcome.TimedOut -> {
                    val msg = "Tiempo de espera agotado (60 s) esperando confirmación del glucómetro."
                    _state.value = if (newCount > 0) {
                        BleSyncState.Incomplete(savedCount = newCount, reason = msg)
                    } else {
                        BleSyncState.Error(msg)
                    }
                }
            }
        } catch (cancel: CancellationException) {
            withContext(NonCancellable) {
                bleManager.closeMeasurementStream()
                collectorJob?.join()
            }
            _state.value = BleSyncState.Idle
            throw cancel
        } catch (_: Exception) {
            withContext(NonCancellable) {
                bleManager.closeMeasurementStream()
                collectorJob?.join()
            }
            val msg = "No se pudo completar la conexión con el glucómetro."
            _state.value = if (newCount > 0) {
                BleSyncState.Incomplete(savedCount = newCount, reason = msg)
            } else {
                BleSyncState.Error(msg)
            }
        } finally {
            withContext(NonCancellable) {
                bleManager.disconnectSafely()
                bleManager.close()
            }
        }
    }

    private sealed interface TransferOutcome {
        data class Racp(val response: RacpProtocol.RacpResponse) : TransferOutcome
        data class Disconnected(val reason: Int) : TransferOutcome
        data object TimedOut : TransferOutcome
    }

    companion object {
        private const val SCAN_TIMEOUT_MS = 15_000L
        private const val CONNECT_TIMEOUT_MS = 20_000L
        private const val TRANSFER_TIMEOUT_MS = 60_000L
    }
}
