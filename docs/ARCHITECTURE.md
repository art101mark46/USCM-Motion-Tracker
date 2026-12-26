# Architecture notes

## Separation of concerns

- `GeoMath` is the pure geodesy layer: haversine distance, initial bearing, and relative-angle normalisation.
- `PubNubRestTransport` handles session-scoped position messages. It receives credentials from the UI and has no embedded secrets.
- `MainActivity` owns Android location, rotation-vector sensors, wake lock and SoundPool lifecycle.
- Compose UI presents the three operating modes. `RadarDisplay` draws the supplied radar image, scan sweep, target blip and scanline overlay.

## Position message

```json
{
  "type": "position",
  "deviceId": "device-session-uuid",
  "role": "alien",
  "lat": 51.5,
  "lon": -0.1,
  "accuracyM": 5.0,
  "timestamp": 1798280000000
}
```

The marine calculates distance and bearing locally from its own fresh GPS fix and the most recent alien position. The target's timestamp is used to expire stale contacts.

## Coordinate frame

The GPS bearing is a true-north initial bearing. Android's rotation-vector azimuth is used as the device heading. The relative angle is normalised to -180..180 degrees before plotting. A future calibration pass should add display-rotation compensation and a user calibration flow for devices with poor magnetometer accuracy.
