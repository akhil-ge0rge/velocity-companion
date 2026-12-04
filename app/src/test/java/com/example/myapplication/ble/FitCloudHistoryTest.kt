package com.example.myapplication.ble

import com.example.myapplication.ble.FitCloudHistory.SleepStage
import com.example.myapplication.ble.FitCloudHistory.Type
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.GregorianCalendar
import java.util.TimeZone

class FitCloudHistoryTest {

    private val tz = TimeZone.getTimeZone("Asia/Kolkata")

    private fun time(y: Int, mo: Int, d: Int, h: Int, mi: Int) =
        GregorianCalendar(tz).apply { clear(); set(y, mo - 1, d, h, mi, 0) }.timeInMillis

    private fun header(count: Int, time: Long, interval: Int) =
        byteArrayOf((count shr 8).toByte(), count.toByte()) +
            FitCloudHistory.encodeDate(time, tz) +
            byteArrayOf((interval shr 8).toByte(), interval.toByte())

    @Test
    fun dateRoundTrips() {
        val t = time(2026, 12, 2, 21, 37)
        assertEquals(t, FitCloudHistory.decodeDate(FitCloudHistory.encodeDate(t, tz), 0, tz))
    }

    @Test
    fun decodesDateLikeTheCultApp() {
        // byte0 = (26 << 1) | (12 >> 3) = 0x35, byte1 = ((12 & 7) << 5) | 2 = 0x82, 21:37 = 1297 min
        val bytes = byteArrayOf(0x35, 0x82.toByte(), 0x05, 0x11)
        assertEquals(time(2026, 12, 2, 21, 37), FitCloudHistory.decodeDate(bytes, 0, tz))
    }

    @Test
    fun parsesHeartRateRecords() {
        val start = time(2026, 12, 2, 10, 0)
        val data = header(3, start, 5) + byteArrayOf(72, 0, 80) +
            header(1, time(2026, 12, 2, 12, 0), 5) + byteArrayOf(65)
        val (size, records) = FitCloudHistory.parse(Type.HEART_RATE, data, tz)!!
        assertEquals(1, size)
        val samples = FitCloudHistory.heartRate(records)
        assertEquals(listOf(72, 80, 65), samples.map { it.value })
        assertEquals(start + 10 * FitCloudHistory.MINUTE, samples[1].time) // zero reading skipped
    }

    @Test
    fun detectsSixByteStepItems() {
        val start = time(2026, 12, 2, 9, 0)
        // 120 steps, 9000 cm (90 m), 4500 cal
        val item = byteArrayOf(0, 120, 0x23, 0x28, 0x11, 0x94.toByte())
        val (size, records) = FitCloudHistory.parse(Type.STEPS, header(1, start, 10) + item, tz)!!
        assertEquals(6, size)
        val s = FitCloudHistory.steps(records, size).single()
        assertEquals(120, s.steps)
        assertEquals(90, s.distanceMeters)
        assertEquals(4500, s.calories)
    }

    @Test
    fun detectsTwoByteStepItems() {
        val data = header(3, time(2026, 12, 2, 9, 0), 10) + byteArrayOf(0, 10, 0, 20, 0, 30)
        val (size, records) = FitCloudHistory.parse(Type.STEPS, data, tz)!!
        assertEquals(2, size)
        assertEquals(60, FitCloudHistory.steps(records, size).sumOf { it.steps })
    }

    @Test
    fun rejectsMisalignedData() {
        assertNull(FitCloudHistory.parse(Type.HEART_RATE, header(5, time(2026, 1, 1, 0, 0), 5) + byteArrayOf(1, 2), tz))
    }

    @Test
    fun sleepIntervalsMergeIntoSegmentsAndNights() {
        // 23:00 on Dec 1, 10-minute steps: light, light, deep, deep, deep, awake
        val start = time(2026, 12, 1, 23, 0)
        val data = header(6, start, 10) + byteArrayOf(2, 2, 1, 1, 1, 3)
        val (size, records) = FitCloudHistory.parse(Type.SLEEP, data, tz)!!
        val segments = FitCloudHistory.sleep(records, size, tz)
        assertEquals(listOf(SleepStage.LIGHT, SleepStage.DEEP, SleepStage.AWAKE), segments.map { it.stage })
        assertEquals(listOf(20, 30, 10), segments.map { it.minutes })

        val night = FitCloudHistory.nights(segments, tz).single()
        assertEquals(time(2026, 12, 2, 0, 0), night.date) // evening sleep counts for the next day
        assertEquals(30, night.deep)
        assertEquals(20, night.light)
        assertEquals(50, night.asleep)
    }

    @Test
    fun sleepStageChanges() {
        val start = time(2026, 12, 1, 23, 0)
        val item = { t: Long, stage: Int -> FitCloudHistory.encodeDate(t, tz) + byteArrayOf(stage.toByte()) }
        val data = header(3, start, 0) +
            item(start, 2) + item(start + 45 * FitCloudHistory.MINUTE, 1) +
            item(start + 105 * FitCloudHistory.MINUTE, 3)
        val (size, records) = FitCloudHistory.parse(Type.SLEEP, data, tz)!!
        assertEquals(5, size)
        val segments = FitCloudHistory.sleep(records, size, tz)
        assertEquals(listOf(SleepStage.LIGHT to 45, SleepStage.DEEP to 60), segments.map { it.stage to it.minutes })
    }
}
