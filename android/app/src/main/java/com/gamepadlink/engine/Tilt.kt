package com.gamepadlink.engine

import kotlin.math.atan2

/**
 * Steering-wheel angle from the accelerometer. The phone is held like a wheel in landscape; turning it
 * clockwise (as the player sees it) is positive = steer right. Pure maths, unit-tested on the JVM.
 *
 * ax, ay are the accelerometer's x and y (m/s^2, the "up" reaction vector in device axes).
 * rotation is the display rotation: 0, 1 (landscape, top to the left), 2, 3 (landscape, top to the right).
 */
object Tilt {
    fun degrees(ax: Float, ay: Float, rotation: Int): Float {
        // Express "up" in screen axes (x right, y up), then the clockwise angle of the phone is atan2(-sx, sy).
        val (sx, sy) = when (rotation) {
            1 -> -ay to ax
            3 -> ay to -ax
            2 -> -ax to -ay
            else -> ax to ay
        }
        return Math.toDegrees(atan2(-sx, sy).toDouble()).toFloat()
    }
}
