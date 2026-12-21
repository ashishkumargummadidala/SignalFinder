package app.signalfinder

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import app.signalfinder.core.DIRECTION_VALIDATED
import app.signalfinder.core.SWEEP_BINS
import app.signalfinder.core.SWEEP_BIN_DEG
import app.signalfinder.core.SweepResult
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** A signal bar on top and, below it, the sweep as 12 sectors plus a needle for where the phone points now. */
class SignalView(context: Context) : View(context) {

    var rssi: Double? = null
        set(v) { field = v; invalidate() }
    var sweep: SweepResult? = null
        set(v) { field = v; invalidate() }
    var heading: Double? = null
        set(v) { field = v; invalidate() }

    private val d = resources.displayMetrics.density
    private val ink = Color.parseColor("#111111")
    private val faint = Color.parseColor("#E4E4E4")
    private val accent = Color.parseColor("#B3400A")
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * d
    }
    private val oval = RectF()

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()

        // Signal bar: -100 dBm on the left, -30 dBm on the right.
        val barTop = 8f * d
        val barH = 10f * d
        fill.color = faint
        canvas.drawRect(0f, barTop, w, barTop + barH, fill)
        rssi?.let {
            val frac = ((it + 100.0) / 70.0).coerceIn(0.0, 1.0).toFloat()
            fill.color = ink
            canvas.drawRect(0f, barTop, w * frac, barTop + barH, fill)
        }

        // Sweep sectors.
        val top = barTop + barH + 24f * d
        val cx = w / 2f
        val cy = top + (h - top) / 2f
        val rad = min(w, h - top) / 2f - 4f * d
        if (rad <= 0f) return

        line.color = faint
        canvas.drawCircle(cx, cy, rad, line)

        sweep?.let { r ->
            val valid = r.binMedians.filter { !it.isNaN() }
            if (valid.isNotEmpty()) {
                val lo = valid.min()
                val hi = valid.max()
                val peakBin = r.peakDeg?.let { (it / SWEEP_BIN_DEG).toInt() }
                for (b in 0 until SWEEP_BINS) {
                    val v = r.binMedians[b]
                    if (v.isNaN()) continue
                    val f = if (hi - lo < 1.0) 0.3 else (v - lo) / (hi - lo)
                    val rr = rad * (0.2f + 0.8f * f.toFloat())
                    oval.set(cx - rr, cy - rr, cx + rr, cy + rr)
                    val start = (b * SWEEP_BIN_DEG - 90.0).toFloat()
                    // The strongest sector is only singled out once real-device tests have shown it points at the target.
                    val highlight = DIRECTION_VALIDATED && r.confident && b == peakBin
                    fill.color = if (highlight) accent else ink
                    fill.alpha = if (highlight) 255 else 90
                    canvas.drawArc(oval, start, SWEEP_BIN_DEG.toFloat(), true, fill)
                }
            }
        }

        // Needle: where the phone's back points right now (sensor frame, 0 is up on screen).
        heading?.let {
            val a = Math.toRadians(it - 90.0)
            line.color = ink
            canvas.drawLine(cx, cy, cx + rad * cos(a).toFloat(), cy + rad * sin(a).toFloat(), line)
        }
    }
}
