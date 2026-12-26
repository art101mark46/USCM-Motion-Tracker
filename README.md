# USCM Motion Tracker

Native Android motion tracker with a USCM-style radar launcher icon and three operating modes.

## Modes

- **Marine:** receives alien position beacons and renders their relative bearing and straight-line GPS distance on the radar.
- **Alien:** a deliberately minimal beacon screen; publishes the device's GPS position without exposing the marine display.
- **Search & Recovery:** add multiple named mission targets using decimal latitude/longitude or paste a Google Maps URL containing coordinates. Each active target is shown as an individual radar contact, with bearing and straight-line distance only. No map or route is displayed.

## Search & Recovery target management

- Add multiple targets to one active search.
- Paste standard Google Maps URLs containing coordinates. Coordinate-bearing URL forms are parsed locally; short `maps.app.goo.gl` links may require internet resolution and are not expanded by the app yet.
- Review extracted latitude/longitude before adding the target.
- Select **ENGAGE** and confirm before clearing a target.
- Cleared targets remain in the cleared list and can be restored.
- A temporary sound effect is used for engagement; replace `app/src/main/res/raw/scan_hit.ogg` with the final pulse-rifle audio when available.

## Build and install

JDK 17, Android SDK 35 and Gradle 8.9 are used. GitHub Actions builds an installable debug APK on pushes and pull requests.

Create and push a version tag such as:

```bash
git tag v0.1.0
git push origin v0.1.0
```

The tag starts the **Build Android release APK** workflow. When it succeeds, open the matching GitHub Release and download `USCM-Motion-Tracker-v0.1.0.apk`. This first pipeline produces a debug-signed APK for straightforward testing; a persistent release-signing key should be configured before distributing upgrades broadly, so future APKs can install over earlier versions without uninstalling.

### Hotspot packs

Search & Recovery can import and export a JSON hotspot pack from the target setup screen. Packs preserve target labels, coordinates, and whether each hotspot is active or cleared. The format is versioned (`uscm-hotspots`, version `1`) so future import changes can remain compatible.

## Marine scanner display

The Marine scanner is portrait-only. Its compass face and cardinal markings rotate with device heading; the sonar sweep is an expanding circular wave from the scanner pivot. Out-of-range contacts appear as small bearing markers on the visible radar edge and do not trigger hit audio. Range and brightness are adjusted with vertical thumbwheel gestures: swipe up to increase and down to decrease. Range steps are 50m above 50m, 10m from 50m down to a 20m minimum.

## Motion Tracker networking

The Marine and Alien modes use PubNub's HTTPS REST publish/subscribe endpoints. Each device must be configured with the same PubNub publish key, subscribe key and session code. The app prefixes the channel with `motion-` so separate session codes do not collide. Keys are entered on-device; none are bundled in the source or APK.

Search & Recovery is entirely local and does not require PubNub or an internet connection after installation.

## Permissions and behaviour

- Location permission is requested when starting a tracking/search mode.
- High-accuracy fused location is requested while the activity is open.
- The Android rotation-vector sensor supplies compass heading.
- The screen is kept awake during use.
- GPS and compass quality vary by device and environment. Proximity alerts should be treated as approximate, not survey-grade measurements.

## Current limitations

This is an early native implementation and needs field testing. Tracking currently runs while the activity is in the foreground; persistent background tracking/foreground-service support is a later hardening step. The PubNub transport should be exercised with a real account before a public release. QR mission import and automatic resolution of shortened Google Maps links are future enhancements.

The old web prototype's embedded PubNub credentials have intentionally not been copied. Use fresh credentials and restrict their permissions in the PubNub dashboard.
