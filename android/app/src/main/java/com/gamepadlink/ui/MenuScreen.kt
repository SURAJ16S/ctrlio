package com.gamepadlink.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gamepadlink.data.SavedServer

/** Everything the dashboard's menu button offers, as a real page instead of a dialog. */
@Composable
fun MenuContent(
    saved: List<SavedServer>,
    activeKey: String?,
    busy: Boolean,
    haptics: Boolean,
    deviceName: String,
    onHaptics: (Boolean) -> Unit,
    pointerSpeed: Float,
    onPointerSpeed: (Float) -> Unit,
    theme: String,
    onTheme: (String) -> Unit,
    onDeviceName: (String) -> Unit,
    onQuick: () -> Unit,
    onQr: () -> Unit,
    onAddress: () -> Unit,
    onLayouts: () -> Unit,
    onForget: (SavedServer) -> Unit,
    onToast: (String) -> Unit,
    storage: com.gamepadlink.data.Storage,
) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        run {
            Section("Connection") {
                FlatButton(if (busy) "Searching…" else "Find my PC", Modifier.fillMaxWidth()) { if (!busy) onQuick() }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FlatButton("Pair by QR", Modifier.weight(1f), onClick = onQr)
                    FlatButton("By address", Modifier.weight(1f), onClick = onAddress)
                }
            }

            Section("Paired computers") {
                if (saved.isEmpty()) Text("None yet. Open Pair in the server on your PC, then tap Find my PC or scan its QR code.", color = Muted, fontSize = 13.sp)
                for (s in saved) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(s.name + if (s.pubkey == activeKey) "  ·  linked" else "", color = Ink, fontSize = 16.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        Text("${s.host}:${s.port}", color = Muted, fontSize = 12.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    }
                    Box(Modifier.clip(RoundedCornerShape(10.dp)).background(Color(0x33EF5350)).clickable { onForget(s) }.padding(horizontal = 14.dp, vertical = 8.dp)) { Text("Forget", color = Bad, fontSize = 14.sp, maxLines = 1) }
                }
            }

            Section("Controls") {
                FlatButton("Edit layouts", Modifier.fillMaxWidth(), onClick = onLayouts)
                Text("Copy any layout, move and resize controls, change what each one presses.", color = Muted, fontSize = 12.sp)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Vibration", color = Ink, fontSize = 16.sp)
                        Text("A short tick on every press and rumble from games.", color = Muted, fontSize = 12.sp)
                    }
                    Switch(haptics, onHaptics)
                }
            }

            Section("Mouse") {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Pointer speed", color = Ink, fontSize = 16.sp, modifier = Modifier.weight(1f))
                    Text("%.1fx".format(pointerSpeed), color = Muted, fontSize = 14.sp)
                }
                Slider(pointerSpeed, onPointerSpeed, valueRange = 0.4f..2f)
                Text("Slower is more precise. Moving your finger quickly always speeds the pointer up a little.", color = Muted, fontSize = 12.sp)
            }

            Section("Appearance") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((id, label) in listOf("minimal" to "Minimal", "classic" to "Classic grey")) {
                        val on = theme == id
                        Box(
                            Modifier.weight(1f).background(if (on) Palette.accent else Palette.button, RoundedCornerShape(12.dp)).clickable { onTheme(id) }.padding(vertical = 12.dp),
                            contentAlignment = Alignment.Center,
                        ) { Text(label, color = if (on) Palette.onAccent else Palette.buttonInk, fontSize = 15.sp) }
                    }
                }
            }

            Section("Tilt aiming") {
                val ctx = androidx.compose.ui.platform.LocalContext.current
                var g by remember { mutableStateOf(storage.gyro()) }
                var calibrating by remember { mutableStateOf(false) }
                fun save(n: com.gamepadlink.engine.GyroSettings) { g = n; storage.gyroSensitivity = n.sensitivity; storage.gyroInvertX = n.invertX; storage.gyroInvertY = n.invertY }
                Text("Tap the round arrow button in a gamepad layout to aim by tilting the phone.", color = Muted, fontSize = 13.sp)
                Text("Sensitivity  ${"%.1f".format(g.sensitivity)}×", color = Ink, fontSize = 14.sp)
                Slider(g.sensitivity, { save(g.copy(sensitivity = (Math.round(it * 10) / 10f))) }, valueRange = 0.3f..3f)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Invert left–right", color = Ink, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    Switch(g.invertX, { save(g.copy(invertX = it)) })
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Invert up–down", color = Ink, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    Switch(g.invertY, { save(g.copy(invertY = it)) })
                }
                FlatButton(if (calibrating) "Keep the phone still…" else "Calibrate (phone flat and still)", Modifier.fillMaxWidth()) {
                    if (!calibrating) {
                        calibrating = true
                        calibrateGyro(ctx) { r ->
                            calibrating = false
                            if (r == null) onToast("This phone has no gyroscope.") else {
                                storage.gyroBiasX = r.first; storage.gyroBiasY = r.second; g = storage.gyro()
                                onToast("Calibrated. Drift removed.")
                            }
                        }
                    }
                }
                if (g.biasX != 0f || g.biasY != 0f) Text("Calibrated for this phone.", color = Muted, fontSize = 12.sp)
            }

            Section("Speed") {
                var ll by remember { mutableStateOf(storage.lowLatency) }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Low-latency mode", color = Ink, fontSize = 14.sp)
                        Text("While playing: keeps Wi-Fi awake (no power-saving delay) and uses your screen's highest refresh rate. Uses a little more battery.", color = Muted, fontSize = 12.sp)
                    }
                    Switch(ll, { ll = it; storage.lowLatency = it })
                }
            }

            Section("This phone") {
                OutlinedTextField(deviceName, { onDeviceName(it.take(32)) }, label = { Text("Name shown on the PC") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }

            Section("Tips") {
                for (t in listOf(
                    "Phone and PC must be on the same Wi-Fi. A 5 GHz network gives the lowest delay.",
                    "Cannot find the PC? Allow Ctrlio through the Windows firewall when it asks.",
                    "Shortcuts: tap Ctrl (or Shift, Alt, Win) and then the next key, or hold it and tap with another finger.",
                    "Pairing codes work once and expire after two minutes. Paired phones reconnect without a code.",
                    "Type, speak or paste text on your PC: tap the keyboard icon in the Mouse or Keyboard layout. Turn on “Allow typing text” for this phone in the server’s Trusted page first.",
                    "Share a layout: Layouts > Share shows a QR code. A friend scans it with Layouts > Import.",
                    "Two or more phones can play together. The first phone is Player 1, the next Player 2, and so on (up to 4).",
                )) Text("•  $t", color = Muted, fontSize = 13.sp)
            }

            SupportSections(onToast)

            Section("About") {
                Text("Ctrlio 1.0", color = Ink, fontSize = 16.sp)
                Text("Everything stays between this phone and your PC, encrypted. Ctrlio has no accounts, no ads and no analytics, and sends nothing to the internet. It stores only your pairing keys and your layouts on this phone.", color = Muted, fontSize = 13.sp)
            }
        }
    }
}
