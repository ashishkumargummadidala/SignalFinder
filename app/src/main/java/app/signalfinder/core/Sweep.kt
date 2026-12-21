package app.signalfinder.core

import kotlin.math.abs
import kotlin.math.max

const val SWEEP_BINS = 12
const val SWEEP_BIN_DEG = 30.0
const val SWEEP_LAPS = 2

/** Turning further than this away from the furthest point reached is shown to the user as "you turned back". */
const val BACKTRACK_WARN_DEG = 30.0

/**
 * Whether the strongest sector has been shown, on a real phone, to point at the target.
 * It has NOT. Keep this false until the experiments in the README pass; while false the UI never
 * highlights a sector as "the direction". Not const on purpose, so flipping it needs no other edit.
 */
val DIRECTION_VALIDATED: Boolean = false

// shortcut: provisional values from the design review, not yet validated on a phone. Tune after the experiments.
// MIN_STEP_DEG must stay above the sensor's peak-to-peak heading noise, or noise starts to count as turning.
private const val MIN_STEP_DEG = 5.0
private const val MAX_STEP_DEG = 60.0 // a bigger jump between two readings is a glitch or a gap, not turning
private const val FRONTIER_SLACK_DEG = 5.0
private const val MIN_VALID_BINS = 10
private const val MIN_CONTRAST_DB = 6.0
private const val MAX_LAP_DISAGREEMENT_DEG = 60.0
private const val MIN_LAP_BINS = 8

/** [binMedians] holds NaN for sectors that did not get enough samples. [peakDeg] is null unless coverage is sufficient. */
class SweepResult(
    val binMedians: DoubleArray,
    val peakDeg: Double?,
    val contrastDb: Double?,
    val validBins: Int,
    val lapAgreementDeg: Double?,
    val confident: Boolean,
)

/**
 * Collects RSSI against heading while the user turns [SWEEP_LAPS] full laps in one direction.
 *
 * Turning is measured as net rotation: heading only counts once it has moved at least [MIN_STEP_DEG] away from the
 * last counted heading, so sensor jitter never adds up. Clockwise and counter-clockwise both work. Turning back
 * subtracts, so a reversed turn does not count as progress, and readings taken while backing over ground that was
 * already covered are ignored.
 */
class Sweep(private val minPerBin: Int = 3) {
    private val minPerLapBin = maxOf(1, minPerBin - 1)
    private val samples = Array(SWEEP_LAPS) { Array(SWEEP_BINS) { ArrayList<Int>() } }
    private var anchor: Double? = null
    private var heading: Double? = null
    private var net = 0.0 // signed degrees turned, clockwise positive

    /** Furthest net turn reached so far, in degrees, whichever way the user is turning. */
    var turnedDeg = 0.0
        private set

    /** RSSI readings accepted into the sweep. */
    var samplesCollected = 0
        private set

    val done: Boolean get() = turnedDeg >= 360.0 * SWEEP_LAPS
    val progress: Double get() = (turnedDeg / (360.0 * SWEEP_LAPS)).coerceIn(0.0, 1.0)

    /** How far the user has turned back from the furthest point reached. */
    val backtrackDeg: Double get() = turnedDeg - abs(net)

    /** Current turning direction, or null while the phone is not clearly turning. */
    val clockwise: Boolean? get() = if (abs(net) < MIN_STEP_DEG) null else net > 0.0

    fun onHeading(deg: Double) {
        if (done) return
        heading = deg
        val a = anchor
        if (a == null) {
            anchor = deg
            return
        }
        val d = wrap180(deg - a)
        if (abs(d) < MIN_STEP_DEG) return
        anchor = deg
        if (abs(d) > MAX_STEP_DEG) return
        net += d
        turnedDeg = max(turnedDeg, abs(net))
    }

    /** The phone went flat or the sensor dropped out: the next heading starts a new reference without counting. */
    fun onHeadingLost() {
        anchor = null
        heading = null
    }

    fun onRssi(rssi: Int) {
        val h = heading ?: return
        if (done || abs(net) < turnedDeg - FRONTIER_SLACK_DEG) return
        samples[(turnedDeg / 360.0).toInt().coerceAtMost(SWEEP_LAPS - 1)][binOf(h)].add(rssi)
        samplesCollected++
    }

    fun result(): SweepResult {
        val merged = curve(minPerBin) { b -> samples.flatMap { lap -> lap[b] } }
        val valid = merged.count { !it.isNaN() }
        val smoothed = smooth(merged)
        val peak = if (valid >= MIN_VALID_BINS) peakIndex(smoothed) else null
        val contrast = peak?.let { p ->
            val others = smoothed.filterIndexed { i, v -> i != p && !v.isNaN() }
            if (others.isEmpty()) null else smoothed[p] - medianOf(others)
        }

        val lapPeaks = (0 until SWEEP_LAPS).map { l ->
            val c = curve(minPerLapBin) { b -> samples[l][b] }
            if (c.count { !it.isNaN() } >= MIN_LAP_BINS) peakIndex(smooth(c)) else null
        }
        val first = lapPeaks[0]
        val second = lapPeaks[1]
        val agreement = if (first != null && second != null) abs(wrap180((first - second) * SWEEP_BIN_DEG)) else null

        val confident = done &&
            peak != null &&
            (contrast ?: 0.0) >= MIN_CONTRAST_DB &&
            agreement != null && agreement <= MAX_LAP_DISAGREEMENT_DEG

        return SweepResult(
            binMedians = merged,
            peakDeg = peak?.let { (it + 0.5) * SWEEP_BIN_DEG },
            contrastDb = contrast,
            validBins = valid,
            lapAgreementDeg = agreement,
            confident = confident,
        )
    }

    private fun curve(minCount: Int, pick: (Int) -> List<Int>): DoubleArray =
        DoubleArray(SWEEP_BINS) { b ->
            val v = pick(b)
            if (v.size >= minCount) medianOf(v.map { it.toDouble() }) else Double.NaN
        }

    // Average each valid sector with its valid neighbours, wrapping around. Missing sectors stay missing.
    private fun smooth(c: DoubleArray): DoubleArray = DoubleArray(SWEEP_BINS) { i ->
        if (c[i].isNaN()) {
            Double.NaN
        } else {
            listOf(c[(i + SWEEP_BINS - 1) % SWEEP_BINS], c[i], c[(i + 1) % SWEEP_BINS])
                .filter { !it.isNaN() }
                .average()
        }
    }

    private fun peakIndex(c: DoubleArray): Int? {
        var best: Int? = null
        for (i in c.indices) {
            if (!c[i].isNaN() && (best == null || c[i] > c[best])) best = i
        }
        return best
    }
}

internal fun wrap180(d: Double): Double {
    var x = d % 360.0
    if (x > 180.0) x -= 360.0
    if (x < -180.0) x += 360.0
    return x
}

internal fun binOf(deg: Double): Int {
    val w = ((deg % 360.0) + 360.0) % 360.0
    return (w / SWEEP_BIN_DEG).toInt().coerceAtMost(SWEEP_BINS - 1)
}
