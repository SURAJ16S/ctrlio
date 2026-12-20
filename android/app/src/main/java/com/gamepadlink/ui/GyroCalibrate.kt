package com.gamepadlink.ui

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.Looper

/** Measures the gyroscope's resting drift for 1.5 s while the phone lies still. Result is (biasX, biasY) in rad/s, or null if no gyroscope. */
fun calibrateGyro(ctx: Context, onDone: (Pair<Float, Float>?) -> Unit) {
    val sm = ctx.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    val gyro = sm.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    if (gyro == null) { onDone(null); return }
    var n = 0; var sx = 0.0; var sy = 0.0
    val l = object : SensorEventListener {
        override fun onAccuracyChanged(s: Sensor?, a: Int) {}
        override fun onSensorChanged(e: SensorEvent) { sx += e.values[0]; sy += e.values[1]; n++ }
    }
    sm.registerListener(l, gyro, SensorManager.SENSOR_DELAY_GAME)
    Handler(Looper.getMainLooper()).postDelayed({
        sm.unregisterListener(l)
        onDone(if (n > 10) (sx / n).toFloat() to (sy / n).toFloat() else null)
    }, 1500)
}
