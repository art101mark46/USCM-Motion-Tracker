package uk.co.fullcircle.motiontracker

import kotlin.math.*

data class GeoPoint(val latitude: Double, val longitude: Double, val accuracyM: Float = 0f, val updatedAt: Long = System.currentTimeMillis())
data class Target(val id: String, val label: String, val point: GeoPoint, val role: String = "alien", val lastSeen: Long = System.currentTimeMillis())
data class TargetReading(val target: Target, val distanceM: Double, val bearingDeg: Double, val relativeBearingDeg: Double)

object GeoMath {
    fun distanceMeters(a: GeoPoint, b: GeoPoint): Double {
        val earth = 6_371_000.0
        val dLat = Math.toRadians(b.latitude - a.latitude)
        val dLon = Math.toRadians(b.longitude - a.longitude)
        val lat1 = Math.toRadians(a.latitude)
        val lat2 = Math.toRadians(b.latitude)
        val h = sin(dLat / 2).pow(2) + cos(lat1) * cos(lat2) * sin(dLon / 2).pow(2)
        return earth * 2 * atan2(sqrt(h), sqrt(1 - h))
    }

    fun bearingDegrees(a: GeoPoint, b: GeoPoint): Double {
        val lat1 = Math.toRadians(a.latitude)
        val lat2 = Math.toRadians(b.latitude)
        val dLon = Math.toRadians(b.longitude - a.longitude)
        val y = sin(dLon) * cos(lat2)
        val x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(dLon)
        return (Math.toDegrees(atan2(y, x)) + 360.0) % 360.0
    }

    fun normalize(degrees: Double): Double = ((degrees % 360.0) + 360.0) % 360.0
    fun signedAngle(degrees: Double): Double = ((degrees + 540.0) % 360.0) - 180.0
    fun cardinal(degrees: Double): String {
        val dirs = listOf("N", "NNE", "NE", "ENE", "E", "ESE", "SE", "SSE", "S", "SSW", "SW", "WSW", "W", "WNW", "NW", "NNW")
        val d = normalize(degrees)
        return "%03d° %s".format(d.roundToInt() % 360, dirs[(d / 22.5).roundToInt() % 16])
    }
}
