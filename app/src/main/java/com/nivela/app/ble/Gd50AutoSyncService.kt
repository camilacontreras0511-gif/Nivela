package com.nivela.app.ble

import android.annotation.SuppressLint
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.nivela.app.ReadingNotifications
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class Gd50AutoSyncService : Service() {
    enum class Status { OFF, LISTENING, BLUETOOTH_OFF, RETRYING }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val coordinator by lazy { Gd50SyncCoordinator.getInstance(this) }
    private val adapter by lazy { getSystemService(BluetoothManager::class.java)?.adapter }
    private var activeScan: Pair<BluetoothLeScanner, ScanCallback>? = null
    private var retryJob: Job? = null
    private var syncJob: Job? = null
    private var nextConnectionAt = 0L
    private val bluetoothReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            refreshScan()
        }
    }

    override fun onCreate() {
        super.onCreate()
        ContextCompat.registerReceiver(
            this,
            bluetoothReceiver,
            IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED),
            ContextCompat.RECEIVER_EXPORTED,
        )
    }

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (configuredAddress(this) == null || !coordinator.hasBlePermissions()) {
            stopSelf()
            return START_NOT_STICKY
        }
        startForeground(
            ReadingNotifications.SERVICE_ID,
            ReadingNotifications.serviceNotification(this),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
        )
        refreshScan()
        return START_STICKY
    }

    @SuppressLint("MissingPermission")
    private fun refreshScan() {
        val address = configuredAddress(this)
        if (address == null || !coordinator.hasBlePermissions()) {
            stopSelf()
            return
        }
        val scanner = adapter?.takeIf { it.isEnabled }?.bluetoothLeScanner
        if (scanner == null) {
            retryJob?.cancel()
            retryJob = null
            stopScan()
            _status.value = Status.BLUETOOTH_OFF
            return
        }
        if (activeScan != null || retryJob?.isActive == true) return

        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                if (activeScan?.second !== this || !result.isConnectable ||
                    syncJob?.isActive == true || SystemClock.elapsedRealtime() < nextConnectionAt
                ) return

                syncJob = scope.launch {
                    try {
                        val readingId = withContext(Dispatchers.IO) {
                            coordinator.syncDetectedDevice(result.device)
                        }
                        if (readingId != null) {
                            ReadingNotifications.postReading(this@Gd50AutoSyncService, readingId)
                        }
                    } finally {
                        nextConnectionAt = SystemClock.elapsedRealtime() + RECONNECT_COOLDOWN_MS
                    }
                }
            }

            override fun onScanFailed(errorCode: Int) {
                if (activeScan?.second !== this) return
                stopScan()
                _status.value = Status.RETRYING
                retryJob = scope.launch {
                    delay(SCAN_RETRY_MS)
                    retryJob = null
                    refreshScan()
                }
            }
        }

        val filter = ScanFilter.Builder().setDeviceAddress(address).build()
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_BALANCED).build()
        activeScan = scanner to callback
        try {
            scanner.startScan(listOf(filter), settings, callback)
            _status.value = Status.LISTENING
        } catch (_: SecurityException) {
            stopSelf()
        } catch (_: IllegalStateException) {
            callback.onScanFailed(ScanCallback.SCAN_FAILED_INTERNAL_ERROR)
        }
    }

    @SuppressLint("MissingPermission")
    private fun stopScan() {
        val (scanner, callback) = activeScan ?: return
        activeScan = null
        if (coordinator.hasBlePermissions()) {
            runCatching { scanner.stopScan(callback) } // Bluetooth puede haberse apagado.
        }
    }

    override fun onDestroy() {
        unregisterReceiver(bluetoothReceiver)
        scope.cancel()
        stopScan()
        _status.value = Status.OFF
        super.onDestroy()
    }

    companion object {
        private const val PREFS_NAME = "nivela_auto_sync"
        private const val KEY_DEVICE_ADDRESS = "device_address"
        private const val RECONNECT_COOLDOWN_MS = 8_000L
        private const val SCAN_RETRY_MS = 35_000L
        private val _status = MutableStateFlow(Status.OFF)
        val status = _status.asStateFlow()

        fun enable(context: Context): Boolean {
            val coordinator = Gd50SyncCoordinator.getInstance(context)
            val address = coordinator.syncedDeviceAddress() ?: return false
            if (!BluetoothAdapter.checkBluetoothAddress(address) || !coordinator.hasBlePermissions()) {
                return false
            }
            prefs(context).edit().putString(KEY_DEVICE_ADDRESS, address).apply()
            if (start(context)) return true
            prefs(context).edit().remove(KEY_DEVICE_ADDRESS).apply()
            return false
        }

        fun resumeIfEnabled(context: Context) {
            if (_status.value == Status.OFF && configuredAddress(context) != null &&
                Gd50SyncCoordinator.getInstance(context).hasBlePermissions()
            ) {
                start(context)
            }
        }

        fun disable(context: Context) {
            prefs(context).edit().remove(KEY_DEVICE_ADDRESS).apply()
            context.stopService(Intent(context, Gd50AutoSyncService::class.java))
        }

        private fun start(context: Context): Boolean = try {
            ContextCompat.startForegroundService(context, Intent(context, Gd50AutoSyncService::class.java))
            true
        } catch (_: IllegalStateException) {
            false
        } catch (_: SecurityException) {
            false
        }

        private fun prefs(context: Context) =
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        private fun configuredAddress(context: Context): String? =
            prefs(context).getString(KEY_DEVICE_ADDRESS, null)
    }
}
