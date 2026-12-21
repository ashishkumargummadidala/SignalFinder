package app.signalfinder.core

import kotlin.math.pow

enum class Band(val label: String) {
    VERY_CLOSE("Very close"),
    CLOSE("Close"),
    MEDIUM("Medium"),
    FAR("Far"),
}

object Bands {
    // shortcut: -59 dBm at 1 m is a beacon convention, not a rule. The user calibrates it in the app.
    const val DEFAULT_REF_RSSI = -59.0

    // shortcut: a guess. One published fit found 1.3 in its own setup, so bands are relative at best.
    private const val PATH_LOSS_N = 2.5

    /** Log-distance model. Only used to pick a band, never shown as metres. */
    fun modelDistanceM(rssi: Double, refRssi: Double): Double =
        10.0.pow((refRssi - rssi) / (10.0 * PATH_LOSS_N))

    fun band(rssi: Double, refRssi: Double): Band {
        val d = modelDistanceM(rssi, refRssi)
        return when {
            d < 1.5 -> Band.VERY_CLOSE
            d < 4.0 -> Band.CLOSE
            d < 10.0 -> Band.MEDIUM
            else -> Band.FAR
        }
    }
}
