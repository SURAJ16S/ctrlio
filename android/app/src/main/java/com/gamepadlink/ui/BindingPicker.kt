package com.gamepadlink.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.gamepadlink.layout.Bindings
import com.gamepadlink.layout.Control
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

/** Plain-English name for a binding string such as "pad:a" or "key:lctrl". */
fun friendly(b: String): String {
    val kind = b.substringBefore(':'); val n = b.substringAfter(':')
    return when (kind) {
        "pad" -> when (n) {
            "a", "b", "x", "y" -> "${n.uppercase()} button"; "lb" -> "LB"; "rb" -> "RB"; "start" -> "Start"; "back" -> "Back"; "guide" -> "Guide"
            "ls" -> "Left stick press"; "rs" -> "Right stick press"; "up" -> "D-pad up"; "down" -> "D-pad down"; "left" -> "D-pad left"; "right" -> "D-pad right"
            else -> n
        }
        "axis" -> when (n) { "lt" -> "Left trigger"; "rt" -> "Right trigger"; "lx", "ly" -> "Left stick"; "rx", "ry" -> "Right stick"; else -> n }
        "mouse" -> when (n) { "left" -> "Left click"; "right" -> "Right click"; "middle" -> "Middle click"; "move" -> "Mouse movement"; "wheel" -> "Scroll wheel"; else -> n }
        "key" -> keyName(n)
        else -> b
    }
}

private fun keyName(n: String) = when (n) {
    "lctrl" -> "Ctrl"; "rctrl" -> "Right Ctrl"; "lshift" -> "Shift"; "rshift" -> "Right Shift"; "lalt" -> "Alt"; "ralt" -> "Right Alt"
    "lwin", "rwin" -> "Windows"; "space" -> "Space"; "enter" -> "Enter"; "esc" -> "Esc"; "tab" -> "Tab"; "backspace" -> "Backspace"; "delete" -> "Delete"
    "up" -> "↑"; "down" -> "↓"; "left" -> "←"; "right" -> "→"; "pageup" -> "Page up"; "pagedown" -> "Page down"; "home" -> "Home"; "end" -> "End"
    "capslock" -> "Caps lock"; "minus" -> "-"; "equals" -> "="; "comma" -> ","; "period" -> "."; "slash" -> "/"; "semicolon" -> ";"; "quote" -> "'"
    else -> if (n.length == 1) n.uppercase() else n.uppercase()
}

internal val GAMEPAD = listOf("pad:a", "pad:b", "pad:x", "pad:y", "pad:lb", "pad:rb", "pad:start", "pad:back", "pad:ls", "pad:rs", "pad:up", "pad:down", "pad:left", "pad:right")
internal val MODIFIERS = listOf("key:lctrl", "key:lshift", "key:lalt", "key:lwin")
internal val LETTERS = ('a'..'z').map { "key:$it" }
internal val DIGITS = ('0'..'9').map { "key:$it" }
internal val FKEYS = (1..12).map { "key:f$it" }
internal val SPECIAL = listOf("space", "enter", "esc", "tab", "backspace", "delete", "up", "down", "left", "right", "home", "end", "pageup", "pagedown").map { "key:$it" }
internal val MOUSE = listOf("mouse:left", "mouse:right", "mouse:middle")

private class Preset(val name: String, val map: Map<String, String>)
private fun presetsFor(type: String): List<Preset> = when (type) {
    "stick" -> listOf(
        Preset("Left stick (move)", mapOf("x" to "axis:lx", "y" to "axis:ly")),
        Preset("Right stick (look)", mapOf("x" to "axis:rx", "y" to "axis:ry")),
        Preset("W A S D keys", mapOf("up" to "key:w", "down" to "key:s", "left" to "key:a", "right" to "key:d")),
        Preset("Arrow keys", mapOf("up" to "key:up", "down" to "key:down", "left" to "key:left", "right" to "key:right")),
    )
    "dpad" -> listOf(
        Preset("Gamepad D-pad", mapOf("up" to "pad:up", "down" to "pad:down", "left" to "pad:left", "right" to "pad:right")),
        Preset("Arrow keys", mapOf("up" to "key:up", "down" to "key:down", "left" to "key:left", "right" to "key:right")),
        Preset("W A S D keys", mapOf("up" to "key:w", "down" to "key:s", "left" to "key:a", "right" to "key:d")),
    )
    "touchpad" -> listOf(
        Preset("Moves the mouse", mapOf("move" to "mouse:move")),
        Preset("Right stick (look)", mapOf("x" to "axis:rx", "y" to "axis:ry")),
        Preset("Left stick (move)", mapOf("x" to "axis:lx", "y" to "axis:ly")),
    )
    else -> emptyList()
}

private val BEHAVIOURS = listOf(
    Triple("hold", "Hold", "Pressed for as long as you touch it."),
    Triple("tap", "Quick tap", "One short press each time you touch it."),
    Triple("toggle", "On / off", "Tap once to turn on, tap again to turn off."),
    Triple("turbo", "Repeat", "Presses again and again while you hold it."),
    Triple("latch", "Sticky key", "For Ctrl, Shift, Alt: tap it, then press the next key."),
)

/**
 * "What should this control do?" without typing anything: pick from gamepad buttons, keyboard keys and mouse
 * clicks, shown in plain words. Typing raw bindings is still possible under Advanced.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ControlEditDialog(c: Control, onDismiss: () -> Unit, onSave: (Control) -> Unit) {
    var label by remember { mutableStateOf(c.label ?: "") }
    var chosen by remember { mutableStateOf(if (c.type == "button") c.bindList() else emptyList()) }
    var single by remember { mutableStateOf(c.bindList().firstOrNull() ?: "") } // trigger
    var map by remember { mutableStateOf(c.bindMap()) }
    var behavior by remember { mutableStateOf(c.behavior ?: "hold") }
    var turbo by remember { mutableStateOf((c.turboHz ?: 10f).toInt().toString()) }
    var tab by remember { mutableStateOf(if (chosen.any { it.startsWith("key:") }) 1 else if (chosen.any { it.startsWith("mouse:") }) 2 else 0) }
    var advanced by remember { mutableStateOf(false) }
    var raw by remember { mutableStateOf("") }
    var err by remember { mutableStateOf<String?>(null) }

    fun toggle(b: String) { chosen = if (b in chosen) chosen - b else chosen + b; err = null }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxWidth(0.86f).fillMaxHeight(0.94f).clip(RoundedCornerShape(20.dp)).background(Card)) {
            Text(
                when (c.type) { "button" -> "Edit button"; "stick" -> "Edit stick"; "dpad" -> "Edit D-pad"; "trigger" -> "Edit trigger"; "touchpad" -> "Edit touchpad"; else -> "Edit ${c.type}" },
                color = Ink, fontSize = 20.sp, modifier = Modifier.padding(start = 20.dp, top = 16.dp, end = 20.dp, bottom = 4.dp),
            )
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (c.type == "button" || c.type == "trigger" || c.type == "touchpad") {
                    OutlinedTextField(label, { label = it.take(12) }, label = { Text("Name on the button") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                }

                when (c.type) {
                    "button" -> {
                        Text("This button presses", color = Muted, fontSize = 12.sp)
                        if (chosen.isEmpty()) Text("Nothing yet. Pick below.", color = Warn, fontSize = 14.sp)
                        else FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            for (b in chosen) Chip(friendly(b) + "  ✕", on = true) { toggle(b) }
                        }
                        Text(if (chosen.size > 1) "Combo: all of these are pressed at the same moment when you touch the button." else "Tip: pick more than one to make a combo. They are all pressed together (A + B, Ctrl + C, Shift + click…).", color = Muted, fontSize = 12.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for ((i, t) in listOf("Gamepad", "Keyboard", "Mouse").withIndex()) Tab(t, tab == i, Modifier.weight(1f)) { tab = i }
                        }
                        when (tab) {
                            0 -> Picks(GAMEPAD, chosen, ::toggle)
                            1 -> {
                                Text("Modifiers", color = Muted, fontSize = 12.sp); Picks(MODIFIERS, chosen, ::toggle)
                                Text("Letters", color = Muted, fontSize = 12.sp); Picks(LETTERS, chosen, ::toggle)
                                Text("Numbers", color = Muted, fontSize = 12.sp); Picks(DIGITS, chosen, ::toggle)
                                Text("Special keys", color = Muted, fontSize = 12.sp); Picks(SPECIAL, chosen, ::toggle)
                                Text("Function keys", color = Muted, fontSize = 12.sp); Picks(FKEYS, chosen, ::toggle)
                            }
                            else -> Picks(MOUSE, chosen, ::toggle)
                        }
                        Text("How it presses", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            for ((id, name, _) in BEHAVIOURS) Chip(name, on = behavior == id) { behavior = id }
                        }
                        Text(BEHAVIOURS.first { it.first == behavior }.third, color = Muted, fontSize = 12.sp)
                        if (behavior == "turbo") OutlinedTextField(turbo, { turbo = it.filter(Char::isDigit).take(2) }, label = { Text("Presses per second (1-30)") }, singleLine = true)
                    }
                    "trigger" -> {
                        Text("This trigger acts as", color = Muted, fontSize = 12.sp)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Chip("Left trigger", single == "axis:lt") { single = "axis:lt" }
                            Chip("Right trigger", single == "axis:rt") { single = "axis:rt" }
                        }
                    }
                    "stick", "dpad", "touchpad" -> {
                        Text("Use it as", color = Muted, fontSize = 12.sp)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            for (p in presetsFor(c.type)) Chip(p.name, map == p.map) { map = p.map; err = null }
                        }
                    }
                    "scroll" -> Text("Scrolls the page on your PC. Nothing to set.", color = Muted, fontSize = 14.sp)
                    "gyro" -> Text("Turns tilt-to-aim on and off. Nothing to set.", color = Muted, fontSize = 14.sp)
                }

                if (c.type == "button" || c.type == "stick" || c.type == "dpad") {
                    Text(if (advanced) "▾ Advanced" else "▸ Advanced (type bindings)", color = Muted, fontSize = 12.sp, modifier = Modifier.clickable { advanced = !advanced; if (advanced) raw = if (c.type == "button") chosen.joinToString(", ") else map.entries.joinToString(", ") { "${it.key}=${it.value}" } }.padding(vertical = 4.dp))
                    if (advanced) OutlinedTextField(raw, { raw = it; err = null }, label = { Text(if (c.type == "button") "e.g. key:lctrl, key:c" else "e.g. up=key:w, down=key:s") }, modifier = Modifier.fillMaxWidth())
                }
                err?.let { Text(it, color = Bad, fontSize = 13.sp) }
            }
            Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                Box(Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onDismiss).padding(horizontal = 18.dp, vertical = 12.dp)) { Text("Cancel", color = Muted) }
                Box(Modifier.clip(RoundedCornerShape(12.dp)).background(Palette.accent).clickable {
                    // Advanced text wins when it is open and was edited.
                    var buttons = chosen; var m = map
                    if (advanced && raw.isNotBlank()) {
                        val parts = raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                        val bad = parts.map { if (c.type == "button") it else it.substringAfter('=', "") }.firstOrNull { Bindings.parse(it) == null }
                        if (bad != null) { err = "“$bad” is not a known binding."; return@clickable }
                        if (c.type == "button") buttons = parts else m = parts.associate { it.substringBefore('=') to it.substringAfter('=').trim() }
                    }
                    if (c.type == "button" && buttons.isEmpty()) { err = "Pick at least one thing for this button to press."; return@clickable }
                    val bind = when (c.type) {
                        "button" -> JsonArray(buttons.map { JsonPrimitive(it) })
                        "trigger" -> JsonPrimitive(single)
                        "stick", "dpad", "touchpad" -> buildJsonObject { for ((k, v) in m) put(k, JsonPrimitive(v)) }
                        else -> c.bind
                    }
                    val auto = c.label.isNullOrBlank() || c.label == "Btn" || c.label == "Key"
                    val lbl = label.ifBlank { null } ?: if (c.type == "button" && auto) buttons.firstOrNull()?.let { friendly(it).removeSuffix(" button").take(12) } else null
                    onSave(c.copy(label = lbl, bind = bind, behavior = if (c.type == "button") behavior.takeIf { it != "hold" } else c.behavior,
                        turboHz = if (behavior == "turbo") turbo.toFloatOrNull()?.coerceIn(1f, 30f) else c.turboHz))
                }.padding(horizontal = 22.dp, vertical = 12.dp)) { Text("Done", color = Palette.onAccent) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Picks(items: List<String>, chosen: List<String>, onToggle: (String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (b in items) Chip(friendly(b), on = b in chosen) { onToggle(b) }
    }
}

@Composable
internal fun Chip(text: String, on: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(10.dp)).background(if (on) Palette.accent else Palette.button).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = if (on) Palette.onAccent else Palette.buttonInk, fontSize = 13.sp) }
}

@Composable
internal fun Tab(text: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier.clip(RoundedCornerShape(10.dp)).background(if (on) Palette.accent else Color.Transparent).clickable(onClick = onClick).padding(vertical = 9.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = if (on) Palette.onAccent else Ink, fontSize = 14.sp) }
}
