package com.nivela.app.ble

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.ParcelUuid
import androidx.core.content.ContextCompat
import com.nivela.app.ble.protocol.GattUuids
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

internal class Gd50Scanner(private val context: Context) {

    sealed interface ScanOutcome {
        data class Found(val device: BluetoothDevice) : ScanOutcome
        data object NotFound : ScanOutcome
        data object MissingPermissions : ScanOutcome
        data object BluetoothDisabled : ScanOutcome
        data object BleNotSupported : ScanOutcome
        data class Failed(val errorCode: Int) : ScanOutcome
    }

    fun hasBlePermissions(): Boolean {
        val hasScan = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.BLUETOOTH_SCAN,
        ) == PackageManager.PERMISSION_GRANTED
        val hasConnect = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.BLUETOOTH_CONNECT,
        ) == PackageManager.PERMISSION_GRANTED
        return hasScan && hasConnect
    }

    fun isBluetoothEnabled(): Boolean = getAdapter()?.isEnabled == true

    private fun getBluetoothManager(): BluetoothManager? =
        context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager

    private fun getAdapter(): BluetoothAdapter? = getBluetoothManager()?.adapter

    @SuppressLint("MissingPermission")
    suspend fun scanForGd50(
        timeoutMs: Long = DEFAULT_SCAN_TIMEOUT_MS,
        knownDeviceIds: Set<String> = emptySet(),
    ): ScanOutcome {
        if (!hasBlePermissions()) return ScanOutcome.MissingPermissions

        val manager = getBluetoothManager() ?: return ScanOutcome.BleNotSupported
        val adapter = manager.adapter ?: return ScanOutcome.BleNotSupported
        if (!adapter.isEnabled) return ScanOutcome.BluetoothDisabled

        // Si el GD50 ya mantiene una conexión GATT activa, deja de emitir advertising:
        // reutilizarlo directamente sin depender del escaneo.
        findConnectedGd50(manager, knownDeviceIds)?.let { connected ->
            return ScanOutcome.Found(connected)
        }

        val scanner = adapter.bluetoothLeScanner ?: return ScanOutcome.BleNotSupported

        val result = withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine<ScanOutcome> { continuation ->
                val callback = object : ScanCallback() {
                    override fun onScanResult(callbackType: Int, result: ScanResult) {
                        val device = result.device ?: return
                        if (isGd50(result, device)) {
                            stopScanSafely(scanner, this)
                            if (continuation.isActive) {
                                continuation.resume(ScanOutcome.Found(device))
                            }
                        }
                    }

                    override fun onBatchScanResults(results: MutableList<ScanResult>) {
                        val match = results.firstOrNull { r ->
                            r.device?.let { isGd50(r, it) } == true
                        } ?: return
                        stopScanSafely(scanner, this)
                        if (continuation.isActive) {
                            continuation.resume(ScanOutcome.Found(match.device))
                        }
                    }

                    override fun onScanFailed(errorCode: Int) {
                        stopScanSafely(scanner, this)
                        if (continuation.isActive) {
                            continuation.resume(ScanOutcome.Failed(errorCode))
                        }
                    }
                }

                val filters = listOf(
                    ScanFilter.Builder()
                        .setDeviceName(GattUuids.GD50_DEVICE_NAME)
                        .build(),
                    ScanFilter.Builder()
                        .setServiceUuid(ParcelUuid(GattUuids.GLUCOSE_SERVICE))
                        .build(),
                )
                val settings = ScanSettings.Builder()
                    .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                    .build()

                continuation.invokeOnCancellation {
                    stopScanSafely(scanner, callback)
                }

                try {
                    scanner.startScan(filters, settings, callback)
                } catch (_: SecurityException) {
                    if (continuation.isActive) {
                        continuation.resume(ScanOutcome.MissingPermissions)
                    }
                }
            }
        }

        return result ?: ScanOutcome.NotFound
    }

    @SuppressLint("MissingPermission")
    private fun findConnectedGd50(
        manager: BluetoothManager,
        knownDeviceIds: Set<String>,
    ): BluetoothDevice? {
        return try {
            manager.getConnectedDevices(BluetoothProfile.GATT).firstOrNull { device ->
                val matchesName = device.name?.equals(GattUuids.GD50_DEVICE_NAME, ignoreCase = true) == true
                val matchesKnownMac = device.address != null && knownDeviceIds.any {
                    it.equals(device.address, ignoreCase = true)
                }
                matchesName || matchesKnownMac
            }
        } catch (_: SecurityException) {
            null
        }
    }

    @SuppressLint("MissingPermission")
    private fun isGd50(result: ScanResult, device: BluetoothDevice): Boolean {
        val advertisedName = result.scanRecord?.deviceName ?: device.name
        if (advertisedName != null && advertisedName.equals(GattUuids.GD50_DEVICE_NAME, ignoreCase = true)) {
            return true
        }
        val uuids = result.scanRecord?.serviceUuids.orEmpty()
        return uuids.any { it.uuid == GattUuids.GLUCOSE_SERVICE }
    }

    @SuppressLint("MissingPermission")
    private fun stopScanSafely(
        scanner: android.bluetooth.le.BluetoothLeScanner,
        callback: ScanCallback,
    ) {
        try {
            scanner.stopScan(callback)
        } catch (_: Exception) {
            // Ignorar si Bluetooth se apagó o el escaneo ya estaba detenido.
        }
    }

    companion object {
        const val DEFAULT_SCAN_TIMEOUT_MS = 15_000L
    }
}
