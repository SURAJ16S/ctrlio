package com.gamepadlink.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.gamepadlink.layout.Control
import com.gamepadlink.layout.SeqItem
import com.gamepadlink.layout.Sequence

/** Build a one-tap sequence: press, wait, press... Used for macro controls. */
@Composable
fun SequenceDialog(c: Control, onDismiss: () -> Unit, onSave: (Control) -> Unit) {
    val parsed = remember { Sequence.fromSteps(c.steps) }
    var items by remember { mutableStateOf(parsed ?: emptyList()) }
    var custom by remember { mutableStateOf(parsed == null) }
    var label by remember { mutableStateOf(c.label ?: "") }
    var adding by remember { mutableStateOf<String?>(null) } // "press" | "hold"
    var picked by remember { mutableStateOf(listOf<String>()) }
    var holdMs by remember { mutableStateOf(500) }
    var tab by remember { mutableStateOf(0) }
    var err by remember { mutableStateOf<String?>(null) }

    fun move(i: Int, d: Int) { val j = i + d; if (j in items.indices) items = items.toMutableList().also { val t = it[i]; it[i] = it[j]; it[j] = t } }
    fun setWait(i: Int, ms: Int) { items = items.toMutableList().also { l -> l[i] = when (val x = l[i]) { is SeqItem.Wait -> SeqItem.Wait(ms); is SeqItem.Hold -> SeqItem.Hold(x.keys, ms); else -> x } } }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxWidth(0.88f).fillMaxHeight(0.94f).clip(RoundedCornerShape(20.dp)).background(Card)) {
            Text("Edit sequence", color = Ink, fontSize = 20.sp, modifier = Modifier.padding(start = 20.dp, top = 16.dp, end = 20.dp))
            Text("One tap runs these steps in order, then lets everything go. Use it for combos like “Ctrl + C, wait, Alt + Tab”.", color = Muted, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(label, { label = it.take(12) }, label = { Text("Name on the button") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                if (custom) {
                    Text("This sequence was made by hand in a file, so it cannot be shown as steps. Press Start fresh to build one here.", color = Warn, fontSize = 13.sp)
                    Box(Modifier.clip(RoundedCornerShape(10.dp)).background(Palette.button).clickable { custom = false; items = emptyList() }.padding(horizontal = 14.dp, vertical = 9.dp)) { Text("Start fresh", color = Palette.buttonInk, fontSize = 14.sp) }
                } else {
                    if (items.isEmpty()) Text("No steps yet. Add one below.", color = Warn, fontSize = 14.sp)
                    items.forEachIndexed { i, it ->
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(TileBg.copy(alpha = 0.5f)).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("${i + 1}", color = Muted, fontSize = 13.sp)
                            Text(Sequence.describe(it, ::friendly), color = Ink, fontSize = 14.sp, modifier = Modifier.weight(1f))
                            if (it is SeqItem.Wait || it is SeqItem.Hold) {
                                val ms = if (it is SeqItem.Wait) it.ms else (it as SeqItem.Hold).ms
                                Small("−") { setWait(i, (ms - if (ms > 1000) 250 else 50).coerceAtLeast(50)) }
                                Small("+") { setWait(i, (ms + if (ms >= 1000) 250 else 50).coerceAtMost(3000)) }
                            }
                            Small("↑") { move(i, -1) }; Small("↓") { move(i, 1) }
                            Small("✕") { items = items.filterIndexed { j, _ -> j != i } }
                        }
                    }
                    Text("Total ${Sequence.fmt(Sequence.totalMs(items))} · ${Sequence.stepCount(items)} of ${Sequence.MAX_STEPS} steps", color = Muted, fontSize = 12.sp)
                    if (adding == null) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Chip("+ Press", false) { adding = "press"; picked = emptyList() }
                            Chip("+ Hold", false) { adding = "hold"; picked = emptyList() }
                            Chip("+ Wait", false) { items = items + SeqItem.Wait(200) }
                        }
                    } else {
                        Text(if (adding == "press") "Pick what to press (several are pressed together)" else "Pick what to hold down", color = Muted, fontSize = 12.sp)
                        if (picked.isNotEmpty()) Text(picked.joinToString(" + ", transform = ::friendly), color = Palette.accent, fontSize = 14.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for ((i, t) in listOf("Gamepad", "Keyboard", "Mouse").withIndex()) Tab(t, tab == i, Modifier.weight(1f)) { tab = i }
                        }
                        val tog = { b: String -> picked = if (b in picked) picked - b else picked + b }
                        when (tab) {
                            0 -> Picks(GAMEPAD, picked, tog)
                            1 -> { Picks(MODIFIERS, picked, tog); Picks(SPECIAL, picked, tog); Picks(LETTERS, picked, tog); Picks(DIGITS, picked, tog); Picks(FKEYS, picked, tog) }
                            else -> Picks(MOUSE, picked, tog)
                        }
                        if (adding == "hold") Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Hold for ${Sequence.fmt(holdMs)}", color = Ink, fontSize = 14.sp)
                            Small("−") { holdMs = (holdMs - if (holdMs > 1000) 250 else 50).coerceAtLeast(50) }
                            Small("+") { holdMs = (holdMs + if (holdMs >= 1000) 250 else 50).coerceAtMost(3000) }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Chip("Add step", true) {
                                if (picked.isEmpty()) err = "Pick at least one key or button." else {
                                    items = items + if (adding == "press") SeqItem.Press(picked) else SeqItem.Hold(picked, holdMs)
                                    adding = null; err = null
                                }
                            }
                            Chip("Cancel", false) { adding = null; err = null }
                        }
                    }
                }
                err?.let { Text(it, color = Bad, fontSize = 13.sp) }
            }
            Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                Box(Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onDismiss).padding(horizontal = 18.dp, vertical = 12.dp)) { Text("Cancel", color = Muted) }
                Box(Modifier.clip(RoundedCornerShape(12.dp)).background(Palette.accent).clickable {
                    if (custom) { onSave(c.copy(label = label.ifBlank { null })); return@clickable }
                    when {
                        items.isEmpty() -> err = "Add at least one step."
                        Sequence.stepCount(items) > Sequence.MAX_STEPS -> err = "Too many steps. The most is ${Sequence.MAX_STEPS} (a hold counts as three)."
                        Sequence.totalMs(items) > Sequence.MAX_TOTAL_MS -> err = "Too long. A sequence can run for at most ${Sequence.MAX_TOTAL_MS / 1000} seconds."
                        else -> onSave(c.copy(label = label.ifBlank { null } ?: "Seq", steps = Sequence.toSteps(items), maxMs = Sequence.maxMs(items)))
                    }
                }.padding(horizontal = 22.dp, vertical = 12.dp)) { Text("Done", color = Palette.onAccent) }
            }
        }
    }
}

@Composable
private fun Small(t: String, onClick: () -> Unit) {
    Box(Modifier.clip(RoundedCornerShape(8.dp)).background(Palette.button).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 5.dp)) { Text(t, color = Palette.buttonInk, fontSize = 14.sp) }
}
