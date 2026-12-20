package com.gamepadlink.engine

import kotlin.math.abs

/** Tilt-to-aim settings the player controls (Menu > Tilt aiming). */
data class GyroSettings(
    val sensitivity: Float = 1f,
    val invertX: Boolean = false,
    val invertY: Boolean = false,
    /** Resting drift of this phone's gyroscope, measured by Calibrate. */
    val biasX: Float = 0f,
    val biasY: Float = 0f,
)

object GyroAim {
    const val GAIN = 0.6f
    const val DEADZONE = 0.04f

    /**
     * Raw gyroscope rates about the phone's own x and y axes (rad/s) become a right-stick deflection in -1..1.
     * [rot270] is true when the phone is landscape turned the other way round.
     * Turn right = stick right; tilt the top away = look up. Inverts flip those.
     */
    fun aim(rawX: Float, rawY: Float, rot270: Boolean, g: GyroSettings): Pair<Float, Float> {
        val dx = rawX - g.biasX; val dy = rawY - g.biasY
        val (px, py) = if (rot270) (-dy to dx) else (dy to -dx)
        fun f(v: Float, inv: Boolean): Float {
            val s = if (inv) -v else v
            return if (abs(s) < DEADZONE / g.sensitivity.coerceAtLeast(0.1f) * GAIN) 0f else (s * GAIN * g.sensitivity).coerceIn(-1f, 1f)
        }
        return f(-py, g.invertX) to f(-px, g.invertY)
    }
}
