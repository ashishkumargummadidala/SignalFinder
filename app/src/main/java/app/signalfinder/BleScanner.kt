package app.signalfinder

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context

/**
 * One continuous low-latency BLE scan with no filters. Callbacks arrive on the main thread.
 * The caller must already hold the scan permissions; start() reports problems as a message instead of throwing.
 */
class BleScanner(
    private val context: Context,
    private val onAdvert: (id: String, name: String?, rssi: Int, tNs: Long) -> Unit,
) {
    private var active: ScanCallback? = null

    /** Last scan failure reported by the system, if any. Cleared by [clearFailure]. */
    var failure: String? = null
        private set

    val isRunning: Boolean get() = active != null

    private fun adapter(): BluetoothAdapter? =
        (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    val hasAdapter: Boolean get() = adapter() != null

    val bluetoothOn: Boolean get() = adapter()?.isEnabled == true

    fun clearFailure() {
        failure = null
    }

    /** Returns null on success, otherwise a message for the user. */
    @SuppressLint("MissingPermission")
    fun start(): String? {
        if (active != null) return null
        val a = adapter() ?: return "This phone has no Bluetooth adapter."
        if (!a.isEnabled) return "Bluetooth is off."
        val le = a.bluetoothLeScanner ?: return "Bluetooth is off."

        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                onAdvert(result.device.address, result.scanRecord?.deviceName, result.rssi, result.timestampNanos)
            }

            override fun onBatchScanResults(results: MutableList<ScanResult>) {
                for (r in results) onScanResult(ScanSettings.CALLBACK_TYPE_ALL_MATCHES, r)
            }

            override fun onScanFailed(errorCode: Int) {
                active = null
                failure = describe(errorCode)
            }
        }

        return try {
            failure = null
            le.startScan(null, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), cb)
            active = cb
            null
        } catch (e: SecurityException) {
            "Android refused the scan: a required permission is missing."
        } catch (e: IllegalStateException) {
            "Could not start the scan: ${e.message}"
        }
    }

    @SuppressLint("MissingPermission")
    fun stop() {
        val cb = active ?: return
        active = null
        try {
            adapter()?.bluetoothLeScanner?.stopScan(cb)
        } catch (e: SecurityException) {
            // permission revoked while running: nothing left to stop
        } catch (e: IllegalStateException) {
            // Bluetooth turned off: the scan is already gone
        }
    }

    private fun describe(code: Int): String = when (code) {
        ScanCallback.SCAN_FAILED_ALREADY_STARTED -> "Android says a scan is already running (error $code). Close and reopen the app."
        ScanCallback.SCAN_FAILED_APPLICATION_REGISTRATION_FAILED -> "Android could not register the scan (error $code)."
        ScanCallback.SCAN_FAILED_INTERNAL_ERROR -> "Bluetooth reported an internal error (error $code)."
        ScanCallback.SCAN_FAILED_FEATURE_UNSUPPORTED -> "This phone does not support this kind of Bluetooth LE scan (error $code)."
        ScanCallback.SCAN_FAILED_OUT_OF_HARDWARE_RESOURCES -> "The Bluetooth chip is out of scan resources (error $code). Close other apps that scan."
        6 -> "Android limits how often scans can start (error $code). Wait 30 seconds, then try again."
        else -> "Scan failed (error $code)."
    }
}
