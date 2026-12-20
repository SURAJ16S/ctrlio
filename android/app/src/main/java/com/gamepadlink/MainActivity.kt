package com.gamepadlink

import android.content.pm.ActivityInfo
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.gamepadlink.data.Storage
import com.gamepadlink.layout.Layout
import com.gamepadlink.net.ServerRef
import com.gamepadlink.ui.EditorScreen
import com.gamepadlink.ui.GlpTheme
import com.gamepadlink.ui.HomeScreen
import com.gamepadlink.ui.LayoutsScreen
import com.gamepadlink.ui.PlayScreen

sealed interface Screen {
    data object Home : Screen
    data class Play(val server: ServerRef, val code: String?, val layoutId: String) : Screen
    data object Layouts : Screen
    data class Edit(val layout: Layout) : Screen
}

class MainActivity : ComponentActivity() {
    private val incoming = mutableStateOf<String?>(null)

    private fun take(i: android.content.Intent?) {
        val d = i?.dataString ?: return
        if (d.startsWith(com.gamepadlink.layout.LayoutShare.PREFIX)) { incoming.value = d; i.data = null }
    }

    override fun onNewIntent(intent: android.content.Intent) { super.onNewIntent(intent); take(intent) }

    private var lowLatency: com.gamepadlink.net.LowLatency? = null

    override fun onDestroy() { lowLatency?.stop(); super.onDestroy() }

    private fun immersive(on: Boolean) {
        val c = WindowInsetsControllerCompat(window, window.decorView)
        WindowCompat.setDecorFitsSystemWindows(window, !on)
        if (on) {
            c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            c.hide(WindowInsetsCompat.Type.systemBars())
        } else c.show(WindowInsetsCompat.Type.systemBars())
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val storage = Storage(applicationContext)
        take(intent)
        val latency = com.gamepadlink.net.LowLatency(this)
        lowLatency = latency
        com.gamepadlink.ui.Palette.apply(storage.theme)
        setContent {
            GlpTheme {
                var screen by remember { mutableStateOf<Screen>(Screen.Home) }
                val s = screen
                // Orientation / fullscreen / keep-awake follow the screen being shown.
                val playing = s is Screen.Play || s is Screen.Edit
                requestedOrientation = if (playing) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                immersive(playing)
                if (playing) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

                // Wi-Fi low-latency lock + top refresh rate only while a controller screen is open.
                androidx.compose.runtime.DisposableEffect(playing) {
                    if (playing && storage.lowLatency) latency.start()
                    onDispose { latency.stop() }
                }

                incoming.value?.let { link -> if (!playing) com.gamepadlink.ui.ImportLayoutDialog(storage, link) { incoming.value = null } }

                when (s) {
                    is Screen.Home -> HomeScreen(storage, onPlay = { srv, code, lid -> screen = Screen.Play(srv, code, lid) }, onLayouts = { screen = Screen.Layouts })
                    is Screen.Play -> {
                        BackHandler { screen = Screen.Home }
                        PlayScreen(storage, s.server, s.code, s.layoutId, onExit = { screen = Screen.Home }, onEdit = { l -> screen = Screen.Edit(l) })
                    }
                    is Screen.Layouts -> {
                        BackHandler { screen = Screen.Home }
                        LayoutsScreen(storage, onBack = { screen = Screen.Home }, onEdit = { l -> screen = Screen.Edit(l) })
                    }
                    is Screen.Edit -> {
                        BackHandler { screen = Screen.Layouts }
                        EditorScreen(storage, s.layout, onDone = { screen = Screen.Layouts })
                    }
                }
            }
        }
    }
}
