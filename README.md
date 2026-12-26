# M41A Motion Tracker

Native Android rebuild of the supplied M41A-style tracker prototype. The original radar artwork and two supplied audio effects are retained in `app/src/main/res`.

## Modes

- **Marine:** receives alien position beacons and renders relative bearing and straight-line GPS distance on the radar.
- **Alien:** a minimal beacon screen; publishes the device's GPS position without exposing the marine display.
- **Search & Recovery:** enter a fixed latitude/longitude and use the same radar to find it. It shows bearing and straight-line distance only; it does not generate a map or route.

## Build

Open this directory in Android Studio. JDK 17 and Android SDK 35 are required.

```bash
gradle :app:assembleDebug
```

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

## Motion Tracker networking

Marine and Alien modes use PubNub HTTPS REST publish/subscribe endpoints. Both devices must use the same PubNub publish key, subscribe key and session code. Keys are entered on-device; none are bundled in source or APK.

Search & Recovery is local and does not require PubNub or internet access after installation.

## Permissions and behaviour

- Location permission is requested when starting a tracking/search mode.
- High-accuracy fused location is requested while the activity is open.
- Android rotation-vector sensor supplies compass heading.
- Screen is kept awake during use.
- GPS and compass quality vary by device and environment. Treat proximity alerts as approximate, not survey-grade measurements.

## Current limitations

This is an initial native implementation, not yet field-validated. Tracking currently runs while the app is foregrounded; persistent background tracking/foreground-service support is a later hardening step. Exercise PubNub transport with a real account before public release. Search & Recovery currently accepts decimal coordinates manually; QR mission import, multi-cache missions and saved mission packs are planned follow-ons.

The old web prototype's embedded PubNub credentials have intentionally not been copied. Use fresh credentials and restrict their permissions in the PubNub dashboard.
