package uk.co.fullcircle.motiontracker

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.media.AudioAttributes
import android.media.SoundPool
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.google.android.gms.location.*
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.*

private val Green = Color(0xFF00FF66)
private val DeepGreen = Color(0xFF002208)
private val Screen = Color(0xFF010815)
private val HudBlue = Color(0xFF0088FF)

class MainActivity : ComponentActivity(), SensorEventListener {
    private lateinit var fused: FusedLocationProviderClient
    private lateinit var sensors: SensorManager
    private var rotationSensor: Sensor? = null
    private var locationCallback: LocationCallback? = null
    private var soundPool: SoundPool? = null
    private var blipSound = 0
    private var hitSound = 0
    private var lastAlertAt = 0L
    private var lastAlertBand = -1
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val locationPermission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        if (grants[Manifest.permission.ACCESS_FINE_LOCATION] == true || grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true) startLocationUpdates()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        fused = LocationServices.getFusedLocationProviderClient(this)
        sensors = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        rotationSensor = sensors.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
        soundPool = SoundPool.Builder().setMaxStreams(4).setAudioAttributes(attrs).build()
        blipSound = soundPool!!.load(this, R.raw.scan_blip, 1)
        hitSound = soundPool!!.load(this, R.raw.scan_hit, 1)
        setContent { MaterialTheme(colorScheme = darkColorScheme(primary = Green, background = Color.Black, surface = Color(0xFF06110A))) { TrackerApp(this) } }
    }

    override fun onResume() { super.onResume(); rotationSensor?.let { sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) } }
    override fun onPause() { super.onPause(); sensors.unregisterListener(this) }
    override fun onDestroy() { super.onDestroy(); stopLocationUpdates(); scope.cancel(); soundPool?.release() }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type == Sensor.TYPE_ROTATION_VECTOR) {
            val matrix = FloatArray(9); SensorManager.getRotationMatrixFromVector(matrix, event.values)
            val orientation = FloatArray(3); SensorManager.getOrientation(matrix, orientation)
            heading.value = GeoMath.normalize(Math.toDegrees(orientation[0].toDouble()))
        }
    }
    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) { sensorAccuracy.value = accuracy }

    private fun ensureLocationPermission() {
        val fine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (fine || coarse) startLocationUpdates() else locationPermission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
    }

    @Suppress("MissingPermission")
    private fun startLocationUpdates() {
        if (locationCallback != null) return
        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 2000L).setMinUpdateIntervalMillis(1000L).setMinUpdateDistanceMeters(1f).build()
        locationCallback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                val l: Location = result.lastLocation ?: return
                currentPoint.value = GeoPoint(l.latitude, l.longitude, l.accuracy, l.time)
                locationStatus.value = "GPS FIX · ±${l.accuracy.toInt()}m"
            }
        }
        fused.requestLocationUpdates(request, locationCallback!!, Looper.getMainLooper())
    }

    private fun stopLocationUpdates() { locationCallback?.let { fused.removeLocationUpdates(it) }; locationCallback = null }

    private fun playSweepSound(hasInRangeContact: Boolean) {
        val now=System.currentTimeMillis()
        if(now-lastAlertAt<350L)return
        lastAlertAt=now
        soundPool?.play(if(hasInRangeContact)hitSound else blipSound,.85f,.85f,1,0,1f)
    }

    private fun playEngagementBurst() {
        // Temporary placeholder: replace scan_hit.ogg with the supplied pulse-rifle asset later.
        soundPool?.play(hitSound, 1f, 1f, 2, 0, 1f)
    }

    companion object {
        val currentPoint = mutableStateOf<GeoPoint?>(null)
        val heading = mutableDoubleStateOf(0.0)
        val sensorAccuracy = mutableIntStateOf(SensorManager.SENSOR_STATUS_UNRELIABLE)
        val locationStatus = mutableStateOf("GPS WAITING")
    }

    @Composable
    private fun TrackerApp(activity: MainActivity) {
        var mode by rememberSaveable { mutableStateOf("home") }
        var role by rememberSaveable { mutableStateOf("marine") }
        var targetLat by remember { mutableStateOf("") }
        var targetLon by remember { mutableStateOf("") }
        var targetLabel by remember { mutableStateOf("RECOVERY OBJECT") }
        var mapsLink by remember { mutableStateOf("") }
        val missionContext = LocalContext.current
        val missionPrefs = remember { missionContext.getSharedPreferences("uscm_missions", Context.MODE_PRIVATE) }
        val settingsPrefs = remember { missionContext.getSharedPreferences("uscm_system_settings", Context.MODE_PRIVATE) }
        var activeMissions by remember { mutableStateOf(loadMissionTargets(missionPrefs, "active")) }
        var clearedMissions by remember { mutableStateOf(loadMissionTargets(missionPrefs, "cleared")) }
        LaunchedEffect(activeMissions) { saveMissionTargets(missionPrefs, "active", activeMissions) }
        LaunchedEffect(clearedMissions) { saveMissionTargets(missionPrefs, "cleared", clearedMissions) }
        var pendingEngagement by remember { mutableStateOf<Target?>(null) }
        var selectedMissionId by rememberSaveable { mutableStateOf<String?>(null) }
        var pubKey by remember { mutableStateOf("") }
        var subKey by remember { mutableStateOf("") }
        var session by remember { mutableStateOf("") }
        var transport by remember { mutableStateOf<PubNubRestTransport?>(null) }
        var targets by remember { mutableStateOf<List<Target>>(emptyList()) }
        var offset by rememberSaveable { mutableFloatStateOf(0f) }
        var scanlines by remember { mutableStateOf(settingsPrefs.getBoolean("scanlines", true)) }
        var pingBrightness by remember { mutableFloatStateOf(settingsPrefs.getFloat("ping_brightness", 0.85f)) }
        var targetScale by remember { mutableFloatStateOf(settingsPrefs.getFloat("target_scale", 1.0f)) }
        var pingThickness by remember { mutableFloatStateOf(settingsPrefs.getFloat("ping_thickness", 3.6f)) }
        var pingTrail by remember { mutableFloatStateOf(settingsPrefs.getFloat("ping_trail", 0.42f)) }
        LaunchedEffect(scanlines, pingBrightness, targetScale, pingThickness, pingTrail) {
            settingsPrefs.edit().putBoolean("scanlines", scanlines).putFloat("ping_brightness", pingBrightness)
                .putFloat("target_scale", targetScale).putFloat("ping_thickness", pingThickness)
                .putFloat("ping_trail", pingTrail).apply()
        }
        var range by rememberSaveable { mutableFloatStateOf(250f) }
        var status by remember { mutableStateOf("SYSTEM STANDBY") }
        val exportHotspotsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
            if (uri != null) {
                val result = runCatching {
                    missionContext.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use {
                        it.write(encodeHotspots(activeMissions, clearedMissions))
                    } ?: error("Unable to open export destination")
                }
                status = if (result.isSuccess) "HOTSPOTS EXPORTED" else "EXPORT FAILED"
            }
        }
        val importHotspotsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                val imported = runCatching {
                    missionContext.contentResolver.openInputStream(uri)?.bufferedReader()?.use {
                        decodeHotspots(it.readText())
                    } ?: error("Unable to read selected file")
                }.getOrNull()
                if (imported == null) {
                    status = "IMPORT FAILED · INVALID HOTSPOT FILE"
                } else {
                    activeMissions = imported.first
                    clearedMissions = imported.second
                    status = "HOTSPOTS IMPORTED · ${activeMissions.size} ACTIVE"
                }
            }
        }
        val context = LocalContext.current
        val radar = ImageBitmap.imageResource(R.drawable.motion_radar)

        LaunchedEffect(mode) {
            if (mode == "tracker" || mode == "search") activity.ensureLocationPermission()
        }
        LaunchedEffect(mode, role, transport) {
            if (mode == "tracker" && transport != null) {
                val t = transport!!
                coroutineScope {
                    launch {
                        while (isActive) {
                            val p = currentPoint.value
                            if (p != null) runCatching { t.publish(role, p, p.accuracyM) }.onFailure { status = "LINK ERROR · ${it.message}" }
                            delay(2000)
                        }
                    }
                    launch {
                        while (isActive) {
                            runCatching { t.subscribe { incoming -> activity.runOnUiThread { targets = (targets.filterNot { it.id == incoming.id } + incoming).filter { System.currentTimeMillis() - it.lastSeen < 15000 } } } }
                                .onFailure { status = "LINK LISTEN ERROR · ${it.message}" }
                        }
                    }
                }
            }
        }

        fun addMission(lat: Double, lon: Double) {
            if (lat !in -90.0..90.0 || lon !in -180.0..180.0) { status = "INVALID COORDINATES"; return }
            val label = targetLabel.trim().ifBlank { "RECOVERY OBJECT ${activeMissions.size + 1}" }
            val mission = Target("mission-${System.currentTimeMillis()}-${activeMissions.size}", label, GeoPoint(lat, lon), "cache")
            activeMissions = activeMissions + mission
            selectedMissionId = mission.id
            targetLat = ""; targetLon = ""; mapsLink = ""
            status = "TARGET ADDED · ${activeMissions.size} ACTIVE"
        }

        fun extractCoordinates(text: String): Pair<Double, Double>? {
            // Handles common Google Maps forms: /@lat,lon,zoom, ?q=lat,lon, ?ll=lat,lon and !3dlat!4dlon.
            val decoded = runCatching { Uri.decode(text) }.getOrDefault(text)
            val patterns = listOf(
                Regex("@(-?\\d{1,2}\\.\\d+)\\s*,\\s*(-?\\d{1,3}\\.\\d+)"),
                Regex("!3d(-?\\d{1,2}\\.\\d+)!4d(-?\\d{1,3}\\.\\d+)"),
                Regex("(?:[?&](?:q|ll|query)=|/search/)(-?\\d{1,2}\\.\\d+)\\s*,\\s*(-?\\d{1,3}\\.\\d+)"),
                Regex("(-?\\d{1,2}\\.\\d+)\\s*,\\s*(-?\\d{1,3}\\.\\d+)")
            )
            for (pattern in patterns) {
                val match = pattern.find(decoded) ?: continue
                val lat = match.groupValues[1].toDoubleOrNull() ?: continue
                val lon = match.groupValues[2].toDoubleOrNull() ?: continue
                if (lat in -90.0..90.0 && lon in -180.0..180.0) return lat to lon
            }
            return null
        }

        if (pendingEngagement != null) {
            val selected = pendingEngagement!!
            AlertDialog(
                onDismissRequest = { pendingEngagement = null },
                title = { Text("CONFIRM ENGAGEMENT", fontFamily = FontFamily.Monospace, color = Green) },
                text = { Text("Engage and clear '${selected.label}' from the active tracker? It will remain in the cleared list and can be restored.") },
                confirmButton = {
                    TextButton(onClick = {
                        activity.playEngagementBurst()
                        activeMissions = activeMissions.filterNot { it.id == selected.id }
                        if (selectedMissionId == selected.id) selectedMissionId = activeMissions.firstOrNull()?.id
                        clearedMissions = (clearedMissions.filterNot { it.id == selected.id } + selected)
                        pendingEngagement = null
                        status = "TARGET CLEARED · ${activeMissions.size} REMAINING"
                    }) { Text("ENGAGE / CLEAR", color = Green) }
                },
                dismissButton = { TextButton(onClick = { pendingEngagement = null }) { Text("CANCEL") } }
            )
        }

        Surface(Modifier.fillMaxSize(), color = Color.Black) {
            when (mode) {
                "home" -> Column(Modifier.fillMaxSize().background(Color.Black).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Text("USCM", color = Green, fontSize = 38.sp, fontWeight = FontWeight.Black, fontFamily = FontFamily.Monospace)
                    Text("MOTION TRACKER", color = Green, fontSize = 14.sp, fontFamily = FontFamily.Monospace)
                    Spacer(Modifier.height(34.dp))
                    TacticalButton("MOTION TRACKER", Modifier.fillMaxWidth()) { mode = "network" }
                    Spacer(Modifier.height(12.dp))
                    TacticalButton("SEARCH & RECOVERY", Modifier.fillMaxWidth()) { mode = "setup-search" }
                    Spacer(Modifier.height(12.dp))
                    TacticalButton("SYSTEM CONFIGURATION", Modifier.fillMaxWidth(), alt = true) { mode = "settings" }
                    Spacer(Modifier.height(30.dp))
                    Text("MARINE · ALIEN · SEARCH & RECOVERY", color = Green.copy(alpha = .55f), fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                }
                "network" -> Column(Modifier.fillMaxSize().background(Color.Black).verticalScroll(rememberScrollState()).padding(22.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("SENSOR LINKUP", color = Green, fontSize = 24.sp, fontFamily = FontFamily.Monospace)
                    Spacer(Modifier.height(16.dp))
                    Text("SELECT OPERATIVE", color = Color.White, fontSize = 12.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        TacticalButton("MARINE", Modifier.weight(1f), selected = role == "marine") { role = "marine" }
                        TacticalButton("ALIEN", Modifier.weight(1f), selected = role == "alien") { role = "alien" }
                    }
                    Spacer(Modifier.height(18.dp))
                    TacticalField("PUBNUB PUBLISH KEY", pubKey) { pubKey = it }
                    TacticalField("PUBNUB SUBSCRIBE KEY", subKey) { subKey = it }
                    TacticalField("GAME SESSION / CHANNEL", session) { session = it }
                    Text("Use your own PubNub keys. They are stored only on this device; no credentials are embedded in the APK.", color = Color.LightGray, fontSize = 11.sp)
                    Spacer(Modifier.height(20.dp))
                    TacticalButton("INITIALISE TRACKER", Modifier.fillMaxWidth()) {
                        if (pubKey.isBlank() || subKey.isBlank() || session.isBlank()) status = "ENTER PUBNUB KEYS AND SESSION"
                        else { transport = PubNubRestTransport(pubKey.trim(), subKey.trim(), "motion-${session.trim()}"); status = "LINK INITIALISED"; mode = "tracker" }
                    }
                    Text(status, color = Green, fontSize = 11.sp, modifier = Modifier.padding(12.dp))
                    TacticalButton("BACK", Modifier.fillMaxWidth(), alt = true) { mode = "home" }
                }
                "setup-search" -> Column(Modifier.fillMaxSize().background(Color.Black).verticalScroll(rememberScrollState()).padding(22.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("SEARCH & RECOVERY", color = Green, fontSize = 23.sp, fontFamily = FontFamily.Monospace)
                    Text("MISSION TARGET ACQUISITION", color = Color.LightGray, fontSize = 10.sp)
                    Spacer(Modifier.height(14.dp))
                    TacticalField("TARGET DESIGNATION", targetLabel) { targetLabel = it }
                    TacticalField("LATITUDE", targetLat, KeyboardType.Decimal) { targetLat = it }
                    TacticalField("LONGITUDE", targetLon, KeyboardType.Decimal) { targetLon = it }
                    TacticalButton("ADD COORDINATES", Modifier.fillMaxWidth()) {
                        val lat = targetLat.trim().toDoubleOrNull(); val lon = targetLon.trim().toDoubleOrNull()
                        if (lat == null || lon == null) status = "ENTER VALID LATITUDE AND LONGITUDE" else addMission(lat, lon)
                    }
                    Spacer(Modifier.height(10.dp))
                    TacticalField("PASTE GOOGLE MAPS LINK", mapsLink) { mapsLink = it }
                    TacticalButton("EXTRACT MAP COORDINATES", Modifier.fillMaxWidth(), alt = true) {
                        val coords = extractCoordinates(mapsLink)
                        if (coords == null) status = "NO COORDINATES FOUND · SHORT LINKS NEED INTERNET RESOLUTION"
                        else { targetLat = coords.first.toString(); targetLon = coords.second.toString(); status = "COORDINATES EXTRACTED · CHECK THEN ADD" }
                    }
                    Text("Coordinates are extracted locally from standard Maps links. Short maps.app.goo.gl links may not contain coordinates and need resolving online. Confirm the values before adding.", color = Color.LightGray, fontSize = 10.sp)
                    Spacer(Modifier.height(18.dp))
                    Text("ACTIVE TARGETS · ${activeMissions.size}", color = Green, fontFamily = FontFamily.Monospace, fontSize = 13.sp)
                    activeMissions.forEach { target ->
                        Row(
                            Modifier.fillMaxWidth()
                                .background(if (target.id == selectedMissionId) Color(0xFF16351F) else Color.Transparent)
                                .clickable { selectedMissionId = target.id }
                                .padding(horizontal = 6.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(if (target.id == selectedMissionId) "▶ ${target.label}" else target.label,
                                    color = if (target.id == selectedMissionId) Color.White else Green, fontSize = 12.sp)
                                Text("${"%.5f".format(target.point.latitude)}, ${"%.5f".format(target.point.longitude)}",
                                    color = Color.LightGray, fontSize = 10.sp)
                            }
                            TextButton(onClick = { pendingEngagement = target }) { Text("CLEAR", color = Green) }
                        }
                    }
                    if (clearedMissions.isNotEmpty()) {
                        Spacer(Modifier.height(12.dp))
                        Text("CLEARED TARGETS · ${clearedMissions.size}", color = Color.LightGray, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                        clearedMissions.forEach { target ->
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(target.label, color = Color.Gray, fontSize = 11.sp, modifier = Modifier.weight(1f))
                                TextButton(onClick = {
                                    clearedMissions = clearedMissions.filterNot { it.id == target.id }
                                    activeMissions = activeMissions + target
                                    selectedMissionId = target.id
                                    status = "TARGET RESTORED"
                                }) { Text("RESTORE", color = Green) }
                            }
                        }
                    }
                    Text(status, color = Green, fontSize = 11.sp, modifier = Modifier.padding(12.dp))
                    TacticalButton("BACK", Modifier.fillMaxWidth(), alt = true) { mode = "home" }
                }
                "setup-search" -> Column(Modifier.fillMaxSize().background(Color.Black).verticalScroll(rememberScrollState()).padding(22.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("SEARCH & RECOVERY", color = Green, fontSize = 23.sp, fontFamily = FontFamily.Monospace)
                    Text("MISSION TARGET ACQUISITION", color = Color.LightGray, fontSize = 10.sp)
                    Spacer(Modifier.height(14.dp))
                    TacticalField("TARGET DESIGNATION", targetLabel) { targetLabel = it }
                    TacticalField("LATITUDE", targetLat, KeyboardType.Decimal) { targetLat = it }
                    TacticalField("LONGITUDE", targetLon, KeyboardType.Decimal) { targetLon = it }
                    TacticalButton("ADD COORDINATES", Modifier.fillMaxWidth()) {
                        val lat = targetLat.trim().toDoubleOrNull(); val lon = targetLon.trim().toDoubleOrNull()
                        if (lat == null || lon == null) status = "ENTER VALID LATITUDE AND LONGITUDE" else addMission(lat, lon)
                    }
                    Spacer(Modifier.height(10.dp))
                    TacticalField("PASTE GOOGLE MAPS LINK", mapsLink) { mapsLink = it }
                    TacticalButton("EXTRACT MAP COORDINATES", Modifier.fillMaxWidth(), alt = true) {
                        val coords = extractCoordinates(mapsLink)
                        if (coords == null) status = "NO COORDINATES FOUND · SHORT LINKS NEED INTERNET RESOLUTION"
                        else { targetLat = coords.first.toString(); targetLon = coords.second.toString(); status = "COORDINATES EXTRACTED · CHECK THEN ADD" }
                    }
                    Text("Coordinates are extracted locally from standard Maps links. Short maps.app.goo.gl links may not contain coordinates and need resolving online. Confirm the values before adding.", color = Color.LightGray, fontSize = 10.sp)
                    Spacer(Modifier.height(18.dp))
                    Text("ACTIVE TARGETS · ${activeMissions.size}", color = Green, fontFamily = FontFamily.Monospace, fontSize = 13.sp)
                    activeMissions.forEach { target ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                            Column(Modifier.weight(1f)) {
                                Text(target.label, color = Color.White, fontSize = 12.sp)
                                Text("${"%.5f".format(target.point.latitude)}, ${"%.5f".format(target.point.longitude)}", color = Color.LightGray, fontSize = 10.sp)
                            }
                            TextButton(onClick = { pendingEngagement = target }) { Text("CLEAR", color = Green) }
                        }
                    }
                    if (clearedMissions.isNotEmpty()) {
                        Spacer(Modifier.height(12.dp))
                        Text("CLEARED TARGETS · ${clearedMissions.size}", color = Color.LightGray, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                        clearedMissions.forEach { target ->
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(target.label, color = Color.Gray, fontSize = 11.sp, modifier = Modifier.weight(1f))
                                TextButton(onClick = {
                                    clearedMissions = clearedMissions.filterNot { it.id == target.id }
                                    activeMissions = activeMissions + target
                                    status = "TARGET RESTORED"
                                }) { Text("RESTORE", color = Green) }
                            }
                        }
                    }
                    Text(status, color = Green, fontSize = 11.sp, modifier = Modifier.padding(12.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TacticalButton("IMPORT HOTSPOTS", Modifier.weight(1f), alt = true) {
                            importHotspotsLauncher.launch(arrayOf("application/json"))
                        }
                        TacticalButton("EXPORT HOTSPOTS", Modifier.weight(1f), alt = true) {
                            exportHotspotsLauncher.launch("USCM-Hotspots.json")
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    TacticalButton("START SEARCH · ${activeMissions.size} TARGET(S)", Modifier.fillMaxWidth()) {
                        if (activeMissions.isEmpty()) status = "ADD AT LEAST ONE TARGET"
                        else { mode = "search"; status = "SEARCH ACTIVE · ${activeMissions.size} TARGET(S)" }
                    }
                    TacticalButton("BACK", Modifier.fillMaxWidth(), alt = true) { mode = "home" }
                }
                "settings" -> Column(Modifier.fillMaxSize().background(Color.Black).verticalScroll(rememberScrollState()).padding(22.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("SYSTEM CALIBRATION", color = Green, fontSize = 22.sp, fontFamily = FontFamily.Monospace)
                    Spacer(Modifier.height(14.dp))
                    Text("COMPASS CORRECTION · ${offset.toInt()}°", color = Color.White)
                    Slider(value = offset, onValueChange = { offset = it }, valueRange = -180f..180f)
                    Text("RADAR RANGE · ${range.toInt()}m", color = Color.White)
                    Slider(value = range, onValueChange = { range = it.coerceIn(20f, 1000f) }, valueRange = 20f..1000f)
                    Text("PING BRIGHTNESS · ${(pingBrightness * 100).toInt()}%", color = Color.White)
                    Slider(value = pingBrightness, onValueChange = { pingBrightness = it }, valueRange = 0.2f..1f)
                    Divider(color = Green.copy(alpha = 0.45f), modifier = Modifier.padding(vertical = 10.dp))
                    Text("SCANNER DISPLAY", color = Green, fontSize = 16.sp, fontFamily = FontFamily.Monospace)
                    Text("TARGET SIZE · ${(targetScale * 100).toInt()}%", color = Color.White)
                    Slider(value = targetScale, onValueChange = { targetScale = it }, valueRange = 0.75f..2.25f)
                    Text("PING RING THICKNESS · ${pingThickness.toInt()} px", color = Color.White)
                    Slider(value = pingThickness, onValueChange = { pingThickness = it }, valueRange = 2f..8f)
                    Text("PING GLOW TRAIL · ${(pingTrail * 100).toInt()}% OF RADAR", color = Color.White)
                    Slider(value = pingTrail, onValueChange = { pingTrail = it }, valueRange = 0.02f..0.20f)
                    Text("LIVE OSCILLOSCOPE PREVIEW", color = Green, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                    PingPreview(targetScale, pingThickness, pingTrail, pingBrightness, Modifier.fillMaxWidth().height(112.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(scanlines, { scanlines = it }, colors = CheckboxDefaults.colors(checkedColor = Green)); Text("SCANLINE OVERLAY", color = Green) }
                    TacticalButton("RESET DISPLAY", Modifier.fillMaxWidth(), alt = true) { targetScale = 1f; pingThickness = 3.6f; pingTrail = 0.10f; pingBrightness = 0.85f }
                    TacticalButton("BACK", Modifier.fillMaxWidth()) { mode = "home" }
                }
                else -> {
                    val activeTargets = if (mode == "search") activeMissions else targets.filter { it.role == "alien" }
                    val myPoint = currentPoint.value
                    val readings = if (myPoint != null) activeTargets.map { t ->
                        val bearing = GeoMath.bearingDegrees(myPoint, t.point)
                        TargetReading(t, GeoMath.distanceMeters(myPoint, t.point), bearing, GeoMath.signedAngle(bearing - heading.doubleValue - offset))
                    }.sortedBy { it.distanceM } else emptyList()
                    val nearest = if (mode == "search") readings.firstOrNull { it.target.id == selectedMissionId } ?: readings.firstOrNull() else readings.firstOrNull()
                    if (mode == "tracker" && role == "alien") {
                        Column(Modifier.fillMaxSize().background(Color.Black).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                            Text("XENOMORPH", color = Green, fontSize = 22.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(18.dp))
                            Text("NODE ACTIVE", color = Green, fontSize = 34.sp, fontFamily = FontFamily.Monospace)
                            Spacer(Modifier.height(10.dp))
                            Text(locationStatus.value, color = if (myPoint != null) Green else Color.Yellow, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                            Text("POSITION BEACON TRANSMITTING", color = Color.LightGray, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                            Spacer(Modifier.height(28.dp))
                            TacticalButton("END OPERATION", Modifier.fillMaxWidth(), alt = true) { mode = "home"; targets = emptyList(); transport = null }
                        }
                    } else Column(Modifier.fillMaxSize().background(Screen)) {
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                            RadarDisplay(radar, heading.doubleValue + offset, readings, range, scanlines, pingBrightness, targetScale, pingThickness, pingTrail, { hasContact -> activity.playSweepSound(hasContact) }, Modifier.fillMaxSize())
                            Column(Modifier.align(Alignment.TopStart).padding(10.dp)) {
                                Text(if (mode == "search") "SEARCH & RECOVERY" else "COLONIAL MARINES", color = Green, fontSize = 12.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
                                Text(locationStatus.value, color = if (myPoint != null) Green else Color.Yellow, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                                Text("COMPASS ${if (sensorAccuracy.intValue >= SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM) "NOMINAL" else "CHECK SENSOR"}", color = Color.LightGray, fontSize = 9.sp, fontFamily = FontFamily.Monospace)
                                if (mode == "search") Text("ACTIVE TARGETS · ${activeMissions.size}", color = Green, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                            }
                        }
                        HudPanel(nearest, heading.doubleValue + offset, if (mode == "search") nearest?.target?.label ?: "NO ACTIVE TARGET" else "CONTACT RANGE")
                        ScannerControlDeck(
                            range = range,
                            brightness = pingBrightness,
                            onRangeStep = { direction -> range = adjustRangeValue(range, direction) },
                            onBrightnessStep = { direction -> pingBrightness = (pingBrightness + direction * 0.05f).coerceIn(0.2f, 1f) }
                        )
                        if (mode == "search") {
                            Column(Modifier.fillMaxWidth().background(Color(0xFF031008)).padding(horizontal = 10.dp, vertical = 5.dp).heightIn(max = 130.dp).verticalScroll(rememberScrollState())) {
                                readings.forEach { reading ->
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                        Column(Modifier.weight(1f)) {
                                            Text(reading.target.label, color = Green, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                                            Text("${reading.distanceM.roundToInt()}m · ${GeoMath.cardinal(reading.bearingDeg)}", color = Color.White, fontSize = 10.sp)
                                        }
                                        TextButton(onClick = { pendingEngagement = reading.target }) { Text("ENGAGE", color = Green, fontSize = 10.sp) }
                                    }
                                }
                            }
                        }
                        Row(Modifier.fillMaxWidth().background(Color.Black).padding(8.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(if (mode == "search") "${activeMissions.size} TARGET(S) REMAINING" else "${activeTargets.size} CONTACT(S)", color = Green, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                            TextButton(onClick = { mode = "home"; targets = emptyList(); transport = null }) { Text("END OPERATION", color = Green, fontSize = 10.sp) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TacticalButton(text: String, modifier: Modifier = Modifier, alt: Boolean = false, selected: Boolean = true, onClick: () -> Unit) {
    Button(onClick = onClick, modifier = modifier.heightIn(min = 48.dp), colors = ButtonDefaults.buttonColors(containerColor = if (alt || !selected) DeepGreen else Green, contentColor = if (alt || !selected) Green else Color.Black), shape = MaterialTheme.shapes.small) {
        Text(text, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 13.sp)
    }
}

@Composable
private fun TacticalField(label: String, value: String, keyboard: KeyboardType = KeyboardType.Text, onValue: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Text(label, color = Green, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
        OutlinedTextField(value, onValue, modifier = Modifier.fillMaxWidth(), singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = keyboard), colors = OutlinedTextFieldDefaults.colors(focusedTextColor = Green, unfocusedTextColor = Green, focusedBorderColor = Green, unfocusedBorderColor = Green.copy(alpha = .5f), cursorColor = Green))
    }
}

@Composable
private fun RadarDisplay(
    image: ImageBitmap,
    heading: Double,
    readings: List<TargetReading>,
    rangeM: Float,
    scanlines: Boolean,
    pingBrightness: Float,
    targetScale: Float,
    pingThickness: Float,
    pingTrail: Float,
    onSweep: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    var sweepPhase by remember { mutableFloatStateOf(0f) }
    var detectedAt by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }
    val liveReadings by rememberUpdatedState(readings)
    val liveRange by rememberUpdatedState(rangeM)
    val liveOnSweep by rememberUpdatedState(onSweep)

    LaunchedEffect(Unit) {
        while (true) {
            withFrameNanos {
                val previous = sweepPhase
                val next = (previous + 0.0056f) % 1f
                if (next < previous) liveOnSweep(liveReadings.any { it.distanceM <= liveRange })
                sweepPhase = next
                val now = System.currentTimeMillis()
                liveReadings.filter { it.distanceM <= liveRange }.forEach { item ->
                    val ratio = (item.distanceM / liveRange).coerceIn(0.02, 1.0).toFloat()
                    if (abs(next - ratio) < 0.009f) detectedAt = detectedAt + (item.target.id to now)
                }
                detectedAt = detectedAt.filterValues { now - it < 3200L }
            }
        }
    }

    Canvas(modifier.background(Screen)) {
        val w = size.width
        val h = size.height
        val pivot = Offset(w / 2f, h * 0.97f)
        val radius = min(w * 0.47f, h * 0.94f).coerceAtLeast(50f)
        val ringColor = Color(0xFF82DDF4)
        val labelPaint = android.graphics.Paint().apply {
            color = android.graphics.Color.rgb(164, 230, 248)
            textSize = (radius * 0.085f).coerceIn(12f, 22f)
            textAlign = android.graphics.Paint.Align.CENTER
            isFakeBoldText = true
            typeface = android.graphics.Typeface.MONOSPACE
        }

        // The scanner face, graduations and compass markings rotate together.
        withTransform({ rotate(-heading.toFloat(), pivot) }) {
            // Full circular range grid, restoring the original multi-ring scanner face.
            drawCircle(ringColor.copy(alpha = 0.82f), radius, pivot, style = Stroke(3.2f))
            listOf(0.80f, 0.60f, 0.40f, 0.20f).forEachIndexed { index, scale ->
                drawCircle(ringColor.copy(alpha = if (index == 0) 0.52f else 0.38f), radius * scale, pivot, style = Stroke(if (index == 0) 2f else 1.5f))
            }
            drawLine(ringColor.copy(alpha = 0.18f), Offset(pivot.x - radius, pivot.y), Offset(pivot.x + radius, pivot.y), 1f)
            drawLine(ringColor.copy(alpha = 0.18f), Offset(pivot.x, pivot.y - radius), Offset(pivot.x, pivot.y + radius), 1f)

            for (i in 0 until 72) {
                val a = Math.toRadians(i * 5.0)
                val outer = radius
                val inner = radius * if (i % 6 == 0) 0.88f else if (i % 3 == 0) 0.93f else 0.965f
                drawLine(
                    ringColor.copy(alpha = if (i % 6 == 0) 0.9f else 0.38f),
                    Offset(pivot.x + sin(a).toFloat() * inner, pivot.y - cos(a).toFloat() * inner),
                    Offset(pivot.x + sin(a).toFloat() * outer, pivot.y - cos(a).toFloat() * outer),
                    if (i % 6 == 0) 2.8f else 1.1f
                )
            }

            // Chunky instrument bezel marks give the face a physical scanner character.
            for (i in 0 until 8) {
                val a = Math.toRadians(i * 45.0)
                val inner = radius * 0.72f
                val outer = radius * 0.81f
                drawLine(
                    Color(0xFFB3EDFF).copy(alpha = 0.68f),
                    Offset(pivot.x + sin(a).toFloat() * inner, pivot.y - cos(a).toFloat() * inner),
                    Offset(pivot.x + sin(a).toFloat() * outer, pivot.y - cos(a).toFloat() * outer),
                    5.5f
                )
            }

            // Cardinal letters removed; circular graduations and original scanner rings remain.

        }

        // Sonar is a circular wave expanding outwards from the scanner pivot.
        val pulseRadius = (sweepPhase * radius).coerceAtLeast(2f)
        val trailLength = radius * pingTrail
        // Broad, bright phosphor afterglow behind the expanding sonar wave.
        for (i in 18 downTo 1) {
            val behind = trailLength * i / 18f
            val trailRadius = (pulseRadius - behind).coerceAtLeast(1f)
            val strength = (1f - i / 20f).coerceIn(0f, 1f)
            val alpha = (0.035f + 0.19f * strength * strength) * pingBrightness
            drawCircle(Color(0xFF8CEAFF).copy(alpha = alpha), trailRadius, pivot, style = Stroke(pingThickness * (1.2f + strength * 1.8f)))
        }
        drawCircle(Color(0xFF8CEAFF).copy(alpha = 0.32f * pingBrightness), pulseRadius, pivot, style = Stroke(pingThickness * 3.2f))
        drawCircle(Color(0xFFB9F2FF).copy(alpha = 0.94f * pingBrightness), pulseRadius, pivot, style = Stroke(pingThickness))

        val blipRadius = (w * 0.022f).coerceIn(9f, 15f) * targetScale
        readings.filter { it.distanceM <= rangeM }.forEach { item ->
            val ratio = (item.distanceM / rangeM).coerceIn(0.025, 1.0).toFloat()
            val a = Math.toRadians(item.relativeBearingDeg).toFloat()
            val point = Offset(pivot.x + sin(a) * ratio * radius, pivot.y - cos(a) * ratio * radius)
            val age = detectedAt[item.target.id]?.let { System.currentTimeMillis() - it } ?: Long.MAX_VALUE
            if (age < 3200L) {
                val fade = (1f - age / 3200f).coerceIn(0f, 1f) * pingBrightness
                drawCircle(
                    brush = Brush.radialGradient(
                        0f to Color.White.copy(alpha = 0.98f * fade),
                        0.18f to Color(0xFFDFFFF0).copy(alpha = 0.95f * fade),
                        0.42f to Color(0xFF8DFFB0).copy(alpha = 0.72f * fade),
                        0.72f to Color(0xFF39FF78).copy(alpha = 0.30f * fade),
                        1f to Color(0xFF39FF78).copy(alpha = 0f),
                        center = point, radius = blipRadius * 2.9f
                    ), radius = blipRadius * 2.9f, center = point
                )
            }
        }

        // Out-of-range contacts sit on the visible edge at their actual relative bearing.
        // They never participate in the sweep-hit sound decision above.
        readings.filter { it.distanceM > rangeM }.forEach { item ->
            val a = Math.toRadians(item.relativeBearingDeg).toFloat()
            val dx = sin(a)
            val dy = -cos(a)
            val tx = when {
                dx > 0.0001f -> (w - 8f - pivot.x) / dx
                dx < -0.0001f -> (8f - pivot.x) / dx
                else -> Float.POSITIVE_INFINITY
            }
            val ty = when {
                dy > 0.0001f -> (h - 8f - pivot.y) / dy
                dy < -0.0001f -> (8f - pivot.y) / dy
                else -> Float.POSITIVE_INFINITY
            }
            val t = listOf(tx, ty).filter { it > 0f && it.isFinite() }.minOrNull() ?: radius
            val point = Offset(
                (pivot.x + dx * t).coerceIn(8f, w - 8f),
                (pivot.y + dy * t).coerceIn(8f, h - 8f)
            )
            drawCircle(Color(0xFF66FF86).copy(alpha = 0.18f), 9f * targetScale, point)
            drawCircle(Color(0xFF73FF8B), 4.5f * targetScale, point)
        }

        if (scanlines) {
            for (y in 0 until h.toInt() step 5) {
                drawLine(Color.Black.copy(alpha = 0.12f), Offset(0f, y.toFloat()), Offset(w, y.toFloat()), 1f)
            }
        }
    }
}

@Composable
private fun PingPreview(targetScale: Float, thickness: Float, trail: Float, brightness: Float, modifier: Modifier = Modifier) {
    Canvas(modifier.background(Color(0xFF010B12))) {
        val pivot = Offset(size.width * 0.5f, size.height * 0.88f)
        val radius = size.width * 0.43f
        val pulse = radius * 0.72f
        drawCircle(Color(0xFF82DDF4).copy(alpha = 0.35f), radius, pivot, style = Stroke(1.5f))
        listOf(0.75f, 0.50f, 0.25f).forEach { drawCircle(Color(0xFF82DDF4).copy(alpha = 0.20f), radius * it, pivot, style = Stroke(1f)) }
        for (i in 5 downTo 1) {
            val behind = radius * trail * i / 5f
            drawCircle(Color(0xFF8CEAFF).copy(alpha = 0.035f * (6 - i) / 5f * brightness), (pulse - behind).coerceAtLeast(1f), pivot, style = Stroke(thickness * (1.5f + i * 0.45f)))
        }
        drawCircle(Color(0xFF8CEAFF).copy(alpha = 0.20f * brightness), pulse, pivot, style = Stroke(thickness * 2.5f))
        drawCircle(Color(0xFFB9F2FF).copy(alpha = 0.82f * brightness), pulse, pivot, style = Stroke(thickness))
        val dot = Offset(size.width * 0.69f, size.height * 0.43f)
        drawCircle(Color(0xFF74FF9A).copy(alpha = 0.20f), 13f * targetScale, dot)
        drawCircle(Color(0xFFD0FFE0), 5f * targetScale, dot)
        drawCircle(Color.White, 2f * targetScale, dot)
    }
}

@Composable
private fun HudPanel(reading: TargetReading?, heading: Double, label: String) {
    Box(Modifier.fillMaxWidth().height(86.dp)) {
        Canvas(Modifier.fillMaxSize()) {
            val cx = size.width / 2f
            val bodyTop = size.height * 0.28f
            val notchHalf = size.width * 0.16f
            val notchDepth = size.height * 0.72f
            val panel = androidx.compose.ui.graphics.Path().apply {
                moveTo(0f, bodyTop)
                lineTo(cx - notchHalf - 12f, bodyTop)
                lineTo(cx - notchHalf, 0f)
                lineTo(cx + notchHalf, 0f)
                lineTo(cx + notchHalf + 12f, bodyTop)
                lineTo(size.width, bodyTop)
                lineTo(size.width, size.height)
                lineTo(0f, size.height)
                close()
            }
            drawPath(panel, HudBlue)
            val display = androidx.compose.ui.graphics.Path().apply {
                moveTo(cx - notchHalf, 0f)
                lineTo(cx + notchHalf, 0f)
                lineTo(cx + notchHalf + 10f, notchDepth)
                lineTo(cx - notchHalf - 10f, notchDepth)
                close()
            }
            drawPath(display, Color(0xFF02050A))
        }
        Row(
            Modifier.fillMaxSize().padding(start = 14.dp, end = 14.dp, top = 24.dp, bottom = 5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text("F.E.M.S. 5.547.60", color = Color.White, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                Text(label.uppercase(), color = Color.White, fontSize = 10.sp, fontFamily = FontFamily.Monospace, maxLines = 1)
            }
            Spacer(Modifier.weight(1f))
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                Text("BEARING", color = Color.White.copy(alpha = 0.72f), fontSize = 8.sp, fontFamily = FontFamily.Monospace)
                Text(reading?.let { "${it.relativeBearingDeg.roundToInt()}° REL" } ?: "SEARCHING", color = Color.White, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
            }
        }
        Column(Modifier.align(Alignment.TopCenter), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(reading?.let { "%.0f".format(it.distanceM) } ?: "--", color = Color.Red, fontSize = 31.sp, fontWeight = FontWeight.Black, fontFamily = FontFamily.Monospace)
            Text(if (reading != null) "METRES" else "NO CONTACT", color = Color.White, fontSize = 8.sp, fontFamily = FontFamily.Monospace)
            Text(reading?.let { "BEARING ${it.bearingDeg.roundToInt()}°" } ?: "BEARING --", color = Green, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
        }
    }
}

@Composable
private fun ScannerControlDeck(
    range: Float,
    brightness: Float,
    onRangeStep: (Int) -> Unit,
    onBrightnessStep: (Int) -> Unit
) {
    Box(Modifier.fillMaxWidth().height(184.dp)) {
        Canvas(Modifier.fillMaxSize()) {
            drawRoundRect(
                brush = Brush.verticalGradient(listOf(Color(0xFF737966), Color(0xFF444A3C), Color(0xFF252B23))),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(12f)
            )
            drawRoundRect(
                color = Color(0xFF9AA08B).copy(alpha = 0.55f),
                topLeft = Offset(5f, 5f),
                size = androidx.compose.ui.geometry.Size(size.width - 10f, size.height - 10f),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(10f),
                style = Stroke(2f)
            )
            val screwPoints = listOf(
                Offset(17f, 17f), Offset(size.width - 17f, 17f),
                Offset(17f, size.height - 17f), Offset(size.width - 17f, size.height - 17f)
            )
            screwPoints.forEach {
                drawCircle(Color(0xFF171A16), 6f, it)
                drawLine(Color(0xFF9A9D8B), Offset(it.x - 3f, it.y), Offset(it.x + 3f, it.y), 1.2f)
            }
        }
        Row(
            Modifier.fillMaxSize().padding(horizontal = 26.dp, vertical = 13.dp),
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            Thumbwheel("RANGE", "${range.toInt()} m", onRangeStep, Modifier.width(80.dp))
            Thumbwheel("BRIGHTNESS", "${(brightness * 100).roundToInt()}%", onBrightnessStep, Modifier.width(80.dp))
        }
    }
}

@Composable
private fun Thumbwheel(
    title: String,
    value: String,
    onStep: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier.fillMaxHeight().background(Color(0xFF555B49)).padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(title, color = Color(0xFFE0E2D6), fontSize = 12.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
        Text("▲ INC", color = Color(0xFFD2D5C6), fontSize = 8.sp, fontFamily = FontFamily.Monospace)
        Canvas(
            Modifier.weight(1f).fillMaxWidth().pointerInput(Unit) {
                var accumulated = 0f
                val threshold = with(density) { 24.dp.toPx() }
                detectVerticalDragGestures { change, dragAmount ->
                    change.consume()
                    accumulated += -dragAmount
                    while (accumulated >= threshold) {
                        onStep(1)
                        accumulated -= threshold
                    }
                    while (accumulated <= -threshold) {
                        onStep(-1)
                        accumulated += threshold
                    }
                }
            }
        ) {
            drawRoundRect(Color(0xFF161A15), cornerRadius = androidx.compose.ui.geometry.CornerRadius(12f))
            drawRoundRect(
                brush = Brush.verticalGradient(
                    listOf(Color(0xFF242821), Color(0xFF89907C), Color(0xFFB2B6A2), Color(0xFF555C4D), Color(0xFF20251E))
                ),
                topLeft = Offset(size.width * 0.13f, size.height * 0.025f),
                size = androidx.compose.ui.geometry.Size(size.width * 0.74f, size.height * 0.95f),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(9f)
            )
            // Horizontal knurling across the wheel face for thumb grip.
            for (y in 0 until 17) {
                val gy = size.height * (0.08f + y * 0.052f)
                drawLine(Color(0xFF171B15).copy(alpha = 0.78f), Offset(size.width * 0.18f, gy), Offset(size.width * 0.82f, gy), 2.2f)
                drawLine(Color(0xFFD1D4C4).copy(alpha = 0.42f), Offset(size.width * 0.18f, gy + 2f), Offset(size.width * 0.82f, gy + 2f), 1f)
            }
        }
        Text("▼ DEC", color = Color(0xFFD2D5C6), fontSize = 8.sp, fontFamily = FontFamily.Monospace)
        Text(value, color = Color.White, fontSize = 10.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
    }
}

private fun adjustRangeValue(current: Float, direction: Int): Float {
    return if (direction > 0) {
        if (current < 50f) (current + 10f).coerceAtMost(50f) else (current + 50f).coerceAtMost(1000f)
    } else {
        if (current <= 50f) (current - 10f).coerceAtLeast(20f) else (current - 50f).coerceAtLeast(50f)
    }
}

private fun IntOffsetCompat(x: Float, y: Float) = androidx.compose.ui.unit.IntOffset(x.roundToInt(), y.roundToInt())
private fun IntSizeCompat(w: Int, h: Int) = androidx.compose.ui.unit.IntSize(w, h)

private fun loadMissionTargets(prefs: android.content.SharedPreferences, key: String): List<Target> {
    val raw = prefs.getString(key, null) ?: return emptyList()
    return runCatching {
        val array = JSONArray(raw)
        buildList {
            for (i in 0 until array.length()) {
                val item = array.getJSONObject(i)
                val lat = item.getDouble("lat")
                val lon = item.getDouble("lon")
                add(Target(item.getString("id"), item.getString("label"), GeoPoint(lat, lon), "cache"))
            }
        }
    }.getOrDefault(emptyList())
}

private fun saveMissionTargets(prefs: android.content.SharedPreferences, key: String, targets: List<Target>) {
    val array = JSONArray()
    targets.forEach { target ->
        array.put(JSONObject().put("id", target.id).put("label", target.label)
            .put("lat", target.point.latitude).put("lon", target.point.longitude))
    }
    prefs.edit().putString(key, array.toString()).apply()
}

private fun encodeHotspots(active: List<Target>, cleared: List<Target>): String {
    fun encode(items: List<Target>): JSONArray {
        val array = JSONArray()
        items.forEach { target ->
            array.put(JSONObject()
                .put("id", target.id)
                .put("label", target.label)
                .put("latitude", target.point.latitude)
                .put("longitude", target.point.longitude))
        }
        return array
    }
    return JSONObject()
        .put("format", "uscm-hotspots")
        .put("version", 1)
        .put("active", encode(active))
        .put("cleared", encode(cleared))
        .toString(2)
}

private fun decodeHotspots(raw: String): Pair<List<Target>, List<Target>>? {
    return runCatching {
        val root = JSONObject(raw)
        require(root.optString("format") == "uscm-hotspots")
        require(root.optInt("version") == 1)
        fun decode(key: String): List<Target> {
            val array = root.optJSONArray(key) ?: JSONArray()
            return buildList {
                for (i in 0 until array.length()) {
                    val item = array.getJSONObject(i)
                    val lat = item.getDouble("latitude")
                    val lon = item.getDouble("longitude")
                    require(lat in -90.0..90.0 && lon in -180.0..180.0)
                    val id = item.optString("id").ifBlank { "imported-${key}-${i}-${System.currentTimeMillis()}" }
                    val label = item.optString("label").ifBlank { "RECOVERY OBJECT ${i + 1}" }
                    add(Target(id, label, GeoPoint(lat, lon), "cache"))
                }
            }
        }
        decode("active") to decode("cleared")
    }.getOrNull()
}

