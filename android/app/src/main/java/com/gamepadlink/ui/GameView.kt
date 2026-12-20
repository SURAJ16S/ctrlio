package com.gamepadlink.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.SystemClock
import android.view.Choreographer
import android.view.MotionEvent
import android.view.View
import com.gamepadlink.engine.Engine
import com.gamepadlink.engine.RControl
import com.gamepadlink.engine.boxOf
import com.gamepadlink.layout.Control
import androidx.compose.ui.graphics.toArgb

/**
 * The play surface. A plain View with pre-allocated Paints: no allocation per frame, and it only
 * redraws when the engine says something changed (touch, page, macro/turbo animation), so an idle
 * pad costs nothing and a busy one stays at the display's refresh rate.
 */
@SuppressLint("ViewConstructor")
class GameView(ctx: Context, private val engine: Engine) : View(ctx) {
    private var lastVersion = -1
    private var running = false
    private val density = ctx.resources.displayMetrics.density
    private val painter = ControlPainter(density)
    private val bg = Paint()
    private var glowKey = -1L

    private val frame = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!running) return
            val now = SystemClock.uptimeMillis()
            val v = engine.version
            if (v != lastVersion || engine.animating(now)) { lastVersion = v; invalidate() }
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); running = true; lastVersion = -1; Choreographer.getInstance().postFrameCallback(frame) }
    override fun onDetachedFromWindow() { running = false; Choreographer.getInstance().removeFrameCallback(frame); super.onDetachedFromWindow() }
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { engine.resize(w.toFloat(), h.toFloat()); lastVersion = -1 }

    override fun performClick(): Boolean { super.performClick(); return true }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        val now = SystemClock.uptimeMillis()
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> { val i = ev.actionIndex; engine.pointerDown(ev.getPointerId(i), ev.getX(i), ev.getY(i), now) }
            MotionEvent.ACTION_MOVE -> {
                // Batched historical points are skipped on purpose: only the newest position matters for a pad.
                for (i in 0 until ev.pointerCount) engine.pointerMove(ev.getPointerId(i), ev.getX(i), ev.getY(i), now)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> engine.pointerUp(ev.getPointerId(ev.actionIndex), now)
            MotionEvent.ACTION_CANCEL -> engine.releaseAll()
        }
        return true
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val l = engine.layout
        // Racing pedals glow the whole screen softly while they are pressed.
        var glow = 0f
        var tint = Palette.accent.toArgb()
        for (rc in engine.controls()) if (rc.c.type == "trigger" && rc.c.shape == "pedal" && engine.isVisible(rc.c) && rc.value > glow) {
            glow = rc.value
            tint = try { Color.parseColor(rc.c.color ?: "#A855F7") } catch (e: Exception) { tint }
        }
        if (glow > 0f) {
            val base = tint and 0x00FFFFFF
            val a = (glow * 70).toInt()
            // The gradient is rebuilt only when its strength, colour or the view height changes, not every frame.
            val key = (a.toLong() shl 40) xor (base.toLong() shl 8) xor h.toLong()
            if (key != glowKey) {
                glowKey = key
                bg.shader = android.graphics.LinearGradient(0f, 0f, 0f, h * 0.9f, (a shl 24) or base, base, android.graphics.Shader.TileMode.CLAMP)
            }
            c.drawRect(0f, 0f, w, h, bg)
        }
        for (rc in engine.controls()) if (engine.isVisible(rc.c)) painter.draw(c, l.defaults.opacity, rc.c, rc, w, h)
    }
}
