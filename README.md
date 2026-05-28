# WHOOP Companion Coach

![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)
![Platform: Android 8.0+](https://img.shields.io/badge/Platform-Android%208.0%2B-3DDC84.svg)
![Status: Prototype](https://img.shields.io/badge/Status-Prototype-orange.svg)

An Android companion app for live heart-rate coaching from a WHOOP device in **HR Broadcast** mode.

The app connects directly to the standard Bluetooth LE Heart Rate service and provides audio-first training tools — no WHOOP account, no cloud, no network calls at runtime.

## Screenshots

<p align="center">
  <img src="docs/screenshots/home.jpg" width="220" alt="Home screen" />
  <img src="docs/screenshots/zone2.jpg" width="220" alt="Zone2Trainer" />
  <img src="docs/screenshots/four_by_four.jpg" width="220" alt="Norwegian 4x4" />
  <img src="docs/screenshots/settings.jpg" width="220" alt="Profile and settings" />
</p>

## Status

This is an early personal prototype. It is useful for experimentation, but it is **not medical advice** and should not be treated as a substitute for a sports watch, coach, clinician, or the official WHOOP app.

## Features

- **Zone2Trainer** — stay inside a configurable aerobic heart-rate range with audio nudges when you drift above or below.
- **Norwegian 4x4** — guided warm-up, 4 × 4-minute intervals, recoveries, and cooldown using Max-HR-derived targets.
- Reads live heart rate from the standard BLE Heart Rate Measurement characteristic (UUID `0x2A37`).
- Foreground service keeps audio cues and notifications running while the screen is locked.
- Local MP3 voice cues played via Android `SoundPool` — no runtime text-to-speech, no AI API calls.
- WHOOP connection and active workout are decoupled; only one training mode runs at a time.
- All settings stored locally in `SharedPreferences`.

## Requirements

- **Android device** running Android 8.0 (API 26) or newer.
- **WHOOP device** that supports HR Broadcast — see the [WHOOP HR Broadcast support article](https://support.whoop.com/s/article/Heart-Rate-Broadcast).
- For building from source: a current stable **Android Studio**, **JDK 17+**, and internet access for the first Gradle sync.

## How It Works

- `MainActivity` owns the UI, scans for BLE devices advertising the standard Heart Rate service (`0x180D`) or a name containing `WHOOP`, and subscribes to the Heart Rate Measurement characteristic.
- `ZoneTrainingForegroundService` keeps the BLE connection and audio cues alive when the phone is locked, with notification-channel-based status updates.
- Audio cues live under `app/src/main/res/raw/` and play through `SoundPool` with proper audio-focus handling.
- Settings (display name, zone thresholds, Max HR, warm-up duration) are versioned in `SharedPreferences` (`whoop_advanced` prefs file).

## Building

**Android Studio**

1. Clone the repo and open the folder in Android Studio.
2. Let Gradle sync and download dependencies.
3. Plug in your Android phone with USB debugging enabled.
4. Press **Run**.

**Command line**

```
./gradlew assembleDebug
adb install app/build/outputs/apk/debug/app-debug.apk
```

## Running

1. Put your WHOOP into HR Broadcast mode (WHOOP app → Settings → Heart Rate Broadcast).
2. Launch the app on your phone.
3. Grant the requested permissions: **Nearby Devices** (for BLE scan/connect) and **Notifications** (for the foreground service).
4. Tap **WHOOP Broadcast** on the home screen to scan and connect.
5. Pick a training mode (Zone2Trainer or Norwegian 4x4) and start.

## Privacy

The app does not use WHOOP Cloud, the WHOOP API, accounts, analytics, advertising SDKs, or any external network calls at runtime. Heart-rate data is read over local Bluetooth LE and used on-device only.

See [PRIVACY.md](PRIVACY.md) for the full breakdown.

## Known Limitations

- Android only — there is no iOS port.
- One WHOOP device at a time; no multi-source HR.
- Works only with WHOOP devices that support HR Broadcast.
- No persistent workout history or export — every session is ephemeral.
- The foreground service is best-effort; aggressive battery optimization on some Android OEM skins may kill it during long workouts. Disable battery optimization for the app if you hit this.
- Audio cues were generated with ElevenLabs and shipped as static MP3s — there is no runtime TTS, so the voice set is fixed.

## Troubleshooting

Filter logcat by tag while debugging:

```
tag:WhoopAdvanced
```

Common issues:

- **Scan finds nothing** — make sure HR Broadcast is *currently* enabled on the WHOOP and that Nearby Devices permission was granted.
- **Audio doesn't play** — check media volume and that no other app holds exclusive audio focus.
- **Service dies on lock screen** — disable battery optimization for the app in Android Settings.

## Contributing

This is a personal prototype. Issues and questions are welcome, but pull requests may not be merged — feel free to fork for your own use.

## License

MIT — see [LICENSE](LICENSE).

## Attribution and Disclaimers

This project is not affiliated with, endorsed by, or sponsored by WHOOP, Inc. WHOOP is a trademark of its respective owner.

Audio cues in this prototype were generated using ElevenLabs.

## Reference Docs

- [WHOOP HR Broadcast support](https://support.whoop.com/s/article/Heart-Rate-Broadcast)
- [Android BLE overview](https://developer.android.com/develop/connectivity/bluetooth/ble/ble-overview)
- [Android Bluetooth permissions](https://developer.android.com/develop/connectivity/bluetooth/bt-permissions)
