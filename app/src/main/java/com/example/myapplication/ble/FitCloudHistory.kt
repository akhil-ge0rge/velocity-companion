package com.example.myapplication.ble

import java.util.Calendar
import java.util.GregorianCalendar
import java.util.TimeZone

/**
 * History records stored on the watch, fetched with the FitCloud sync commands.
 *
 * Sync of one data type (all cmd 5):
 *   phone: key 0x01 [type]  → watch: key 0x07 (start), key 0x30 × n (data), key 0x08 [total length, 4 bytes]
 *   phone: key 0x20 [0 = received, 1 = failed]
 *
 * The data is a run of records: an 8-byte header followed by `count` fixed-size items:
 *   count(2) | date(4) | interval in minutes(2)
 * Item i is for `date + i × interval`. Item size depends on type and watch model, so it is
 * detected from the data (only the right size makes the records line up exactly).
 */
object FitCloudHistory {

    enum class Type(val id: Int, val itemSizes: List<Int>) {
        STEPS(1, listOf(6, 2)),
        SLEEP(2, listOf(1, 5)),
        HEART_RATE(3, listOf(1)),
        OXYGEN(4, listOf(1)),
        /** Readings taken with the measure button on the watch, each with its own time. */
        MANUAL_HEART_RATE(0x83, listOf(5)),
        MANUAL_OXYGEN(0x84, listOf(5)),
    }

    data class Sample(val time: Long, val value: Int)

    data class StepSample(val time: Long, val steps: Int, val distanceMeters: Int?, val calories: Int?)

    enum class SleepStage { DEEP, LIGHT, AWAKE }

    data class SleepSegment(val stage: SleepStage, val start: Long, val minutes: Int)

    data class Record(val start: Long, val intervalMinutes: Int, val items: List<ByteArray>)

    /** Splits raw sync data into records, or returns null if it doesn't fit [itemSize]. */
    fun parseRecords(data: ByteArray, itemSize: Int, timeZone: TimeZone = TimeZone.getDefault()): List<Record>? {
        val records = mutableListOf<Record>()
        var offset = 0
        while (offset < data.size) {
            if (offset + 8 > data.size) return null
            val count = data.u16(offset)
            if (count == 0) return null
            val start = decodeDate(data, offset + 2, timeZone) ?: return null
            val interval = data.u16(offset + 6)
            offset += 8
            if (offset + count * itemSize > data.size) return null
            val items = (0 until count).map { i ->
                data.copyOfRange(offset + i * itemSize, offset + (i + 1) * itemSize)
            }
            offset += count * itemSize
            records += Record(start, interval, items)
        }
        return records
    }

    /** Tries each possible item size for [type] and returns the records that fit. */
    fun parse(type: Type, data: ByteArray, timeZone: TimeZone = TimeZone.getDefault()): Pair<Int, List<Record>>? {
        if (data.isEmpty()) return null
        for (size in type.itemSizes) {
            parseRecords(data, size, timeZone)?.let { return size to it }
        }
        return null
    }

    fun heartRate(records: List<Record>): List<Sample> = singleByte(records, 30..220)

    /** Manual readings: each 5-byte item is its own time (see [FitCloudProtocol.decodeTime]) + value. */
    fun manual(records: List<Record>, valid: IntRange, timeZone: TimeZone = TimeZone.getDefault()): List<Sample> =
        records.flatMap { r ->
            r.items.mapNotNull { item ->
                val time = FitCloudProtocol.decodeTime(item, 0, timeZone) ?: return@mapNotNull null
                val v = item.u8(4)
                if (v in valid) Sample(time, v) else null
            }
        }

    fun oxygen(records: List<Record>): List<Sample> = singleByte(records, 70..100)

    private fun singleByte(records: List<Record>, valid: IntRange) = records.flatMap { r ->
        r.items.mapIndexedNotNull { i, item ->
            val v = item.u8(0)
            if (v in valid) Sample(r.start + i * r.intervalMinutes * MINUTE, v) else null
        }
    }

    fun steps(records: List<Record>, itemSize: Int): List<StepSample> = records.flatMap { r ->
        r.items.mapIndexedNotNull { i, item ->
            val steps = item.u16(0)
            if (steps <= 0 || steps > 3000) return@mapIndexedNotNull null
            StepSample(
                time = r.start + i * r.intervalMinutes * MINUTE,
                steps = steps,
                // Distance is in units of 1/100000 km (cm), energy in small calories.
                distanceMeters = if (itemSize == 6) item.u16(2) / 100 else null,
                calories = if (itemSize == 6) item.u16(4) else null,
            )
        }
    }

    /**
     * Sleep stages. With 1-byte items each item is the stage for one interval (1 deep,
     * 2 light, 3 awake). With 5-byte items each item is a stage change: date(4) | stage.
     */
    fun sleep(records: List<Record>, itemSize: Int, timeZone: TimeZone = TimeZone.getDefault()): List<SleepSegment> {
        val segments = mutableListOf<SleepSegment>()
        if (itemSize == 1) {
            for (r in records) {
                r.items.forEachIndexed { i, item ->
                    val stage = stageOf(item.u8(0)) ?: return@forEachIndexed
                    val start = r.start + i * r.intervalMinutes * MINUTE
                    val last = segments.lastOrNull()
                    if (last != null && last.stage == stage &&
                        last.start + last.minutes * MINUTE == start
                    ) {
                        segments[segments.lastIndex] = last.copy(minutes = last.minutes + r.intervalMinutes)
                    } else {
                        segments += SleepSegment(stage, start, r.intervalMinutes)
                    }
                }
            }
        } else {
            for (r in records) {
                val changes = r.items.mapNotNull { item ->
                    val time = decodeDate(item, 0, timeZone) ?: return@mapNotNull null
                    time to item.u8(4)
                }.sortedBy { it.first }
                changes.zipWithNext { (t, s), (next, _) ->
                    val stage = stageOf(if (s == 0) 3 else s) ?: return@zipWithNext
                    val minutes = ((next - t) / MINUTE).toInt()
                    if (minutes > 0) segments += SleepSegment(stage, t, minutes)
                }
            }
        }
        return segments
    }

    data class Night(val date: Long, val deep: Int, val light: Int, val awake: Int) {
        val asleep get() = deep + light
    }

    /**
     * Groups segments into nights. Sleep starting after noon belongs to the next day,
     * the same rule the Cult app uses.
     */
    fun nights(segments: List<SleepSegment>, timeZone: TimeZone = TimeZone.getDefault()): List<Night> =
        segments.groupBy { nightOf(it.start, timeZone) }
            .map { (date, list) ->
                Night(
                    date = date,
                    deep = list.filter { it.stage == SleepStage.DEEP }.sumOf { it.minutes },
                    light = list.filter { it.stage == SleepStage.LIGHT }.sumOf { it.minutes },
                    awake = list.filter { it.stage == SleepStage.AWAKE }.sumOf { it.minutes },
                )
            }
            .sortedBy { it.date }

    /** Start of the local day [time] falls in. */
    fun dayOf(time: Long, timeZone: TimeZone = TimeZone.getDefault()): Long =
        GregorianCalendar(timeZone).apply {
            timeInMillis = time
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis

    /** The night a sleep segment starting at [time] belongs to. */
    fun nightOf(time: Long, timeZone: TimeZone = TimeZone.getDefault()): Long {
        val cal = GregorianCalendar(timeZone).apply { timeInMillis = time }
        val day = dayOf(time, timeZone)
        return if (cal.get(Calendar.HOUR_OF_DAY) > 12) day + DAY else day
    }

    private fun stageOf(v: Int) = when (v) {
        1 -> SleepStage.DEEP
        2 -> SleepStage.LIGHT
        3 -> SleepStage.AWAKE
        else -> null
    }

    /**
     * Record date, 4 bytes: byte0 bits 1-6 = year - 2000, month = (byte0 bit 0 << 3) |
     * byte1 bits 5-7, day = byte1 bits 0-4, then minutes since midnight (2 bytes).
     */
    fun decodeDate(b: ByteArray, offset: Int, timeZone: TimeZone = TimeZone.getDefault()): Long? {
        if (offset + 4 > b.size) return null
        val b0 = b.u8(offset)
        val b1 = b.u8(offset + 1)
        val year = ((b0 and 0x7E) shr 1) + 2000
        val month = ((b0 and 1) shl 3) or ((b1 shr 5) and 7)
        val day = b1 and 31
        val minutes = b.u16(offset + 2)
        if (month !in 1..12 || day !in 1..31 || minutes >= 24 * 60) return null
        return GregorianCalendar(timeZone).apply {
            clear()
            set(year, month - 1, day, minutes / 60, minutes % 60, 0)
        }.timeInMillis
    }

    fun encodeDate(time: Long, timeZone: TimeZone = TimeZone.getDefault()): ByteArray {
        val c = GregorianCalendar(timeZone).apply { timeInMillis = time }
        val year = c.get(Calendar.YEAR) - 2000
        val month = c.get(Calendar.MONTH) + 1
        val minutes = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)
        return byteArrayOf(
            ((year shl 1) or (month shr 3)).toByte(),
            (((month and 7) shl 5) or c.get(Calendar.DAY_OF_MONTH)).toByte(),
            (minutes shr 8).toByte(), minutes.toByte(),
        )
    }

    const val MINUTE = 60_000L
    const val DAY = 24 * 60 * MINUTE

    private fun ByteArray.u8(i: Int) = this[i].toInt() and 0xFF
    private fun ByteArray.u16(i: Int) = (u8(i) shl 8) or u8(i + 1)
}
