package com.gamepadlink.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gamepadlink.data.SavedServer
import com.gamepadlink.data.Storage
import com.gamepadlink.data.bytesToHex
import com.gamepadlink.layout.Layout
import com.gamepadlink.net.Discovery
import com.gamepadlink.net.FoundServer
import com.gamepadlink.net.PairLink
import com.gamepadlink.net.ServerRef
import com.gamepadlink.protocol.Crypto
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext


private enum class Link { Idle, Searching, Linked }

@Composable
fun HomeScreen(storage: Storage, onPlay: (ServerRef, String?, String) -> Unit, onLayouts: () -> Unit) {
    val scope = rememberCoroutineScope()
    val saved = remember { mutableStateListOf<SavedServer>().also { it.addAll(storage.servers()) } }
    var active by remember { mutableStateOf<SavedServer?>(null) }
    var link by remember { mutableStateOf(Link.Idle) }
    var toast by remember { mutableStateOf<String?>(null) }
    var pairing by remember { mutableStateOf<FoundServer?>(null) }
    var code by remember { mutableStateOf("") }
    var addrDialog by remember { mutableStateOf(false) }
    var addr by remember { mutableStateOf("") }
    var deviceName by remember { mutableStateOf(storage.deviceName) }
    var haptics by remember { mutableStateOf(storage.haptics) }
    var pointerSpeed by remember { mutableStateOf(storage.pointerSpeed) }
    var themeName by remember { mutableStateOf(storage.theme) }
    var busy by remember { mutableStateOf(false) }

    fun markLinked(s: SavedServer) {
        storage.saveServer(s)
        saved.removeAll { it.pubkey == s.pubkey }; saved.add(s)
        active = s; link = Link.Linked
    }

    /** Handshake with a server; pairs it when a code is given. Updates the saved address if the PC's IP changed. */
    fun connectTo(host: String, port: Int, pk: ByteArray, name: String, pairCode: String?) {
        busy = true; link = Link.Searching
        scope.launch {
            val r = withContext(Dispatchers.IO) { Discovery.link(storage.identitySecret(), host, port, pk, storage.deviceName, pairCode) }
            busy = false
            when (r) {
                is Discovery.LinkResult.Ok -> { markLinked(SavedServer(name, host, port, bytesToHex(pk))); toast = "Connected to $name. Pick a controller below." }
                is Discovery.LinkResult.Rejected -> { link = Link.Idle; toast = rejectText(r.reason) }
                Discovery.LinkResult.NoAnswer -> { link = Link.Idle; toast = "$name did not answer. Check that Ctrlio is open on the PC and both are on the same Wi-Fi." }
            }
        }
    }

    /** The big round button: find servers on the network and connect to the right one. */
    fun quickConnect() {
        if (busy) return
        busy = true; link = Link.Searching; toast = null
        scope.launch {
            val found = withContext(Dispatchers.IO) { Discovery.scan(1800) }
            busy = false
            if (found.isEmpty()) { link = Link.Idle; toast = "No PC found. Open Ctrlio on your PC and make sure it is on the same Wi-Fi."; return@launch }
            val known = found.sortedByDescending { Discovery.onUsb(it.host) }.firstOrNull { f -> saved.any { it.pubkey == bytesToHex(f.info.pubkey) } }
            if (known != null) connectTo(known.host, known.info.port, known.info.pubkey, known.info.name, null)
            else { link = Link.Idle; pairing = found.first(); code = "" }
        }
    }

    val qr = rememberLauncherForActivityResult(ScanContract()) { r ->
        val text = r.contents ?: return@rememberLauncherForActivityResult
        val l = PairLink.parse(text)
        if (l == null) toast = "That QR code is not from Ctrlio. Use the one in the server’s Pair page."
        else connectTo(l.host, l.port, com.gamepadlink.data.hexToBytes(l.pubkeyHex), l.name, l.code.ifEmpty { null })
    }

    val all = remember { storage.allLayouts() }
    val games = all.filter { it.id in GAME_IDS }.sortedBy { GAME_IDS.indexOf(it.id) }
    val tools = all.filterNot { it.id in GAME_IDS || it.id == "preset-xbox2" }.sortedBy { TOOL_IDS.indexOf(it.id).let { i -> if (i < 0) 99 else i } }
    val pc = active ?: saved.firstOrNull()
    fun open(l: Layout) {
        val s = pc
        if (s == null) { toast = "Connect to your PC first: tap the round button at the bottom."; return }
        storage.lastLayoutId = l.id; onPlay(s.toRef(), null, l.id)
    }

    var tab by remember { mutableStateOf(0) } // 0 controllers, 1 menu
    androidx.activity.compose.BackHandler(enabled = tab == 1) { tab = 0 }

    Box(Modifier.fillMaxSize().background(Bg)) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            // header: wordmark on the left, live link state on the right
            Row(Modifier.fillMaxWidth().padding(start = 22.dp, end = 22.dp, top = 18.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(if (tab == 0) "Ctrlio" else "Menu", fontSize = 30.sp, color = Ink, letterSpacing = (-0.5).sp)
                    Text(statusText(link, pc), color = if (link == Link.Linked) Good else Muted, fontSize = 13.sp, maxLines = 2)
                }
                Box(Modifier.size(12.dp).background(when (link) { Link.Linked -> Good; Link.Searching -> Warn; Link.Idle -> Palette.hair }, CircleShape))
            }
            if (tab == 0) Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 22.dp), verticalArrangement = Arrangement.spacedBy(22.dp)) {
                Spacer(Modifier.height(4.dp))
                if (games.isNotEmpty()) TileGrid("GAMES", games, ::open)
                TileGrid("CONTROLLERS", tools, ::open)
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("CUSTOMISE", color = Muted, fontSize = 12.sp, letterSpacing = 1.2.sp)
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Card).clickable { onLayouts() }.padding(horizontal = 18.dp, vertical = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Edit layouts", color = Ink, fontSize = 17.sp)
                            Text("Copy a controller, move and resize buttons, choose what each one presses.", color = Muted, fontSize = 13.sp)
                        }
                        Text("›", color = Muted, fontSize = 26.sp)
                    }
                }
                Spacer(Modifier.height(96.dp))
            } else Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 22.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                MenuContent(
                    saved = saved, activeKey = if (link == Link.Linked) active?.pubkey else null,
                    busy = busy, haptics = haptics, deviceName = deviceName,
                    onHaptics = { haptics = it; storage.haptics = it },
                    pointerSpeed = pointerSpeed, onPointerSpeed = { pointerSpeed = it; storage.pointerSpeed = it },
                    theme = themeName, onTheme = { themeName = it; storage.theme = it; Palette.apply(it) },
                    onDeviceName = { deviceName = it; storage.deviceName = it },
                    onQuick = { tab = 0; quickConnect() },
                    onQr = { qr.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setPrompt("Scan the QR code shown by Ctrlio on your PC").setBeepEnabled(false).setOrientationLocked(false)) },
                    onAddress = { addrDialog = true },
                    onLayouts = { onLayouts() },
                    onToast = { toast = it }, storage = storage,
                    onForget = { s -> storage.deleteServer(s.pubkey); saved.remove(s); if (active == s) { active = null; link = Link.Idle } },
                )
                Spacer(Modifier.height(96.dp))
            }
        }

        // bottom dock: two tabs and the connect button between them. The menu is a tab, not a window.
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding(), contentAlignment = Alignment.BottomCenter) {
            Row(Modifier.fillMaxWidth().height(76.dp).background(Card), verticalAlignment = Alignment.CenterVertically) {
                DockTab("Controllers", tab == 0, Modifier.weight(1f)) { tab = 0 }
                Box(Modifier.weight(1f)) {}
                DockTab("Menu", tab == 1, Modifier.weight(1f)) { tab = 1 }
            }
            QuickConnectButton(link, Modifier.offset(y = (-18).dp)) { quickConnect() }
        }

        toast?.let {
            Box(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 104.dp, start = 24.dp, end = 24.dp).background(Card.copy(alpha = 0.96f), RoundedCornerShape(14.dp)).clickable { toast = null }.padding(14.dp)) {
                Text(it, color = Ink, fontSize = 14.sp, textAlign = TextAlign.Center)
            }
        }
    }

    // New PC found: confirm and enter the code shown on the PC
    pairing?.let { p ->
        AlertDialog(
            onDismissRequest = { pairing = null },
            title = { Text("Pair with ${p.info.name}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Make sure this matches the code shown on your PC, then type the 6 digits.", fontSize = 13.sp)
                    Text(Crypto.fingerprint(p.info.pubkey), color = Ink)
                    if (!p.info.pairingOpen) Text("Pairing is switched off on the PC. Open the Pair page in the server, then try again.", color = Warn, fontSize = 12.sp)
                    OutlinedTextField(code, { code = it.filter(Char::isDigit).take(6) }, label = { Text("6-digit code") }, singleLine = true)
                }
            },
            confirmButton = { TextButton(enabled = code.length == 6, onClick = { pairing = null; connectTo(p.host, p.info.port, p.info.pubkey, p.info.name, code) }) { Text("Pair") } },
            dismissButton = { TextButton(onClick = { pairing = null }) { Text("Cancel") } },
        )
    }

    if (addrDialog) AlertDialog(
        onDismissRequest = { addrDialog = false },
        title = { Text("Connect by address") },
        text = { OutlinedTextField(addr, { addr = it.trim() }, label = { Text("PC address, e.g. 192.168.1.20") }, singleLine = true) },
        confirmButton = {
            TextButton(enabled = addr.isNotEmpty(), onClick = {
                addrDialog = false; busy = true; link = Link.Searching
                scope.launch {
                    val r = withContext(Dispatchers.IO) { Discovery.scan(1800, host = addr) }
                    busy = false
                    val f = r.firstOrNull()
                    if (f == null) { link = Link.Idle; toast = "Nothing answered at $addr. Check the address and that the server is running." }
                    else if (saved.any { it.pubkey == bytesToHex(f.info.pubkey) }) connectTo(f.host, f.info.port, f.info.pubkey, f.info.name, null)
                    else { link = Link.Idle; pairing = f; code = "" }
                }
            }) { Text("Search") }
        },
        dismissButton = { TextButton(onClick = { addrDialog = false }) { Text("Cancel") } },
    )
}

private val GAME_IDS = emptyList<String>()
private val TOOL_IDS = listOf("preset-touchpad", "preset-xbox", "preset-keyboard", "preset-slides")

private fun tileLabel(l: Layout) = when (l.id) {
    "preset-gta" -> "GTA V"; "preset-rdr2" -> "RDR 2"; "preset-wd2" -> "WD 2"; "preset-racing" -> "Racing"
    "preset-touchpad" -> "Mouse"; "preset-xbox" -> "Xbox"; "preset-xbox2" -> "Xbox 2"; "preset-slides" -> "Slides"; "preset-keyboard" -> "Keyboard"
    else -> l.name
}

@Composable
private fun TileGrid(title: String, items: List<Layout>, onOpen: (Layout) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, color = Muted, fontSize = 12.sp, letterSpacing = 1.2.sp)
        for (row in items.chunked(3)) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            for (l in row) Column(Modifier.weight(1f).clip(RoundedCornerShape(22.dp)).background(Card).clickable { onOpen(l) }.padding(vertical = 18.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ToolIcon(l.id, Palette.accent, 40.dp)
                Text(tileLabel(l), color = Ink, fontSize = 14.sp, maxLines = 1)
            }
            repeat(3 - row.size) { Box(Modifier.weight(1f)) {} }
        }
    }
}

@Composable
private fun DockTab(label: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Column(modifier.fillMaxHeight().clickable(onClick = onClick), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        val tint = if (on) Palette.accent else Muted
        if (label == "Menu") MenuIcon(tint) else DashIcon(tint)
        Spacer(Modifier.height(4.dp))
        Text(label, color = tint, fontSize = 12.sp)
    }
}

/** The big round connect button. Grey = not linked, pulsing = searching, green = linked. */
@Composable
private fun QuickConnectButton(link: Link, modifier: Modifier, onClick: () -> Unit) {
    val pulse by rememberInfiniteTransition(label = "pulse").animateFloat(0.35f, 1f, infiniteRepeatable(tween(650), RepeatMode.Reverse), label = "a")
    val ring = when (link) { Link.Linked -> Good; Link.Searching -> Palette.accent.copy(alpha = pulse); Link.Idle -> Palette.hair }
    Box(modifier.size(84.dp).background(Bg, CircleShape), contentAlignment = Alignment.Center) {
        Box(Modifier.size(68.dp).border(2.5.dp, ring, CircleShape).background(Palette.fab, CircleShape).clip(CircleShape).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
            val tint = when (link) { Link.Linked -> Good; Link.Searching -> Palette.accent.copy(alpha = pulse); Link.Idle -> Muted }
            Canvas(Modifier.size(38.dp)) {
                val c = center; val stroke = Stroke(width = 3.6.dp.toPx(), cap = StrokeCap.Round)
                drawCircle(tint, 4.5.dp.toPx(), c)
                for ((i, r) in listOf(10.dp.toPx(), 16.5.dp.toPx()).withIndex()) {
                    val a = tint.copy(alpha = tint.alpha * (if (i == 0) 1f else 0.75f))
                    drawArc(a, -45f, 90f, false, Offset(c.x - r, c.y - r), Size(2 * r, 2 * r), style = stroke)
                    drawArc(a, 135f, 90f, false, Offset(c.x - r, c.y - r), Size(2 * r, 2 * r), style = stroke)
                }
            }
        }
    }
}

@Composable
private fun DashIcon(tint: Color) = Canvas(Modifier.size(24.dp)) {
    val s = size.width / 2 - 2.dp.toPx(); val g = 4.dp.toPx(); val r = CornerRadius(2.dp.toPx()); val st = Stroke(2.dp.toPx())
    drawRoundRect(tint, Offset(0f, 0f), Size(s, s), r, st)
    drawRoundRect(tint, Offset(s + g, 0f), Size(s, s * 1.55f), r, st)
    drawRoundRect(tint, Offset(0f, s + g), Size(s, s - g / 2), r, st)
    drawRoundRect(tint, Offset(s + g, s * 1.55f + g), Size(s, s * 0.45f - g / 2), r, st)
}

@Composable
private fun MenuIcon(tint: Color) = Canvas(Modifier.size(24.dp, 24.dp)) {
    for (i in 0..2) drawLine(tint, Offset(2.dp.toPx(), 4.dp.toPx() + i * 8.dp.toPx()), Offset(size.width - 2.dp.toPx(), 4.dp.toPx() + i * 8.dp.toPx()), 2.4.dp.toPx(), StrokeCap.Round)
}

@Composable
fun Section(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, color = Muted, fontSize = 13.sp, modifier = Modifier.padding(start = 4.dp))
        Column(Modifier.fillMaxWidth().background(Card, RoundedCornerShape(18.dp)).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { content() }
    }
}

/** Flat grey button used everywhere, same as the dashboard's "Edit layouts". */
@Composable
fun FlatButton(text: String, modifier: Modifier = Modifier, danger: Boolean = false, onClick: () -> Unit) {
    Box(modifier.background(if (danger) Color(0xFF6E3B3B) else Palette.button, RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp), contentAlignment = Alignment.Center) {
        Text(text, color = if (danger) Color(0xFFFFD9D9) else Palette.buttonInk, fontSize = 15.sp)
    }
}

/** Top bar shared by the non-play screens: centred title on the dashboard's header colour. */
@Composable
fun ScreenHeader(title: String, onBack: (() -> Unit)? = null) {
    Box(Modifier.fillMaxWidth().background(BarBg).statusBarsPadding().padding(vertical = 22.dp), contentAlignment = Alignment.Center) {
        Text(title, fontSize = 28.sp, color = Ink)
        if (onBack != null) Text("‹", fontSize = 34.sp, color = Ink, modifier = Modifier.align(Alignment.CenterStart).clickable(onClick = onBack).padding(horizontal = 20.dp))
    }
}

/** USB tethering helper: shows whether the cable link is up, and opens the phone's tethering switch when it is not. */
@Composable
private fun UsbCard() {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var usb by remember { mutableStateOf<Pair<String, String>?>(null) }
    androidx.compose.runtime.LaunchedEffect(Unit) { while (true) { usb = Discovery.usbLink(); kotlinx.coroutines.delay(1500) } }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("WIRED", color = Muted, fontSize = 12.sp, letterSpacing = 1.2.sp)
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Card).padding(horizontal = 18.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(if (usb != null) "USB cable connected" else "USB tethering is off", color = if (usb != null) Good else Ink, fontSize = 17.sp)
                Text(
                    if (usb != null) "Tap the round button: Ctrlio will use the cable." else "Plug your phone into the PC, then turn on USB tethering for a wired connection.",
                    color = Muted, fontSize = 13.sp,
                )
            }
            if (usb == null) Text("Open", color = Ink, fontSize = 15.sp, modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(Palette.hair).clickable {
                val tether = android.content.Intent().setClassName("com.android.settings", "com.android.settings.TetherSettings")
                try { ctx.startActivity(tether) } catch (e: Exception) {
                    try { ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_WIRELESS_SETTINGS)) } catch (_: Exception) {}
                }
            }.padding(horizontal = 16.dp, vertical = 9.dp))
        }
    }
}

private fun statusText(link: Link, pc: SavedServer?) = when {
    link == Link.Searching -> "Looking for your PC…"
    link == Link.Linked && pc != null -> "Connected to ${pc.name}  (${pc.host})" + if (Discovery.onUsb(pc.host)) "  ·  USB" else ""
    pc != null -> "${pc.name} is paired. Tap the round button to connect."
    else -> "Welcome! Open Ctrlio on your PC, then tap the round button."
}
