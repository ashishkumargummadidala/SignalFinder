package app.signalfinder.core

import kotlin.math.atan2
import kotlin.math.hypot

// Below this the back of the phone points almost straight up or down and heading is meaningless.
private const val MIN_HORIZONTAL = 0.3

/**
 * Direction the phone's back points, in degrees clockwise from the sensor frame's own zero.
 * [r] is a row-major 3x3 device-to-world rotation matrix (SensorManager.getRotationMatrixFromVector).
 * The zero of a game rotation vector is arbitrary, so this is only good for relative angles within one session.
 */
fun backHeadingDeg(r: FloatArray): Double? {
    val east = -r[2].toDouble()
    val north = -r[5].toDouble()
    if (hypot(east, north) < MIN_HORIZONTAL) return null
    val deg = Math.toDegrees(atan2(east, north))
    return if (deg < 0.0) deg + 360.0 else deg
}
