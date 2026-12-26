# M41A Motion Tracker

Native Android rebuild of the supplied M41A-style tracker prototype. The original radar artwork and two supplied audio effects are retained in `app/src/main/res`.

## Modes

- **Marine:** receives alien position beacons and renders their relative bearing and straight-line GPS distance on the radar.
- **Alien:** a deliberately minimal beacon screen; publishes the device's GPS position without exposing the marine display.
- **Search & Recovery:** enter a fixed latitude/longitude and use the same radar to find it. It shows bearing and straight-line distance only; it does not generate a map or route.

## Build

Open this directory in Android Studio (Jellyfish or newer) and let it install the Android Gradle plugin and SDK 35. JDK 17 is required.

For command-line builds with Gradle 8.9 installed:

```bash
gradle :app:assembleDebug
```

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

## Motion Tracker networking

The Marine and Alien modes use PubNub's HTTPS REST publish/subscribe endpoints. Each device must be configured with the same PubNub publish key, subscribe key and session code. The app prefixes the channel with `motion-` so separate session codes do not collide. Keys are entered on-device; none are bundled in the source or APK.

Search & Recovery is entirely local and does not require PubNub or an internet connection after installation.

## Permissions and behaviour

- Location permission is requested when starting a tracking/search mode.
- High-accuracy fused location is requested while the activity is open.
- The Android rotation-vector sensor supplies compass heading.
- The screen is kept awake during use.
- GPS and compass quality vary by device and environment. The app displays GPS accuracy and sensor status; proximity alerts should be treated as approximate, not survey-grade measurements.

## Important current limitations

This is the first native implementation, not yet a field-validated release. It currently tracks while the app is in the foreground; persistent background tracking/foreground-service support is a later hardening step. The PubNub transport is a small REST implementation and should be exercised with a real PubNub account before a public release. The first Search & Recovery workflow accepts decimal coordinates manually; QR mission import, multi-cache missions and saved mission packs are planned follow-ons.

The old web prototype's embedded PubNub credentials have intentionally not been copied. Use fresh credentials and restrict their permissions in the PubNub dashboard.
