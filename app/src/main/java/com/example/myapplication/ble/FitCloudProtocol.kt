package com.example.myapplication.ble

import java.util.Calendar
import java.util.GregorianCalendar
import java.util.TimeZone

/**
 * The Cult Velocity's private protocol. It's Topstep's "FitCloud" protocol, worked out from the
 * official Cult app (fit.cure.android.cswatch 5.05.0).
 *
 * It runs on service 01ff: the phone writes to ff02 and the watch notifies on ff03.
 *
 * Transport frame (big-endian):
 *   AB | flags | length(2) | crc16(2) | sequence(2) | payload
 *   flags: 0x10 = ack, 0x20 = error. crc16 is CRC-16/ARC over the payload.
 * Every data frame is acknowledged with an 8-byte ack frame carrying its sequence number:
 *   AB 10 00 00 00 00 seq(2)
 * A frame can be longer than one BLE notification; the rest follows in later notifications.
 *
 * Payload:
 *   cmd | 0x00 | then one or more keys: key | length(2) | data
 */
object FitCloudProtocol {

    data class Packet(val cmd: Int, val key: Int, val data: ByteArray = ByteArray(0)) {
        override fun toString() =
            "cmd=0x%02x key=0x%02x data=[%s]".format(cmd, key, data.toHex())
    }

    // ------------------------------------------------------------------ commands

    /** Login with a user id. Reply: cmd 3 key 0x14, data[0] = 0 on success. Never use bind (0x11). */
    fun login(userId: String) = Packet(3, 0x13, ByteArray(32).also {
        val bytes = userId.toByteArray()
        bytes.copyInto(it, endIndex = minOf(bytes.size, 28))
    })

    /** Reply: cmd 2 key 0x1C: [charging(1 = yes), a, b]. */
    val battery = Packet(2, 0x1B)

    /** Reply: cmd 5 key 0x22 with today's totals; see [TodayTotals]. */
    val todayTotals = Packet(5, 0x21)

    /** Reply: cmd 2 key 0x21 with device info / config fields. */
    val deviceConfig = Packet(2, 0x20)

    /** Makes the watch vibrate so you can find it. No reply. */
    val findWatch = Packet(2, 0x3B)

    /** Sent by the watch when you start / cancel "find phone" on it. */
    const val KEY_FIND_PHONE = 0x3C
    const val KEY_FIND_PHONE_STOP = 0x7C

    /**
     * Writes one watch setting. Settings are read all together with [deviceConfig] (see
     * [parseConfig]) and each is written back with key = setting id - 2 (122 is the exception).
     * The watch only acks.
     */
    fun writeConfig(id: Int, bytes: ByteArray) = Packet(2, if (id == 122) 123 else id - 2, bytes)

    /**
     * The config reply (cmd 2 key 0x21) is a list of id | length | bytes. Ids we use:
     * [CONFIG_HEALTH_MONITOR], [CONFIG_RAISE_TO_WAKE], [CONFIG_DND].
     */
    fun parseConfig(data: ByteArray): Map<Int, ByteArray> {
        val out = LinkedHashMap<Int, ByteArray>()
        var i = 0
        while (i + 2 <= data.size) {
            val id = data[i].toInt() and 0xFF
            val len = data[i + 1].toInt() and 0xFF
            if (i + 2 + len > data.size) break
            if (len > 0) out[id] = data.copyOfRange(i + 2, i + 2 + len)
            i += 2 + len
        }
        return out
    }

    /** Automatic heart rate / SpO2 checks: enabled, start, end, then (7-byte form only) interval. */
    const val CONFIG_HEALTH_MONITOR = 36
    /** Raise wrist to wake: enabled, start, end (+ reserved bytes, kept as the watch sent them). */
    const val CONFIG_RAISE_TO_WAKE = 45
    /** Do not disturb: [0] reserved, [1] enabled, start, end. */
    const val CONFIG_DND = 78

    /**
     * A setting that's on between two times of day (minutes after midnight, 0..1439). Edits
     * change only the fields they name; every other byte goes back as the watch sent it.
     */
    data class Schedule(
        val id: Int,
        val raw: ByteArray,
        val enabled: Boolean,
        val start: Int,
        val end: Int,
        /** Minutes between automatic checks; null if this watch's form of the setting has none. */
        val interval: Int? = null,
    ) {
        fun edit(enabled: Boolean = this.enabled, start: Int = this.start, end: Int = this.end, interval: Int? = this.interval): ByteArray {
            val b = raw.copyOf()
            fun put(at: Int, v: Int) { b[at] = (v shr 8).toByte(); b[at + 1] = v.toByte() }
            val s = start.coerceIn(0, 1439)
            val e = end.coerceIn(0, 1439)
            when (id) {
                CONFIG_DND -> { b[1] = if (enabled) 1 else 0; put(2, s); put(4, e) }
                CONFIG_HEALTH_MONITOR -> {
                    b[0] = if (enabled) 1 else 0; put(1, s); put(3, e)
                    if (b.size >= 7 && interval != null) put(5, interval.coerceIn(5, 720))
                }
                else -> { b[0] = if (enabled) 1 else 0; put(1, s); put(3, e) }
            }
            return b
        }

        override fun equals(other: Any?) = other is Schedule && id == other.id && raw.contentEquals(other.raw)
        override fun hashCode() = 31 * id + raw.contentHashCode()
    }

    /** Reads one of the schedule settings, or null if the watch sent it in a form we don't know. */
    fun parseSchedule(id: Int, b: ByteArray): Schedule? {
        fun u16(at: Int) = ((b[at].toInt() and 0xFF) shl 8) or (b[at + 1].toInt() and 0xFF)
        return when (id) {
            CONFIG_DND -> if (b.size < 6) null else Schedule(id, b, b[1].toInt() != 0, u16(2), u16(4))
            CONFIG_HEALTH_MONITOR -> when (b.size) {
                5 -> Schedule(id, b, b[0].toInt() != 0, u16(1), u16(3))
                7 -> Schedule(id, b, b[0].toInt() != 0, u16(1), u16(3), u16(5))
                else -> null
            }
            CONFIG_RAISE_TO_WAKE -> if (b.size < 5) null else Schedule(id, b, b[0].toInt() != 0, u16(1), u16(3))
            else -> null
        }
    }

    /**
     * The battery percentage the watch shows on its own screen. The Velocity (and the Ranger XR1
     * and Sprint) report 10 points less than they display; the Cult app adds 10 back for these
     * models, capped at 100.
     */
    fun displayedBattery(reported: Int, deviceName: String?): Int {
        val name = deviceName?.trim()?.uppercase() ?: return reported
        return if (name in setOf("VELOCITY", "RANGER XR1", "SPRINT")) minOf(reported + 10, 100) else reported
    }

    /** Watch face info. Read-only. Reply: cmd 2 key 0x53; see [parseDialInfo]. */
    val dialInfo = Packet(2, 0x52)

    /**
     * Shows the face in slot [position] (see [DialInfo.slots]). The same thing as picking a face
     * on the watch. The Cult app calls this setDialComponents; with no component data it only
     * switches the face. Not to be confused with 0x54, which overwrites the contact list.
     */
    fun setDial(position: Int) = Packet(2, 0x70, byteArrayOf(position.toByte()))

    /**
     * Starts a live measurement. [type] is a bit mask (0x01 = heart rate + SpO2 + blood pressure,
     * 0x20 = temperature). The watch sends cmd 5 key 0x24 about once a second and keeps going
     * until [stopMeasure] is sent; [minutes] alone doesn't stop it.
     */
    fun measure(type: Int, minutes: Int) = Packet(
        5, 0x23,
        byteArrayOf((type shr 8).toByte(), type.toByte(), 5, minutes.coerceIn(1, 255).toByte()),
    )

    /** Stops any live measurement. The type bytes must be zero. */
    val stopMeasure = Packet(5, 0x23, byteArrayOf(0, 0, 5, 0))

    /**
     * Sets the watch clock to [millis] in [timeZone]. The watch only acks; there's no reply.
     * The Cult app sends this with the phone's time on every connect.
     */
    fun setTime(millis: Long, timeZone: TimeZone = TimeZone.getDefault()) = Packet(2, 0x01, encodeTime(millis, timeZone))

    /** Latest time the 6-bit year field can hold. */
    const val MAX_YEAR = 2063

    /**
     * Local date and time packed into 32 bits, big-endian:
     * year - 2000 (6) | month 1-12 (4) | day (5) | hour (5) | minute (6) | second (6).
     */
    fun encodeTime(millis: Long, timeZone: TimeZone = TimeZone.getDefault()): ByteArray {
        val c = GregorianCalendar(timeZone).apply { timeInMillis = millis }
        val year = c.get(Calendar.YEAR)
        require(year in 2000..MAX_YEAR) { "The watch can only store years 2000-$MAX_YEAR" }
        val bits = ((year - 2000).toLong() shl 26) or
            ((c.get(Calendar.MONTH) + 1).toLong() shl 22) or
            (c.get(Calendar.DAY_OF_MONTH).toLong() shl 17) or
            (c.get(Calendar.HOUR_OF_DAY).toLong() shl 12) or
            (c.get(Calendar.MINUTE).toLong() shl 6) or
            c.get(Calendar.SECOND).toLong()
        return byteArrayOf((bits shr 24).toByte(), (bits shr 16).toByte(), (bits shr 8).toByte(), bits.toByte())
    }

    /** Reverse of [encodeTime]; null if the bytes aren't a valid date. */
    fun decodeTime(b: ByteArray, offset: Int = 0, timeZone: TimeZone = TimeZone.getDefault()): Long? {
        if (offset + 4 > b.size) return null
        val bits = (0 until 4).fold(0L) { acc, i -> (acc shl 8) or (b[offset + i].toLong() and 0xFF) }
        val month = ((bits shr 22) and 0xF).toInt()
        val day = ((bits shr 17) and 0x1F).toInt()
        val hour = ((bits shr 12) and 0x1F).toInt()
        val minute = ((bits shr 6) and 0x3F).toInt()
        val second = (bits and 0x3F).toInt()
        if (month !in 1..12 || day !in 1..31 || hour > 23 || minute > 59 || second > 59) return null
        return GregorianCalendar(timeZone).apply {
            clear()
            set(((bits shr 26) and 0x3F).toInt() + 2000, month - 1, day, hour, minute, second)
        }.timeInMillis
    }

    // ------------------------------------------------------------------ replies

    data class TodayTotals(
        val steps: Int,
        val distance: Int,
        val calories: Int,
        val deepSleep: Int,
        val lightSleep: Int,
        val heartRate: Int,
    )

    fun parseTodayTotals(data: ByteArray): TodayTotals? {
        if (data.size < 30) return null
        return TodayTotals(
            steps = data.int32(0),
            distance = data.int32(4),
            calories = data.int32(8),
            deepSleep = data.int32(12),
            lightSleep = data.int32(16),
            heartRate = data.int32(20),
        )
    }

    /**
     * One live reading (cmd 5 key 0x24). 0 means "not measured yet": values fill in over the first
     * seconds, blood pressure last.
     */
    data class Measurement(
        val heartRate: Int,
        val oxygen: Int,
        val diastolic: Int,
        val systolic: Int,
        /** Breaths per minute. */
        val breathing: Int = 0,
    )

    /** Layout: [0..3] time, [4] ?, [5] ?, [6] heart rate, [7] SpO2, [8] diastolic, [9] systolic, [10] breathing. */
    fun parseMeasurement(data: ByteArray): Measurement? {
        if (data.size < 11) return null
        return Measurement(data.u8(6), data.u8(7), data.u8(8), data.u8(9), data.u8(10))
    }

    /** One watch-face slot. [builtIn] faces ship with the watch; others were pushed by an app. */
    data class DialSlot(val position: Int, val type: Int, val number: Int, val binVersion: Int) {
        val builtIn get() = type == 0
    }

    data class DialInfo(val currentNumber: Int, val currentPosition: Int, val slots: List<DialSlot>)

    /**
     * Parses the watch-face reply in the layout the Velocity uses (the Cult app's "IC_6621" form):
     * uiNum(2) uiSerial(2) | current dial number as 3 bytes, ordered mid, low, high | current
     * position(1) | lcd(1) | tool version(2) | slot count(1) | per slot, 7 bytes: type,
     * number (mid, low, high), bin version, size / 32, component count (always 0 here).
     * Returns null for any other layout rather than guessing.
     */
    fun parseDialInfo(data: ByteArray): DialInfo? {
        if (data.size < 12) return null
        fun u(i: Int) = data[i].toInt() and 0xFF
        fun number(i: Int) = (u(i + 2) shl 16) or (u(i) shl 8) or u(i + 1)
        val count = u(11)
        if (data.size != 12 + count * 7) return null
        val slots = (0 until count).map { n ->
            val o = 12 + n * 7
            if (u(o + 6) != 0) return null // component data: a layout we haven't seen
            DialSlot(position = n, type = u(o), number = number(o + 1), binVersion = u(o + 4))
        }
        val position = u(7)
        if (position !in slots.indices) return null
        return DialInfo(currentNumber = number(4), currentPosition = position, slots = slots)
    }

    // ----------------------------------------------------------------- encoding

    fun encodePayload(packet: Packet): ByteArray =
        byteArrayOf(packet.cmd.toByte(), 0, packet.key.toByte(),
            (packet.data.size shr 8).toByte(), packet.data.size.toByte()) + packet.data

    fun encodeFrame(payload: ByteArray, sequence: Int): ByteArray {
        val crc = crc16(payload)
        return byteArrayOf(
            MAGIC, 0,
            (payload.size shr 8).toByte(), payload.size.toByte(),
            (crc shr 8).toByte(), crc.toByte(),
            (sequence shr 8).toByte(), sequence.toByte(),
        ) + payload
    }

    fun encodeAck(sequence: Int, error: Boolean = false): ByteArray = byteArrayOf(
        MAGIC, (if (error) 0x30 else 0x10).toByte(), 0, 0, 0, 0,
        (sequence shr 8).toByte(), sequence.toByte(),
    )

    // ----------------------------------------------------------------- decoding

    sealed interface Event {
        /** The watch acknowledged one of our frames. */
        data class Ack(val sequence: Int, val error: Boolean) : Event

        /** A complete frame from the watch. It must be acknowledged with [sequence]. */
        data class Frame(val sequence: Int, val packets: List<Packet>, val crcOk: Boolean) : Event
    }

    /** Reassembles notifications from ff03 into [Event]s. */
    class Receiver {
        private var expected = -1
        private var crc = 0
        private var sequence = 0
        private var buffer = ByteArray(0)

        fun feed(chunk: ByteArray): Event? {
            if (expected < 0) {
                if (chunk.size < 8 || chunk[0] != MAGIC) return null
                val flags = chunk[1].toInt() and 0xFF
                if (flags and 0x10 != 0) {
                    return Event.Ack(chunk.u16(6), error = flags and 0x20 != 0)
                }
                expected = chunk.u16(2)
                crc = chunk.u16(4)
                sequence = chunk.u16(6)
                buffer = chunk.copyOfRange(8, chunk.size)
            } else {
                buffer += chunk
            }
            if (buffer.size < expected) return null
            val payload = buffer.copyOf(expected)
            expected = -1
            return Event.Frame(sequence, parsePayload(payload), crc16(payload) == crc)
        }

        fun reset() {
            expected = -1
            buffer = ByteArray(0)
        }
    }

    fun parsePayload(payload: ByteArray): List<Packet> {
        if (payload.size < 2) return emptyList()
        val cmd = payload.u8(0)
        val packets = mutableListOf<Packet>()
        var offset = 2
        while (offset + 3 <= payload.size) {
            val key = payload.u8(offset)
            val length = payload.u16(offset + 1)
            if (offset + 3 + length > payload.size) break
            packets += Packet(cmd, key, payload.copyOfRange(offset + 3, offset + 3 + length))
            offset += 3 + length
        }
        return packets
    }

    /** CRC-16/ARC (reflected polynomial 0xA001, initial value 0). */
    fun crc16(data: ByteArray): Int {
        var crc = 0
        for (b in data) {
            crc = crc xor (b.toInt() and 0xFF)
            repeat(8) { crc = if (crc and 1 != 0) (crc ushr 1) xor 0xA001 else crc ushr 1 }
        }
        return crc and 0xFFFF
    }

    private const val MAGIC = 0xAB.toByte()

    private fun ByteArray.u8(i: Int) = this[i].toInt() and 0xFF
    private fun ByteArray.u16(i: Int) = (u8(i) shl 8) or u8(i + 1)
    private fun ByteArray.int32(i: Int) = (u8(i) shl 24) or (u8(i + 1) shl 16) or (u8(i + 2) shl 8) or u8(i + 3)
}
