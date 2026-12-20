package com.gamepadlink.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gamepadlink.net.Roster

/** One colour per player slot (the first four match the ring of light on an Xbox pad). */
val PlayerColors = listOf(
    Color(0xFF43A047), Color(0xFFE53935), Color(0xFF1E88E5), Color(0xFFFDD835),
    Color(0xFFFB8C00), Color(0xFF8E24AA), Color(0xFF00ACC1), Color(0xFFEC407A),
)
fun playerColor(slot: Int) = PlayerColors[slot % PlayerColors.size]

/**
 * Your player number plus a live picture of the room, read from the PC: the ring has one segment per slot the PC allows,
 * lit in that player's colour when someone is in it, dark when it is free. Your own segment is drawn thicker with a white edge.
 * Slots 5 and up are keyboard and mouse only (Windows has four gamepads).
 */
@Composable
fun PlayerBadge(slot: Int, roster: Roster, modifier: Modifier = Modifier) {
    val known = roster.max > 0 // an older PC server does not report the room, so do not guess a size
    val max = if (known) maxOf(roster.max, slot + 1).coerceAtMost(16) else 4
    val taken = roster.players or (1 shl slot) // this phone is always in the room, even before the first report
    val count = Integer.bitCount(taken)
    Row(
        modifier.background(Color(0xD9000000), RoundedCornerShape(50)).padding(start = 7.dp, end = 11.dp, top = 5.dp, bottom = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Canvas(Modifier.size(24.dp)) {
            val w = 3.dp.toPx(); val pad = w
            val box = Size(size.width - 2 * pad, size.height - 2 * pad)
            val gap = if (max > 8) 8f else 14f
            val sweep = 360f / max - gap
            for (i in 0 until max) {
                if (!known && i != slot) continue
                val start = -90f + i * 360f / max + gap / 2
                val on = taken shr i and 1 == 1
                val c = if (on) playerColor(i) else Color(0x33FFFFFF)
                if (i == slot) drawArc(Color.White, start - 3f, sweep + 6f, false, Offset(pad - 1.dp.toPx(), pad - 1.dp.toPx()), Size(box.width + 2.dp.toPx(), box.height + 2.dp.toPx()), style = Stroke(w + 2.dp.toPx(), cap = StrokeCap.Butt))
                drawArc(c, start, sweep, false, Offset(pad, pad), box, style = Stroke(w, cap = StrokeCap.Butt))
            }
        }
        Column(Modifier.padding(start = 7.dp)) {
            Text("Player ${slot + 1}", color = playerColor(slot), fontSize = 12.sp, maxLines = 1)
            val sub = (if (known) "$count/$max here" else "") + (if (slot >= 4) (if (known) " · " else "") + "keys only" else "")
            if (sub.isNotEmpty()) Text(sub, color = Color(0xCCFFFFFF), fontSize = 9.sp, maxLines = 1)
        }
    }
}
