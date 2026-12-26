package uk.co.fullcircle.motiontracker

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.TimeUnit

/** Minimal PubNub REST transport. Credentials are supplied by the player and never bundled in the APK. */
class PubNubRestTransport(
    private val publishKey: String,
    private val subscribeKey: String,
    private val channel: String
) {
    private val uuid = "mt-${UUID.randomUUID()}"
    private val client = OkHttpClient.Builder().callTimeout(320, TimeUnit.SECONDS).build()
    @Volatile private var timetoken = "0"

    suspend fun publish(role: String, point: GeoPoint, accuracy: Float) = withContext(Dispatchers.IO) {
        val payload = JSONObject().apply {
            put("type", "position")
            put("deviceId", uuid)
            put("role", role)
            put("lat", point.latitude)
            put("lon", point.longitude)
            put("accuracyM", accuracy.toDouble())
            put("timestamp", System.currentTimeMillis())
        }
        val encoded = URLEncoder.encode(payload.toString(), "UTF-8")
        val url = "https://ps.pndsn.com/publish/$publishKey/$subscribeKey/0/${enc(channel)}/0/$encoded?uuid=${enc(uuid)}"
        client.newCall(Request.Builder().url(url).get().build()).execute().use { response ->
            if (!response.isSuccessful) error("PubNub publish failed (${response.code})")
        }
    }

    suspend fun subscribe(onTarget: (Target) -> Unit) = withContext(Dispatchers.IO) {
        val url = "https://ps.pndsn.com/subscribe/$subscribeKey/${enc(channel)}/0?uuid=${enc(uuid)}&tt=$timetoken&heartbeat=30"
        client.newCall(Request.Builder().url(url).get().build()).execute().use { response ->
            if (!response.isSuccessful) error("PubNub subscribe failed (${response.code})")
            val body = response.body?.string() ?: return@withContext
            val result = org.json.JSONArray(body)
            val messages = result.optJSONArray(0) ?: org.json.JSONArray()
            timetoken = result.optString(2, timetoken)
            for (i in 0 until messages.length()) {
                val message = messages.optJSONObject(i) ?: continue
                if (message.optString("deviceId") == uuid || message.optString("type") != "position") continue
                val point = GeoPoint(message.optDouble("lat"), message.optDouble("lon"), message.optDouble("accuracyM").toFloat(), message.optLong("timestamp"))
                onTarget(Target(message.optString("deviceId"), message.optString("deviceId").take(8), point, message.optString("role"), message.optLong("timestamp")))
            }
        }
    }

    private fun enc(value: String) = URLEncoder.encode(value, "UTF-8")
}
