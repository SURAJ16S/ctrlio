package com.gamepadlink.engine

import com.gamepadlink.layout.Bindings
import com.gamepadlink.layout.Control
import com.gamepadlink.layout.Layout
import com.gamepadlink.layout.LayoutJson
import com.gamepadlink.layout.Target
import com.gamepadlink.protocol.GState
import com.gamepadlink.protocol.W
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sign

/** Pixel rectangle of a control, shared by hit-testing, drawing and the editor. */
data class Box(val cx: Float, val cy: Float, val w: Float, val h: Float) {
    val left get() = cx - w / 2
    val top get() = cy - h / 2
    val right get() = cx + w / 2
    val bottom get() = cy + h / 2
}

fun boxOf(c: Control, screenW: Float, screenH: Float): Box {
    val pw = c.w * screenW
    val ph = if (c.isRound) pw else c.h * screenH
    return Box(c.x * screenW, c.y * screenH, pw, ph)
}

/** Live state of one control. Read by the renderer, written by touch events and the timer. */
class RControl(val c: Control) {
    var pressed = false
    var toggled = false
    var chorded = false // another key was pressed while this latched modifier was physically held
    var pointer = -1
    var downX = 0f
    var downY = 0f
    var downAt = 0L
    var cx = 0f
    var cy = 0f
    var sx = 0f // stick / pad vector, y positive = up
    var sy = 0f
    var value = 0f
    var dir = 0 // dpad: 1 up, 2 down, 4 left, 8 right
    var pulseUntil = 0L
    var lastX = 0f
    var lastY = 0f
    var accX = 0f
    var accY = 0f
    var moved = false
    var macroStart = -1L
    val isActive get() = pointer >= 0 || pressed || toggled || macroStart >= 0
}

private class Acc {
    var pad = 0
    val axes = FloatArray(6)
    val keys = LinkedHashSet<Int>()
    var mouse = 0
    var dx = 0f
    var dy = 0f
    var wheel = 0f
    fun axis(i: Int, v: Float) { if (abs(v) > abs(axes[i])) axes[i] = v }
}

/**
 * Turns multi-touch input on a [Layout] into protocol snapshots. Pure Kotlin (no Android types) so
 * it is unit-tested on the JVM. Every public method is synchronized: touch events come from the UI
 * thread, [snapshot] from the network thread.
 *
 * Safety rule: anything that ends a touch (up, cancel, lifecycle pause, page switch) releases what
 * that touch was holding. There is no code path that leaves an input latched except an explicit
 * `toggle` control, and [releaseAll] clears those too.
 */
class Engine(layout: Layout, private var width: Float, private var height: Float) {
    private var rcs: List<RControl> = emptyList()
    var layout: Layout = layout
        private set
    var page: String? = null
        private set
    private var mouseResX = 0f
    private var mouseResY = 0f
    private var wheelRes = 0f
    private val pointers = HashMap<Int, RControl>()
    private var lastSnapshotAt = 0L
    /** Global pointer speed (menu setting), 0.4 - 2.0. */
    @Volatile var pointerScale = 1f
    var onHaptic: (() -> Unit)? = null
    /** Bumped on every change a renderer cares about, so the view only redraws when needed. */
    @Volatile var version = 0
    /** Gyro aim, in -1..1 stick units, fed by the sensor listener; used only while a gyro control is switched on. */
    @Volatile var gyroX = 0f
    @Volatile var gyroY = 0f

    /** Steering: tilt of the phone in degrees (right positive), fed by the accelerometer for "wheel" controls. */
    @Synchronized
    fun setTilt(deg: Float) {
        var changed = false
        for (rc in rcs) if (rc.c.type == "wheel") {
            val range = (rc.c.range ?: 90f).coerceIn(20f, 180f)
            val v = deg.coerceIn(-range, range)
            if (kotlin.math.abs(v - rc.value) >= 0.4f) { rc.value = v; rc.sx = v / range; changed = true }
        }
        if (changed) version++
    }

    init {
        setLayout(layout)
    }

    @Synchronized
    fun setLayout(l: Layout) {
        releaseAllLocked()
        layout = l
        page = l.startPage ?: l.pages.firstOrNull()?.id
        rcs = l.controls.map { RControl(it) }
    }

    @Synchronized
    fun resize(w: Float, h: Float) { width = w; height = h }

    @Synchronized
    fun controls(): List<RControl> = rcs

    /** True while something animates without new touch events (pulses, macros, turbo, touchpad decay). */
    @Synchronized
    fun animating(now: Long): Boolean = rcs.any { it.macroStart >= 0 || it.pulseUntil > now || (it.pressed && it.c.behavior == "turbo") }

    fun isVisible(c: Control) = c.visible && (c.page == null || c.page == page)

    private fun hit(rc: RControl, x: Float, y: Float): Boolean {
        val b = boxOf(rc.c, width, height)
        return if (rc.c.isRound) hypot(x - b.cx, y - b.cy) <= b.w / 2 else x in b.left..b.right && y in b.top..b.bottom
    }

    private fun topAt(x: Float, y: Float): RControl? =
        rcs.withIndex().filter { (_, r) -> isVisible(r.c) && r.c.type != "label" && hit(r, x, y) }
            .maxWithOrNull(compareBy({ it.value.c.layer }, { it.index }))?.value

    // ------------------------------------------------------------------ touch input

    @Synchronized
    fun pointerDown(id: Int, x: Float, y: Float, now: Long) {
        version++
        val rc = topAt(x, y) ?: return
        // A control already held by another finger can still take a second one only if it is a
        // plain button; sticks/pads are single-finger.
        if (rc.pointer >= 0 && rc.c.type != "button") return
        pointers[id] = rc
        rc.pointer = id
        rc.downX = x; rc.downY = y; rc.lastX = x; rc.lastY = y; rc.downAt = now; rc.moved = false
        val b = boxOf(rc.c, width, height)
        when (rc.c.type) {
            "button" -> {
                if (rc.c.behavior != "latch" && rc.c.behavior != "toggle") for (m in rcs) if (m.c.behavior == "latch" && m.pointer >= 0) m.chorded = true
                if (rc.c.behavior == "latch") rc.chorded = false
                when (rc.c.behavior ?: "hold") {
                    "toggle", "latch" -> { rc.toggled = !rc.toggled; if (rc.c.behavior == "latch") rc.pressed = true }
                    "tap" -> rc.pulseUntil = now + 50
                    else -> rc.pressed = true
                }
                buzz()
            }
            "stick" -> {
                val mode = rc.c.mode ?: "fixed"
                if (mode == "fixed") { rc.cx = b.cx; rc.cy = b.cy } else { rc.cx = x; rc.cy = y }
                updateStick(rc, x, y, b)
                buzz()
            }
            "dpad" -> { updateDpad(rc, x, y, b); buzz() }
            "trigger" -> { rc.pressed = true; updateTrigger(rc, y, b); buzz() }
            "touchpad", "scroll" -> {}
            "macro" -> { rc.macroStart = now; buzz() }
            "gyro" -> { rc.toggled = !rc.toggled; buzz() }
            "page_switch" -> { page = rc.c.to; releaseOthersOnPageChange(); buzz() }
        }
    }

    @Synchronized
    fun pointerMove(id: Int, x: Float, y: Float, now: Long) {
        version++
        val rc = pointers[id] ?: return
        val b = boxOf(rc.c, width, height)
        when (rc.c.type) {
            "button" -> if (rc.c.slideRelease != false && !hit(rc, x, y)) {
                if ((rc.c.behavior ?: "hold") == "hold" || rc.c.behavior == "turbo") rc.pressed = false
            } else if (rc.c.behavior == null || rc.c.behavior == "hold" || rc.c.behavior == "turbo") rc.pressed = true
            "stick" -> updateStick(rc, x, y, b)
            "dpad" -> updateDpad(rc, x, y, b)
            "trigger" -> updateTrigger(rc, y, b)
            "touchpad" -> {
                val dx = x - rc.lastX; val dy = y - rc.lastY
                rc.accX += dx; rc.accY += dy
                if (hypot(x - rc.downX, y - rc.downY) > 12f) rc.moved = true
            }
            "scroll" -> {
                rc.accY += (y - rc.lastY) * (if (rc.c.natural == true) -1f else 1f)
                rc.accX += (x - rc.lastX)
                if (hypot(x - rc.downX, y - rc.downY) > 12f) rc.moved = true
            }
        }
        rc.lastX = x; rc.lastY = y
    }

    @Synchronized
    fun pointerUp(id: Int, now: Long) {
        version++
        val rc = pointers.remove(id) ?: return
        endTouch(rc, now)
    }

    /** Lift every finger and everything held (app pause, screen off, disconnect, ACTION_CANCEL). */
    @Synchronized
    fun releaseAll() = releaseAllLocked()

    private fun releaseAllLocked() {
        version++
        pointers.clear()
        for (rc in rcs) {
            rc.pointer = -1; rc.pressed = false; rc.toggled = false; rc.sx = 0f; rc.sy = 0f; rc.value = 0f
            rc.dir = 0; rc.pulseUntil = 0; rc.macroStart = -1; rc.accX = 0f; rc.accY = 0f
        }
    }

    private fun releaseOthersOnPageChange() {
        for (rc in rcs) if (!isVisible(rc.c) && rc.c.type != "page_switch") {
            pointers.entries.removeAll { it.value === rc }
            rc.pointer = -1; rc.pressed = false; rc.toggled = false; rc.sx = 0f; rc.sy = 0f; rc.value = 0f; rc.dir = 0
        }
    }

    private fun endTouch(rc: RControl, now: Long) {
        // Other fingers may still hold the same (button) control.
        val others = pointers.values.any { it === rc }
        if (!others) rc.pointer = -1
        when (rc.c.type) {
            "button" -> {
                val bh = rc.c.behavior ?: "hold"
                if (!others && bh != "toggle") rc.pressed = false
                // Held like a normal modifier (long press, or used as a chord): release on lift instead of latching.
                if (!others && bh == "latch" && (rc.chorded || now - rc.downAt > 450)) rc.toggled = false
                // A finished ordinary key press consumes tapped (latched) modifiers that are not still held down.
                if (!others && bh != "latch" && bh != "toggle") for (m in rcs) if (m.c.behavior == "latch" && m.toggled && m.pointer < 0) m.toggled = false
            }
            "stick" -> {
                rc.sx = 0f; rc.sy = 0f
                val clickKey = rc.c.click
                if (clickKey != null && !rc.moved && now - rc.downAt < 250) rc.pulseUntil = now + 50
            }
            "dpad" -> rc.dir = 0
            "trigger" -> { rc.pressed = false; rc.value = 0f }
            "touchpad" -> {
                if (rc.c.tapToClick != false && !rc.moved && now - rc.downAt < 250) rc.pulseUntil = now + 50
            }
        }
    }

    // ------------------------------------------------------------------ control maths

    private fun updateStick(rc: RControl, x: Float, y: Float, b: Box) {
        val r = b.w / 2f
        var dx = x - rc.cx
        var dy = y - rc.cy
        val d = hypot(dx, dy)
        if (d > 6f) rc.moved = true
        if (d > r) {
            if ((rc.c.mode ?: "fixed") == "dynamic") { rc.cx += dx / d * (d - r); rc.cy += dy / d * (d - r) }
            dx = dx / d * r; dy = dy / d * r
        }
        var nx = dx / r
        var ny = -dy / r
        val dz = rc.c.deadzone ?: layout.defaults.deadzone
        val m = hypot(nx, ny)
        if (m < dz) { nx = 0f; ny = 0f } else {
            val scaled = ((m - dz) / (1f - dz)).coerceIn(0f, 1f)
            val curved = curve(rc.c, scaled)
            nx *= curved / m; ny *= curved / m
        }
        if (rc.c.invertY == true) ny = -ny
        rc.sx = nx; rc.sy = ny
    }

    private fun curve(c: Control, v: Float): Float {
        val cv = c.curve
        return when {
            cv is JsonPrimitive && cv.contentOrNull == "quad" -> v * v
            cv is JsonPrimitive && cv.contentOrNull == "cubic" -> v * v * v
            cv is JsonObject -> {
                val e = LayoutJson.num(cv["expo"])?.toFloat()?.coerceIn(0f, 1f) ?: 0f
                e * v.pow(3) + (1 - e) * v
            }
            else -> v
        }
    }

    private fun updateDpad(rc: RControl, x: Float, y: Float, b: Box) {
        val dx = x - b.cx; val dy = y - b.cy
        val r = b.w / 2f
        if (hypot(dx, dy) < r * 0.18f) { rc.dir = 0; return }
        val diag = rc.c.diagonals != false
        var d = 0
        val ax = abs(dx); val ay = abs(dy)
        if (diag) {
            if (ay > ax * 0.42f) d = d or (if (dy < 0) 1 else 2)
            if (ax > ay * 0.42f) d = d or (if (dx < 0) 4 else 8)
        } else d = if (ay >= ax) (if (dy < 0) 1 else 2) else (if (dx < 0) 4 else 8)
        rc.dir = d
    }

    private fun updateTrigger(rc: RControl, y: Float, b: Box) {
        rc.value = if ((rc.c.mode ?: "digital") == "analog") (1f - (y - b.top) / b.h).coerceIn(0f, 1f) else 1f
    }

    // ------------------------------------------------------------------ output

    /** Build the next snapshot. Consumes pending mouse/scroll deltas. Call from the network loop. */
    @Synchronized
    fun snapshot(now: Long): GState {
        val acc = Acc()
        val dtMs = if (lastSnapshotAt == 0L) 20 else (now - lastSnapshotAt).coerceIn(1, 100)
        lastSnapshotAt = now
        for (rc in rcs) {
            if (!isVisible(rc.c)) continue
            collect(rc, now, dtMs, acc)
        }
        mouseResX += acc.dx; mouseResY += acc.dy
        val mx = mouseResX.toInt(); val my = mouseResY.toInt()
        mouseResX -= mx; mouseResY -= my
        wheelRes += acc.wheel
        val wv = wheelRes.toInt(); wheelRes -= wv
        val keys = acc.keys.sortedBy { it !in 0xE0..0xE7 }.take(W.MAX_KEYS)
        fun s16(v: Float) = (v.coerceIn(-1f, 1f) * 32767f).roundToInt()
        return GState(
            mode = when (layout.mode) { "gamepad" -> W.MODE_PAD; "kbm" -> W.MODE_KBM; else -> W.MODE_BOTH },
            padButtons = acc.pad,
            lt = (acc.axes[4].coerceIn(0f, 1f) * 255f).roundToInt(),
            rt = (acc.axes[5].coerceIn(0f, 1f) * 255f).roundToInt(),
            lx = s16(acc.axes[0]), ly = s16(acc.axes[1]), rx = s16(acc.axes[2]), ry = s16(acc.axes[3]),
            keys = keys,
            mouseButtons = acc.mouse,
            mouseDx = mx.coerceIn(-2000, 2000), mouseDy = my.coerceIn(-2000, 2000),
            wheelV = wv.coerceIn(-127, 127),
        )
    }

    private fun apply(t: String, on: Boolean, acc: Acc) {
        if (!on) return
        when (val tg = Bindings.parse(t)) {
            is Target.Pad -> acc.pad = acc.pad or tg.mask
            is Target.Key -> acc.keys += tg.hid
            is Target.Mouse -> acc.mouse = acc.mouse or (1 shl tg.button)
            is Target.Axis -> if (tg.index >= 4) acc.axis(tg.index, 1f)
            else -> {}
        }
    }

    private fun collect(rc: RControl, now: Long, dtMs: Long, acc: Acc) {
        val c = rc.c
        val pulse = now < rc.pulseUntil
        when (c.type) {
            "button" -> {
                var on = rc.pressed || rc.toggled || pulse
                if (c.behavior == "turbo" && rc.pressed) {
                    val period = (1000f / (c.turboHz ?: 10f).coerceIn(1f, 30f)).toLong().coerceAtLeast(2)
                    on = ((now - rc.downAt) / (period / 2).coerceAtLeast(1)) % 2 == 0L
                }
                for (t in c.bindList()) apply(t, on, acc)
            }
            "dpad" -> {
                val m = c.bindMap()
                apply(m["up"] ?: "", rc.dir and 1 != 0, acc)
                apply(m["down"] ?: "", rc.dir and 2 != 0, acc)
                apply(m["left"] ?: "", rc.dir and 4 != 0, acc)
                apply(m["right"] ?: "", rc.dir and 8 != 0, acc)
            }
            "stick" -> {
                val m = c.bindMap()
                val xt = m["x"]?.let { Bindings.parse(it) }
                val yt = m["y"]?.let { Bindings.parse(it) }
                if (xt is Target.Axis) acc.axis(xt.index, rc.sx)
                if (yt is Target.Axis) acc.axis(yt.index, rc.sy)
                val th = 0.4f
                apply(m["up"] ?: "", rc.sy > th, acc)
                apply(m["down"] ?: "", rc.sy < -th, acc)
                apply(m["left"] ?: "", rc.sx < -th, acc)
                apply(m["right"] ?: "", rc.sx > th, acc)
                c.click?.let { apply(it, pulse, acc) }
            }
            "trigger" -> {
                val t = Bindings.parse(c.bindList().firstOrNull() ?: "")
                if (t is Target.Axis && rc.value > 0f) acc.axis(t.index, rc.value)
                else if (t != null && rc.pressed) apply(c.bindList().first(), true, acc)
            }
            "touchpad" -> {
                val sens = c.sensitivity ?: 1f
                val m = c.bindMap()
                val mv = m["move"]?.let { Bindings.parse(it) }
                if (mv is Target.MouseMove) {
                    // Precise when slow, faster when you flick: gain rises with finger speed (px per ms).
                    val speed = hypot(rc.accX, rc.accY) / dtMs.coerceAtLeast(1)
                    val gain = sens * pointerScale * (0.9f + 0.45f * speed).coerceIn(0.9f, 2.4f)
                    acc.dx += rc.accX * gain; acc.dy += rc.accY * gain
                } else {
                    // look-stick style: finger speed becomes stick deflection that decays when still
                    val xa = m["x"]?.let { Bindings.parse(it) } as? Target.Axis
                    val ya = m["y"]?.let { Bindings.parse(it) } as? Target.Axis
                    val k = sens / 40f
                    if (xa != null) acc.axis(xa.index, (rc.accX * k).coerceIn(-1f, 1f))
                    if (ya != null) acc.axis(ya.index, (-rc.accY * k).coerceIn(-1f, 1f))
                }
                rc.accX = 0f; rc.accY = 0f
                if (c.tapToClick != false && mv is Target.MouseMove) apply("mouse:left", pulse, acc)
            }
            "scroll" -> {
                val sens = c.sensitivity ?: 1f
                if (c.orientation == "horizontal") rc.accX.let { acc.wheel += 0f } else acc.wheel += -rc.accY / 40f * sens
                rc.accX = 0f; rc.accY = 0f
            }
            "macro" -> collectMacro(rc, now, acc)
            "gyro" -> if (rc.toggled) { acc.axis(2, gyroX); acc.axis(3, gyroY) }
            "wheel" -> {
                val t = Bindings.parse(c.bindList().firstOrNull() ?: "axis:lx")
                val dz = (c.deadzone ?: 0.03f).coerceIn(0f, 0.5f)
                val v = if (kotlin.math.abs(rc.sx) < dz) 0f else rc.sx
                if (t is Target.Axis && t.index < 4) acc.axis(t.index, v)
            }
        }
    }

    /** Macro steps: {"down":[..]} {"up":[..]} {"tap":[..]} {"wait":ms}. Timeline is fixed, never looped. */
    private fun collectMacro(rc: RControl, now: Long, acc: Acc) {
        if (rc.macroStart < 0) return
        val maxMs = (rc.c.maxMs ?: 2000).coerceAtMost(5000)
        var t = 0L
        val elapsed = now - rc.macroStart
        val held = HashSet<String>()
        var done = true
        for (s in rc.c.steps ?: emptyList()) {
            val o = s as? JsonObject ?: continue
            fun list(k: String) = (o[k] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: emptyList()
            if (t > elapsed) { done = false; break }
            held.addAll(list("down")); held.removeAll(list("up").toSet())
            if (list("tap").isNotEmpty() && elapsed - t < 50) held.addAll(list("tap"))
            t += LayoutJson.num(o["wait"])?.toLong() ?: 0L
            if (list("tap").isNotEmpty()) t += 50
        }
        if (elapsed < t) done = false
        // Macro ended or hit its cap: everything it pressed is released (held is simply not applied).
        if (done || elapsed > maxMs) { rc.macroStart = -1; return }
        for (target in held) apply(target, true, acc)
    }

    private fun buzz() { if (layout.haptics.enabled) onHaptic?.invoke() }

    @Synchronized
    fun switchPage(id: String?) { version++; page = id; releaseOthersOnPageChange() }
}
