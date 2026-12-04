package com.example.myapplication.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.IntentFilter
import android.content.Intent
import android.content.BroadcastReceiver
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.UUID

data class WatchDevice(
    val address: String,
    val name: String?,
    val rssi: Int?,
    val bonded: Boolean,
)

enum class ConnectionState { Disconnected, Connecting, Connected }

data class CharacteristicInfo(
    val service: UUID,
    val uuid: UUID,
    val properties: Int,
    /** ATT handle of the characteristic's value. Same for every phone, so traces can be mapped. */
    val handle: Int,
) {
    val propertiesLabel: String
        get() = buildList {
            if (properties and BluetoothGattCharacteristic.PROPERTY_READ != 0) add("read")
            if (properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0) add("write")
            if (properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0) add("write-nr")
            if (properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0) add("notify")
            if (properties and BluetoothGattCharacteristic.PROPERTY_INDICATE != 0) add("indicate")
        }.joinToString(" ")
}

data class GattServiceInfo(
    val uuid: UUID,
    val description: String,
    val characteristics: List<CharacteristicInfo>,
)

data class RawPacket(
    val timeMillis: Long,
    val kind: String, // "read", "notify" or "write"
    val service: UUID,
    val characteristic: UUID,
    val bytes: ByteArray,
) {
    val hex: String get() = bytes.toHex()
}

data class WatchInfo(
    val batteryLevel: Int? = null,
    val manufacturer: String? = null,
    val model: String? = null,
    val firmware: String? = null,
    val heartRate: Int? = null,
    val hasHeartRateService: Boolean = false,
    val steps: Int? = null,
    val distanceMeters: Int? = null,
    /** Small calories (cal); divide by 1000 for kcal. */
    val calories: Int? = null,
    val services: List<GattServiceInfo> = emptyList(),
    /** Raw battery reply from the private protocol: [charging, a, b]. */
    val batteryRaw: ByteArray? = null,
    val charging: Boolean? = null,
    val today: FitCloudProtocol.TodayTotals? = null,
    val measurement: FitCloudProtocol.Measurement? = null,
    val isMeasuring: Boolean = false,
    /** When [measurement] last got a non-zero value. */
    val measuredAt: Long? = null,
    /** Login reply status (0 = OK), or null if no login was attempted. */
    val loginStatus: Int? = null,
    val history: WatchHistory = WatchHistory(),
    val clock: WatchClock = WatchClock(),
    val faces: WatchFaces = WatchFaces(),
    val settings: WatchSettings = WatchSettings(),
    /** True while the phone is ringing because the watch asked to find it. */
    val findingPhone: Boolean = false,
)

/** Schedules read from the watch; a null one isn't offered by this watch (or hasn't arrived). */
data class WatchSettings(
    val loaded: Boolean = false,
    val healthMonitor: FitCloudProtocol.Schedule? = null,
    val raiseToWake: FitCloudProtocol.Schedule? = null,
    val doNotDisturb: FitCloudProtocol.Schedule? = null,
    /** Setting id being written, or null when idle. */
    val saving: Int? = null,
    val error: String? = null,
) {
    fun with(s: FitCloudProtocol.Schedule) = when (s.id) {
        FitCloudProtocol.CONFIG_HEALTH_MONITOR -> copy(healthMonitor = s)
        FitCloudProtocol.CONFIG_RAISE_TO_WAKE -> copy(raiseToWake = s)
        FitCloudProtocol.CONFIG_DND -> copy(doNotDisturb = s)
        else -> this
    }
}

data class WatchFaces(
    val info: FitCloudProtocol.DialInfo? = null,
    /** Slot being switched to, or null when idle. */
    val switchingTo: Int? = null,
    val error: String? = null,
)

/**
 * What the app last did to the watch's clock. The watch can't be asked for its time, so the app
 * tracks it as an offset from the phone's clock.
 */
data class WatchClock(
    /** Watch time minus phone time, in ms. 0 when synced with the phone. */
    val offsetMillis: Long = 0,
    /** True while a manual time is in force; the app then stops syncing with the phone. */
    val manual: Boolean = false,
    /** Phone time when the clock was last set, or null if not set this connection. */
    val setAt: Long? = null,
    val pending: Boolean = false,
    val error: String? = null,
)

data class WatchHistory(
    val steps: List<FitCloudHistory.StepSample> = emptyList(),
    val heartRate: List<FitCloudHistory.Sample> = emptyList(),
    val oxygen: List<FitCloudHistory.Sample> = emptyList(),
    val sleep: List<FitCloudHistory.SleepSegment> = emptyList(),
    /** Type being synced, or null when idle. */
    val syncing: FitCloudHistory.Type? = null,
    val lastSync: Long? = null,
    val message: String? = null,
)

fun ByteArray.toHex(): String = joinToString(" ") { "%02X".format(it) }

/** Short 16-bit form of a UUID (e.g. "ff03"), for logs and the UI. */
fun UUID.short(): String = toString().substring(4, 8)

/**
 * Scans for, connects to and reads data from Bluetooth LE watches.
 *
 * Besides the standard services, it reads every readable characteristic and subscribes to
 * every notifying one (except firmware-update and HID services) and logs the raw bytes under
 * the logcat tag [LOG_TAG]. That log is what's used to work out a watch's private protocol.
 *
 * All callers must hold the Bluetooth permissions (MainActivity requests them before any of
 * this is used), so the lint check is suppressed for the whole class.
 *
 * Android only allows one GATT operation in flight at a time, so reads, writes and
 * descriptor writes go through a simple queue that runs on the main thread.
 */
@SuppressLint("MissingPermission")
class BleWatchManager(context: Context) {

    private val appContext = context.applicationContext
    private val adapter: BluetoothAdapter? =
        (appContext.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
    private val main = Handler(Looper.getMainLooper())

    val isBluetoothSupported: Boolean get() = adapter != null
    val isBluetoothEnabled: Boolean get() = adapter?.isEnabled == true

    // ---------------------------------------------------------------- scanning

    private val _devices = MutableStateFlow<List<WatchDevice>>(emptyList())
    val devices: StateFlow<List<WatchDevice>> = _devices.asStateFlow()

    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val device = result.device
            val name = result.scanRecord?.deviceName ?: device.name
            upsert(
                WatchDevice(
                    address = device.address,
                    name = name,
                    rssi = result.rssi,
                    bonded = device.bondState == BluetoothDevice.BOND_BONDED,
                )
            )
        }

        override fun onScanFailed(errorCode: Int) {
            _isScanning.value = false
        }
    }

    /**
     * Fills the list with devices already paired to the phone. A watch that is currently
     * connected to its own companion app often stops advertising, so it may only appear here.
     */
    fun loadBondedDevices() {
        adapter?.bondedDevices.orEmpty()
            .filter { it.type != BluetoothDevice.DEVICE_TYPE_CLASSIC }
            .forEach { upsert(WatchDevice(it.address, it.name, rssi = null, bonded = true)) }
    }

    fun startScan() {
        val scanner = adapter?.bluetoothLeScanner ?: return
        if (_isScanning.value) return
        _devices.update { list -> list.filter { it.bonded }.map { it.copy(rssi = null) } }
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()
        scanner.startScan(null, settings, scanCallback)
        _isScanning.value = true
    }

    fun stopScan() {
        if (!_isScanning.value) return
        if (isBluetoothEnabled) adapter?.bluetoothLeScanner?.stopScan(scanCallback)
        _isScanning.value = false
    }

    private fun upsert(device: WatchDevice) {
        _devices.update { list ->
            val existing = list.find { it.address == device.address }
            val merged = if (existing == null) device else device.copy(
                name = device.name ?: existing.name,
                rssi = device.rssi ?: existing.rssi,
                bonded = device.bonded || existing.bonded,
            )
            (list.filterNot { it.address == device.address } + merged)
                .sortedWith(
                    compareBy<WatchDevice> { it.name == null }
                        .thenByDescending { it.rssi ?: Int.MIN_VALUE }
                )
        }
    }

    // -------------------------------------------------------------- connection

    private val _connectionState = MutableStateFlow(ConnectionState.Disconnected)
    val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    private val _info = MutableStateFlow(WatchInfo())
    val info: StateFlow<WatchInfo> = _info.asStateFlow()

    private val _packets = MutableStateFlow<List<RawPacket>>(emptyList())

    /** Most recent raw packets, newest first. */
    val packets: StateFlow<List<RawPacket>> = _packets.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private var gatt: BluetoothGatt? = null
    private val queue = ArrayDeque<(BluetoothGatt) -> Boolean>()
    private var opInFlight = false

    fun connect(address: String) {
        val device = adapter?.getRemoteDevice(address) ?: return
        stopScan()
        disconnect()
        _info.value = WatchInfo()
        _packets.value = emptyList()
        _error.value = null
        _connectionState.value = ConnectionState.Connecting
        Log.i(LOG_TAG, "connect $address")
        gatt = device.connectGatt(appContext, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
    }

    fun disconnect() {
        _info.update { it.copy(isMeasuring = false) }
        main.removeCallbacksAndMessages(null)
        queue.clear()
        opInFlight = false
        fcReceiver.reset()
        fcOutbox.clear()
        fcAwaitingAck = null
        fcAwaitingDone = null
        syncQueue.clear()
        syncType = null
        _info.update { it.copy(history = it.history.copy(syncing = null)) }
        gatt?.let {
            it.disconnect()
            it.close()
        }
        gatt = null
        _connectionState.value = ConnectionState.Disconnected
    }

    /** Re-reads every readable characteristic outside the skipped services. */
    fun readAll() = main.post {
        gatt?.services.orEmpty()
            .filterNot { it.uuid in SKIPPED_SERVICES }
            .flatMap { it.characteristics }
            .filter { it.properties and BluetoothGattCharacteristic.PROPERTY_READ != 0 }
            .forEach { enqueueRead(it) }
    }

    // ------------------------------------------------- private protocol (FitCloud)

    private val fcReceiver = FitCloudProtocol.Receiver()
    private class Outgoing(val packet: FitCloudProtocol.Packet, val onDone: ((Boolean) -> Unit)?)
    private val fcOutbox = ArrayDeque<Outgoing>()
    private var fcAwaitingAck: Int? = null
    private var fcAwaitingDone: ((Boolean) -> Unit)? = null
    private var fcSequence = 1
    private var mtu = 23

    /** Asks the watch for its battery, today's totals and device info. Read-only. */
    fun refreshHealth() = main.post {
        fcSend(FitCloudProtocol.battery)
        fcSend(FitCloudProtocol.todayTotals)
    }

    fun requestDeviceConfig() = main.post { fcSend(FitCloudProtocol.deviceConfig) }

    private val ringer = FindPhoneRinger(context).apply {
        onStopped = { _info.update { it.copy(findingPhone = false) } }
    }

    /** Stops the phone ringing after the watch asked to find it. */
    fun stopFindingPhone() = main.post { ringer.stop() }

    /** Makes the watch vibrate. */
    fun findWatch(onDone: (Boolean) -> Unit = {}) = main.post { fcSend(FitCloudProtocol.findWatch, onDone) }

    /**
     * Writes an edited schedule. [edited] must come from [FitCloudProtocol.Schedule.edit] on the
     * copy we read from the watch, so bytes we don't understand go back unchanged.
     */
    fun saveSchedule(schedule: FitCloudProtocol.Schedule, edited: ByteArray) = main.post {
        val updated = FitCloudProtocol.parseSchedule(schedule.id, edited) ?: return@post
        _info.update { it.copy(settings = it.settings.copy(saving = schedule.id, error = null)) }
        fcSend(FitCloudProtocol.writeConfig(schedule.id, edited)) { ok ->
            _info.update {
                it.copy(
                    settings = if (ok) {
                        it.settings.with(updated).copy(saving = null)
                    } else {
                        it.settings.copy(saving = null, error = "The watch didn't accept the change. Try again.")
                    },
                )
            }
        }
    }

    /** Asks which watch faces are installed and which one is showing. Read-only. */
    fun requestDialInfo() = main.post { fcSend(FitCloudProtocol.dialInfo) }

    /** Switches to the face in [position], then re-reads the face info to confirm it took. */
    fun setDial(position: Int) = main.post {
        val slots = _info.value.faces.info?.slots ?: return@post
        if (position !in slots.indices) return@post
        _info.update { it.copy(faces = it.faces.copy(switchingTo = position, error = null)) }
        fcSend(FitCloudProtocol.setDial(position)) { ok ->
            if (ok) {
                fcSend(FitCloudProtocol.dialInfo)
            } else {
                _info.update { it.copy(faces = it.faces.copy(switchingTo = null, error = "The watch didn't accept the change. Try again.")) }
            }
        }
    }

    fun login(userId: String) = main.post { fcSend(FitCloudProtocol.login(userId)) }

    /** Starts a live measurement that the app stops after [minutes]. */
    fun startMeasure(type: Int, minutes: Int) = main.post {
        _info.update { it.copy(isMeasuring = true, measurement = null) }
        fcSend(FitCloudProtocol.measure(type, minutes))
        main.removeCallbacks(measureTimeout)
        main.postDelayed(measureTimeout, minutes * 60_000L)
    }

    /** Stops any live measurement, including one left running on the watch. */
    fun stopMeasure() {
        main.post {
            main.removeCallbacks(measureTimeout)
            _info.update { it.copy(isMeasuring = false) }
            fcSend(FitCloudProtocol.stopMeasure)
        }
    }

    // ------------------------------------------------------------------- clock

    private val prefs = appContext.getSharedPreferences("watch_clock", Context.MODE_PRIVATE)

    /** Offset of a manual time from the phone's clock, kept across restarts; null = follow the phone. */
    private var manualOffset: Long?
        get() = if (prefs.contains(KEY_MANUAL_OFFSET)) prefs.getLong(KEY_MANUAL_OFFSET, 0) else null
        set(value) = prefs.edit().apply { if (value == null) remove(KEY_MANUAL_OFFSET) else putLong(KEY_MANUAL_OFFSET, value) }.apply()

    /** Sets the watch to the phone's time and turns automatic syncing back on. */
    fun syncTimeWithPhone() = main.post {
        manualOffset = null
        sendTime(offset = 0, manual = false)
    }

    /**
     * Sets the watch to [watchMillis] and stops syncing it with the phone until
     * [syncTimeWithPhone] is called. Everything the watch records is stamped with this time.
     */
    fun setManualTime(watchMillis: Long) = main.post {
        val offset = watchMillis - System.currentTimeMillis()
        manualOffset = offset
        sendTime(offset, manual = true)
    }

    private fun sendTime(offset: Long, manual: Boolean) {
        if (gatt == null) return
        val packet = try {
            FitCloudProtocol.setTime(System.currentTimeMillis() + offset)
        } catch (e: IllegalArgumentException) {
            _info.update { it.copy(clock = it.clock.copy(error = e.message)) }
            return
        }
        _info.update { it.copy(clock = it.clock.copy(pending = true, error = null)) }
        fcSend(packet) { ok ->
            _info.update {
                it.copy(
                    clock = if (ok) {
                        WatchClock(offsetMillis = offset, manual = manual, setAt = System.currentTimeMillis())
                    } else {
                        it.clock.copy(pending = false, error = "The watch didn't confirm the new time. Try again.")
                    },
                )
            }
        }
    }

    /** On connect: follow the phone unless a manual time is in force. */
    private fun syncClockOnConnect() {
        val manual = manualOffset
        if (manual == null) {
            sendTime(offset = 0, manual = false)
        } else {
            // Leave the watch alone; the Cult app may have reset it since, so the shown time is a guess.
            _info.update { it.copy(clock = WatchClock(offsetMillis = manual, manual = true)) }
        }
    }

    /** Re-syncs when the phone's clock or time zone changes (travel, DST, manual change). */
    private val clockChanges = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            main.post {
                if (_connectionState.value == ConnectionState.Connected && manualOffset == null &&
                    gatt?.getService(BleUuids.REALTEK_DATA_SERVICE) != null
                ) {
                    Log.i(LOG_TAG, "phone clock changed (${intent.action}), resyncing watch")
                    sendTime(offset = 0, manual = false)
                }
            }
        }
    }

    init {
        ContextCompat.registerReceiver(
            appContext,
            clockChanges,
            IntentFilter().apply {
                addAction(Intent.ACTION_TIME_CHANGED)
                addAction(Intent.ACTION_TIMEZONE_CHANGED)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    /** Call when the owner is going away for good. */
    fun release() {
        ringer.stop()
        disconnect()
        appContext.unregisterReceiver(clockChanges)
    }

    // ------------------------------------------------------------ history sync

    private val syncQueue = ArrayDeque<FitCloudHistory.Type>()
    private var syncType: FitCloudHistory.Type? = null
    private var syncStarted = false
    private var syncBuffer = ByteArray(0)
    private var syncKeepOnWatch = true
    private val syncTimeout = Runnable {
        Log.i(LOG_TAG, "sync ${syncType} timed out")
        finishSyncType(null)
    }

    /**
     * Downloads steps, sleep, heart rate and SpO2 history from the watch, one type at a time.
     *
     * With [keepOnWatch] the transfer is reported back as failed, which asks the watch to keep
     * the records so the Cult app can still sync them. Otherwise the watch may delete them.
     */
    fun syncHistory(keepOnWatch: Boolean = true) = main.post {
        if (syncType != null || gatt == null) return@post
        syncKeepOnWatch = keepOnWatch
        syncQueue.clear()
        syncQueue.addAll(FitCloudHistory.Type.entries)
        syncNext()
    }

    private fun syncNext() {
        val type = syncQueue.removeFirstOrNull()
        syncType = type
        syncStarted = false
        syncBuffer = ByteArray(0)
        if (type == null) {
            _info.update {
                it.copy(history = it.history.copy(syncing = null, lastSync = System.currentTimeMillis()))
            }
            return
        }
        _info.update { it.copy(history = it.history.copy(syncing = type, message = null)) }
        fcSend(FitCloudProtocol.Packet(5, 0x01, byteArrayOf(type.id.toByte())))
        main.removeCallbacks(syncTimeout)
        main.postDelayed(syncTimeout, SYNC_TIMEOUT_MS)
    }

    private fun handleSyncPacket(p: FitCloudProtocol.Packet) {
        if (syncType == null) return
        main.removeCallbacks(syncTimeout)
        main.postDelayed(syncTimeout, SYNC_TIMEOUT_MS)
        when (p.key) {
            0x07 -> syncStarted = true
            0x30 -> if (syncStarted) syncBuffer += p.data
            0x08 -> {
                val expected = if (p.data.size == 4) {
                    ((p.data[0].toInt() and 0xFF) shl 24) or ((p.data[1].toInt() and 0xFF) shl 16) or
                        ((p.data[2].toInt() and 0xFF) shl 8) or (p.data[3].toInt() and 0xFF)
                } else -1
                val complete = expected == syncBuffer.size
                Log.i(LOG_TAG, "sync $syncType done: ${syncBuffer.size}B, expected $expected")
                val received = !syncKeepOnWatch && complete
                fcSend(FitCloudProtocol.Packet(5, 0x20, byteArrayOf(if (received) 0 else 1)))
                finishSyncType(if (complete) syncBuffer else null)
            }
        }
    }

    private fun finishSyncType(data: ByteArray?) {
        main.removeCallbacks(syncTimeout)
        val type = syncType ?: return
        if (data != null && data.isNotEmpty()) {
            Log.i(LOG_TAG, "sync $type data: ${data.toHex()}")
            val parsed = FitCloudHistory.parse(type, data)
            if (parsed == null) {
                Log.i(LOG_TAG, "sync $type: couldn't parse ${data.size}B")
                _info.update { it.copy(history = it.history.copy(message = "Couldn't read ${type.name.lowercase()} data")) }
            } else {
                val (size, records) = parsed
                _info.update { info ->
                    val h = info.history
                    info.copy(history = when (type) {
                        FitCloudHistory.Type.STEPS -> h.copy(steps = (h.steps + FitCloudHistory.steps(records, size)).distinctBy { it.time }.sortedBy { it.time })
                        FitCloudHistory.Type.HEART_RATE -> h.copy(heartRate = (h.heartRate + FitCloudHistory.heartRate(records)).distinctBy { it.time }.sortedBy { it.time })
                        FitCloudHistory.Type.OXYGEN -> h.copy(oxygen = (h.oxygen + FitCloudHistory.oxygen(records)).distinctBy { it.time }.sortedBy { it.time })
                        FitCloudHistory.Type.MANUAL_HEART_RATE -> h.copy(heartRate = (h.heartRate + FitCloudHistory.manual(records, 30..220)).distinctBy { it.time }.sortedBy { it.time })
                        FitCloudHistory.Type.MANUAL_OXYGEN -> h.copy(oxygen = (h.oxygen + FitCloudHistory.manual(records, 70..100)).distinctBy { it.time }.sortedBy { it.time })
                        FitCloudHistory.Type.SLEEP -> h.copy(sleep = (h.sleep + FitCloudHistory.sleep(records, size)).distinctBy { it.start }.sortedBy { it.start })
                    })
                }
            }
        }
        syncNext()
    }

    private val measureTimeout: Runnable = Runnable { stopMeasure() }

    /**
     * Queues a packet. Frames go out one at a time; the next waits for the watch's ack.
     * [onDone] gets true for a clean ack, false for an error ack or no ack.
     */
    private fun fcSend(packet: FitCloudProtocol.Packet, onDone: ((Boolean) -> Unit)? = null) {
        fcOutbox.addLast(Outgoing(packet, onDone))
        fcPump()
    }

    private fun fcFinish(ok: Boolean) {
        val done = fcAwaitingDone
        fcAwaitingAck = null
        fcAwaitingDone = null
        done?.invoke(ok)
        fcPump()
    }

    private fun fcPump() {
        if (fcAwaitingAck != null || gatt == null) return
        val outgoing = fcOutbox.removeFirstOrNull() ?: return
        val packet = outgoing.packet
        val sequence = fcSequence
        fcSequence = if (fcSequence >= 0xFFFF) 1 else fcSequence + 1
        Log.i(LOG_TAG, "fc send seq=$sequence $packet")
        fcAwaitingAck = sequence
        fcAwaitingDone = outgoing.onDone
        fcWriteRaw(FitCloudProtocol.encodeFrame(FitCloudProtocol.encodePayload(packet), sequence))
        main.postDelayed({
            if (fcAwaitingAck == sequence) {
                Log.i(LOG_TAG, "fc no ack for seq=$sequence")
                fcFinish(ok = false)
            }
        }, ACK_TIMEOUT_MS)
    }

    /** Writes a frame to ff02, split into chunks that fit the negotiated MTU. */
    private fun fcWriteRaw(frame: ByteArray) {
        val chunk = (mtu - 3).coerceAtLeast(20)
        var offset = 0
        while (offset < frame.size) {
            val end = minOf(offset + chunk, frame.size)
            write(BleUuids.REALTEK_DATA_SERVICE, BleUuids.FC_WRITE, frame.copyOfRange(offset, end))
            offset = end
        }
    }

    private fun handleFitCloudChunk(chunk: ByteArray) {
        when (val event = fcReceiver.feed(chunk)) {
            null -> Unit
            is FitCloudProtocol.Event.Ack -> {
                Log.i(LOG_TAG, "fc ack seq=${event.sequence} error=${event.error}")
                if (event.sequence == fcAwaitingAck) fcFinish(ok = !event.error)
            }
            is FitCloudProtocol.Event.Frame -> {
                fcWriteRaw(FitCloudProtocol.encodeAck(event.sequence, error = !event.crcOk))
                if (!event.crcOk) {
                    Log.i(LOG_TAG, "fc frame seq=${event.sequence} bad crc")
                    return
                }
                event.packets.forEach { handleFitCloudPacket(it) }
            }
        }
    }

    private fun handleFitCloudPacket(p: FitCloudProtocol.Packet) {
        Log.i(LOG_TAG, "fc recv $p")
        when {
            p.cmd == 3 && (p.key == 0x14 || p.key == 0x12) ->
                _info.update { it.copy(loginStatus = p.data.firstOrNull()?.toInt()?.and(0xFF)) }

            p.cmd == 2 && p.key == 0x1C && p.data.size >= 3 ->
                _info.update { it.copy(batteryRaw = p.data, charging = p.data[0].toInt() == 1) }

            p.cmd == 2 && p.key == 0x53 -> {
                val parsed = FitCloudProtocol.parseDialInfo(p.data)
                _info.update {
                    it.copy(
                        faces = if (parsed != null) {
                            WatchFaces(info = parsed)
                        } else {
                            it.faces.copy(switchingTo = null, error = "This watch reported its faces in a format the app doesn't know yet.")
                        },
                    )
                }
            }

            p.cmd == 2 && p.key == 0x21 -> {
                val config = FitCloudProtocol.parseConfig(p.data)
                var settings = WatchSettings(loaded = true)
                for (id in listOf(FitCloudProtocol.CONFIG_HEALTH_MONITOR, FitCloudProtocol.CONFIG_RAISE_TO_WAKE, FitCloudProtocol.CONFIG_DND)) {
                    config[id]?.let { FitCloudProtocol.parseSchedule(id, it) }?.let { settings = settings.with(it) }
                }
                _info.update { it.copy(settings = settings) }
            }

            p.cmd == 2 && p.key == FitCloudProtocol.KEY_FIND_PHONE -> {
                ringer.start()
                _info.update { it.copy(findingPhone = true) }
            }

            p.cmd == 2 && p.key == FitCloudProtocol.KEY_FIND_PHONE_STOP -> ringer.stop()

            p.cmd == 5 && p.key == 0x22 ->
                FitCloudProtocol.parseTodayTotals(p.data)?.let { t -> _info.update { it.copy(today = t) } }

            p.cmd == 5 && p.key == 0x24 -> {
                if (!_info.value.isMeasuring) {
                    // A measurement we didn't start (or one left over from before): stop it so it
                    // doesn't drain the battery or get in the way of syncing.
                    if (fcOutbox.none { it.packet == FitCloudProtocol.stopMeasure }) fcSend(FitCloudProtocol.stopMeasure)
                } else {
                    FitCloudProtocol.parseMeasurement(p.data)?.let { m ->
                        _info.update {
                            it.copy(
                                measurement = m,
                                measuredAt = if (m.heartRate > 0 || m.oxygen > 0) System.currentTimeMillis() else it.measuredAt,
                            )
                        }
                    }
                }
            }

            p.cmd == 5 && p.key in setOf(0x07, 0x30, 0x08) -> handleSyncPacket(p)
        }
    }

    /** Writes raw bytes to a characteristic. Used while working out the watch's protocol. */
    fun write(service: UUID, characteristic: UUID, bytes: ByteArray) = main.post {
        enqueue { g ->
            val c = g.getService(service)?.getCharacteristic(characteristic) ?: return@enqueue false
            val type = if (c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0) {
                BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            } else {
                BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
            }
            record("write", service, characteristic, bytes)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                g.writeCharacteristic(c, bytes, type) == BluetoothGatt.GATT_SUCCESS
            } else {
                @Suppress("DEPRECATION")
                c.writeType = type
                @Suppress("DEPRECATION")
                c.value = bytes
                @Suppress("DEPRECATION")
                g.writeCharacteristic(c)
            }
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            main.post {
                if (g != gatt) return@post
                when {
                    newState == BluetoothProfile.STATE_CONNECTED &&
                        status == BluetoothGatt.GATT_SUCCESS -> {
                        _connectionState.value = ConnectionState.Connected
                        g.discoverServices()
                    }

                    else -> {
                        if (status != BluetoothGatt.GATT_SUCCESS) {
                            _error.value = "Connection lost (GATT status $status). " +
                                "If the Cult app is connected to the watch, close it and try again."
                        }
                        Log.i(LOG_TAG, "disconnected status=$status")
                        disconnect()
                    }
                }
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            main.post {
                if (g != gatt) return@post
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    _error.value = "Service discovery failed (status $status)"
                    return@post
                }
                val services = g.services.map { s ->
                    GattServiceInfo(
                        uuid = s.uuid,
                        description = BleUuids.describe(s.uuid),
                        characteristics = s.characteristics.map {
                            CharacteristicInfo(s.uuid, it.uuid, it.properties, it.instanceId)
                        },
                    )
                }
                services.forEach { s ->
                    s.characteristics.forEach { c ->
                        Log.i(LOG_TAG, "gatt handle=0x%04x ${s.uuid} ${c.uuid} [${c.propertiesLabel}]".format(c.handle))
                    }
                }
                _info.update {
                    it.copy(
                        services = services,
                        hasHeartRateService = g.getService(BleUuids.HEART_RATE_SERVICE) != null,
                    )
                }

                val chars = g.services
                    .filterNot { it.uuid in SKIPPED_SERVICES }
                    .flatMap { it.characteristics }
                enqueue { it.requestMtu(REQUESTED_MTU) }
                // Subscribe first so nothing sent in response to a read is missed.
                chars.filter {
                    it.properties and (BluetoothGattCharacteristic.PROPERTY_NOTIFY or
                        BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0
                }.forEach { enqueueEnableNotifications(it) }
                chars.filter { it.properties and BluetoothGattCharacteristic.PROPERTY_READ != 0 }
                    .forEach { enqueueRead(it) }
                if (g.getService(BleUuids.REALTEK_DATA_SERVICE)?.getCharacteristic(BleUuids.FC_WRITE) != null) {
                    enqueue {
                        main.post { syncClockOnConnect() }
                        refreshHealth()
                        requestDialInfo()
                        requestDeviceConfig()
                        false
                    }
                }
            }
        }

        // API 33+ delivers the value directly.
        override fun onCharacteristicRead(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
            status: Int,
        ) {
            val service = characteristic.service.uuid
            val uuid = characteristic.uuid
            val copy = value.copyOf()
            main.post {
                if (status == BluetoothGatt.GATT_SUCCESS) {
                    record("read", service, uuid, copy)
                    handleValue(uuid, copy)
                } else {
                    Log.i(LOG_TAG, "read ${service.short()}/${uuid.short()} failed status=$status")
                }
                completeOp()
            }
        }

        // API 32 and lower. On 33+ Android calls both callbacks, so skip it there.
        @Deprecated("Deprecated in Java")
        override fun onCharacteristicRead(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int,
        ) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return
            @Suppress("DEPRECATION")
            onCharacteristicRead(g, characteristic, characteristic.value ?: ByteArray(0), status)
        }

        override fun onCharacteristicChanged(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
        ) {
            val service = characteristic.service.uuid
            val uuid = characteristic.uuid
            val copy = value.copyOf()
            main.post {
                record("notify", service, uuid, copy)
                handleValue(uuid, copy)
            }
        }

        @Deprecated("Deprecated in Java")
        override fun onCharacteristicChanged(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
        ) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return
            @Suppress("DEPRECATION")
            onCharacteristicChanged(g, characteristic, characteristic.value ?: ByteArray(0))
        }

        override fun onCharacteristicWrite(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int,
        ) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                Log.i(LOG_TAG, "write ${characteristic.uuid.short()} failed status=$status")
            }
            main.post { completeOp() }
        }

        override fun onMtuChanged(g: BluetoothGatt, newMtu: Int, status: Int) {
            Log.i(LOG_TAG, "mtu=$newMtu status=$status")
            main.post {
                if (status == BluetoothGatt.GATT_SUCCESS) mtu = newMtu
                completeOp()
            }
        }

        override fun onDescriptorWrite(
            g: BluetoothGatt,
            descriptor: BluetoothGattDescriptor,
            status: Int,
        ) {
            Log.i(
                LOG_TAG,
                "subscribe ${descriptor.characteristic.service.uuid.short()}/" +
                    "${descriptor.characteristic.uuid.short()} status=$status",
            )
            main.post { completeOp() }
        }
    }

    private fun record(kind: String, service: UUID, characteristic: UUID, bytes: ByteArray) {
        val packet = RawPacket(System.currentTimeMillis(), kind, service, characteristic, bytes)
        Log.i(LOG_TAG, "$kind ${service.short()}/${characteristic.short()} ${bytes.size}B: ${packet.hex}")
        _packets.update { (listOf(packet) + it).take(MAX_PACKETS) }
    }

    private fun handleValue(uuid: UUID, value: ByteArray) {
        when (uuid) {
            BleUuids.BATTERY_LEVEL ->
                value.firstOrNull()?.let { b -> _info.update { it.copy(batteryLevel = b.toInt() and 0xFF) } }

            BleUuids.MANUFACTURER_NAME -> _info.update { it.copy(manufacturer = value.asText()) }
            BleUuids.MODEL_NUMBER -> _info.update { it.copy(model = value.asText()) }
            BleUuids.FIRMWARE_REVISION -> _info.update { it.copy(firmware = value.asText()) }
            BleUuids.HEART_RATE_MEASUREMENT ->
                parseHeartRate(value)?.let { bpm -> _info.update { it.copy(heartRate = bpm) } }

            BleUuids.WECHAT_PEDOMETER -> parsePedometer(value)
            BleUuids.FC_NOTIFY -> handleFitCloudChunk(value)
        }
    }

    // ------------------------------------------------------------- GATT queue

    private fun enqueueRead(c: BluetoothGattCharacteristic) {
        enqueue { g -> g.readCharacteristic(c) }
    }

    private fun enqueueEnableNotifications(c: BluetoothGattCharacteristic) {
        enqueue { g ->
            val cccd = c.getDescriptor(BleUuids.CCCD) ?: return@enqueue false
            g.setCharacteristicNotification(c, true)
            val value = if (c.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0) {
                BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            } else {
                BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                g.writeDescriptor(cccd, value) == BluetoothGatt.GATT_SUCCESS
            } else {
                @Suppress("DEPRECATION")
                cccd.value = value
                @Suppress("DEPRECATION")
                g.writeDescriptor(cccd)
            }
        }
    }

    /** [op] returns true if it started an async operation that will call back. */
    private fun enqueue(op: (BluetoothGatt) -> Boolean) {
        queue.addLast(op)
        runNext()
    }

    private fun completeOp() {
        opInFlight = false
        runNext()
    }

    private fun runNext() {
        if (opInFlight) return
        val g = gatt ?: return
        while (queue.isNotEmpty()) {
            val started = queue.removeFirst().invoke(g)
            if (started) {
                opInFlight = true
                return
            }
            // Characteristic missing on this watch or the call was rejected: skip it.
        }
    }

    // ---------------------------------------------------------------- parsing

    private fun ByteArray.asText(): String = String(this, Charsets.UTF_8).trim('\u0000', ' ')

    private fun ByteArray.uint24(offset: Int): Int =
        (this[offset].toInt() and 0xFF) or
            ((this[offset + 1].toInt() and 0xFF) shl 8) or
            ((this[offset + 2].toInt() and 0xFF) shl 16)

    private fun parseHeartRate(value: ByteArray): Int? {
        if (value.isEmpty()) return null
        val is16Bit = value[0].toInt() and 0x01 != 0
        return if (is16Bit) {
            if (value.size < 3) null
            else (value[1].toInt() and 0xFF) or ((value[2].toInt() and 0xFF) shl 8)
        } else {
            if (value.size < 2) null else value[1].toInt() and 0xFF
        }
    }

    /**
     * WeChat pedometer measurement (FEE7/FEA1): a flags byte, then each present field as an
     * unsigned 24-bit little-endian value. Bit 0 = steps, bit 1 = distance (m), bit 2 = energy.
     *
     * The spec says energy is in kcal, but the Cult Velocity sends small calories
     * (e.g. 8F 5B 02 = 154511 = 154.5 kcal alongside 4454 steps), the same unit as the
     * private protocol's daily totals.
     */
    private fun parsePedometer(value: ByteArray) {
        if (value.isEmpty()) return
        val flags = value[0].toInt()
        var offset = 1
        fun next(bit: Int): Int? {
            if (flags and bit == 0 || offset + 3 > value.size) return null
            return value.uint24(offset).also { offset += 3 }
        }
        val steps = next(0x01)
        val distance = next(0x02)
        val calories = next(0x04) // small calories; the UI shows kcal
        _info.update {
            it.copy(
                steps = steps ?: it.steps,
                distanceMeters = distance ?: it.distanceMeters,
                calories = calories ?: it.calories,
            )
        }
    }

    companion object {
        const val LOG_TAG = "WatchRaw"
        private const val MAX_PACKETS = 200
        private const val REQUESTED_MTU = 247
        private const val ACK_TIMEOUT_MS = 3000L
        private const val SYNC_TIMEOUT_MS = 15_000L
        private const val KEY_MANUAL_OFFSET = "manual_offset"

        /** Live measurement type that reports heart rate, SpO2 and breathing rate. */
        const val MEASURE_HEART_RATE = 0x01

        /** Firmware update (don't touch) and HID (owned by the system). */
        private val SKIPPED_SERVICES = setOf(BleUuids.REALTEK_OTA_SERVICE, BleUuids.HID_SERVICE)
    }
}
