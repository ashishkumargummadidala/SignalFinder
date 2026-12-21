package app.signalfinder.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.cos

private fun noise(i: Int) = (i * 37) % 5 - 2 // deterministic, -2..2

/** Feeds a Sweep the way the app does: a heading every step (1 degree), an RSSI every [every] steps. */
private class Turner(val s: Sweep, var h: Double = 10.0) {
    init {
        s.onHeading(h)
    }

    fun turn(deg: Int, jitter: Boolean = false, every: Int = 4, rssi: (Double, Int) -> Int = { _, _ -> -60 }) {
        val dir = if (deg >= 0) 1 else -1
        for (i in 0 until abs(deg)) {
            h = ((h + dir) % 360.0 + 360.0) % 360.0
            s.onHeading(if (jitter) h + noise(i) * 0.5 else h)
            if (i % every == 0) s.onRssi(rssi(h, i))
        }
    }

    /** Standing still: heading wobbles by up to 2 degrees either side. */
    fun stand(steps: Int) {
        for (i in 0 until steps) {
            s.onHeading(h + noise(i))
            s.onRssi(-60)
        }
    }
}

class SweepTest {

    private fun towards(target: Double): (Double, Int) -> Int =
        { h, i -> (-60 + 10 * cos(Math.toRadians(h - target)) + noise(i)).toInt() }

    private fun assertNear(expected: Double, actual: Double?, tolerance: Double) {
        assertNotNull(actual)
        assertTrue("expected near $expected, got $actual", abs(wrap180(actual!! - expected)) <= tolerance)
    }

    // ----- rotation counting -----

    @Test
    fun stationaryHeadingNoiseIsNotRotation() {
        val s = Sweep()
        Turner(s).stand(5000)
        assertEquals(0.0, s.turnedDeg, 0.0)
        assertEquals(0.0, s.progress, 0.0)
        assertFalse(s.done)
        val r = s.result()
        assertNull(r.peakDeg)
        assertFalse(r.confident)
    }

    @Test
    fun twoClockwiseTurnsCompleteAndFindTarget() {
        val s = Sweep()
        Turner(s).turn(740, rssi = towards(120.0))
        assertTrue(s.done)
        assertTrue(s.clockwise == true)
        val r = s.result()
        assertNear(120.0, r.peakDeg, 30.0)
        assertTrue(r.confident)
    }

    @Test
    fun twoCounterClockwiseTurnsCompleteWithJitter() {
        val s = Sweep()
        Turner(s).turn(-760, jitter = true, rssi = towards(250.0))
        assertTrue(s.done)
        assertTrue(s.clockwise == false)
        val r = s.result()
        assertNear(250.0, r.peakDeg, 30.0)
        assertTrue(r.confident)
    }

    @Test
    fun oneAndAHalfTurnsIsNotComplete() {
        val s = Sweep()
        Turner(s).turn(540, rssi = towards(120.0))
        assertFalse(s.done)
        assertEquals(540.0 / 720.0, s.progress, 1e-9)
        assertFalse(s.result().confident)
    }

    @Test
    fun interruptedTurnKeepsProgressAndCanResume() {
        val s = Sweep()
        val t = Turner(s)
        t.turn(300)
        t.stand(500)
        assertEquals(300.0, s.turnedDeg, 0.0)
        assertFalse(s.done)
        assertEquals(300.0 / 720.0, s.progress, 1e-9)
        t.turn(440)
        assertTrue(s.done)
    }

    @Test
    fun reversedTurnIsNotProgressAndIgnoresCoveredGround() {
        val s = Sweep()
        val t = Turner(s)
        t.turn(400)
        val before = s.samplesCollected
        t.turn(-400)
        assertEquals(400.0, s.turnedDeg, 0.0)
        assertEquals(400.0, s.backtrackDeg, 5.0)
        assertFalse(s.done)
        assertTrue("took ${s.samplesCollected - before} readings while backing up", s.samplesCollected - before < 10)
        t.turn(-720) // net 720 the other way is a valid sweep
        assertTrue(s.done)
        assertTrue(s.clockwise == false)
    }

    @Test
    fun sensorGlitchAndLostHeadingDoNotCountAsTurning() {
        val s = Sweep()
        s.onHeading(0.0)
        for (i in 1..100) s.onHeading(i.toDouble())
        assertEquals(100.0, s.turnedDeg, 0.0)

        s.onHeading(220.0) // 120 degree jump in one reading
        assertEquals(100.0, s.turnedDeg, 0.0)

        s.onHeadingLost() // phone went flat, comes back pointing elsewhere
        s.onHeading(310.0)
        assertEquals(100.0, s.turnedDeg, 0.0)

        for (i in 311..410) s.onHeading((i % 360).toDouble())
        assertEquals(200.0, s.turnedDeg, 0.0)
    }

    // ----- direction claims -----

    @Test
    fun sparseReadingsGiveNoPeak() {
        val s = Sweep()
        Turner(s).turn(740, every = 60, rssi = towards(120.0))
        assertTrue(s.done) // the turning finished, but there is too little signal data
        val r = s.result()
        assertNull(r.peakDeg)
        assertFalse(r.confident)
    }

    @Test
    fun flatSignalGivesNoReliableDirection() {
        val s = Sweep()
        Turner(s).turn(740) { _, i -> -60 + noise(i) }
        assertTrue(s.done)
        assertFalse(s.result().confident)
    }

    @Test
    fun noPeakIsReportedUntilTheSweepIsComplete() {
        val s = Sweep()
        Turner(s).turn(300, rssi = towards(120.0))
        assertFalse(s.done)
        assertFalse(s.result().confident)
    }

    @Test
    fun directionIsStillMarkedUnvalidated() {
        assertFalse("flip only after the real-device experiments pass", DIRECTION_VALIDATED)
    }
}
