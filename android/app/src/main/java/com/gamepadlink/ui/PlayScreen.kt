package com.gamepadlink.ui

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.MotionEvent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.gamepadlink.data.Storage
import com.gamepadlink.engine.Engine
import com.gamepadlink.layout.Layout
import com.gamepadlink.layout.Presets
import com.gamepadlink.net.ConnStatus
import com.gamepadlink.net.Connection
import com.gamepadlink.net.ServerRef
import com.gamepadlink.protocol.W

@SuppressLint("ClickableViewAccessibility")
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun PlayScreen(storage: Storage, server: ServerRef, code: String?, layoutId: String, onExit: () -> Unit, onEdit: (Layout) -> Unit) {
    val ctx = LocalContext.current
    var layout by remember { mutableStateOf(storage.layout(layoutId) ?: Presets.xbox) }
    val engine = remember { Engine(layout, 1f, 1f) }
    engine.pointerScale = storage.pointerSpeed
    var menu by remember { mutableStateOf(false) }
    var typing by remember { mutableStateOf(false) }

    var epoch by remember { mutableStateOf(0) }
    val conn = remember(epoch) {
        Connection(storage.identitySecret(), server, storage.deviceName) { _ -> engine.snapshot(SystemClock.uptimeMillis()) }
    }
    val status by conn.status.collectAsState()
    // PC sound: the phone asks the PC for its audio and plays it (see AudioPlayer for how delay is kept small).
    val player = remember { com.gamepadlink.net.AudioPlayer(ctx) }
    var audioOn by remember { mutableStateOf(storage.pcAudio) }
    var volume by remember { mutableStateOf(storage.audioVolume) }
    var latency by remember { mutableStateOf(0) }
    var dropouts by remember { mutableStateOf(0) }
    player.volume = volume
    DisposableEffect(epoch, audioOn) {
        conn.onAudio = if (audioOn) { pcm -> player.feed(pcm) } else null
        conn.audioWanted = audioOn
        if (audioOn) player.start() else player.stop()
        onDispose { player.stop() }
    }
    androidx.compose.runtime.LaunchedEffect(menu, audioOn) { while (menu && audioOn) { latency = player.latencyMs; dropouts = player.underruns; kotlinx.coroutines.delay(400) } }
    val rtt by conn.rttMs.collectAsState()
    val roster by conn.roster.collectAsState()

    // Haptics: short tick on every press, never blocks the touch path.
    DisposableEffect(epoch) {
        @Suppress("DEPRECATION")
        val vib = ctx.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        engine.onHaptic = {
            if (storage.haptics && vib?.hasVibrator() == true) {
                if (Build.VERSION.SDK_INT >= 26) vib.vibrate(VibrationEffect.createOneShot(12, 80)) else @Suppress("DEPRECATION") vib.vibrate(12)
            }
        }
        conn.onRumble = { large, small, ms ->
            if (storage.haptics && vib?.hasVibrator() == true && ms > 0) {
                val amp = maxOf(large, small).coerceIn(1, 255)
                if (Build.VERSION.SDK_INT >= 26) vib.vibrate(VibrationEffect.createOneShot(ms.toLong().coerceAtMost(500), amp))
            }
        }
        conn.start(if (epoch == 0) code else null)
        onDispose { engine.releaseAll(); conn.stop() }
    }

    // Gyro aim: angular velocity about the screen's vertical / horizontal axes becomes right-stick deflection
    // while a gyro control is on. Axes are remapped for the display rotation. Signs follow the right-hand rule
    // (turn right = stick right, tilt top away = look up); not yet verified on a physical phone.
    DisposableEffect(Unit) {
        val sm = ctx.getSystemService(Context.SENSOR_SERVICE) as android.hardware.SensorManager
        val gyro = sm.getDefaultSensor(android.hardware.Sensor.TYPE_GYROSCOPE)
        val gs = storage.gyro()
        val rot = { @Suppress("DEPRECATION") (ctx.getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager).defaultDisplay.rotation }
        val l = object : android.hardware.SensorEventListener {
            override fun onAccuracyChanged(s: android.hardware.Sensor?, a: Int) {}
            override fun onSensorChanged(e: android.hardware.SensorEvent) {
                val (ax, ay) = com.gamepadlink.engine.GyroAim.aim(e.values[0], e.values[1], rot() == android.view.Surface.ROTATION_270, gs)
                engine.gyroX = ax; engine.gyroY = ay
            }
        }
        if (gyro != null) sm.registerListener(l, gyro, android.hardware.SensorManager.SENSOR_DELAY_GAME)
        onDispose { sm.unregisterListener(l); engine.gyroX = 0f; engine.gyroY = 0f }
    }

    // Steering wheel: the phone's tilt, from the accelerometer, only while the layout has a wheel control.
    DisposableEffect(layout.id) {
        if (layout.controls.none { it.type == "wheel" }) return@DisposableEffect onDispose {}
        val sm = ctx.getSystemService(Context.SENSOR_SERVICE) as android.hardware.SensorManager
        val acc = sm.getDefaultSensor(android.hardware.Sensor.TYPE_ACCELEROMETER)
        val rot = { @Suppress("DEPRECATION") (ctx.getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager).defaultDisplay.rotation }
        var smooth = 0f
        val l = object : android.hardware.SensorEventListener {
            override fun onAccuracyChanged(s: android.hardware.Sensor?, a: Int) {}
            override fun onSensorChanged(e: android.hardware.SensorEvent) {
                val d = com.gamepadlink.engine.Tilt.degrees(e.values[0], e.values[1], rot())
                smooth += (d - smooth) * 0.35f
                engine.setTilt(smooth)
            }
        }
        if (acc != null) sm.registerListener(l, acc, android.hardware.SensorManager.SENSOR_DELAY_GAME)
        onDispose { sm.unregisterListener(l); engine.setTilt(0f) }
    }

    // App leaves the foreground (home, call, screen off): lift every finger at once.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val o = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_PAUSE || e == Lifecycle.Event.ON_STOP) engine.releaseAll() }
        lifecycle.addObserver(o)
        onDispose { lifecycle.removeObserver(o) }
    }

    Box(Modifier.fillMaxSize().background(Palette.play)) {
        androidx.compose.ui.viewinterop.AndroidView(factory = { GameView(it, engine) }, modifier = Modifier.fillMaxSize())

        // Top icons at the reference's positions: settings, Xbox 1, Xbox 2, quick connect.
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
            val ink = Ink
            val mw = maxWidth; val mh = maxHeight
            fun at(fx: Float, fy: Float, size: androidx.compose.ui.unit.Dp) = Modifier.offset(mw * fx - size / 2, mh * fy - size / 2).size(size)
            Box(at(if (layout.id == "preset-keyboard") 0.77f else 0.3658f, 0.0713f, 48.dp).clickable { engine.releaseAll(); menu = true }, contentAlignment = Alignment.Center) {
                Canvas(Modifier.size(24.dp)) {
                    val c = center; val r = size.minDimension / 2
                    for (i in 0 until 8) rotate(i * 45f, c) {
                        drawRoundRect(ink, androidx.compose.ui.geometry.Offset(c.x - r * 0.2f, c.y - r), androidx.compose.ui.geometry.Size(r * 0.4f, r * 0.5f), androidx.compose.ui.geometry.CornerRadius(r * 0.08f))
                    }
                    drawCircle(ink, r * 0.66f, c, style = androidx.compose.ui.graphics.drawscope.Stroke(r * 0.30f))
                }
            }
            // The Xbox 1 / Xbox 2 switch exists only on the two Xbox gamepad layouts.
            if (layout.id == "preset-xbox" || layout.id == "preset-xbox2") for ((fx, id) in listOf(0.4546f to "preset-xbox", 0.5446f to "preset-xbox2")) {
                val on = layout.id == id
                Box(at(fx, 0.0713f, 48.dp).clickable { storage.layout(id)?.let { l -> layout = l; engine.setLayout(l); storage.lastLayoutId = l.id } }, contentAlignment = Alignment.Center) {
                    Canvas(Modifier.size(22.dp)) {
                        drawCircle(ink, size.minDimension / 2 - 1.dp.toPx(), style = androidx.compose.ui.graphics.drawscope.Stroke(1.8.dp.toPx()))
                        if (on) drawCircle(ink, size.minDimension / 2 - 5.dp.toPx())
                    }
                }
            }
            val (col, txt) = when (val st = status) {
                is ConnStatus.Connected -> Good to (if (rtt >= 0) "${rtt} ms" else "")
                is ConnStatus.Connecting -> Warn to "…"
                is ConnStatus.Rejected -> Bad to rejectText(st.reason)
                is ConnStatus.Failed -> Bad to "offline"
                is ConnStatus.Closed -> Color(Palette.ring) to "Off · tap"
            }
            val connX = if (layout.id == "preset-keyboard") 0.92f else 0.6333f
            val gearX = if (layout.id == "preset-keyboard") 0.77f else 0.3658f
            (status as? ConnStatus.Connected)?.let { c ->
                when (layout.id) {
                    // The keyboard fills the whole bottom row, so its badge stays beside the connect icon.
                    "preset-keyboard" -> Box(Modifier.offset(mw * connX - 30.dp - 150.dp, mh * 0.0713f - 18.dp).width(150.dp), contentAlignment = Alignment.CenterEnd) { PlayerBadge(c.slot, roster) }
                    // The mouse layout keeps its click buttons in the middle of the bottom edge.
                    "preset-touchpad" -> PlayerBadge(c.slot, roster, Modifier.align(Alignment.BottomStart).padding(start = 16.dp, bottom = 12.dp))
                    else -> PlayerBadge(c.slot, roster, Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp))
                }
            }
            if (layout.mode != "gamepad") Box(at(gearX - 0.075f, 0.0713f, 48.dp).clickable { engine.releaseAll(); typing = true }, contentAlignment = Alignment.Center) {
                Canvas(Modifier.size(26.dp, 18.dp)) {
                    val st = androidx.compose.ui.graphics.drawscope.Stroke(1.8.dp.toPx())
                    drawRoundRect(ink, androidx.compose.ui.geometry.Offset(1.dp.toPx(), 1.dp.toPx()), androidx.compose.ui.geometry.Size(size.width - 2.dp.toPx(), size.height - 2.dp.toPx()), androidx.compose.ui.geometry.CornerRadius(3.dp.toPx()), style = st)
                    for (r in 0..1) for (k in 0..4) drawCircle(ink, 1.1.dp.toPx(), androidx.compose.ui.geometry.Offset((5 + k * 4).dp.toPx(), (6 + r * 5).dp.toPx()))
                }
            }
            Canvas(at(connX, 0.0713f, 36.dp).clickable {
                // Tap while linked: disconnect. Tap while off or failed: connect again.
                engine.releaseAll()
                if (status is ConnStatus.Connected || status is ConnStatus.Connecting) conn.stop() else { conn.stop(); epoch++ }
            }) {
                val c = center; val st = androidx.compose.ui.graphics.drawscope.Stroke(2.4.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)
                drawCircle(col, 4.5.dp.toPx(), c)
                for (r in listOf(10.dp.toPx(), 16.dp.toPx())) {
                    drawArc(col, -40f, 80f, false, androidx.compose.ui.geometry.Offset(c.x - r, c.y - r), androidx.compose.ui.geometry.Size(2 * r, 2 * r), style = st)
                    drawArc(col, 140f, 80f, false, androidx.compose.ui.geometry.Offset(c.x - r, c.y - r), androidx.compose.ui.geometry.Size(2 * r, 2 * r), style = st)
                }
            }
            if (txt.isNotEmpty()) Text(txt, color = col, fontSize = 10.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.offset(mw * connX - 40.dp, mh * 0.0713f + 20.dp).width(80.dp))
        }

        if (typing) TypePanel(conn, (status as? ConnStatus.Connected)?.allowText == true) { typing = false }

        // The menu never grows past the screen: on a short landscape display it scrolls instead of being cut off.
        if (menu) androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            Modifier.fillMaxWidth(0.78f).heightIn(max = maxHeight - 24.dp).background(Card, RoundedCornerShape(20.dp))
                .verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Connected to ${server.name}" + ((status as? ConnStatus.Connected)?.let { " as Player ${it.slot + 1}" } ?: ""), color = Ink, fontSize = 18.sp)
            if (((status as? ConnStatus.Connected)?.slot ?: 0) >= 4) Text("Windows games only see 4 gamepads, so this phone works as keyboard and mouse.", color = Warn, fontSize = 12.sp)
            Text("Switch controller", color = Muted, fontSize = 12.sp)
            @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (l in storage.allLayouts().filter { it.id != "preset-xbox2" }) {
                    val on = l.id == layout.id || (l.id == "preset-xbox" && layout.id == "preset-xbox2")
                    Box(
                        Modifier.background(if (on) Palette.accent else Palette.button, RoundedCornerShape(10.dp))
                            .clickable { layout = l; engine.setLayout(l); storage.lastLayoutId = l.id; menu = false }.padding(horizontal = 14.dp, vertical = 9.dp),
                    ) { Text(l.name, color = if (on) Palette.onAccent else Palette.buttonInk, fontSize = 14.sp) }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("PC sound on this phone", color = Ink, fontSize = 15.sp)
                    Text(if (audioOn) "Playing the PC's audio · about $latency ms behind · $dropouts dropouts" else "Off. The PC keeps playing on its own speakers.", color = Muted, fontSize = 12.sp)
                }
                Switch(audioOn, { audioOn = it; storage.pcAudio = it })
            }
            if (audioOn) Slider(volume, { volume = it; storage.audioVolume = it })
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FlatButton("Resume", Modifier.weight(1f)) { menu = false }
                FlatButton("Type on PC", Modifier.weight(1f)) { menu = false; typing = true }
                FlatButton("Edit layout", Modifier.weight(1f)) { menu = false; engine.releaseAll(); onEdit(if (Presets.isPreset(layout.id)) storage.copyOf(layout) else layout) }
                FlatButton("Disconnect", Modifier.weight(1f), danger = true) { onExit() }
            }
        }
        }
    }
}

fun rejectText(r: Int) = when (r) {
    W.REJECT_BAD_CODE -> "That pairing code is wrong or has expired. Get a new one on the PC."
    W.REJECT_FULL -> "The PC already has 4 phones connected, the most it supports. Disconnect one first."
    W.REJECT_REVOKED -> "This phone was removed on the PC. Pair it again to continue."
    W.REJECT_VERSION -> "The app and the PC server are different versions. Update both."
    else -> "Rejected ($r)"
}

