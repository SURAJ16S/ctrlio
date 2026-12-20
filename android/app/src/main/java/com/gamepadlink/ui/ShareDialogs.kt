package com.gamepadlink.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color as AColor
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gamepadlink.data.Storage
import com.gamepadlink.layout.Layout
import com.gamepadlink.layout.LayoutShare
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

private fun qr(text: String, px: Int = 640): Bitmap? = try {
    val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, px, px, mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.L, EncodeHintType.MARGIN to 2))
    Bitmap.createBitmap(m.width, m.height, Bitmap.Config.ARGB_8888).also { b -> for (x in 0 until m.width) for (y in 0 until m.height) b.setPixel(x, y, if (m[x, y]) AColor.BLACK else AColor.WHITE) }
} catch (e: Exception) { null }

/** Show a layout as a QR code and a link a friend can scan or open. */
@Composable
fun ShareLayoutDialog(l: Layout, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val link = remember(l) { LayoutShare.link(l) }
    val bmp = remember(link) { if (LayoutShare.fitsInQr(link)) qr(link) else null }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Share “${l.name}”") },
        text = {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (bmp != null) {
                    Image(bmp.asImageBitmap(), "QR code for this layout", Modifier.size(230.dp))
                    Text("On the other phone: Layouts > Import > Scan QR.", fontSize = 13.sp)
                } else Text("This layout is too big for a QR code, so share the link instead.", fontSize = 13.sp)
                Text("Anyone with Ctrlio can add it. Only the layout is shared: no names, keys or PC details.", fontSize = 12.sp)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, "Ctrlio layout: ${l.name}")
                    .putExtra(Intent.EXTRA_TEXT, "My Ctrlio layout “${l.name}”. Open Ctrlio > Layouts > Import and paste this:\n$link")
                ctx.startActivity(Intent.createChooser(i, "Share layout"))
            }) { Text("Send link") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = {
                    (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Ctrlio layout", link))
                }) { Text("Copy link") }
                TextButton(onClick = onClose) { Text("Close") }
            }
        },
    )
}

/** Look at an incoming layout before it is added. Returns through [onDone] with a message. */
@Composable
fun ImportLayoutDialog(storage: Storage, text: String, onDone: (String) -> Unit) {
    val r = remember(text) { LayoutShare.read(text) }
    val l = r.layout
    if (l == null) {
        AlertDialog(onDismissRequest = { onDone("") }, title = { Text("Cannot add this layout") }, text = { Text(r.errors.take(3).joinToString("\n")) },
            confirmButton = { TextButton(onClick = { onDone("") }) { Text("OK") } })
    } else {
        AlertDialog(
            onDismissRequest = { onDone("") },
            title = { Text("Add “${l.name}”?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("${l.controls.size} controls · " + when (l.mode) { "gamepad" -> "gamepad"; "kbm" -> "keyboard / mouse"; else -> "gamepad + keyboard / mouse" })
                    if (!l.author.isNullOrBlank()) Text("By ${l.author}", fontSize = 13.sp)
                    Text("It is only a layout of buttons. It cannot run anything or reach your files. It is added as a new copy; nothing you have is replaced.", fontSize = 12.sp)
                    if (r.warnings.isNotEmpty()) Text(r.warnings.first(), fontSize = 12.sp)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    var name = l.name; var n = 2
                    val taken = storage.allLayouts().map { it.name }.toSet()
                    while (name in taken) name = "${l.name} ${n++}"
                    // A fresh id every time, so an incoming file can never overwrite a built-in or another layout.
                    storage.saveLayout(l.copy(id = java.util.UUID.randomUUID().toString(), name = name.take(60)))
                    onDone("Added “$name”. Find it under Layouts.")
                }) { Text("Add") }
            },
            dismissButton = { TextButton(onClick = { onDone("") }) { Text("Cancel") } },
        )
    }
}
