package com.gamepadlink.ui

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import com.gamepadlink.engine.RControl
import com.gamepadlink.engine.boxOf
import com.gamepadlink.layout.Control
import androidx.compose.ui.graphics.toArgb

/**
 * One look for every control, used by the play surface (live state) and the layout editor (rc = null),
 * so what you edit is exactly what you play. Pre-allocated paints: nothing is allocated per frame.
 */
class ControlPainter(private val density: Float) {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD) }
    private val tri = Path()
    private val rect = RectF()
    private val colorCache = HashMap<String, Int>()

    private fun color(s: String?, fallback: Int): Int = if (s == null) fallback else colorCache.getOrPut(s) { try { Color.parseColor(s) } catch (e: Exception) { fallback } }

    fun draw(c: Canvas, defOpacity: Float, ct: Control, rc: RControl?, sw: Float, sh: Float) {
        val b = boxOf(ct, sw, sh)
        val active = (rc?.isActive == true)
        val op = ct.opacity ?: defOpacity
        val cx = b.cx; val cy = b.cy
        if (ct.type == "wheel") { wheel(c, ct, rc, b); return }
        if (ct.type == "trigger" && ct.shape == "pedal") { pedal(c, ct, rc, b); return }
        if (ct.type == "button" && ct.style == "outline") { outlineButton(c, ct, rc, b); return }
        val stroke = 2.2f * density
        val surface = if (active) Palette.surfaceOn else color(ct.color, Palette.surface)

        when (ct.type) {
            "label" -> label(c, ct.label, cx, cy, b.w, b.h, Palette.text)
            "dpad" -> {
                // four arrow-shaped pads (rounded outer end, soft point towards the centre) that light up one by one
                val path = dpadPath(b.w)
                val angles = floatArrayOf(0f, 180f, 270f, 90f) // up, down, left, right
                val bits = intArrayOf(1, 2, 4, 8)
                for (i in 0 until 4) {
                    fill.color = if ((rc?.dir ?: 0) and bits[i] != 0) Palette.surfaceOn else color(ct.color, Palette.surface)
                    fill.alpha = 255
                    c.save(); c.translate(cx, cy); c.rotate(angles[i]); c.drawPath(path, fill); c.restore()
                }
            }
            "stick" -> {
                val floating = (ct.mode ?: "fixed") != "fixed"
                val bx = if (floating && ((rc?.pointer ?: -1) >= 0)) (rc?.cx ?: 0f) else cx
                val by = if (floating && ((rc?.pointer ?: -1) >= 0)) (rc?.cy ?: 0f) else cy
                val r = b.w / 2f
                fill.color = Palette.disc; fill.alpha = 255; c.drawCircle(bx, by, r, fill)
                ring.color = Palette.ring; ring.alpha = 255; ring.strokeWidth = stroke; c.drawCircle(bx, by, r - stroke / 2, ring)
                val kr = r * 0.49f
                val kx = bx + (rc?.sx ?: 0f) * (r - kr); val ky = by - (rc?.sy ?: 0f) * (r - kr)
                fill.color = if (active) Palette.surfaceOn else color(ct.color, Palette.surface); fill.alpha = 255; c.drawCircle(kx, ky, kr, fill)
            }
            "touchpad", "scroll" -> {
                rect.set(b.left, b.top, b.right, b.bottom)
                val cr = 28f * density / 2
                fill.color = Palette.disc; fill.alpha = 255; c.drawRoundRect(rect, cr, cr, fill)
                ring.color = color(ct.color, Palette.ring); ring.alpha = 255; ring.strokeWidth = stroke; c.drawRoundRect(rect, cr, cr, ring)
                label(c, ct.label, cx, cy, b.w, b.h, 0x66D7D0C6)
            }
            "gyro" -> {
                val r = b.w / 2f
                fill.color = Palette.gyroDisc; fill.alpha = 255; c.drawCircle(cx, cy, r, fill)
                ring.color = if (active) Palette.glyphOn else color(ct.color, Palette.ring); ring.alpha = 255; ring.strokeWidth = 2.4f * density; c.drawCircle(cx, cy, r - 1.2f * density, ring)
                val g = if (active) Palette.glyphOn else color(ct.color, Palette.glyph)
                ring.color = g; ring.strokeWidth = r * 0.17f
                val ar = r * 0.50f
                rect.set(cx - ar, cy - ar, cx + ar, cy + ar)
                c.drawArc(rect, 230f, -285f, false, ring)
                fill.color = g; c.drawCircle(cx, cy, r * 0.13f, fill)
                // arrow head at the end of the arc
                val ang = Math.toRadians(-55.0); val ex = cx + ar * Math.cos(ang).toFloat(); val ey = cy + ar * Math.sin(ang).toFloat()
                tri.reset(); tri.moveTo(ex + r * 0.30f, ey + r * 0.02f); tri.lineTo(ex - r * 0.20f, ey - r * 0.22f); tri.lineTo(ex - r * 0.16f, ey + r * 0.26f); tri.close()
                c.drawPath(tri, fill)
            }
            else -> { // button, trigger, macro, page_switch: flat fill, dark bold caption
                val on = active || (ct.type == "trigger" && (rc?.value ?: 0f) > 0f)
                fill.color = if (on) Palette.surfaceOn else surface
                fill.alpha = (op * 255).toInt().coerceIn(60, 255)
                if (ct.isRound) {
                    c.drawCircle(cx, cy, b.w / 2f, fill)
                    if (ct.type == "gyro") { ring.color = Palette.ring; ring.alpha = 255; ring.strokeWidth = 3f * density; c.drawCircle(cx, cy, b.w / 2f - 2f * density, ring) }
                }
                else {
                    rect.set(b.left, b.top, b.right, b.bottom)
                    val cr = if (ct.shape == "rect") 4f * density else minOf(b.w, b.h) * 0.3f
                    c.drawRoundRect(rect, cr, cr, fill)
                    if (ct.type == "trigger" && ct.mode == "analog" && (rc?.value ?: 0f) > 0f) {
                        fill.color = Palette.surfaceOn; fill.alpha = 255
                        c.save(); c.clipRect(b.left, b.bottom - b.h * (rc?.value ?: 0f), b.right, b.bottom)
                        c.drawRoundRect(rect, cr, cr, fill); c.restore()
                    }
                }
                val cap = if (ct.color != null && !on) { if (Color.luminance(surface) > 0.55f) 0xFF14171C.toInt() else 0xFFFFFFFF.toInt() } else Palette.caption
                label(c, ct.label ?: if (ct.type == "page_switch") "Page" else null, cx, cy, b.w, b.h, cap)
            }
        }
    }

    private val dark = 0xFF050507.toInt()
    private val edge = 0xFF34343B.toInt()
    private val soft = 0xFFB7B7C0.toInt()

    /** Racing look: near-black pill with a thin ring; lights up in the layout colour while pressed. */
    private fun outlineButton(c: Canvas, ct: Control, rc: RControl?, b: com.gamepadlink.engine.Box) {
        val on = rc?.isActive == true
        val col = color(ct.color, Palette.accent.toArgb())
        rect.set(b.left, b.top, b.right, b.bottom)
        val cr = if (ct.isRound) b.w / 2f else minOf(b.w, b.h) / 2f
        fill.shader = null
        fill.color = if (on) (col and 0x00FFFFFF) or 0x40000000 else dark; fill.alpha = if (on) 90 else 255
        c.drawRoundRect(rect, cr, cr, fill)
        ring.color = if (on) col else edge; ring.alpha = 255; ring.strokeWidth = 2f * density
        rect.inset(density, density)
        c.drawRoundRect(rect, cr, cr, ring)
        val g = if (on) 0xFFFFFFFF.toInt() else soft
        if (ct.icon != null) glyph(c, ct.icon, b.cx, b.cy, minOf(b.w, b.h), g) else label(c, ct.label, b.cx, b.cy, b.w, b.h, g)
    }

    /** Pedal: tall outlined pill that fills from the bottom with a level line and a 0-100 read-out. */
    private fun pedal(c: Canvas, ct: Control, rc: RControl?, b: com.gamepadlink.engine.Box) {
        val v = (rc?.value ?: 0f).coerceIn(0f, 1f)
        val col = color(ct.color, Palette.accent.toArgb())
        rect.set(b.left, b.top, b.right, b.bottom)
        val cr = b.w / 2f
        fill.shader = null; fill.color = dark; fill.alpha = 255
        c.drawRoundRect(rect, cr, cr, fill)
        if (v > 0f) {
            val top = b.bottom - b.h * v
            c.save(); c.clipRect(b.left, top, b.right, b.bottom)
            fill.shader = android.graphics.LinearGradient(0f, b.bottom, 0f, b.top, lighten(col), col and 0xFFFFFFFF.toInt(), android.graphics.Shader.TileMode.CLAMP)
            c.drawRoundRect(rect, cr, cr, fill)
            fill.shader = null
            c.restore()
            ring.color = 0xFFFFFFFF.toInt(); ring.alpha = 255; ring.strokeWidth = 2.5f * density
            c.drawLine(b.left + cr * 0.25f, top, b.right - cr * 0.25f, top, ring)
        }
        ring.color = if (v > 0f) col else edge; ring.alpha = 255; ring.strokeWidth = 2f * density
        rect.inset(density, density)
        c.drawRoundRect(rect, cr, cr, ring)
        text.color = if (v > 0.02f) 0xFFFFFFFF.toInt() else 0xFFA0A0A8.toInt()
        text.letterSpacing = 0.18f
        text.textSize = (b.w * 0.108f).coerceAtLeast(8f * density)
        c.drawText(ct.label ?: "", b.cx, b.top + b.h * 0.115f, text)
        text.letterSpacing = 0f
        text.textSize = b.w * 0.30f
        text.color = if (v > 0.02f) 0xFFFFFFFF.toInt() else 0xFF707078.toInt()
        c.drawText(Math.round(v * 100f).toString(), b.cx, b.top + b.h * 0.115f + b.w * 0.45f, text)
    }

    private fun lighten(col: Int): Int {
        fun m(x: Int) = (x + (255 - x) * 0.22f).toInt()
        return Color.rgb(m(Color.red(col)), m(Color.green(col)), m(Color.blue(col)))
    }

    /** Steering arc: a half circle with a knob that follows the phone's tilt and the angle in the middle. */
    private fun wheel(c: Canvas, ct: Control, rc: RControl?, b: com.gamepadlink.engine.Box) {
        val deg = rc?.value ?: 0f
        val range = (ct.range ?: 90f).coerceIn(20f, 180f)
        val sw = b.w * 0.075f
        val r = b.w * 0.46f
        val cx = b.cx; val cy = b.bottom - sw / 2f
        ring.strokeCap = Paint.Cap.ROUND; ring.strokeWidth = sw; ring.color = 0xFF2A2A30.toInt(); ring.alpha = 255
        rect.set(cx - r, cy - r, cx + r, cy + r)
        c.drawArc(rect, 180f, 180f, false, ring)
        val phi = (deg / range).coerceIn(-1f, 1f) * 90f
        val col = color(ct.color, Palette.accent.toArgb())
        if (kotlin.math.abs(phi) > 0.5f) {   // lit part of the arc from the top to the knob
            ring.color = col; c.drawArc(rect, 270f, phi, false, ring)
        }
        ring.strokeCap = Paint.Cap.BUTT
        val a = Math.toRadians(phi.toDouble())
        val kx = cx + r * Math.sin(a).toFloat(); val ky = cy - r * Math.cos(a).toFloat()
        c.save(); c.rotate(phi, kx, ky)
        fill.shader = null; fill.color = 0xFFFFFFFF.toInt(); fill.alpha = 255
        rect.set(kx - sw * 0.95f, ky - sw * 0.62f, kx + sw * 0.95f, ky + sw * 0.62f)
        c.drawRoundRect(rect, sw * 0.62f, sw * 0.62f, fill)
        c.restore()
        ring.color = 0xFF70707A.toInt(); ring.strokeWidth = 1.5f * density
        c.drawLine(cx, cy - r - sw * 0.9f, cx, cy - r + sw * 0.9f, ring)
        text.color = 0xFFFFFFFF.toInt(); text.letterSpacing = 0f
        text.textSize = r * 0.62f
        val n = Math.round(kotlin.math.abs(deg)).toString()
        c.drawText(n, cx - r * 0.06f, cy - r * 0.18f, text)
        val nw = text.measureText(n)
        text.textSize = r * 0.34f; text.color = 0xFFFFFFFF.toInt()
        c.drawText("°", cx - r * 0.06f + nw / 2f + r * 0.14f, cy - r * 0.18f - r * 0.30f, text)
        text.textSize = r * 0.16f; text.color = 0xFF9A9AA4.toInt()
        c.drawText(if (deg < -0.5f) "L" else if (deg > 0.5f) "R" else "", cx - r * 0.06f + nw / 2f + r * 0.11f, cy - r * 0.16f, text)
    }

    /** Small line icons for the racing buttons, drawn as shapes so they stay crisp at any size. */
    private fun glyph(c: Canvas, name: String, cx: Float, cy: Float, d: Float, col: Int) {
        ring.color = col; ring.alpha = 255; ring.strokeWidth = d * 0.065f; ring.strokeCap = Paint.Cap.ROUND; ring.strokeJoin = Paint.Join.ROUND
        fill.shader = null; fill.color = col; fill.alpha = 255
        val u = d * 0.5f
        when (name) {
            "lights" -> {
                rect.set(cx - u * 0.62f, cy - u * 0.42f, cx + u * 0.02f, cy + u * 0.42f)
                c.drawArc(rect, 90f, 180f, false, ring)
                c.drawLine(cx - u * 0.30f, cy - u * 0.42f, cx - u * 0.30f, cy + u * 0.42f, ring)
                for (i in -1..1) c.drawLine(cx + u * 0.16f, cy + i * u * 0.26f, cx + u * 0.64f, cy + i * u * 0.26f, ring)
            }
            "horn" -> {
                tri.reset(); tri.moveTo(cx - u * 0.62f, cy - u * 0.16f); tri.lineTo(cx - u * 0.30f, cy - u * 0.16f); tri.lineTo(cx + u * 0.08f, cy - u * 0.48f)
                tri.lineTo(cx + u * 0.08f, cy + u * 0.48f); tri.lineTo(cx - u * 0.30f, cy + u * 0.16f); tri.lineTo(cx - u * 0.62f, cy + u * 0.16f); tri.close()
                ring.style = Paint.Style.STROKE; c.drawPath(tri, ring)
                for (k in 1..2) { val rr = u * (0.25f + 0.2f * k); rect.set(cx + u * 0.08f - rr, cy - rr, cx + u * 0.08f + rr, cy + rr); c.drawArc(rect, -35f, 70f, false, ring) }
            }
            "rewind" -> {   // two left-pointing triangles, like a rewind control
                for (k in 0..1) {
                    val x0 = cx + (k - 1) * u * 0.55f + u * 0.12f
                    tri.reset(); tri.moveTo(x0 + u * 0.5f, cy - u * 0.42f); tri.lineTo(x0 - u * 0.1f, cy); tri.lineTo(x0 + u * 0.5f, cy + u * 0.42f); tri.close()
                    c.drawPath(tri, fill)
                }
            }
            "cam" -> {
                c.drawCircle(cx, cy, u * 0.62f, ring)
                ring.strokeWidth = d * 0.1f
                c.drawCircle(cx, cy, u * 0.30f, ring)
            }
            "menu" -> {
                for (i in 0 until 8) { c.save(); c.rotate(i * 45f, cx, cy); c.drawLine(cx, cy - u * 0.70f, cx, cy - u * 0.50f, ring); c.restore() }
                c.drawCircle(cx, cy, u * 0.36f, ring); c.drawCircle(cx, cy, u * 0.50f, ring)
            }
        }
        ring.strokeCap = Paint.Cap.BUTT; ring.strokeJoin = Paint.Join.MITER
    }

    /** Back arrow / play triangle, drawn as shapes so they match the reference's weight at any size. */
    private fun symbol(c: Canvas, s: String, cx: Float, cy: Float, d: Float, col: Int) {
        ring.color = col; ring.alpha = 255; ring.strokeJoin = Paint.Join.ROUND; ring.strokeCap = Paint.Cap.ROUND
        fill.color = col; fill.alpha = 255
        if (s == "←") {
            ring.strokeWidth = d * 0.085f
            val l = d * 0.27f; val h = d * 0.17f
            c.drawLine(cx - l, cy, cx + l, cy, ring)
            c.drawLine(cx - l, cy, cx - l + h, cy - h, ring); c.drawLine(cx - l, cy, cx - l + h, cy + h, ring)
        } else {
            val r = d * 0.21f
            tri.reset(); tri.moveTo(cx - r * 0.7f, cy - r); tri.lineTo(cx + r, cy); tri.lineTo(cx - r * 0.7f, cy + r); tri.close()
            ring.strokeWidth = d * 0.06f
            c.drawPath(tri, fill); ring.style = Paint.Style.FILL_AND_STROKE; c.drawPath(tri, ring); ring.style = Paint.Style.STROKE
        }
        ring.strokeJoin = Paint.Join.MITER; ring.strokeCap = Paint.Cap.BUTT
    }

    private val dpadPaths = HashMap<Int, Path>()

    /** The "up" pad around the origin for a d-pad of total width [w]; the other pads are this path rotated. */
    private fun dpadPath(w: Float): Path = dpadPaths.getOrPut(w.toInt()) {
        val a = 0.2125f * w; val top = -0.5f * w; val cr = 0.08f * w
        Path().apply {
            moveTo(-a, top + cr); quadTo(-a, top, -a + cr, top)
            lineTo(a - cr, top); quadTo(a, top, a, top + cr)
            lineTo(a, -0.32f * w)
            quadTo(a, -0.205f * w, a - 0.075f * w, -0.17f * w)   // soft shoulder
            lineTo(0.08f * w, -0.115f * w)
            quadTo(0f, -0.075f * w, -0.075f * w, -0.118f * w)    // rounded point towards the centre
            lineTo(-a + 0.075f * w, -0.17f * w)
            quadTo(-a, -0.205f * w, -a, -0.32f * w)
            close()
        }
    }

    private fun label(c: Canvas, s: String?, cx: Float, cy: Float, w: Float, h: Float, col: Int) {
        if (s.isNullOrEmpty()) return
        if (s == "←" || s == "▶") { symbol(c, s, cx, cy, minOf(w, h), col); return }
        // Fit the caption inside the control: start from a size proportional to the control, then shrink to the width.
        var size = (minOf(w, h) * 0.56f).coerceIn(9f * density, 60f * density)
        text.textSize = size
        val avail = w * 0.82f
        val tw = text.measureText(s)
        if (tw > avail) size = (size * avail / tw).coerceAtLeast(8f * density)
        text.textSize = size
        text.color = col
        c.drawText(s, cx, cy - (text.descent() + text.ascent()) / 2f, text)
    }

}

/** Parse "#RRGGBB"; used for the editor's colour swatches. */
fun parseColor(s: String?, fallback: androidx.compose.ui.graphics.Color): androidx.compose.ui.graphics.Color = try {
    if (s == null) fallback else androidx.compose.ui.graphics.Color(android.graphics.Color.parseColor(s))
} catch (e: Exception) {
    fallback
}
