package com.gamepadlink.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gamepadlink.data.Storage
import com.gamepadlink.engine.boxOf
import com.gamepadlink.layout.Bindings
import com.gamepadlink.layout.Control
import com.gamepadlink.layout.Layout
import com.gamepadlink.layout.LayoutJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlin.math.abs
import kotlin.math.hypot

private val SWATCHES = listOf("#43A047", "#E53935", "#1E88E5", "#FDD835", "#8E24AA", "#546E7A", "#FB8C00", "#00ACC1", "#F5F5F5", "#212121")
private val Stage get() = Palette.play
private val Panel get() = Palette.card
private val Hair get() = Palette.hair

private val PALETTE = listOf(
    "Button" to "button", "Combo" to "combo", "Key" to "key", "Stick" to "stick", "D-pad" to "dpad",
    "Trigger" to "trigger", "Touchpad" to "touchpad", "Scroll" to "scroll", "Gyro" to "gyro", "Sequence" to "macro",
)

/**
 * Three fixed panels so nothing floats over the controls: tools on the left, the phone screen in the
 * middle (same aspect ratio as the play screen, so what you place is exactly what you get), and the
 * inspector on the right. Overlapping controls get a red outline. Everything is undoable.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EditorScreen(storage: Storage, initial: Layout, onDone: () -> Unit) {
    val density = LocalDensity.current.density
    val rootView = LocalView.current
    val aspect = (rootView.rootView.width.toFloat() / rootView.rootView.height.toFloat()).takeIf { it in 1.2f..3.2f } ?: 2.2f
    val persisted = remember { storage.userLayouts().any { it.id == initial.id } }

    var layout by remember { mutableStateOf(initial) }
    var selected by remember { mutableStateOf<String?>(null) }
    var dirty by remember { mutableStateOf(!persisted) }
    var edit by remember { mutableStateOf(false) }
    var rename by remember { mutableStateOf(false) }
    var leave by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    var stage by remember { mutableStateOf(androidx.compose.ui.geometry.Size(1f, 1f)) }
    val history = remember { mutableStateListOf<Layout>() }
    val future = remember { mutableStateListOf<Layout>() }
    var multi by remember { mutableStateOf(false) }
    var groupMove by remember { mutableStateOf(true) } // a grouped control drags its whole group, or just itself
    var group by remember { mutableStateOf(setOf<String>()) }
    val painter = remember { ControlPainter(density) }

    fun push() { history.add(layout); if (history.size > 60) history.removeAt(0); future.clear() }
    fun change(f: (Layout) -> Layout) { push(); layout = f(layout); dirty = true; note = null }
    fun update(id: String, f: (Control) -> Control) { layout = layout.copy(controls = layout.controls.map { if (it.id == id) f(it) else it }); dirty = true; note = null }
    fun change1(id: String, f: (Control) -> Control) = change { l -> l.copy(controls = l.controls.map { if (it.id == id) f(it) else it }) }
    fun snap(v: Float) = Math.round(v / 0.005f) * 0.005f
    fun requestLeave() { if (dirty) leave = true else onDone() }
    fun save() { storage.saveLayout(layout); dirty = false; note = "Saved" }

    val sel = layout.controls.firstOrNull { it.id == selected }
    /** The controls an appearance change or a drag applies to. */
    fun targets(): Set<String> = when {
        multi -> group
        sel != null && sel.group != null && groupMove -> layout.controls.filter { it.group == sel.group }.map { it.id }.toSet()
        sel != null -> setOf(sel.id)
        else -> emptySet()
    }
    fun paint(f: (Control) -> Control) { val ts = targets(); change { l -> l.copy(controls = l.controls.map { if (it.id in ts) f(it) else it }) } }
    val overlapping = remember(layout, stage) { overlaps(layout, stage.width, stage.height) }

    BackHandler { requestLeave() }

    Row(Modifier.fillMaxSize().background(Bg).padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        // ------------------------------------------------------------------ left: tools
        Column(Modifier.width(150.dp).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.clickable { rename = true }.background(Panel, RoundedCornerShape(10.dp)).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(layout.name, color = Ink, fontSize = 14.sp, maxLines = 2, modifier = Modifier.weight(1f))
                Text("✎", color = Muted, fontSize = 14.sp)
            }
            Tool("‹ Back", Modifier.fillMaxWidth()) { requestLeave() }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Tool("↶ Undo", Modifier.weight(1f), enabled = history.isNotEmpty()) {
                    future.add(layout); layout = history.removeAt(history.lastIndex); dirty = true
                    if (layout.controls.none { it.id == selected }) selected = null
                    group = group.filter { id -> layout.controls.any { it.id == id } }.toSet()
                }
                Tool("Redo ↷", Modifier.weight(1f), enabled = future.isNotEmpty()) {
                    history.add(layout); layout = future.removeAt(future.lastIndex); dirty = true
                }
            }
            Tool(if (dirty) "Save" else "Saved", Modifier.fillMaxWidth(), primary = dirty, enabled = dirty) { save() }
            Tool("Save as copy", Modifier.fillMaxWidth()) {
                val c = storage.duplicate(layout)
                note = "Saved copy “${c.name}”"
            }
            note?.let { Text(it, color = Muted, fontSize = 11.sp) }

            Text("ARRANGE", color = Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp, start = 2.dp))
            Tool(if (multi) "Selecting several ✓" else "Select several", Modifier.fillMaxWidth(), primary = multi) {
                multi = !multi; group = if (multi && selected != null) setOf(selected!!) else emptySet()
            }
            val anyUnlocked = layout.controls.any { it.locked != true }
            Tool(if (anyUnlocked) "Lock all" else "Unlock all", Modifier.fillMaxWidth()) {
                change { l -> l.copy(controls = l.controls.map { it.copy(locked = if (anyUnlocked) true else null) }) }
            }

            Text("ADD", color = Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp, start = 2.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for ((label, type) in PALETTE) Tool(label, Modifier.width(68.dp)) {
                    if (layout.controls.size >= LayoutJson.MAX_CONTROLS) { note = "Control limit reached"; return@Tool }
                    val c = newControl(layout, type, stage.width, stage.height)
                    change { it.copy(controls = it.controls + c) }
                    selected = c.id
                    if (type == "button" || type == "key" || type == "combo" || type == "macro") edit = true
                }
            }
            Text("${layout.controls.size} / ${LayoutJson.MAX_CONTROLS} controls", color = Muted, fontSize = 11.sp, modifier = Modifier.padding(start = 2.dp))
        }

        // ------------------------------------------------------------------ centre: the phone screen
        BoxWithConstraints(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
            val availW = maxWidth; val availH = maxHeight
            val w = if (availW / availH > aspect) availH * aspect else availW
            val h = w / aspect
            Canvas(
                Modifier.size(w, h)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Stage)
                    .onSizeChanged { stage = androidx.compose.ui.geometry.Size(it.width.toFloat(), it.height.toFloat()) }
                    .pointerInput(layout.id) {
                        var mode = 0 // 1 move, 2 resize, 3 move group
                        var target: String? = null
                        var dragSet = emptySet<String>()
                        detectDragGestures(
                            onDragStart = { p ->
                                mode = 0; target = null
                                val cur = layout.controls.firstOrNull { it.id == selected }
                                if (cur != null && cur.locked != true) {
                                    val b = boxOf(cur, stage.width, stage.height)
                                    if (hypot(p.x - b.right, p.y - b.bottom) < 26f * density) { mode = 2; target = cur.id }
                                }
                                if (mode == 0) {
                                    val hit = layout.controls.filter { c -> hits(c, p, stage) }.maxByOrNull { it.layer }
                                    if (multi) {
                                        if (hit != null && hit.id in group) { mode = 3; target = hit.id; dragSet = group }
                                    } else if (hit != null) {
                                        selected = hit.id
                                        if (hit.locked != true) {
                                            if (hit.group != null && groupMove) { mode = 3; target = hit.id; dragSet = layout.controls.filter { it.group == hit.group }.map { it.id }.toSet() }
                                            else { mode = 1; target = hit.id }
                                        }
                                    }
                                }
                                if (target != null) push()
                            },
                            onDrag = { change, d ->
                                change.consume()
                                val id = target ?: return@detectDragGestures
                                if (mode == 3) {
                                    val mem = layout.controls.filter { it.id in dragSet && it.locked != true }
                                    if (mem.isNotEmpty()) {
                                        val dx = (d.x / stage.width).coerceIn(-mem.minOf { it.x }, 1f - mem.maxOf { it.x })
                                        val dy = (d.y / stage.height).coerceIn(-mem.minOf { it.y }, 1f - mem.maxOf { it.y })
                                        layout = layout.copy(controls = layout.controls.map { if (it.id in dragSet && it.locked != true) it.copy(x = it.x + dx, y = it.y + dy) else it }); dirty = true
                                    }
                                } else if (mode == 1) update(id) { it.copy(x = snap(it.x + d.x / stage.width).coerceIn(0f, 1f), y = snap(it.y + d.y / stage.height).coerceIn(0f, 1f)) }
                                else update(id) { c ->
                                    val nw = snap(c.w + d.x / stage.width).coerceIn(0.03f, 0.9f)
                                    c.copy(w = nw, h = if (c.isRound) nw else snap(c.h + d.y / stage.height).coerceIn(0.03f, 0.95f))
                                }
                            },
                            onDragEnd = { mode = 0; target = null },
                            onDragCancel = { mode = 0; target = null },
                        )
                    }
                    .pointerInput(layout.id) {
                        detectTapGestures { p ->
                            val hit = layout.controls.filter { c -> hits(c, p, stage) }.maxByOrNull { it.layer }
                            if (multi) { if (hit != null) group = if (hit.id in group) group - hit.id else group + hit.id }
                            else selected = hit?.id
                        }
                    },
            ) {
                // faint guides: 5% grid and the centre cross
                for (i in 1 until 20) { val gx = size.width * i / 20f; drawLine(if (i == 10) Color(0x30FFFFFF) else Color(0x0FFFFFFF), Offset(gx, 0f), Offset(gx, size.height)) }
                for (i in 1 until 10) { val gy = size.height * i / 10f; drawLine(if (i == 5) Color(0x30FFFFFF) else Color(0x0FFFFFFF), Offset(0f, gy), Offset(size.width, gy)) }
                val nc = drawContext.canvas.nativeCanvas
                for (c in layout.controls) painter.draw(nc, layout.defaults.opacity, c, null, size.width, size.height)
                for (c in layout.controls) if (c.id in overlapping) {
                    val b = boxOf(c, size.width, size.height)
                    drawRoundRect(Bad, Offset(b.left - 3, b.top - 3), androidx.compose.ui.geometry.Size(b.w + 6, b.h + 6), CornerRadius(10f), style = Stroke(2.5f * density, pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 10f))))
                }
                for (c in layout.controls) if (c.locked == true) {
                    val b = boxOf(c, size.width, size.height)
                    drawCircle(Warn, 5f * density, Offset(b.right - 4f * density, b.top + 4f * density))
                }
                if (!multi && sel?.group != null && groupMove) for (c in layout.controls) if (c.group == sel.group && c.id != sel.id) {
                    val b = boxOf(c, size.width, size.height)
                    drawRoundRect(Palette.accent, Offset(b.left - 4, b.top - 4), androidx.compose.ui.geometry.Size(b.w + 8, b.h + 8), CornerRadius(10f), style = Stroke(1.5f * density, pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))))
                }
                for (c in layout.controls) if (c.id in group) {
                    val b = boxOf(c, size.width, size.height)
                    drawRoundRect(Palette.accent, Offset(b.left - 5, b.top - 5), androidx.compose.ui.geometry.Size(b.w + 10, b.h + 10), CornerRadius(10f), style = Stroke(3f * density))
                }
                layout.controls.firstOrNull { it.id == selected && !multi }?.let { c ->
                    val b = boxOf(c, size.width, size.height)
                    drawRoundRect(Ink, Offset(b.left - 5, b.top - 5), androidx.compose.ui.geometry.Size(b.w + 10, b.h + 10), CornerRadius(10f), style = Stroke(2.5f * density))
                    if (c.locked != true) {
                        drawCircle(Ink, 11f * density, Offset(b.right, b.bottom))
                        drawCircle(Stage, 4f * density, Offset(b.right, b.bottom))
                    }
                }
            }
        }

        // ------------------------------------------------------------------ right: inspector
        Column(Modifier.width(236.dp).fillMaxHeight().background(Panel, RoundedCornerShape(12.dp)).verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (multi) {
                Text("${group.size} selected", color = Ink, fontSize = 16.sp)
                Text("Tap controls to add or remove them. Drag any selected control and they all move together.", color = Muted, fontSize = 12.sp)
                Tool("Select all", Modifier.fillMaxWidth()) { group = layout.controls.map { it.id }.toSet() }
                Tool("Clear selection", Modifier.fillMaxWidth()) { group = emptySet() }
                val gl = layout.controls.filter { it.id in group }
                Tool(if (gl.any { it.locked != true }) "Lock selected" else "Unlock selected", Modifier.fillMaxWidth(), enabled = gl.isNotEmpty()) {
                    val lock = gl.any { it.locked != true }
                    change { l -> l.copy(controls = l.controls.map { if (it.id in group) it.copy(locked = if (lock) true else null) else it }) }
                }
                Tool("Delete selected", Modifier.fillMaxWidth(), danger = true, enabled = gl.isNotEmpty()) {
                    change { l -> l.copy(controls = l.controls.filterNot { it.id in group }) }; group = emptySet()
                }
                Tool("Group these together", Modifier.fillMaxWidth(), enabled = gl.size >= 2) {
                    val id = freshGroup(layout)
                    change { l -> l.copy(controls = l.controls.map { if (it.id in group) it.copy(group = id) else it }) }
                    note = "Grouped. Now they always move together."
                }
                Tool("Ungroup", Modifier.fillMaxWidth(), enabled = gl.any { it.group != null }) {
                    change { l -> l.copy(controls = l.controls.map { if (it.id in group) it.copy(group = null) else it }) }
                }
                Text("COLOUR (all selected)", color = Muted, fontSize = 11.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Swatch(null, false) { paint { it.copy(color = null) } }
                    for (col in SWATCHES) Swatch(col, false) { paint { it.copy(color = col) } }
                }
                Stepper("Opacity", ((gl.firstOrNull()?.opacity ?: layout.defaults.opacity) * 100).toInt(), "%", 5) { v -> paint { it.copy(opacity = (v / 100f).coerceIn(0.2f, 1f)) } }
                Tool("Finish", Modifier.fillMaxWidth()) { multi = false; group = emptySet() }
            } else if (sel == null) {
                Text("Layout", color = Ink, fontSize = 16.sp)
                Text("Tap a control to select it. Drag to move. Drag the dot at its corner to resize.", color = Muted, fontSize = 12.sp)
                Stepper("Opacity", (layout.defaults.opacity * 100).toInt(), "%", 5) { v -> change { it.copy(defaults = it.defaults.copy(opacity = (v / 100f).coerceIn(0.2f, 1f))) } }
                if (overlapping.isNotEmpty()) Text("⚠ ${overlapping.size} controls overlap (red outline).", color = Warn, fontSize = 12.sp)
                Text("CONTROLS", color = Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp))
                for (c in layout.controls) Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { selected = c.id }.background(Color(0x14FFFFFF)).padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(controlName(c), color = Ink, fontSize = 12.sp, modifier = Modifier.weight(1f), maxLines = 1)
                    if (c.id in overlapping) Text("⚠", color = Warn, fontSize = 12.sp)
                }
                if (layout.controls.isEmpty()) Text("Empty. Add a control from the left.", color = Muted, fontSize = 12.sp)
            } else {
                Text(controlName(sel), color = Ink, fontSize = 16.sp, maxLines = 1)
                Text("${sel.type} · ${describeBinding(sel)}", color = Muted, fontSize = 11.sp, maxLines = 2)
                if (sel.id in overlapping) Text("⚠ Overlaps another control", color = Warn, fontSize = 12.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Tool(if (sel.type == "macro") "Steps…" else "Bindings…", Modifier.weight(1f)) { edit = true }
                    Tool("Duplicate", Modifier.weight(1f)) {
                        if (layout.controls.size >= LayoutJson.MAX_CONTROLS) return@Tool
                        val b = boxOf(sel, stage.width, stage.height)
                        val spot = freeSpot(layout, b.w, b.h, stage.width, stage.height, sel.id) ?: (sel.x + 0.05f to sel.y + 0.05f)
                        val copy = sel.copy(id = freshId(layout, sel.type), x = spot.first.coerceIn(0f, 1f), y = spot.second.coerceIn(0f, 1f), locked = null, group = null)
                        change { it.copy(controls = it.controls + copy) }; selected = copy.id
                    }
                }
                if (sel.group != null) {
                    val n = layout.controls.count { it.group == sel.group }
                    Text("GROUP · ${groupName(sel.group)} ($n)", color = Muted, fontSize = 11.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Tool("Whole group", Modifier.weight(1f), primary = groupMove) { groupMove = true }
                        Tool("Just this", Modifier.weight(1f), primary = !groupMove) { groupMove = false }
                    }
                    Text(if (groupMove) "Dragging, colour and opacity affect the whole group." else "Only this control changes. Others stay put.", color = Muted, fontSize = 11.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Tool("Leave group", Modifier.weight(1f)) { change1(sel.id) { it.copy(group = null) } }
                        Tool("Ungroup all", Modifier.weight(1f)) { val g = sel.group; change { l -> l.copy(controls = l.controls.map { if (it.group == g) it.copy(group = null) else it }) } }
                    }
                }
                Stepper("X", (sel.x * 100).toInt(), "%", 1) { v -> change1(sel.id) { it.copy(x = (v / 100f).coerceIn(0f, 1f)) } }
                Stepper("Y", (sel.y * 100).toInt(), "%", 1) { v -> change1(sel.id) { it.copy(y = (v / 100f).coerceIn(0f, 1f)) } }
                Stepper(if (sel.isRound) "Size" else "Width", (sel.w * 100).toInt(), "%", 1) { v ->
                    change1(sel.id) { it.copy(w = (v / 100f).coerceIn(0.03f, 0.9f), h = if (it.isRound) (v / 100f).coerceIn(0.03f, 0.9f) else it.h) }
                }
                if (!sel.isRound) Stepper("Height", (sel.h * 100).toInt(), "%", 1) { v -> change1(sel.id) { it.copy(h = (v / 100f).coerceIn(0.03f, 0.95f)) } }
                Stepper("Opacity", ((sel.opacity ?: layout.defaults.opacity) * 100).toInt(), "%", 5) { v -> paint { it.copy(opacity = (v / 100f).coerceIn(0.2f, 1f)) } }
                Text(if (sel.group != null && groupMove) "COLOUR (whole group)" else "COLOUR", color = Muted, fontSize = 11.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Swatch(null, sel.color == null) { paint { it.copy(color = null) } }
                    for (col in SWATCHES) Swatch(col, sel.color == col) { paint { it.copy(color = col) } }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Tool("To front", Modifier.weight(1f)) { change1(sel.id) { it.copy(layer = (layout.controls.maxOf { c -> c.layer } + 1)) } }
                    Tool(if (sel.locked == true) "Unlock" else "Lock", Modifier.weight(1f)) { change1(sel.id) { it.copy(locked = if (it.locked == true) null else true) } }
                }
                Tool("Delete", Modifier.fillMaxWidth(), danger = true) { change { it.copy(controls = it.controls.filterNot { c -> c.id == sel.id }) }; selected = null }
                Tool("Done with this control", Modifier.fillMaxWidth()) { selected = null }
            }
        }
    }

    if (edit && sel != null) {
        if (sel.type == "macro") SequenceDialog(sel, onDismiss = { edit = false }) { c -> change1(sel.id) { c }; edit = false }
        else ControlEditDialog(sel, onDismiss = { edit = false }) { c -> change1(sel.id) { c }; edit = false }
    }
    if (rename) {
        var n by remember { mutableStateOf(layout.name) }
        AlertDialog(onDismissRequest = { rename = false }, title = { Text("Layout name") },
            text = { OutlinedTextField(n, { n = it.take(60) }, singleLine = true) },
            confirmButton = { TextButton(onClick = { if (n.isNotBlank()) change { it.copy(name = n.trim()) }; rename = false }) { Text("OK") } },
            dismissButton = { TextButton(onClick = { rename = false }) { Text("Cancel") } })
    }
    if (leave) AlertDialog(onDismissRequest = { leave = false }, title = { Text("Leave without saving?") },
        text = { Text("Your changes to “${layout.name}” have not been saved.") },
        confirmButton = { TextButton(onClick = { save(); onDone() }) { Text("Save and leave") } },
        dismissButton = { Row { TextButton(onClick = { leave = false }) { Text("Keep editing") }; TextButton(onClick = { onDone() }) { Text("Discard", color = Bad) } } })
}

// ---------------------------------------------------------------------------------------- pieces

@Composable
private fun Tool(label: String, modifier: Modifier = Modifier, primary: Boolean = false, danger: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val bg = when { !enabled -> Color(0x22FFFFFF); primary -> Ink; danger -> Color(0xFF6E4B4B); else -> Color(0x33FFFFFF) }
    val fg = when { !enabled -> Muted; primary -> Palette.onAccent; else -> Ink }
    Box(modifier.clip(RoundedCornerShape(10.dp)).background(bg).clickable(enabled = enabled, onClick = onClick).padding(horizontal = 8.dp, vertical = 10.dp), contentAlignment = Alignment.Center) {
        Text(label, color = fg, fontSize = 13.sp, maxLines = 1, textAlign = TextAlign.Center)
    }
}

@Composable
private fun Stepper(label: String, value: Int, unit: String, step: Int, onChange: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Muted, fontSize = 12.sp, modifier = Modifier.weight(1f))
        Tool("−", Modifier.width(40.dp)) { onChange(value - step) }
        Text("$value$unit", color = Ink, fontSize = 13.sp, textAlign = TextAlign.Center, modifier = Modifier.width(54.dp))
        Tool("+", Modifier.width(40.dp)) { onChange(value + step) }
    }
}

@Composable
private fun Swatch(hex: String?, on: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(28.dp).clip(CircleShape).background(if (hex == null) Color(0xFF817C7B) else parseColor(hex, Color.Gray))
            .border(if (on) 3.dp else 1.dp, if (on) Ink else Hair, CircleShape).clickable(onClick = onClick),
    )
}

// ---------------------------------------------------------------------------------------- geometry

private fun hits(c: Control, p: Offset, s: androidx.compose.ui.geometry.Size): Boolean {
    val b = boxOf(c, s.width, s.height)
    return p.x in b.left..b.right && p.y in b.top..b.bottom
}

/** Ids of controls whose boxes intersect another control on the same page. */
private fun overlaps(l: Layout, w: Float, h: Float): Set<String> {
    val out = HashSet<String>()
    val cs = l.controls.filter { it.visible && it.type != "label" }
    for (i in cs.indices) for (j in i + 1 until cs.size) {
        val a = cs[i]; val b = cs[j]
        if (a.page != b.page && a.page != null && b.page != null) continue
        val ba = boxOf(a, w, h); val bb = boxOf(b, w, h)
        val ox = abs(ba.cx - bb.cx) < (ba.w + bb.w) / 2f - 3f
        val oy = abs(ba.cy - bb.cy) < (ba.h + bb.h) / 2f - 3f
        if (ox && oy) { out += a.id; out += b.id }
    }
    return out
}

/** First free spot (nearest the centre) where a box of w x h pixels overlaps nothing; null if the screen is full. */
private fun freeSpot(l: Layout, bw: Float, bh: Float, sw: Float, sh: Float, ignore: String? = null): Pair<Float, Float>? {
    val others = l.controls.filter { it.id != ignore }.map { boxOf(it, sw, sh) }
    val cands = ArrayList<Pair<Float, Float>>()
    var fy = 0.1f
    while (fy <= 0.92f) { var fx = 0.06f; while (fx <= 0.94f) { cands += fx to fy; fx += 0.02f }; fy += 0.02f }
    cands.sortBy { (x, y) -> hypot(x - 0.5f, y - 0.5f) }
    for ((x, y) in cands) {
        val cx = x * sw; val cy = y * sh
        if (cx - bw / 2 < 0 || cx + bw / 2 > sw || cy - bh / 2 < 0 || cy + bh / 2 > sh) continue
        if (others.none { o -> abs(o.cx - cx) < (o.w + bw) / 2f + 4f && abs(o.cy - cy) < (o.h + bh) / 2f + 4f }) return x to y
    }
    return null
}

private fun controlName(c: Control) = (c.label?.takeIf { it.isNotBlank() } ?: c.id).let { if (c.type == "button" || c.type == "key") it else "$it  ·  ${c.type}" }

private fun freshGroup(l: Layout): String {
    var i = 1
    while (l.controls.any { it.group == "group$i" }) i++
    return "group$i"
}

private fun groupName(id: String) = when (id) {
    "face" -> "Face buttons"; "centre" -> "Centre buttons"; "shoulder-l" -> "Left shoulder"; "shoulder-r" -> "Right shoulder"
    else -> id.replaceFirstChar { it.uppercase() }.replace(Regex("(\\D)(\\d)"), "$1 $2")
}

private fun freshId(l: Layout, type: String): String {
    var i = 1
    while (l.controls.any { it.id == "$type$i" }) i++
    return "$type$i"
}

private fun newControl(l: Layout, type: String, sw: Float, sh: Float): Control {
    val t = if (type == "key" || type == "combo") "button" else type
    val id = freshId(l, t)
    val proto = when (type) {
        "stick" -> Control(id, t, 0.5f, 0.5f, 0.2f, bind = buildJsonObject { put("x", JsonPrimitive("axis:rx")); put("y", JsonPrimitive("axis:ry")) }, mode = "fixed", label = "Stick")
        "dpad" -> Control(id, t, 0.5f, 0.5f, 0.17f, bind = buildJsonObject { put("up", JsonPrimitive("pad:up")); put("down", JsonPrimitive("pad:down")); put("left", JsonPrimitive("pad:left")); put("right", JsonPrimitive("pad:right")) })
        "trigger" -> Control(id, t, 0.5f, 0.3f, 0.09f, label = "RT", bind = JsonPrimitive("axis:rt"))
        "touchpad" -> Control(id, t, 0.5f, 0.5f, 0.3f, 0.4f, shape = "rounded", label = "Touchpad", bind = buildJsonObject { put("move", JsonPrimitive("mouse:move")) })
        "scroll" -> Control(id, t, 0.5f, 0.5f, 0.06f, 0.4f, shape = "rounded", label = "", bind = JsonPrimitive("mouse:wheel"), orientation = "vertical")
        "gyro" -> Control(id, t, 0.5f, 0.5f, 0.06f, label = "⟳")
        "macro" -> Control(id, t, 0.5f, 0.5f, 0.09f, label = "Seq", steps = emptyList(), maxMs = 300)
        "combo" -> Control(id, t, 0.5f, 0.5f, 0.09f, label = "Combo", bind = JsonArray(listOf(JsonPrimitive("pad:a"), JsonPrimitive("pad:b"))))
        "key" -> Control(id, t, 0.5f, 0.5f, 0.07f, 0.12f, shape = "rounded", label = "Key", bind = JsonArray(listOf(JsonPrimitive("key:space"))))
        else -> Control(id, t, 0.5f, 0.5f, 0.09f, label = "Btn", bind = JsonArray(listOf(JsonPrimitive("pad:a"))))
    }
    val b = boxOf(proto, sw, sh)
    val spot = freeSpot(l, b.w, b.h, sw, sh)
    return if (spot != null) proto.copy(x = spot.first, y = spot.second) else proto
}

private fun describeBinding(c: Control): String = if (c.type == "macro") "${com.gamepadlink.layout.Sequence.fromSteps(c.steps)?.size ?: (c.steps?.size ?: 0)} steps" else when (val b = c.bind) {
    is JsonObject -> b.entries.mapNotNull { (it.value as? JsonPrimitive)?.content }.distinct().joinToString(", ") { friendly(it) }
    else -> c.bindList().joinToString(" + ") { friendly(it) }.ifEmpty { "nothing yet" }
}

