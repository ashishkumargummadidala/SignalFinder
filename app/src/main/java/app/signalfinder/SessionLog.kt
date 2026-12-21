package app.signalfinder

import java.util.Locale

private const val MAX_ROWS = 100_000

/**
 * In-memory CSV of the selected target's readings, for the validation experiments.
 * The device address is reduced to a short tag derived from it (not a secure hash); nothing leaves the phone
 * unless the user taps Export, which writes one file to Downloads.
 * Marker rows (sweep_start, sweep_end, sweep_cancel) have no rssi and record the heading at that moment.
 */
class SessionLog {
    private val rows = ArrayList<String>()

    val size: Int get() = rows.size

    fun add(tNs: Long, id: String, rssi: Int?, heading: Double?, mode: String) {
        if (rows.size >= MAX_ROWS) return
        val h = heading?.let { String.format(Locale.US, "%.1f", it) } ?: ""
        rows.add("${tNs / 1_000_000},${Integer.toHexString(id.hashCode())},${rssi ?: ""},$h,$mode")
    }

    fun mark(tNs: Long, id: String, event: String, heading: Double?) = add(tNs, id, null, heading, event)

    fun clear() = rows.clear()

    fun csv(): String = "t_ms,target,rssi_dbm,heading_deg,mode\n" + rows.joinToString("\n") + "\n"
}
