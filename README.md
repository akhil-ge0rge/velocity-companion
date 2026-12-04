# Velocity Companion

An Android companion app for the **Cult Velocity** smartwatch, built with Kotlin and Jetpack Compose.
It talks to the watch directly over Bluetooth Low Energy using the watch's own (undocumented)
protocol, so it reads health data and changes watch settings without any vendor SDK or cloud account.

<p align="center">
  <img src="docs/screenshots/scan.png" width="19%" alt="Watch list" />
  <img src="docs/screenshots/today.png" width="19%" alt="Today: live vitals" />
  <img src="docs/screenshots/history.png" width="19%" alt="History charts" />
  <img src="docs/screenshots/watch.png" width="19%" alt="Watch faces and find" />
  <img src="docs/screenshots/settings.png" width="19%" alt="Watch settings" />
</p>

## Features

**Today**
- Steps, distance and calories, with progress towards a daily goal
- Live heart rate with a sparkline while measuring
- Vitals card: SpO₂, blood pressure and breathing rate from the same measurement
- Watch battery level and charging state, matching the watch's own display
- Last night's sleep: deep, light and awake time

**History**
- Downloads the history stored on the watch without deleting it, so the official app still receives it
- Charts for steps per day (7 days), steps per hour (today), sleep stages, heart rate and SpO₂
- Touch-scrubbable charts that show the exact value under your finger

**Watch**
- Find my watch (makes it vibrate) and find my phone (the watch makes the phone ring, even on silent)
- Lists installed watch faces, shows the current one and switches between them
- Automatic heart rate / SpO₂ checks: on/off and active hours
- Raise to wake and do-not-disturb: on/off and time ranges
- Clock sync with the phone (including time-zone changes), plus manual time with a warning before changing the date
- Device details: model, firmware, maker

## How it works

The watch uses a private Bluetooth protocol (Topstep "FitCloud") with no public documentation.
The protocol was worked out from the watch's traffic and verified command by command on the
real device. The app implements it from scratch:

- **Framing:** `AB | flags | length | CRC-16 | sequence | payload`, where the payload is `cmd | 0 | key | length | data`
- **Reliability:** every frame is acknowledged; the app sends one frame at a time and retries on timeout
- **Large transfers:** history arrives split across many notifications and is reassembled and checked against the announced length
- **Data formats:** packed date/time fields, step/sleep/heart-rate records, watch settings as id-length-value lists

| Command | Purpose |
|---|---|
| `2/0x1B` → `2/0x1C` | Battery |
| `5/0x21` → `5/0x22` | Today's totals |
| `5/0x23` → `5/0x24` | Live measurement (heart rate, SpO₂, blood pressure, breathing) |
| `5/0x01` | History sync (steps, sleep, heart rate, SpO₂) |
| `2/0x20` → `2/0x21` | Read all settings |
| `2/(id−2)` | Write one setting |
| `2/0x52`, `2/0x70` | Read / switch watch faces |
| `2/0x01` | Set the clock |
| `2/0x3B` | Find watch |

## Tech stack

- Kotlin, Jetpack Compose, Material 3
- MVVM with `ViewModel` and `StateFlow`
- Android BLE (`BluetoothGatt`) with a serialized operation queue; no third-party BLE library
- Custom Compose charts (bar, line, sparkline, sleep stages) drawn on `Canvas`
- JUnit tests for the protocol, using byte sequences captured from the real watch
- Min SDK 24, target SDK 36

## Project structure

```
app/src/main/java/com/example/myapplication/
├── ble/
│   ├── BleWatchManager.kt    BLE connection, GATT queue, FitCloud transport and state
│   ├── FitCloudProtocol.kt   Commands, framing, CRC and reply parsing
│   ├── FitCloudHistory.kt    History record parsing (steps, sleep, heart rate, SpO₂)
│   └── FindPhoneRinger.kt    Rings the phone when the watch asks
├── ui/
│   ├── ScanScreen.kt         Watch list
│   ├── DeviceScreen.kt       Today / History / Watch tabs
│   ├── VitalsCard.kt, WatchFaceCard.kt, SettingsCards.kt, ClockCard.kt
│   └── components/           Design system and charts
├── WatchViewModel.kt
└── MainActivity.kt
```

## Build and run

1. Open the project in Android Studio and run the `app` configuration on a phone (BLE doesn't work on the emulator).
2. Grant the Bluetooth permission and tap **Scan for watches**.
3. The watch accepts only one connection at a time; if it's linked to the official app on another phone, turn that phone's Bluetooth off first.

Run the unit tests with:

```bash
./gradlew :app:testDebugUnitTest
```

## Notes

- This is an independent personal project, not affiliated with or endorsed by Cult or Topstep.
- Health readings are wrist estimates for wellness, not medical measurements.
- The app never sends the protocol's bind command, so it can't unpair the watch from the official app.
