package app.signalfinder.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EstimatorTest {

    @Test
    fun filterSettlesAndReportsTrend() {
        val f = SignalFilter()
        var t = 0L
        repeat(20) { f.add(t, -70); t += 250_000_000L }
        assertEquals(-70.0, f.smoothed!!, 0.01)
        assertEquals(Trend.STEADY, f.trend(t))

        // A jump to -50 only 3.5 s ago: the smoothed value 3 s back is still about -70.
        repeat(14) { f.add(t, -50); t += 250_000_000L }
        assertEquals(Trend.STRONGER, f.trend(t))
    }

    @Test
    fun trendIsUnknownWithoutHistory() {
        val f = SignalFilter()
        f.add(0L, -60)
        assertEquals(Trend.UNKNOWN, f.trend(1_000_000_000L))
    }

    @Test
    fun backHeadingFromMatrix() {
        fun m(r2: Float, r5: Float) = floatArrayOf(1f, 0f, r2, 0f, 1f, r5, 0f, 0f, 1f)
        assertEquals(0.0, backHeadingDeg(m(0f, -1f))!!, 0.01) // back points north
        assertEquals(90.0, backHeadingDeg(m(-1f, 0f))!!, 0.01) // back points east
        assertNull(backHeadingDeg(m(0f, 0f))) // phone flat, back points down
    }

    @Test
    fun bandsFollowTheReference() {
        assertEquals(Band.VERY_CLOSE, Bands.band(-59.0, -59.0))
        assertEquals(Band.FAR, Bands.band(-90.0, -59.0))
        // The same reading is "close" against the default reference but "very close" once calibrated lower.
        assertEquals(Band.CLOSE, Bands.band(-70.0, -59.0))
        assertEquals(Band.VERY_CLOSE, Bands.band(-70.0, -70.0))
    }

    @Test
    fun calibrationNeedsEnoughReadingsAndUsesTheMedian() {
        assertNull(Calibration.reference(listOf(-60, -61, -59, -62)))
        assertEquals(-60.0, Calibration.reference(listOf(-58, -60, -61, -59, -70))!!, 0.0)
    }
}
