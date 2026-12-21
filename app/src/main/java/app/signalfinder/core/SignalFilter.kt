package app.signalfinder.core

enum class Trend { UNKNOWN, STRONGER, STEADY, WEAKER }

// shortcut: 3 s lookback and 2.5 dB threshold are guesses, tune from logged sessions.
private const val TREND_LOOKBACK_NS = 3_000_000_000L
private const val TREND_DB = 2.5

fun medianOf(v: List<Double>): Double {
    val s = v.sorted()
    val n = s.size
    return if (n % 2 == 1) s[n / 2] else (s[n / 2 - 1] + s[n / 2]) / 2.0
}

/**
 * Time-windowed median, then exponential smoothing, plus a short-term trend.
 * All times are nanoseconds from one monotonic clock (ScanResult.timestampNanos).
 */
class SignalFilter(
    private val windowNs: Long = 2_000_000_000L,
    private val alpha: Double = 0.35,
) {
    private val times = ArrayDeque<Long>()
    private val values = ArrayDeque<Double>()
    private val history = ArrayDeque<Pair<Long, Double>>()

    var smoothed: Double? = null
        private set
    var lastSeenNs: Long = 0L
        private set

    fun add(tNs: Long, rssi: Int) {
        lastSeenNs = tNs
        times.addLast(tNs)
        values.addLast(rssi.toDouble())
        while (tNs - times.first() > windowNs) {
            times.removeFirst()
            values.removeFirst()
        }
        val med = medianOf(values)
        val prev = smoothed
        val s = if (prev == null) med else prev + alpha * (med - prev)
        smoothed = s
        history.addLast(tNs to s)
        while (tNs - history.first().first > TREND_LOOKBACK_NS + windowNs) history.removeFirst()
    }

    fun trend(nowNs: Long): Trend {
        val cur = smoothed ?: return Trend.UNKNOWN
        val old = history.lastOrNull { nowNs - it.first >= TREND_LOOKBACK_NS }?.second ?: return Trend.UNKNOWN
        val d = cur - old
        return when {
            d >= TREND_DB -> Trend.STRONGER
            d <= -TREND_DB -> Trend.WEAKER
            else -> Trend.STEADY
        }
    }
}
