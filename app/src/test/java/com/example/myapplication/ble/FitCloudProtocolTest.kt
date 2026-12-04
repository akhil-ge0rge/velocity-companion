package com.example.myapplication.ble

import com.example.myapplication.ble.FitCloudProtocol.Event
import com.example.myapplication.ble.FitCloudProtocol.Packet
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FitCloudProtocolTest {

    private fun hex(s: String) = s.split(" ").filter { it.isNotEmpty() }
        .map { it.toInt(16).toByte() }.toByteArray()

    @Test
    fun crc16_isArc() {
        // Standard CRC-16/ARC check value.
        assertEquals(0xBB3D, FitCloudProtocol.crc16("123456789".toByteArray()))
        // First entries of the table in the Cult app: table[1] = 0xC0C1.
        assertEquals(0xC0C1, FitCloudProtocol.crc16(byteArrayOf(1)))
    }

    @Test
    fun encodesBatteryRequest() {
        val payload = FitCloudProtocol.encodePayload(FitCloudProtocol.battery)
        assertArrayEquals(hex("02 00 1B 00 00"), payload)
        val frame = FitCloudProtocol.encodeFrame(payload, sequence = 1)
        val crc = FitCloudProtocol.crc16(payload)
        assertArrayEquals(
            hex("AB 00 00 05") + byteArrayOf((crc shr 8).toByte(), crc.toByte()) + hex("00 01") + payload,
            frame,
        )
    }

    @Test
    fun encodesTime() {
        val utc = java.util.TimeZone.getTimeZone("UTC")
        // 2 Dec 2026 22:47:30. Same packing as the Cult app's setTime.
        val millis = java.util.GregorianCalendar(utc).apply { clear(); set(2026, 11, 2, 22, 47, 30) }.timeInMillis
        assertArrayEquals(hex("6B 05 6B DE"), FitCloudProtocol.encodeTime(millis, utc))
        assertEquals(Packet(2, 0x01, hex("6B 05 6B DE")).toString(), FitCloudProtocol.setTime(millis, utc).toString())
        // 1 Jan 2000 00:00:00 is all zero apart from month and day.
        val y2k = java.util.GregorianCalendar(utc).apply { clear(); set(2000, 0, 1, 0, 0, 0) }.timeInMillis
        assertArrayEquals(hex("00 42 00 00"), FitCloudProtocol.encodeTime(y2k, utc))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsYearsTheWatchCannotStore() {
        val utc = java.util.TimeZone.getTimeZone("UTC")
        FitCloudProtocol.encodeTime(java.util.GregorianCalendar(utc).apply { clear(); set(2064, 0, 1) }.timeInMillis, utc)
    }

    @Test
    fun parsesDialInfoFromTheVelocity() {
        // Captured from the user's watch on 2 Dec 2026.
        val reply = hex(
            "0D 78 00 04 BD 55 01 04 16 01 05 05 " +
                "00 00 0A 00 01 20 00 00 00 0B 00 01 20 00 00 00 08 00 01 20 00 " +
                "00 00 09 00 01 20 00 10 BD 55 01 01 20 00",
        )
        val info = FitCloudProtocol.parseDialInfo(reply)!!
        assertEquals(4, info.currentPosition)
        assertEquals(114005, info.currentNumber)
        assertEquals(listOf(10, 11, 8, 9, 114005), info.slots.map { it.number })
        assertEquals(listOf(true, true, true, true, false), info.slots.map { it.builtIn })
        assertEquals(info.currentNumber, info.slots[info.currentPosition].number)
    }

    @Test
    fun rejectsUnknownDialLayouts() {
        assertNull(FitCloudProtocol.parseDialInfo(hex("0D 78 00 04 BD 55 01 04 16 01 05 05 00")))
        assertNull(FitCloudProtocol.parseDialInfo(ByteArray(4)))
    }

    @Test
    fun encodesSetDial() {
        assertEquals("cmd=0x02 key=0x70 data=[02]", FitCloudProtocol.setDial(2).toString())
    }

    @Test
    fun parsesConfigList() {
        val cfg = FitCloudProtocol.parseConfig(hex("11 02 AA BB 24 07 01 00 00 05 9F 00 3C 2D 00 4E 06 00 01 05 28 01 E0"))
        assertEquals(listOf(0x11, 36, 78), cfg.keys.toList()) // the empty 0x2D entry is skipped
        val health = FitCloudProtocol.parseSchedule(36, cfg[36]!!)!!
        assertEquals(true, health.enabled)
        assertEquals(0, health.start)
        assertEquals(1439, health.end)
        assertEquals(60, health.interval)
        val dnd = FitCloudProtocol.parseSchedule(78, cfg[78]!!)!!
        assertEquals(true, dnd.enabled)
        assertEquals(22 * 60, dnd.start)
        assertEquals(8 * 60, dnd.end)
    }

    @Test
    fun editsOnlyTheNamedFields() {
        val wake = FitCloudProtocol.parseSchedule(45, hex("01 01 E0 05 9F 7F 7F 7F 7F"))!!
        assertEquals("00 01 E0 05 9F 7F 7F 7F 7F", wake.edit(enabled = false).toHex())
        val health = FitCloudProtocol.parseSchedule(36, hex("00 00 00 05 9F 00 3C"))!!
        assertEquals("01 00 00 05 9F 00 0F", health.edit(enabled = true, interval = 15).toHex())
        val oldForm = FitCloudProtocol.parseSchedule(36, hex("00 00 00 05 9F"))!!
        assertNull(oldForm.interval)
        assertEquals("01 00 00 05 9F", oldForm.edit(enabled = true, interval = 15).toHex())
    }

    @Test
    fun encodesConfigWritesAndFind() {
        assertEquals("cmd=0x02 key=0x22 data=[01]", FitCloudProtocol.writeConfig(36, byteArrayOf(1)).toString())
        assertEquals("cmd=0x02 key=0x4c data=[]", FitCloudProtocol.writeConfig(78, ByteArray(0)).toString())
        assertEquals("cmd=0x02 key=0x3b data=[]", FitCloudProtocol.findWatch.toString())
    }

    @Test
    fun showsTheBatteryTheWatchShows() {
        assertEquals(60, FitCloudProtocol.displayedBattery(50, "Velocity")) // seen 4 Dec 2026
        assertEquals(100, FitCloudProtocol.displayedBattery(95, "Velocity"))
        assertEquals(50, FitCloudProtocol.displayedBattery(50, "Some other watch"))
    }

    @Test
    fun decodesTimeBackFromEncodeTime() {
        val utc = java.util.TimeZone.getTimeZone("UTC")
        val t = FitCloudProtocol.decodeTime(hex("6B 05 6B DE"), 0, utc)!!
        assertArrayEquals(hex("6B 05 6B DE"), FitCloudProtocol.encodeTime(t, utc))
        assertNull(FitCloudProtocol.decodeTime(hex("FF FF FF FF"), 0, utc))
    }

    @Test
    fun encodesAck() {
        assertArrayEquals(hex("AB 10 00 00 00 00 01 02"), FitCloudProtocol.encodeAck(0x0102))
        assertArrayEquals(hex("AB 30 00 00 00 00 00 07"), FitCloudProtocol.encodeAck(7, error = true))
    }

    @Test
    fun decodesAck() {
        val event = FitCloudProtocol.Receiver().feed(hex("AB 10 00 00 00 00 00 05"))
        assertEquals(Event.Ack(5, error = false), event)
    }

    @Test
    fun reassemblesFrameSplitAcrossNotifications() {
        val data = ByteArray(30) { it.toByte() }
        val payload = FitCloudProtocol.encodePayload(Packet(5, 0x22, data))
        val frame = FitCloudProtocol.encodeFrame(payload, sequence = 9)
        val receiver = FitCloudProtocol.Receiver()

        assertNull(receiver.feed(frame.copyOfRange(0, 20)))
        val event = receiver.feed(frame.copyOfRange(20, frame.size)) as Event.Frame

        assertEquals(9, event.sequence)
        assertTrue(event.crcOk)
        assertEquals(1, event.packets.size)
        assertEquals(5, event.packets[0].cmd)
        assertEquals(0x22, event.packets[0].key)
        assertArrayEquals(data, event.packets[0].data)
    }

    @Test
    fun parsesMultipleKeys() {
        val packets = FitCloudProtocol.parsePayload(hex("02 00 1C 00 03 01 50 02 21 00 01 07"))
        assertEquals(listOf(0x1C, 0x21), packets.map { it.key })
        assertArrayEquals(hex("01 50 02"), packets[0].data)
        assertArrayEquals(hex("07"), packets[1].data)
    }

    @Test
    fun parsesTodayTotals() {
        val d = hex(
            "00 00 11 66  00 00 0C ED  00 02 5B 8F  00 00 00 5A  00 00 00 B4  00 00 00 48  00 01 00 02 00 03",
        )
        val t = FitCloudProtocol.parseTodayTotals(d)!!
        assertEquals(4454, t.steps)
        assertEquals(3309, t.distance)
        assertEquals(154511, t.calories)
        assertEquals(90, t.deepSleep)
        assertEquals(180, t.lightSleep)
        assertEquals(72, t.heartRate)
    }

    @Test
    fun encodesMeasurement() {
        assertArrayEquals(hex("00 01 05 02"), FitCloudProtocol.measure(0x01, 2).data)
        // The Cult app stops with type 0; stopping with the original type keeps the watch measuring.
        assertArrayEquals(hex("00 00 05 00"), FitCloudProtocol.stopMeasure.data)
    }

    @Test
    fun parsesLiveVitals() {
        // Captured from the Velocity on 2 Dec 2026.
        val m = FitCloudProtocol.parseMeasurement(hex("35 82 00 01 05 4B 51 61 45 7E 0C"))!!
        assertEquals(FitCloudProtocol.Measurement(81, 97, 69, 126, 12), m)
    }

    @Test
    fun loginPadsUserIdTo32Bytes() {
        val p = FitCloudProtocol.login("abc")
        assertEquals(3, p.cmd)
        assertEquals(0x13, p.key)
        assertEquals(32, p.data.size)
        assertArrayEquals("abc".toByteArray(), p.data.copyOf(3))
    }
}
