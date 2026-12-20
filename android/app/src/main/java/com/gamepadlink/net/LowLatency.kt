package com.gamepadlink.net

import android.app.Activity
import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build

/**
 * Low-latency mode while a controller screen is open:
 *  - a Wi-Fi lock so the radio does not sleep between packets (power saving otherwise adds 20-100 ms spikes);
 *  - the display's highest refresh rate at the current resolution, for smoother touch response.
 * Both are released the moment the player leaves the screen. Nothing here sends or stores any data.
 */
class LowLatency(private val activity: Activity) {
    private var lock: WifiManager.WifiLock? = null

    /** What is active now, for the Menu page ("Wi-Fi lock: low latency", "Display: 120 Hz"). */
    var wifiMode = "off"; private set
    var refreshHz = 0; private set

    fun start() {
        stop()
        runCatching {
            val wm = activity.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            val (mode, name) = if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY to "low latency"
            else @Suppress("DEPRECATION") (WifiManager.WIFI_MODE_FULL_HIGH_PERF to "high performance")
            lock = wm.createWifiLock(mode, "ctrlio:play").apply { setReferenceCounted(false); acquire() }
            wifiMode = name
        }
        runCatching {
            run {
                @Suppress("DEPRECATION") val d = activity.windowManager.defaultDisplay   // Activity.display needs API 30
                val cur = d.mode
                val best = d.supportedModes
                    .filter { it.physicalWidth == cur.physicalWidth && it.physicalHeight == cur.physicalHeight }
                    .maxByOrNull { it.refreshRate }
                if (best != null) {
                    val lp = activity.window.attributes
                    lp.preferredDisplayModeId = best.modeId
                    activity.window.attributes = lp
                    refreshHz = Math.round(best.refreshRate)
                }
            }
        }
    }

    fun stop() {
        runCatching { lock?.takeIf { it.isHeld }?.release() }
        lock = null; wifiMode = "off"
        runCatching {
            run {
                val lp = activity.window.attributes
                lp.preferredDisplayModeId = 0
                activity.window.attributes = lp
            }
        }
        refreshHz = 0
    }

    val held: Boolean get() = lock?.isHeld == true
}
