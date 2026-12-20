package com.gamepadlink.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The maker's details. Edit these four lines and rebuild; nothing else needs to change.
 * Money goes straight from the supporter's own UPI app to [UPI_ID]. There is no payment server,
 * no account and no tracking: Ctrlio only hands a standard upi:// link to the phone.
 */
object Maker {
    const val NAME = "Suraj Bagul"
    const val GITHUB = "SURAJ16S"
    const val LINKEDIN = "https://www.linkedin.com/in/suraj-bagul-24o3/"
    const val UPI_ID = "8149196845@ybl"
    const val EMAIL = "surajbagul240305@gmail.com"
}

private class Cup(val kind: Int, val name: String, val note: String, val rupees: Int)

private val CUPS = listOf(
    Cup(0, "Simple chai", "A quick cup to keep me going", 10),
    Cup(1, "Chai and bun maska", "Soft bun, butter, hot chai", 35),
    Cup(2, "Complete breakfast", "The full spread", 100),
)

@Composable
fun SupportSections(toast: (String) -> Unit) {
    val ctx = LocalContext.current
    var pick by remember { mutableStateOf(1) }

    fun open(uri: String): Boolean = try {
        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(uri)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true
    } catch (e: Exception) { false }

    fun pay() {
        val c = CUPS[pick]
        if (Maker.UPI_ID.isBlank()) { toast("Tea jar is not set up yet."); return }
        val uri = Uri.Builder().scheme("upi").authority("pay")
            .appendQueryParameter("pa", Maker.UPI_ID).appendQueryParameter("pn", Maker.NAME)
            .appendQueryParameter("am", c.rupees.toString()).appendQueryParameter("cu", "INR")
            .appendQueryParameter("tn", "Ctrlio: ${c.name}").build().toString()
        if (!open(uri)) toast("No UPI app found on this phone.")
    }

    Section("Buy me a chai") {
        Text("Ctrlio is free, with no ads. If it helps you, a chai keeps it going. Payment goes straight to me from your own UPI app, with no middleman.", color = Muted, fontSize = 13.sp)
        CUPS.forEachIndexed { i, c ->
            val on = i == pick
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                    .border(1.5.dp, if (on) Palette.accent else Palette.hair, RoundedCornerShape(14.dp))
                    .background(if (on) Palette.accent.copy(alpha = 0.12f) else TileBg.copy(alpha = 0.4f))
                    .clickable { pick = i }.padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ChaiArt(c.kind, Modifier.size(46.dp))
                Column(Modifier.weight(1f)) {
                    Text(c.name, color = Ink, fontSize = 15.sp)
                    Text(c.note, color = Muted, fontSize = 12.sp)
                }
                Text("₹${c.rupees}", color = if (on) Palette.accent else Ink, fontSize = 16.sp)
            }
        }
        FlatButton("Pay ₹${CUPS[pick].rupees} with UPI", Modifier.fillMaxWidth()) { pay() }
    }

    Section("Made by ${Maker.NAME}") {
        Text("Built and maintained by one person. Source code, ideas and bug reports are welcome.", color = Muted, fontSize = 13.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FlatButton("GitHub", Modifier.weight(1f)) { open("https://github.com/${Maker.GITHUB}") }
            FlatButton("LinkedIn", Modifier.weight(1f)) { open(Maker.LINKEDIN) }
        }
        FlatButton("Report an issue", Modifier.fillMaxWidth()) {
            val mail = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:")).apply {
                putExtra(Intent.EXTRA_EMAIL, arrayOf(Maker.EMAIL))
                putExtra(Intent.EXTRA_SUBJECT, "Ctrlio: issue report")
                putExtra(Intent.EXTRA_TEXT, "What happened?\n\nWhat did you expect?\n\n(Nothing about your phone is attached. Add details only if you want to.)")
            }
            try { ctx.startActivity(mail) } catch (e: Exception) { toast("No email app found. Write to ${Maker.EMAIL}") }
        }
    }
}

/** Hand-drawn chai pictures: thick dark outline, flat warm colours. */
@Composable
fun ChaiArt(kind: Int, modifier: Modifier) = Canvas(modifier) {
    val u = size.minDimension / 48f
    val ink = Color(0xFF1B0F0A); val amber = Color(0xFFD98324); val cream = Color(0xFFFFF3D6)
    val red = Color(0xFFC1121F); val bun = Color(0xFFE8B66B); val butter = Color(0xFFFFD54A)
    val st = Stroke(width = 2.2f * u, join = StrokeJoin.Round, cap = StrokeCap.Round)
    fun p(vararg xy: Float) = Path().apply { moveTo(xy[0] * u, xy[1] * u); for (i in 2 until xy.size step 2) lineTo(xy[i] * u, xy[i + 1] * u); close() }
    fun glass(cx: Float, top: Float, w: Float, h: Float) {
        val path = p(cx - w / 2, top, cx + w / 2, top, cx + w / 2 - 2, top + h, cx - w / 2 + 2, top + h)
        drawPath(path, cream); 
        drawPath(p(cx - w / 2 + 0.7f, top + 4, cx + w / 2 - 0.7f, top + 4, cx + w / 2 - 2.2f, top + h - 0.8f, cx - w / 2 + 2.2f, top + h - 0.8f), amber)
        drawPath(path, ink, style = st)
        drawOval(red, Offset((cx - w / 2 - 3) * u, (top + h - 1.5f) * u), Size((w + 6) * u, 5 * u))
        drawOval(ink, Offset((cx - w / 2 - 3) * u, (top + h - 1.5f) * u), Size((w + 6) * u, 5 * u), style = Stroke(1.6f * u))
    }
    fun steam(x: Float, y: Float) { for (d in listOf(0f, 4f)) drawLine(ink.copy(alpha = 0.55f), Offset((x + d) * u, y * u), Offset((x + d + 1.5f) * u, (y - 5) * u), 1.6f * u, StrokeCap.Round) }
    when (kind) {
        0 -> { glass(24f, 15f, 17f, 22f); steam(19f, 11f) }
        1 -> {
            glass(32f, 17f, 14f, 19f); steam(28f, 13f)
            drawArc(bun, 180f, 180f, true, Offset(2 * u, 22 * u), Size(22 * u, 18 * u))
            drawRect(bun, Offset(2 * u, 31 * u), Size(22 * u, 6 * u))
            drawArc(ink, 180f, 180f, false, Offset(2 * u, 22 * u), Size(22 * u, 18 * u), style = st)
            drawRoundRect(butter, Offset(8 * u, 25 * u), Size(9 * u, 5 * u), CornerRadius(1.2f * u)); drawRoundRect(ink, Offset(8 * u, 25 * u), Size(9 * u, 5 * u), CornerRadius(1.2f * u), style = Stroke(1.4f * u))
            drawLine(ink, Offset(2 * u, 37 * u), Offset(24 * u, 37 * u), 2.2f * u, StrokeCap.Round)
        }
        else -> {
            drawCircle(cream, 16 * u, Offset(18 * u, 28 * u)); drawCircle(ink, 16 * u, Offset(18 * u, 28 * u), style = st)
            drawCircle(Color.White, 6 * u, Offset(13 * u, 26 * u)); drawCircle(butter, 3 * u, Offset(13 * u, 26 * u)); drawCircle(ink, 6 * u, Offset(13 * u, 26 * u), style = Stroke(1.5f * u))
            drawRoundRect(bun, Offset(20 * u, 24 * u), Size(10 * u, 10 * u), CornerRadius(2 * u)); drawRoundRect(ink, Offset(20 * u, 24 * u), Size(10 * u, 10 * u), CornerRadius(2 * u), style = Stroke(1.6f * u))
            glass(38f, 16f, 11f, 16f); steam(34f, 12f)
        }
    }
}
