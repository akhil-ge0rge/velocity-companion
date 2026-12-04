package com.example.myapplication

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.myapplication.ble.BleWatchManager
import com.example.myapplication.ble.ConnectionState
import com.example.myapplication.ble.RawPacket
import com.example.myapplication.ble.WatchDevice
import com.example.myapplication.ble.WatchInfo
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class WatchViewModel(app: Application) : AndroidViewModel(app) {

    private val ble = BleWatchManager(app)

    val devices: StateFlow<List<WatchDevice>> = ble.devices
    val isScanning: StateFlow<Boolean> = ble.isScanning
    val connectionState: StateFlow<ConnectionState> = ble.connectionState
    val info: StateFlow<WatchInfo> = ble.info
    val error: StateFlow<String?> = ble.error
    val packets: StateFlow<List<RawPacket>> = ble.packets

    private val _selected = MutableStateFlow<WatchDevice?>(null)
    val selected: StateFlow<WatchDevice?> = _selected.asStateFlow()

    val isBluetoothSupported get() = ble.isBluetoothSupported
    val isBluetoothEnabled get() = ble.isBluetoothEnabled

    private var scanTimeout: Job? = null

    /** Call once permissions are granted and Bluetooth is on. */
    fun onReady() {
        ble.loadBondedDevices()
        if (devices.value.none { it.rssi != null }) startScan()
    }

    fun startScan() {
        ble.startScan()
        scanTimeout?.cancel()
        scanTimeout = viewModelScope.launch {
            delay(SCAN_DURATION_MS)
            ble.stopScan()
        }
    }

    fun stopScan() {
        scanTimeout?.cancel()
        ble.stopScan()
    }

    fun open(device: WatchDevice) {
        stopScan()
        _selected.value = device
        ble.connect(device.address)
    }

    fun reconnect() {
        _selected.value?.let { ble.connect(it.address) }
    }

    fun readAll() = ble.readAll()

    fun refreshHealth() = ble.refreshHealth()

    fun syncHistory() = ble.syncHistory()

    fun startMeasure() = ble.startMeasure(BleWatchManager.MEASURE_HEART_RATE, minutes = 1)

    fun stopMeasure() = ble.stopMeasure()

    fun syncTimeWithPhone() = ble.syncTimeWithPhone()

    fun setWatchFace(position: Int) = ble.setDial(position)

    fun findWatch(onDone: (Boolean) -> Unit) = ble.findWatch(onDone)

    fun stopFindingPhone() = ble.stopFindingPhone()

    fun saveSchedule(schedule: com.example.myapplication.ble.FitCloudProtocol.Schedule, edited: ByteArray) =
        ble.saveSchedule(schedule, edited)

    fun setManualTime(watchMillis: Long) = ble.setManualTime(watchMillis)

    fun close() {
        _selected.value = null
        if (info.value.isMeasuring) {
            // Give the stop command time to reach the watch before the link drops.
            ble.stopMeasure()
            viewModelScope.launch {
                delay(500)
                ble.disconnect()
            }
        } else {
            ble.disconnect()
        }
    }

    override fun onCleared() {
        ble.stopScan()
        ble.release()
    }

    private companion object {
        const val SCAN_DURATION_MS = 15_000L
    }
}
