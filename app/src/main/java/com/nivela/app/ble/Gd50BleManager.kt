package com.nivela.app.ble

import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.content.Context
import com.nivela.app.ble.protocol.GattUuids
import com.nivela.app.ble.protocol.RacpProtocol
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import no.nordicsemi.android.ble.BleManager
import no.nordicsemi.android.ble.ktx.suspend
import no.nordicsemi.android.ble.observer.BondingObserver
import no.nordicsemi.android.ble.observer.ConnectionObserver

/**
 * Cliente GATT sobre Nordic BLE Library para el GlucoQuick GD50.
 *
 * - Ejecuta suscripción estrictamente secuencial: `0x2A18` (Notify) -> `0x2A34` (Notify si existe) -> `0x2A52` (Indicate).
 * - Soporta vinculación (`Bond`) bajo demanda gestionada por la cola GATT de Nordic.
 * - Ejecuta una sola operación RACP a la vez (`01 01`) y nunca envía borrado (`0x02`).
 * - No escribe valores de glucosa ni fechas personales en Logcat (RNF-04).
 */
internal class Gd50BleManager(
    context: Context,
    private val onBondingStateChanged: (isBonding: Boolean) -> Unit,
    private val onUnexpectedDisconnect: (reason: Int) -> Unit,
) : BleManager(context) {

    private var glucoseMeasurementChar: BluetoothGattCharacteristic? = null
    private var glucoseContextChar: BluetoothGattCharacteristic? = null
    private var racpChar: BluetoothGattCharacteristic? = null

    private var measurementChannel = Channel<ByteArray>(capacity = Channel.UNLIMITED)
    private var racpResponseChannel = Channel<RacpProtocol.RacpResponse>(capacity = Channel.UNLIMITED)

    val measurements: ReceiveChannel<ByteArray>
        get() = measurementChannel

    val racpResponses: ReceiveChannel<RacpProtocol.RacpResponse>
        get() = racpResponseChannel

    init {
        bondingObserver = object : BondingObserver {
            override fun onBondingRequired(device: BluetoothDevice) {
                onBondingStateChanged(true)
            }

            override fun onBonded(device: BluetoothDevice) {
                onBondingStateChanged(false)
            }

            override fun onBondingFailed(device: BluetoothDevice) {
                onBondingStateChanged(false)
            }
        }

        connectionObserver = object : ConnectionObserver {
            override fun onDeviceConnecting(device: BluetoothDevice) = Unit
            override fun onDeviceConnected(device: BluetoothDevice) = Unit
            override fun onDeviceFailedToConnect(device: BluetoothDevice, reason: Int) = Unit
            override fun onDeviceReady(device: BluetoothDevice) = Unit
            override fun onDeviceDisconnecting(device: BluetoothDevice) = Unit
            override fun onDeviceDisconnected(device: BluetoothDevice, reason: Int) {
                if (reason != ConnectionObserver.REASON_SUCCESS) {
                    onUnexpectedDisconnect(reason)
                }
            }
        }
    }

    /**
     * Prepara canales nuevos para una sesión de transferencia limpia.
     */
    fun resetChannels() {
        measurementChannel.close()
        racpResponseChannel.close()
        measurementChannel = Channel(capacity = Channel.UNLIMITED)
        racpResponseChannel = Channel(capacity = Channel.UNLIMITED)
    }

    fun closeMeasurementStream() {
        measurementChannel.close()
    }

    override fun isRequiredServiceSupported(gatt: BluetoothGatt): Boolean {
        val service = gatt.getService(GattUuids.GLUCOSE_SERVICE) ?: return false
        glucoseMeasurementChar = service.getCharacteristic(GattUuids.GLUCOSE_MEASUREMENT)
        glucoseContextChar = service.getCharacteristic(GattUuids.GLUCOSE_MEASUREMENT_CONTEXT)
        racpChar = service.getCharacteristic(GattUuids.RACP)

        val measurementProps = glucoseMeasurementChar?.properties ?: 0
        val racpProps = racpChar?.properties ?: 0

        val measurementSupportsNotify =
            (measurementProps and BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0
        val racpSupportsWrite =
            (racpProps and BluetoothGattCharacteristic.PROPERTY_WRITE) != 0
        val racpSupportsIndicate =
            (racpProps and BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0

        return measurementSupportsNotify && racpSupportsWrite && racpSupportsIndicate
    }

    override fun initialize() {
        // Suscripción estrictamente secuencial en la cola GATT de Nordic:
        // 1. Notifications en 0x2A18
        setNotificationCallback(glucoseMeasurementChar).with { _, data ->
            data.value?.let { bytes ->
                measurementChannel.trySend(bytes.copyOf())
            }
        }
        enableNotifications(glucoseMeasurementChar).enqueue()

        // 2. Notifications en 0x2A34 (opcional, solo si existe)
        glucoseContextChar?.let { contextChar ->
            setNotificationCallback(contextChar).with { _, _ ->
                // Contexto opcional reservado para correlación futura por sequenceNumber.
            }
            enableNotifications(contextChar).enqueue()
        }

        // 3. Indications en 0x2A52 (RACP)
        setIndicationCallback(racpChar).with { _, data ->
            data.value?.let { bytes ->
                racpResponseChannel.trySend(RacpProtocol.parseResponse(bytes))
            }
        }
        enableIndications(racpChar).enqueue()
    }

    override fun onServicesInvalidated() {
        glucoseMeasurementChar = null
        glucoseContextChar = null
        racpChar = null
    }

    /**
     * Privacidad (RNF-04): desactiva logs internos de paquetes BLE en Logcat.
     */
    override fun log(priority: Int, message: String) = Unit

    suspend fun connectAndSubscribe(device: BluetoothDevice, timeoutMs: Long) {
        connect(device)
            .useAutoConnect(false)
            .timeout(timeoutMs)
            .retry(1, 200)
            .suspend()
    }

    /**
     * Envía un comando RACP sobre `0x2A52` una vez que las suscripciones y el Bond están activos.
     */
    suspend fun sendRacpCommand(command: ByteArray) {
        val target = requireNotNull(racpChar) { "Característica RACP (0x2A52) no disponible." }
        writeCharacteristic(
            target,
            command,
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT,
        ).suspend()
    }

    /**
     * Envía el comando RACP `01 01` (historial completo).
     */
    suspend fun requestAllStoredRecords() {
        sendRacpCommand(RacpProtocol.reportAllRecords())
    }

    /**
     * Envía el comando RACP `01 02 01 LL HH` (registros con secuencia `<= maxSequence`).
     */
    suspend fun requestRecordsUpToSequence(maxSequence: Int) {
        sendRacpCommand(RacpProtocol.reportUpToSequence(maxSequence))
    }

    suspend fun disconnectSafely() {
        try {
            if (isConnected) {
                disconnect().suspend()
            }
        } catch (_: Exception) {
            // Ignorar errores al cerrar una conexión ya caída.
        }
    }
}
