YªçŠx-®éÜj×¢ëiºÚ+Š§j[h‘éÜ¢éíëo¢Ö¥¢ëiºÙbë5package app.signalfinder.core

enum class Trend { UNKNOWN, STRONGER, STEADY, WEAKER }

// shortcut: 3 s lookback and 2.5 dB threshold are guesses, tune from logged sessions.
private const val TREND_LOOKBACK_NS = 3_000_000_000L
private const val TREND_DB = 2.5

fun medianOf(v: List<Double>): Double {ão-¢G§²ÚîÆ­yŞ
        val old = history.lastOrNull { nowNs - it.first >= TREND_LOOKBACK_NS }?.second ?: return Trend.UNKNOWN
        val d = cur - old
        return when {
            d >= TREND_DB -> Trend.STRONGER
            d <= -TREND_DB -> Trend.WEAKER
            else -> Trend.STEADY
        }
    }
}
