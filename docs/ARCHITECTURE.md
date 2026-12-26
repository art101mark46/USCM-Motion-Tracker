# Architecture notes

- `GeoMath` contains haversine distance, initial bearing and relative-angle normalisation.
- `PubNubRestTransport` handles session-scoped position messages; credentials are supplied by the UI and are not embedded.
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

The marine calculates distance and bearing locally from its own fresh GPS fix and the most recent alien position. Target timestamps expire stale contacts. GPS bearing is true-north initial bearing; Android rotation-vector azimuth supplies device heading.
