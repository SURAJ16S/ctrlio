package com.gamepadlink.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp

/** Line icons for the dashboard tiles, drawn in code so they are crisp at any size and follow the theme. */
@Composable
fun ToolIcon(layoutId: String, tint: Color, size: Dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) {
        val u = this.size.minDimension
        val st = Stroke(width = u * 0.055f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        when (layoutId) {
            "preset-xbox", "preset-xbox2" -> gamepad(tint, st, u)
            "preset-keyboard" -> keyboard(tint, st, u)
            "preset-touchpad" -> touchpad(tint, st, u)
            "preset-slides" -> present(tint, st, u)
            else -> custom(tint, st, u)
        }
    }
}

private fun DrawScope.gamepad(c: Color, st: Stroke, u: Float) {
    val p = Path().apply {
        moveTo(u * .22f, u * .30f); lineTo(u * .78f, u * .30f)
        cubicTo(u * .90f, u * .30f, u * .97f, u * .45f, u * .93f, u * .66f)
        cubicTo(u * .90f, u * .80f, u * .80f, u * .82f, u * .72f, u * .72f)
        lineTo(u * .66f, u * .64f); lineTo(u * .34f, u * .64f); lineTo(u * .28f, u * .72f)
        cubicTo(u * .20f, u * .82f, u * .10f, u * .80f, u * .07f, u * .66f)
        cubicTo(u * .03f, u * .45f, u * .10f, u * .30f, u * .22f, u * .30f)
        close()
    }
    drawPath(p, c, style = st)
    drawLine(c, Offset(u * .28f, u * .42f), Offset(u * .28f, u * .56f), st.width, StrokeCap.Round)
    drawLine(c, Offset(u * .21f, u * .49f), Offset(u * .35f, u * .49f), st.width, StrokeCap.Round)
    drawCircle(c, u * .035f, Offset(u * .70f, u * .43f)); drawCircle(c, u * .035f, Offset(u * .77f, u * .51f))
}

private fun DrawScope.keyboard(c: Color, st: Stroke, u: Float) {
    drawRoundRect(c, Offset(u * .06f, u * .24f), Size(u * .88f, u * .52f), CornerRadius(u * .08f), st)
    for (row in 0..1) for (i in 0..4) drawCircle(c, u * .025f, Offset(u * (.20f + i * .15f), u * (.38f + row * .11f)))
    drawLine(c, Offset(u * .28f, u * .65f), Offset(u * .72f, u * .65f), st.width, StrokeCap.Round)
}

private fun DrawScope.touchpad(c: Color, st: Stroke, u: Float) {
    drawRoundRect(c, Offset(u * .12f, u * .16f), Size(u * .76f, u * .68f), CornerRadius(u * .10f), st)
    drawLine(c, Offset(u * .12f, u * .64f), Offset(u * .88f, u * .64f), st.width, StrokeCap.Round)
    drawLine(c, Offset(u * .50f, u * .64f), Offset(u * .50f, u * .84f), st.width, StrokeCap.Round)
    drawCircle(c, u * .045f, Offset(u * .50f, u * .40f))
    drawCircle(c, u * .12f, Offset(u * .50f, u * .40f), style = Stroke(st.width * .6f))
}

private fun DrawScope.present(c: Color, st: Stroke, u: Float) {
    drawRoundRect(c, Offset(u * .08f, u * .17f), Size(u * .84f, u * .54f), CornerRadius(u * .06f), st)
    val tri = Path().apply { moveTo(u * .43f, u * .31f); lineTo(u * .60f, u * .44f); lineTo(u * .43f, u * .57f); close() }
    drawPath(tri, c, style = st)
    drawLine(c, Offset(u * .50f, u * .71f), Offset(u * .50f, u * .84f), st.width, StrokeCap.Round)
    drawLine(c, Offset(u * .34f, u * .84f), Offset(u * .66f, u * .84f), st.width, StrokeCap.Round)
}

private fun DrawScope.custom(c: Color, st: Stroke, u: Float) {
    val r = CornerRadius(u * .06f)
    drawRoundRect(c, Offset(u * .14f, u * .14f), Size(u * .30f, u * .30f), r, st)
    drawRoundRect(c, Offset(u * .56f, u * .14f), Size(u * .30f, u * .30f), r, st)
    drawRoundRect(c, Offset(u * .14f, u * .56f), Size(u * .30f, u * .30f), r, st)
    drawCircle(c, u * .15f, Offset(u * .71f, u * .71f), style = st)
}
