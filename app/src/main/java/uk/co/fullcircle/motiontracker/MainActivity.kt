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
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalContext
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
        var activeMissions by remember { mutableStateOf(loadMissionTargets(missionPrefs, "active")) }
        var clearedMissions by remember { mutableStateOf(loadMissionTargets(missionPrefs, "cleared")) }
        LaunchedEffect(activeMissions) { saveMissionTargets(missionPrefs, "active", activeMissions) }
        LaunchedEffect(clearedMissions) { saveMissionTargets(missionPrefs, "cleared", clearedMissions) }
        var pendingEngagement by remember { mutableStateOf<Target?>(null) }
        var pubKey by remember { mutableStateOf("") }
        var subKey by remember { mutableStateOf("") }
        var session by remember { mutableStateOf("") }
        var transport by remember { mutableStateOf<PubNubRestTransport?>(null) }
        var targets by remember { mutableStateOf<List<Target>>(emptyList()) }
        var offset by rememberSaveable { mutableFloatStateOf(0f) }
        var scanlines by rememberSaveable { mutableStateOf(true) }
        var pingBrightness by rememberSaveable { mutableFloatStateOf(0.85f) }
        var range by rememberSaveable { mutableFloatStateOf(250f) }
        var status by remember { mutableStateOf("SYSTEM STANDBY") }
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
                    TacticalButton("START SEARCH · ${activeMissions.size} TARGET(S)", Modifier.fillMaxWidth()) {
                        if (activeMissions.isEmpty()) status = "ADD AT LEAST ONE TARGET"
                        else { mode = "search"; status = "SEARCH ACTIVE · ${activeMissions.size} TARGET(S)" }
                    }
                    TacticalButton("BACK", Modifier.fillMaxWidth(), alt = true) { mode = "home" }
                }
                "settings" -> Column(Modifier.fillMaxSize().background(Color.Black).padding(22.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Text("SYSTEM CALIBRATION", color = Green, fontSize = 22.sp, fontFamily = FontFamily.Monospace)
                    Spacer(Modifier.height(18.dp))
                    Text("COMPASS CORRECTION · ${offset.toInt()}°", color = Color.White)
                    Slider(value = offset, onValueChange = { offset = it }, valueRange = -180f..180f)
                    Text("RADAR RANGE · ${range.toInt()}m", color = Color.White)
                    Slider(value = range, onValueChange = { range = it.coerceIn(20f, 1000f) }, valueRange = 20f..1000f)
                    Text("PING BRIGHTNESS · ${(pingBrightness * 100).toInt()}%", color = Color.White)
                    Slider(value = pingBrightness, onValueChange = { pingBrightness = it }, valueRange = 0.2f..1f)
                    Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(scanlines, { scanlines = it }, colors = CheckboxDefaults.colors(checkedColor = Green)); Text("SCANLINE OVERLAY", color = Green) }
                    TacticalButton("BACK", Modifier.fillMaxWidth()) { mode = "home" }
                }
                else -> {
                    val activeTargets = if (mode == "search") activeMissions else targets.filter { it.role == "alien" }
                    val myPoint = currentPoint.value
                    val readings = if (myPoint != null) activeTargets.map { t ->
                        val bearing = GeoMath.bearingDegrees(myPoint, t.point)
                        TargetReading(t, GeoMath.distanceMeters(myPoint, t.point), bearing, GeoMath.signedAngle(bearing - heading.doubleValue - offset))
                    }.sortedBy { it.distanceM } else emptyList()
                    val nearest = readings.firstOrNull()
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
                            RadarDisplay(radar, heading.doubleValue + offset, readings, range, scanlines, pingBrightness, { hasContact -> activity.playSweepSound(hasContact) }, Modifier.fillMaxSize())
                            Column(Modifier.align(Alignment.TopStart).padding(10.dp)) {
                                Text(if (mode == "search") "SEARCH & RECOVERY" else "COLONIAL MARINES", color = Green, fontSize = 12.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
                                Text(locationStatus.value, color = if (myPoint != null) Green else Color.Yellow, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                                Text("COMPASS ${if (sensorAccuracy.intValue >= SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM) "NOMINAL" else "CHECK SENSOR"}", color = Color.LightGray, fontSize = 9.sp, fontFamily = FontFamily.Monospace)
                                if (mode == "search") Text("ACTIVE TARGETS · ${activeMissions.size}", color = Green, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                            }
                        }
                        HudPanel(nearest, heading.doubleValue + offset, if (mode == "search") nearest?.target?.label ?: "NO ACTIVE TARGET" else "CONTACT RANGE")
                        Row(Modifier.fillMaxWidth().background(HudBlue).padding(horizontal = 14.dp, vertical = 3.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { range = if (range <= 50f) (range - 10f).coerceAtLeast(20f) else (range - 50f).coerceAtLeast(50f) }, enabled = range > 20f) { Text("− RANGE", color = Color.White) }
                            Text("RANGE · ${range.toInt()} m", color = Color.White, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                            TextButton(onClick = { range = if (range < 50f) (range + 10f).coerceAtMost(50f) else (range + 50f).coerceAtMost(1000f) }, enabled = range < 1000f) { Text("+ RANGE", color = Color.White) }
                        }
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
private fun RadarDisplay(image: ImageBitmap, heading: Double, readings: List<TargetReading>, rangeM: Float, scanlines: Boolean, pingBrightness: Float, onSweep: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    var sweep by remember { mutableFloatStateOf(0f) }
    var detectedAt by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }
    val liveReadings by rememberUpdatedState(readings)
    val liveRange by rememberUpdatedState(rangeM)
    val liveOnSweep by rememberUpdatedState(onSweep)
    LaunchedEffect(Unit) {
        while (true) withFrameNanos {
            val next = (sweep + .035f) % (Math.PI * 2).toFloat()
            if (next < sweep) liveOnSweep(liveReadings.any { it.distanceM <= liveRange })
            sweep = next
            val now = System.currentTimeMillis()
            liveReadings.filter { it.distanceM <= liveRange }.forEach { item ->
                val a = Math.toRadians(item.relativeBearingDeg).toFloat()
                if (abs(atan2(sin(sweep-a), cos(sweep-a))) < .045f) detectedAt = detectedAt + (item.target.id to now)
            }
            detectedAt = detectedAt.filterValues { now-it < 3200L }
        }
    }
    Canvas(modifier.background(Screen)) {
        val w=size.width; val h=size.height; val top=h*.78f; val cx=w/2f; val cy=top
        val radius=min(w*.46f,top*.92f).coerceAtLeast(40f)
        val dst=min(radius*2,min(w,top)*1.9f)
        withTransform({ rotate(-heading.toFloat(),Offset(cx,cy)) }) {
            drawImage(image,dstOffset=IntOffsetCompat(cx-dst/2,cy-dst/2),dstSize=IntSizeCompat(dst.toInt(),dst.toInt()))
        }
        drawCircle(Color(0xFF77C9E8).copy(alpha=.62f),radius,Offset(cx,cy),style=Stroke(2.2f))
        drawCircle(Color(0xFF77C9E8).copy(alpha=.32f),radius*.91f,Offset(cx,cy),style=Stroke(1.2f))
        for(i in 0 until 60) {
            val a=Math.toRadians(i*6.0); val inner=radius*if(i%5==0).91f else .95f
            drawLine(Color(0xFF9BDDF3).copy(alpha=if(i%5==0).8f else .38f),Offset(cx+sin(a).toFloat()*inner,cy-cos(a).toFloat()*inner),Offset(cx+sin(a).toFloat()*radius,cy-cos(a).toFloat()*radius),if(i%5==0)2f else 1f)
        }
        val labels=listOf("N","NE","E","SE","S","SW","W","NW")
        val paint=android.graphics.Paint().apply { color=android.graphics.Color.rgb(160,232,255); textSize=(radius*.085f).coerceIn(11f,22f); textAlign=android.graphics.Paint.Align.CENTER; isFakeBoldText=true }
        labels.forEachIndexed { i,label ->
            val a=Math.toRadians(i*45.0)
            drawContext.canvas.nativeCanvas.drawText(label,cx+sin(a).toFloat()*radius*.82f,cy-cos(a).toFloat()*radius*.82f+paint.textSize*.35f,paint)
        }
        drawLine(Color(0xFF75E8FF).copy(alpha=.65f),Offset(cx,cy),Offset(cx+sin(sweep)*radius,cy-cos(sweep)*radius),2.5f)
        readings.filter { it.distanceM<=rangeM }.forEach { item ->
            val ratio=(item.distanceM/rangeM).coerceIn(.04,1.0).toFloat(); val a=Math.toRadians(item.relativeBearingDeg)
            val p=Offset(cx+sin(a).toFloat()*ratio*radius,cy-cos(a).toFloat()*ratio*radius)
            val age=detectedAt[item.target.id]?.let { System.currentTimeMillis()-it } ?: Long.MAX_VALUE
            if(age<3200L) { val fade=(1f-age/3200f).coerceIn(0f,1f)*pingBrightness
                drawCircle(Color(0xFF8DFFB8).copy(alpha=.22f*fade),23f,p)
                drawCircle(Color(0xFFB7FFD0).copy(alpha=.95f*fade),10f,p)
                drawCircle(Color.White.copy(alpha=fade),4f,p)
            }
        }
        readings.filter { it.distanceM>rangeM }.forEachIndexed { i,item ->
            val x=(cx+sin(Math.toRadians(item.relativeBearingDeg)).toFloat()*radius).coerceIn(12f,w-12f)
            drawCircle(Color(0xFF63FF83).copy(alpha=.9f),3f,Offset(x+(i%3-1)*5f,top-5f))
        }
        val path=androidx.compose.ui.graphics.Path().apply { moveTo(0f,top);lineTo(cx-85f,top);lineTo(cx-60f,top+48f);lineTo(cx+60f,top+48f);lineTo(cx+85f,top);lineTo(w,top);lineTo(w,h);lineTo(0f,h);close() }
        drawPath(path,HudBlue)
        if(scanlines) for(y in 0 until h.toInt() step 5) drawLine(Color.Black.copy(alpha=.13f),Offset(0f,y.toFloat()),Offset(w,y.toFloat()),1f)
    }
}
@Composable
private fun HudPanel(reading: TargetReading?, heading: Double, label: String) {
    Row(Modifier.fillMaxWidth().background(HudBlue).padding(horizontal = 12.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Column(Modifier.weight(1f)) {
            Text("F.E.M.S. 5.547.60", color = Color.White, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
            Text(label.uppercase(), color = Color.White, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(reading?.let { "%.0f".format(it.distanceM) } ?: "--", color = Color.Red, fontSize = 34.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
            Text(if (reading != null) "METRES" else "NO CONTACT", color = Color.White, fontSize = 9.sp, fontFamily = FontFamily.Monospace)
            Text(reading?.let { GeoMath.cardinal(it.bearingDeg) } ?: GeoMath.cardinal(heading), color = Green, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
        }
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) {
            Text("CX. 54/38.04", color = Color.White, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
            Text(reading?.let { "${it.relativeBearingDeg.roundToInt()}° REL" } ?: "SEARCHING", color = Color.White, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
        }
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
