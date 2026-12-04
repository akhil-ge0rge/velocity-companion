package com.example.myapplication.ble

import java.util.UUID

/** Standard Bluetooth SIG UUIDs. Most fitness watches expose at least some of these. */
object BleUuids {
    private fun sig(short: String): UUID = UUID.fromString("0000$short-0000-1000-8000-00805f9b34fb")

    val BATTERY_SERVICE: UUID = sig("180f")
    val BATTERY_LEVEL: UUID = sig("2a19")

    val DEVICE_INFO_SERVICE: UUID = sig("180a")
    val MANUFACTURER_NAME: UUID = sig("2a29")
    val MODEL_NUMBER: UUID = sig("2a24")
    val FIRMWARE_REVISION: UUID = sig("2a26")

    val HEART_RATE_SERVICE: UUID = sig("180d")
    val HEART_RATE_MEASUREMENT: UUID = sig("2a37")

    val HID_SERVICE: UUID = sig("1812")

    /** WeChat sports service; FEA1 carries steps / distance / calories. */
    val WECHAT_SERVICE: UUID = sig("fee7")
    val WECHAT_PEDOMETER: UUID = sig("fea1")

    private fun realtek(short: String): UUID =
        UUID.fromString("0000$short-3c17-d293-8e48-14fe2e4da212")

    /** Realtek firmware update service. Never write to it. */
    val REALTEK_OTA_SERVICE: UUID = realtek("6287")
    val REALTEK_DATA_SERVICE: UUID = realtek("01ff")
    val REALTEK_CONFIG_SERVICE: UUID = realtek("d0ff")

    /** FitCloud command channel inside [REALTEK_DATA_SERVICE]: write commands, notify replies. */
    val FC_WRITE: UUID = sig("ff02")
    val FC_NOTIFY: UUID = sig("ff03")

    /** Client Characteristic Configuration descriptor, used to turn on notifications. */
    val CCCD: UUID = sig("2902")

    private val knownServices = mapOf(
        sig("1800") to "Generic Access",
        sig("1801") to "Generic Attribute",
        DEVICE_INFO_SERVICE to "Device Information",
        BATTERY_SERVICE to "Battery",
        HEART_RATE_SERVICE to "Heart Rate",
        sig("1805") to "Current Time",
        HID_SERVICE to "Human Interface Device (remote control)",
        sig("1814") to "Running Speed & Cadence",
        sig("181c") to "User Data",
        WECHAT_SERVICE to "WeChat sports (steps)",
        REALTEK_DATA_SERVICE to "Watch data (private)",
        REALTEK_CONFIG_SERVICE to "Watch config (private)",
        REALTEK_OTA_SERVICE to "Firmware update (skipped)",
    )

    fun describe(uuid: UUID): String {
        val str = uuid.toString()
        val name = knownServices[uuid]
        return when {
            name != null -> name
            str.endsWith("-0000-1000-8000-00805f9b34fb") -> "Unknown (0x${str.substring(4, 8)})"
            else -> "Vendor-specific"
        }
    }
}
