package com.gamepadlink.ui

import android.app.Activity
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.gamepadlink.net.Connection

/**
 * Type on the PC from the phone: the phone keyboard (which has its own mic key), a Speak button, and
 * "Send clipboard". Text is typed where the PC cursor is. Needs "Allow typing text" for this phone in the server.
 */
@Composable
fun TypePanel(conn: Connection, allowText: Boolean, onClose: () -> Unit) {
    val ctx = LocalContext.current
    var text by remember { mutableStateOf("") }
    var note by remember { mutableStateOf<String?>(null) }
    val pending by conn.textPending.collectAsState()
    val focus = remember { FocusRequester() }

    val speak = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val said = r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (r.resultCode == Activity.RESULT_OK && !said.isNullOrBlank()) text = (if (text.isBlank()) "" else "$text ") + said
    }

    LaunchedEffect(allowText) { if (allowText) runCatching { focus.requestFocus() } }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxWidth(0.9f).background(Card, RoundedCornerShape(20.dp)).padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Type on your PC", color = Ink, fontSize = 20.sp)
            if (!allowText) {
                Text("This phone is not allowed to type on the PC yet. It is off by default so nobody else can type on your computer.", color = Muted, fontSize = 14.sp)
                Text("On the PC: open Ctrlio, go to Trusted, find this phone and tick “Allow typing text on this PC”. Then reconnect.", color = Ink, fontSize = 14.sp)
                FlatButton("OK", Modifier.fillMaxWidth(), onClick = onClose)
            } else {
                Text("Text appears wherever the cursor is on your PC. Use the mic key on your keyboard, or Speak, to dictate.", color = Muted, fontSize = 13.sp)
                OutlinedTextField(text, { text = it }, modifier = Modifier.fillMaxWidth().focusRequester(focus), minLines = 3, maxLines = 5, label = { Text("What to type") })
                if (pending > 0) Text("Sending… ($pending left)", color = Warn, fontSize = 13.sp) else note?.let { Text(it, color = Good, fontSize = 13.sp) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FlatButton("Send", Modifier.weight(1f)) { if (text.isNotEmpty()) { conn.sendText(text); text = ""; note = "Sent." } }
                    FlatButton("Send + Enter", Modifier.weight(1f)) { if (text.isNotEmpty()) { conn.sendText(text + "\n"); text = ""; note = "Sent." } }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FlatButton("Speak", Modifier.weight(1f)) {
                        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        try { speak.launch(i) } catch (e: Exception) { note = "No speech service on this phone. Use the mic key on your keyboard." }
                    }
                    FlatButton("Send clipboard", Modifier.weight(1f)) {
                        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        val clip = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(ctx)?.toString()
                        if (clip.isNullOrEmpty()) note = "The clipboard is empty." else { conn.sendText(clip); note = "Clipboard sent (${clip.length} characters)." }
                    }
                }
                FlatButton("Close", Modifier.fillMaxWidth(), onClick = onClose)
            }
        }
    }
}
