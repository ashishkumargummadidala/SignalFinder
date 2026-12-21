YªçŠx-®éÜj×¢ëiºÚ+Š§j[h‘éÜ¢éíëM“¢Ö¥¢ëiºÙbë5package app.signalfinder.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EstimatorTest {

    @Test
    fun filterSettlesAndReportsTrend() {
        val f = SignalFilter()
        var t = 0L
        repeat(20) { f.add(t, -70); t += 250_000_0ãM­¢G§²ÚîÆ­yÕrtEquals(Band.VERY_CLOSE, Bands.band(-70.0, -70.0))
    }

    @Test
    fun calibrationNeedsEnoughReadingsAndUsesTheMedian() {
        assertNull(Calibration.reference(listOf(-60, -61, -59, -62)))
        assertEquals(-60.0, Calibration.reference(listOf(-58, -60, -61, -59, -70))!!, 0.0)
    }
}
