# Privacy

This app is designed as an on-device Bluetooth heart-rate companion.

## Data The App Uses

- Live heart rate from a Bluetooth LE Heart Rate service.
- Locally entered settings, such as display name, heart-rate zones, Max HR, and warm-up duration.
- Connection status and debug logs while the app is running.

## Data Sharing

The app does not send heart-rate data, settings, logs, or identifiers to any server.

The app does not use:

- WHOOP Cloud
- WHOOP API
- Accounts or sign-in
- Analytics SDKs
- Advertising SDKs
- Runtime text-to-speech or AI API calls

## Local Storage

Settings are stored locally in Android shared preferences. Debug logs are kept in memory for display during the current app session.

## Bluetooth

The app scans for devices advertising the standard Heart Rate service or names containing `WHOOP`, then subscribes to the standard Heart Rate Measurement characteristic.
