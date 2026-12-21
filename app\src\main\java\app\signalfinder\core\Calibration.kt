package app.signalfinder.core

object Calibration {
    const val MIN_SAMPLES = 5

    /** Median of raw RSSI readings taken with the target held 1 m away, or null if there are too few to trust. */
    fun reference(samples: List<Int>): Double? =
        if (samples.size < MIN_SAMPLES) null else medianOf(samples.map { it.toDouble() })
}
