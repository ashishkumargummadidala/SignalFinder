package app.signalfinder

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import android.provider.Settings
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import app.signalfinder.core.BACKTRACK_WARN_DEG
import app.signalfinder.core.Bands
import app.signalfinder.core.Calibration
import app.signalfinder.core.SWEEP_BINS
import app.signalfinder.core.SignalFilter
import app.signalfinder.core.Sweep
import app.signalfinder.core.SweepResult
import app.signalfinder.core.Trend
import app.signalfinder.core.backHeadingDeg
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** One nearby BLE advertiser. The address may rotate, so this is a best-effort identity, never assumed stable. */
internal class Seen(val id: String) {
    var name: String? = null
    val filter = SignalFilter()
}

/** What the single action button on the device list does. */
internal enum class Action(val label: String) {
    NONE(""),
    GRANT("Allow permissions"),
    APP_SETTINGS("Open app settings"),
    BT_SETTINGS("Open Bluetooth settings"),
    LOCATION_SETTINGS("Open Location settings"),
    RETRY("Try scanning again"),
}

internal class Notice(val text: String, val action: Action)

/**
 * Two screens in one Activity: a list of nearby devices, and a signal screen for the one you pick.
 * Scan callbacks and sensor events both arrive on the main thread, so no locking is needed.
 */
class MainActivity : Activity(), SensorEventListener {

    private val ui = Handler(Looper.getMainLooper())
    private val devices = LinkedHashMap<String, Seen>()
    private val log = SessionLog()
    private val rot = FloatArray(9)

    private lateinit var scanner: BleScanner
    private lateinit var sensors: SensorManager
    private var rotationSensor: Sensor? = null
    private var sensorOk = true

    private var requested = false
    private var scanError: String? = null
    private var listSinceMs = 0L
    private var touching = false
    private var currentAction = Action.NONE

    private var targetId: String? = null
    private var targetName: String? = null
    private var refRssi = Bands.DEFAULT_REF_RSSI
    private var calibrated = false
    private var calib: ArrayList<Int>? = null
    private var calibEndMs = 0L
    private var heading: Double? = null
    private var sweep: Sweep? = null
    private var sweepEndLogged = false

    private lateinit var listPane: LinearLayout
    private lateinit var targetPane: LinearLayout
    private lateinit var notice: TextView
    private lateinit var actionButton: Button
    private lateinit var adapter: ArrayAdapter<String>
    private var listIds = listOf<String>()

    private lateinit var titleText: TextView
    private lateinit var signalView: SignalView
    private lateinit var bigText: TextView
    private lateinit var trendText: TextView
    private lateinit var bandText: TextView
    private lateinit var refText: TextView
    private lateinit var calibText: TextView
    private lateinit var headingText: TextView
    private lateinit var sweepText: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var sweepButton: Button

    private companion object {
        val INK = Color.parseColor("#111111")
        val MUTED = Color.parseColor("#666666")
        val ACCENT = Color.parseColor("#B3400A")
        const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
        const val STALE_S = 15.0
        const val DROP_S = 120.0
        const val NO_DEVICES_HINT_S = 10.0
        const val LOCATION_HINT_S = 5.0
        const val CALIB_MS = 8_000L
        const val REQ = 1

        const val WHY_PERMISSIONS =
            "Why Android asks for these permissions: scanning for Bluetooth LE devices needs \"Nearby devices\" " +
                "(Android 12 and newer) and precise Location, because Android treats Bluetooth scans as a way to " +
                "work out where you are. Choose \"Precise\", not \"Approximate\".\n\n" +
                "What this app does with them: it only listens for nearby Bluetooth signals. It never reads your " +
                "position, has no internet permission and sends nothing anywhere. Readings stay in memory while the " +
                "app is open. A file is written only if you tap Export, to your Downloads folder."

        const val CALIB_HELP =
            "To calibrate, put the selected device exactly 1 metre from this phone (measure it, roughly a long " +
                "stride), in the same orientation you will search with. Tap Set 1 m and keep both still for 8 seconds. " +
                "Until then, rough proximity uses a guessed reference."
    }

    // ---------- lifecycle ----------

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        sensors = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        rotationSensor = sensors.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
            ?: sensors.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        sensorOk = rotationSensor != null
        scanner = BleScanner(this, ::onAdvert)
        setContentView(buildUi())
        showList()
    }

    override fun onResume() {
        super.onResume()
        listSinceMs = SystemClock.elapsedRealtime()
        if (targetPane.visibility == View.VISIBLE) registerSensor()
        ui.post(tick)
    }

    override fun onPause() {
        super.onPause()
        ui.removeCallbacks(tick)
        scanner.stop()
        sensors.unregisterListener(this)
        touching = false
        calib = null
        resetSweep()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        requested = true
    }

    @Deprecated("Back returns to the device list before leaving the app")
    override fun onBackPressed() {
        if (targetPane.visibility == View.VISIBLE) showList() else super.onBackPressed()
    }

    // ---------- permissions and scanning ----------

    // COARSE has to be requested together with FINE on Android 12+.
    private fun required(): Array<String> =
        if (Build.VERSION.SDK_INT >= 31) {
            arrayOf(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION,
            )
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }

    private fun hasPermissions() = required().all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    // After we have asked once, "should show rationale" being false for a missing permission means Android will not ask again.
    private fun permanentlyDenied() = requested && required().any {
        checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED && !shouldShowRequestPermissionRationale(it)
    }

    private fun locationOn(): Boolean {
        val lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        return if (Build.VERSION.SDK_INT >= 28) {
            lm.isLocationEnabled
        } else {
            lm.isProviderEnabled(LocationManager.GPS_PROVIDER) || lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
        }
    }

    private fun keepScanning() {
        if (!scanner.bluetoothOn) {
            scanError = null
            if (scanner.isRunning) scanner.stop() // Bluetooth was switched off under us
            return
        }
        if (hasPermissions() && !scanner.isRunning && scanError == null && scanner.failure == null) {
            scanError = scanner.start()
        }
    }

    private fun listNotice(): Notice {
        val ageS = (SystemClock.elapsedRealtime() - listSinceMs) / 1000.0
        val error = scanError ?: scanner.failure
        return when {
            !hasPermissions() && permanentlyDenied() -> Notice(
                "Permission was denied and Android will not ask again. Open app settings > Permissions and allow " +
                    "Nearby devices and precise Location.\n\n$WHY_PERMISSIONS",
                Action.APP_SETTINGS,
            )
            !hasPermissions() && requested -> Notice(
                "Scanning cannot start without these permissions.\n\n$WHY_PERMISSIONS",
                Action.GRANT,
            )
            !hasPermissions() -> Notice(WHY_PERMISSIONS, Action.GRANT)
            !scanner.hasAdapter -> Notice("This phone has no Bluetooth adapter, so Signal Finder cannot work here.", Action.NONE)
            !scanner.bluetoothOn -> Notice("Bluetooth is off. Turn it on to scan.", Action.BT_SETTINGS)
            error != null -> Notice(error, Action.RETRY)
            devices.isEmpty() && !locationOn() && ageS > LOCATION_HINT_S -> Notice(
                "No devices yet, and Location is off. On many phones Bluetooth scan results need Location switched on. " +
                    "Turn it on; the app still never reads your position.",
                Action.LOCATION_SETTINGS,
            )
            devices.isEmpty() && ageS > NO_DEVICES_HINT_S -> Notice(
                "No devices found yet. Check the device you want is switched on and advertising (earbuds: open the " +
                    "case or enter pairing mode). Some devices stop advertising while connected to another phone. Still scanning.",
                Action.NONE,
            )
            devices.isEmpty() -> Notice("Scanning for Bluetooth devices...", Action.NONE)
            else -> Notice("", Action.NONE)
        }
    }

    private fun act(a: Action) {
        try {
            when (a) {
                Action.GRANT -> requestPermissions(required(), REQ)
                Action.APP_SETTINGS -> startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)),
                )
                Action.BT_SETTINGS -> startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
                Action.LOCATION_SETTINGS -> startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                Action.RETRY -> {
                    scanner.clearFailure()
                    scanError = null
                }
                Action.NONE -> {}
            }
        } catch (e: ActivityNotFoundException) {
            toast("This phone has no screen for that setting. Open Android Settings yourself.")
        }
    }

    private fun onAdvert(id: String, name: String?, rssi: Int, tNs: Long) {
        if (rssi == 127) return // 127 means "not available"
        val d = devices.getOrPut(id) { Seen(id) }
        if (name != null) d.name = name
        d.filter.add(tNs, rssi)
        if (id == targetId) {
            calib?.add(rssi)
            val s = sweep
            s?.onRssi(rssi)
            log.add(tNs, id, rssi, heading, if (s != null && !s.done) "sweep" else "watch")
        }
    }

    // ---------- sensor ----------

    private fun registerSensor() {
        val s = rotationSensor
        sensorOk = s != null && sensors.registerListener(this, s, SensorManager.SENSOR_DELAY_GAME)
    }

    override fun onSensorChanged(event: SensorEvent) {
        SensorManager.getRotationMatrixFromVector(rot, event.values)
        val h = backHeadingDeg(rot)
        heading = h
        val s = sweep ?: return
        if (h == null) s.onHeadingLost() else s.onHeading(h)
        val id = targetId
        if (s.done && !sweepEndLogged && id != null) {
            sweepEndLogged = true
            log.mark(SystemClock.elapsedRealtimeNanos(), id, "sweep_end", h)
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    // ---------- screens ----------

    private fun showList() {
        targetPane.visibility = View.GONE
        listPane.visibility = View.VISIBLE
        sensors.unregisterListener(this)
        touching = false
        targetId = null
        targetName = null
        calib = null
        heading = null
        resetSweep()
        listSinceMs = SystemClock.elapsedRealtime()
    }

    private fun select(id: String) {
        targetId = id
        targetName = devices[id]?.name
        calib = null
        log.clear()
        calibrated = false
        refRssi = Bands.DEFAULT_REF_RSSI
        heading = null
        resetSweep()
        sweepText.text = ""
        listPane.visibility = View.GONE
        targetPane.visibility = View.VISIBLE
        registerSensor()
        refreshTarget()
    }

    private val tick = object : Runnable {
        override fun run() {
            keepScanning()
            prune()
            finishCalibrationIfDue()
            if (targetPane.visibility == View.VISIBLE) refreshTarget() else refreshList()
            ui.postDelayed(this, 400)
        }
    }

    private fun prune() {
        val now = SystemClock.elapsedRealtimeNanos()
        devices.entries.removeAll { it.key != targetId && (now - it.value.filter.lastSeenNs) / 1e9 > DROP_S }
    }

    private fun refreshList() {
        val n = listNotice()
        currentAction = n.action
        notice.text = n.text
        notice.visibility = if (n.text.isEmpty()) View.GONE else View.VISIBLE
        actionButton.text = n.action.label
        actionButton.visibility = if (n.action == Action.NONE) View.GONE else View.VISIBLE

        if (touching) return // keep rows still while a finger is on them, so a tap lands on the row you saw
        val now = SystemClock.elapsedRealtimeNanos()
        val rows = devices.values
            .filter { it.filter.smoothed != null }
            .sortedWith(
                compareBy<Seen>(
                    { (now - it.filter.lastSeenNs) / 1e9 > STALE_S },
                    { -(it.filter.smoothed ?: -127.0) },
                ),
            )
        listIds = rows.map { it.id }
        adapter.clear()
        adapter.addAll(rows.map { rowText(it, now) })
    }

    private fun rowText(d: Seen, now: Long): String {
        val s = d.filter.smoothed ?: return ""
        val stale = (now - d.filter.lastSeenNs) / 1e9 > STALE_S
        return "${d.name ?: "Unnamed"}   ...${d.id.takeLast(5)}   ${s.roundToInt()} dBm" + if (stale) "   (no signal)" else ""
    }

    private fun targetFresh(): Boolean {
        val f = targetId?.let { devices[it]?.filter } ?: return false
        return f.smoothed != null && (SystemClock.elapsedRealtimeNanos() - f.lastSeenNs) / 1e9 < STALE_S
    }

    private fun refreshTarget() {
        val id = targetId ?: return
        val now = SystemClock.elapsedRealtimeNanos()
        val seen = devices[id]
        val f = seen?.filter
        val s = f?.smoothed
        val ageS = if (f != null) (now - f.lastSeenNs) / 1e9 else 0.0

        titleText.text = "${seen?.name ?: targetName ?: "Unnamed device"}   ...${id.takeLast(5)}"

        if (f != null && s != null && ageS < STALE_S) {
            bigText.text = "${s.roundToInt()} dBm"
            trendText.text = when (f.trend(now)) {
                Trend.STRONGER -> "▲ Getting stronger"
                Trend.WEAKER -> "▼ Getting weaker"
                Trend.STEADY -> "● Steady"
                Trend.UNKNOWN -> "Gathering signal..."
            }
            bandText.text = "Rough proximity, an estimate and not a measured distance: ${Bands.band(s, refRssi).label}"
            signalView.rssi = s
        } else {
            bigText.text = "No signal"
            bandText.text = ""
            signalView.rssi = null
            trendText.text = if (s == null) {
                "Waiting for this device..."
            } else {
                "Not heard for ${ageS.roundToInt()} s. It may be out of range, switched off, or using a new Bluetooth " +
                    "address. The app does not assume a new address is the same device. Press Back and pick it again." +
                    sameNameHint(id, now)
            }
        }

        refText.text = "1 m reference: ${refRssi.roundToInt()} dBm (${if (calibrated) "calibrated" else "default guess"})"
        val c = calib
        calibText.text = when {
            c != null -> {
                val left = (calibEndMs - SystemClock.elapsedRealtime()).coerceAtLeast(0L) / 1000 + 1
                "Calibrating: keep both devices still. $left s left, ${c.size} readings."
            }
            calibrated -> "To recalibrate, hold the device exactly 1 m from this phone and tap Set 1 m."
            else -> CALIB_HELP
        }

        val hd = heading
        signalView.heading = hd
        headingText.text = when {
            !sensorOk -> "This phone has no usable rotation sensor, so the sweep is unavailable. Signal and trend still work."
            hd == null -> "Hold the phone upright with the screen facing you."
            else -> "Phone back points ${hd.roundToInt()}° (sensor frame, not north)"
        }
        sweepButton.isEnabled = sensorOk

        val sw = sweep
        if (sw != null) {
            val r = sw.result()
            signalView.sweep = r
            if (sw.done) {
                progressBar.visibility = View.GONE
                sweepButton.text = "Start sweep"
                sweepText.text = sweepSummary(r, true)
            } else {
                progressBar.visibility = View.VISIBLE
                progressBar.progress = (sw.progress * 1000).roundToInt()
                val way = when (sw.clockwise) {
                    true -> "clockwise"
                    false -> "counter-clockwise"
                    null -> "either way"
                }
                var t = "Sweep ${(sw.progress * 100).roundToInt()}%: turn slowly, one direction ($way), about 30 s per " +
                    "full turn, two full turns."
                if (sw.backtrackDeg > BACKTRACK_WARN_DEG) {
                    t += " You turned back, which undoes progress. Keep going one way."
                }
                if (!targetFresh()) t += " The target is not being heard right now."
                sweepText.text = t + "\n" + sweepSummary(r, false)
            }
        }
    }

    // A same-named device that appears after the target went silent is shown as a hint, never merged in.
    private fun sameNameHint(id: String, now: Long): String {
        val name = targetName ?: devices[id]?.name ?: return ""
        val twin = devices.values.firstOrNull {
            it.id != id && it.name == name && (now - it.filter.lastSeenNs) / 1e9 < STALE_S
        } ?: return ""
        return "\n\nA nearby device also called \"$name\" (...${twin.id.takeLast(5)}) is visible. It might be this one " +
            "with a new address, but that is not verified."
    }

    private fun sweepSummary(r: SweepResult, done: Boolean): String {
        val covered = "${r.validBins}/$SWEEP_BINS sectors have enough readings"
        if (!done) return "$covered so far."
        val contrast = r.contrastDb?.let { String.format(Locale.US, "%.1f dB", it) } ?: "n/a"
        val laps = r.lapAgreementDeg?.let { "${it.roundToInt()}° between the two turns" } ?: "turns not comparable"
        val detail = "$covered, strongest-sector contrast $contrast, $laps."
        val peak = r.peakDeg
        return if (r.confident && peak != null) {
            "Repeatable strongest sector near ${peak.roundToInt()}° in the phone's own frame. Experimental and not " +
                "validated on real devices, so no direction is shown. $detail"
        } else {
            "No reliable direction. This is a normal result indoors or with weak signal. $detail"
        }
    }

    // ---------- actions ----------

    private fun resetSweep() {
        sweep = null
        sweepEndLogged = false
        signalView.sweep = null
        progressBar.visibility = View.GONE
        sweepButton.text = "Start sweep"
    }

    private fun toggleSweep() {
        val id = targetId ?: return
        val now = SystemClock.elapsedRealtimeNanos()
        val s = sweep
        if (s != null && !s.done) {
            log.mark(now, id, "sweep_cancel", heading)
            resetSweep()
            sweepText.text = "Sweep cancelled."
            return
        }
        if (!sensorOk) {
            toast("This phone has no usable rotation sensor.")
            return
        }
        if (!targetFresh()) {
            toast("The target is not being heard. Move closer, or press Back and pick it again.")
            return
        }
        if (calib != null) {
            toast("Wait for calibration to finish first.")
            return
        }
        resetSweep()
        sweep = Sweep()
        sweepButton.text = "Cancel sweep"
        sweepText.text = "Hold the phone upright and turn slowly in one direction, two full turns."
        log.mark(now, id, "sweep_start", heading)
    }

    private fun startCalibration() {
        if (calib != null) return
        val s = sweep
        if (s != null && !s.done) {
            toast("Finish or cancel the sweep first.")
            return
        }
        if (!targetFresh()) {
            toast("The target is not being heard. Put it 1 m away and make sure it is on.")
            return
        }
        calib = ArrayList()
        calibEndMs = SystemClock.elapsedRealtime() + CALIB_MS
    }

    private fun finishCalibrationIfDue() {
        val c = calib ?: return
        if (SystemClock.elapsedRealtime() < calibEndMs) return
        calib = null
        val ref = Calibration.reference(c)
        if (ref == null) {
            toast(
                "Only ${c.size} readings in ${CALIB_MS / 1000} s; need ${Calibration.MIN_SAMPLES}. Check the device is " +
                    "on and 1 m away, then try again.",
            )
        } else {
            refRssi = ref
            calibrated = true
            toast("1 m reference set to ${ref.roundToInt()} dBm from ${c.size} readings.")
        }
    }

    private fun export() {
        if (log.size == 0) {
            toast("Nothing logged yet.")
            return
        }
        try {
            toast("Saved to ${writeCsv(log.csv())}")
        } catch (e: Exception) {
            toast("Export failed: ${e.message}")
        }
    }

    private fun writeCsv(text: String): String {
        val name = "signalfinder-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + ".csv"
        if (Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, "text/csv")
            }
            val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("could not create the file")
            val out = contentResolver.openOutputStream(uri) ?: throw IllegalStateException("could not open the file")
            out.use { it.write(text.toByteArray()) }
            return "Downloads/$name"
        }
        // Android 8 and 9: app-private folder, no storage permission needed.
        val f = File(getExternalFilesDir(null), name)
        f.writeText(text)
        return f.absolutePath
    }

    private fun toast(m: String) = Toast.makeText(this, m, Toast.LENGTH_LONG).show()

    // ---------- UI construction ----------

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun label(size: Float, color: Int = INK, light: Boolean = false) = TextView(this).apply {
        textSize = size
        setTextColor(color)
        if (light) typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
    }

    private fun flatButton(title: String, onClick: () -> Unit) =
        Button(this, null, android.R.attr.borderlessButtonStyle).apply {
            text = title
            setAllCaps(false)
            setTextColor(INK)
            setOnClickListener { onClick() }
        }

    private fun buildUi(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
            setPadding(dp(20), dp(36), dp(20), dp(12))
        }

        // device list
        listPane = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        listPane.addView(label(24f, light = true).apply { text = "Signal Finder" })
        listPane.addView(
            label(13f, MUTED).apply {
                text = "Finds Bluetooth devices that are switched on and nearby. " +
                    "Signal strength is a rough guide, not a measurement."
                setPadding(0, dp(6), 0, dp(12))
            },
        )
        notice = label(13f, ACCENT)
        listPane.addView(notice)
        actionButton = flatButton("") { act(currentAction) }
        actionButton.visibility = View.GONE
        listPane.addView(actionButton)
        adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, ArrayList<String>())
        val list = ListView(this)
        list.adapter = adapter
        list.setOnItemClickListener { _, _, pos, _ -> listIds.getOrNull(pos)?.let { select(it) } }
        list.setOnTouchListener { _, e ->
            touching = e.actionMasked != MotionEvent.ACTION_UP && e.actionMasked != MotionEvent.ACTION_CANCEL
            false
        }
        listPane.addView(list, LinearLayout.LayoutParams(MATCH, 0, 1f))

        // selected device
        targetPane = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titleText = label(15f, MUTED)
        bigText = label(44f, light = true)
        trendText = label(20f)
        bandText = label(14f, MUTED)
        refText = label(12f, MUTED)
        calibText = label(12f, MUTED)
        headingText = label(12f, MUTED)
        sweepText = label(13f)
        signalView = SignalView(this)
        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            progressTintList = ColorStateList.valueOf(INK)
            visibility = View.GONE
        }
        sweepButton = flatButton("Start sweep") { toggleSweep() }

        targetPane.addView(titleText)
        targetPane.addView(bigText)
        targetPane.addView(trendText)
        targetPane.addView(bandText)
        targetPane.addView(refText)
        targetPane.addView(calibText)
        targetPane.addView(signalView, LinearLayout.LayoutParams(MATCH, 0, 1f))
        targetPane.addView(headingText)
        targetPane.addView(progressBar)
        targetPane.addView(sweepText)

        val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val cell = { LinearLayout.LayoutParams(0, WRAP, 1f) }
        buttons.addView(flatButton("Back") { showList() }, cell())
        buttons.addView(flatButton("Set 1 m") { startCalibration() }, cell())
        buttons.addView(sweepButton, cell())
        buttons.addView(flatButton("Export") { export() }, cell())
        targetPane.addView(buttons)

        root.addView(listPane, LinearLayout.LayoutParams(MATCH, MATCH))
        root.addView(targetPane, LinearLayout.LayoutParams(MATCH, MATCH))
        return root
    }
}
