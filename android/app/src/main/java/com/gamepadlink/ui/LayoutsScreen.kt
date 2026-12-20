package com.gamepadlink.ui

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gamepadlink.data.Storage
import com.gamepadlink.layout.Layout
import com.gamepadlink.layout.LayoutJson
import com.gamepadlink.layout.Presets

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun LayoutsScreen(storage: Storage, onBack: () -> Unit, onEdit: (Layout) -> Unit) {
    val ctx = LocalContext.current
    var version by remember { mutableStateOf(0) }
    var importing by remember { mutableStateOf(false) }
    var importText by remember { mutableStateOf("") }
    var importMsg by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf<Layout?>(null) }
    var sharing by remember { mutableStateOf<Layout?>(null) }
    var incoming by remember { mutableStateOf<String?>(null) }
    val scan = androidx.activity.compose.rememberLauncherForActivityResult(com.journeyapps.barcodescanner.ScanContract()) { r -> r.contents?.let { importing = false; incoming = it } }
    val layouts = remember(version) { storage.allLayouts() }

    Column(Modifier.fillMaxSize().background(Bg)) {
        ScreenHeader("Layouts", onBack)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("Built-in layouts are never changed. Customise or Copy them to make your own, then edit the copy.", color = Muted, fontSize = 13.sp)
            note?.let { Text(it, color = Ink, fontSize = 13.sp) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FlatButton("+ New layout", Modifier.weight(1f)) { onEdit(storage.newBlank()) }
                FlatButton("Import", Modifier.weight(1f)) { importing = true; importMsg = null }
            }
            for (l in layouts) Section(l.name + if (Presets.isPreset(l.id)) "  ·  built-in" else "") {
                Text("${l.controls.size} controls · " + when (l.mode) { "gamepad" -> "gamepad"; "kbm" -> "keyboard / mouse"; else -> "gamepad + keyboard / mouse" }, color = Muted, fontSize = 13.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (Presets.isPreset(l.id)) FlatButton("Customise") { onEdit(storage.copyOf(l)) }
                    else FlatButton("Edit") { onEdit(l) }
                    FlatButton("Copy") { val c = storage.duplicate(l); version++; note = "Copied as “${c.name}”. Tap Edit on it to change it." }
                    FlatButton("Share") { sharing = l }
                    if (!Presets.isPreset(l.id)) FlatButton("Delete", danger = true) { confirmDelete = l }
                }
            }
        }
    }

    confirmDelete?.let { d ->
        AlertDialog(onDismissRequest = { confirmDelete = null }, title = { Text("Delete “${d.name}”?") }, text = { Text("This cannot be undone. Built-in layouts are not affected.") },
            confirmButton = { TextButton(onClick = { storage.deleteLayout(d.id); confirmDelete = null; version++ }) { Text("Delete", color = Bad) } },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Cancel") } })
    }

    sharing?.let { ShareLayoutDialog(it) { sharing = null } }
    incoming?.let { text -> ImportLayoutDialog(storage, text) { msg -> incoming = null; if (msg.isNotEmpty()) { note = msg; version++ } } }

    if (importing) AlertDialog(
        onDismissRequest = { importing = false },
        title = { Text("Add a layout") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FlatButton("Scan a QR code", Modifier.fillMaxWidth()) {
                    scan.launch(com.journeyapps.barcodescanner.ScanOptions().setDesiredBarcodeFormats(com.journeyapps.barcodescanner.ScanOptions.QR_CODE).setPrompt("Scan a Ctrlio layout QR code").setBeepEnabled(false).setOrientationLocked(false))
                }
                Text("or paste a layout link", color = Muted, fontSize = 12.sp)
                OutlinedTextField(importText, { importText = it }, modifier = Modifier.fillMaxWidth(), minLines = 3, maxLines = 6, label = { Text("ctrlio://layout/…") })
                importMsg?.let { Text(it, color = Bad, fontSize = 12.sp) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (importText.isBlank()) importMsg = "Paste a layout link first."
                else { importing = false; incoming = importText; importText = "" }
            }) { Text("Next") }
        },
        dismissButton = { TextButton(onClick = { importing = false }) { Text("Cancel") } },
    )
}
