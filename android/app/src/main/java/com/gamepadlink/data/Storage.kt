package com.gamepadlink.data

import android.content.Context
import android.util.Base64
import com.gamepadlink.layout.Layout
import com.gamepadlink.layout.LayoutJson
import com.gamepadlink.layout.Presets
import com.gamepadlink.net.ServerRef
import com.gamepadlink.protocol.Crypto
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
data class SavedServer(val name: String, val host: String, val port: Int, val pubkey: String) {
    fun toRef() = ServerRef(name, host, port, hexToBytes(pubkey))
}

fun bytesToHex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
fun hexToBytes(s: String): ByteArray = ByteArray(s.length / 2) { s.substring(2 * it, 2 * it + 2).toInt(16).toByte() }

/** App-private storage: identity key, paired PCs, user layouts, small settings. */
class Storage(private val ctx: Context) {
    private val prefs = ctx.getSharedPreferences("glp", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }
    private val layoutsDir = File(ctx.filesDir, "layouts").also { it.mkdirs() }

    /** This phone's long-term X25519 key. Created on first use, never leaves the app's private storage. */
    fun identitySecret(): ByteArray {
        prefs.getString("identity", null)?.let { return Base64.decode(it, Base64.NO_WRAP) }
        val s = Crypto.newSecret()
        prefs.edit().putString("identity", Base64.encodeToString(s, Base64.NO_WRAP)).apply()
        return s
    }

    var deviceName: String
        get() = prefs.getString("deviceName", null) ?: "My phone"
        set(v) = prefs.edit().putString("deviceName", v.take(32)).apply()

    var pcAudio: Boolean
        get() = prefs.getBoolean("pc_audio", false)
        set(v) = prefs.edit().putBoolean("pc_audio", v).apply()
    var audioVolume: Float
        get() = prefs.getFloat("audio_volume", 1f)
        set(v) = prefs.edit().putFloat("audio_volume", v).apply()
    var haptics: Boolean
        get() = prefs.getBoolean("haptics", true)
        set(v) = prefs.edit().putBoolean("haptics", v).apply()

    var pointerSpeed: Float
        get() = prefs.getFloat("pointerSpeed", 1f).coerceIn(0.4f, 2.0f)
        set(v) = prefs.edit().putFloat("pointerSpeed", v.coerceIn(0.4f, 2.0f)).apply()

    var gyroSensitivity: Float
        get() = prefs.getFloat("gyroSens", 1f).coerceIn(0.3f, 3f)
        set(v) = prefs.edit().putFloat("gyroSens", v.coerceIn(0.3f, 3f)).apply()
    var gyroInvertX: Boolean
        get() = prefs.getBoolean("gyroInvX", false)
        set(v) = prefs.edit().putBoolean("gyroInvX", v).apply()
    var gyroInvertY: Boolean
        get() = prefs.getBoolean("gyroInvY", false)
        set(v) = prefs.edit().putBoolean("gyroInvY", v).apply()
    var gyroBiasX: Float
        get() = prefs.getFloat("gyroBx", 0f)
        set(v) = prefs.edit().putFloat("gyroBx", v).apply()
    var gyroBiasY: Float
        get() = prefs.getFloat("gyroBy", 0f)
        set(v) = prefs.edit().putFloat("gyroBy", v).apply()
    fun gyro() = com.gamepadlink.engine.GyroSettings(gyroSensitivity, gyroInvertX, gyroInvertY, gyroBiasX, gyroBiasY)

    /** Hold the Wi-Fi low-latency lock and the highest refresh rate while playing. On by default. */
    var lowLatency: Boolean
        get() = prefs.getBoolean("lowLatency", true)
        set(v) = prefs.edit().putBoolean("lowLatency", v).apply()

    /** "minimal" (default) or "classic" (the grey look of the original Touch app). */
    var theme: String
        get() = prefs.getString("theme", null) ?: "minimal"
        set(v) = prefs.edit().putString("theme", v).apply()

    var lastLayoutId: String
        get() = prefs.getString("lastLayout", null) ?: Presets.xbox.id
        set(v) = prefs.edit().putString("lastLayout", v).apply()

    fun servers(): List<SavedServer> =
        prefs.getString("servers", null)?.let { runCatching { json.decodeFromString(ListSerializer(SavedServer.serializer()), it) }.getOrNull() } ?: emptyList()

    fun saveServer(s: SavedServer) {
        val list = servers().filterNot { it.pubkey == s.pubkey } + s
        prefs.edit().putString("servers", json.encodeToString(ListSerializer(SavedServer.serializer()), list)).apply()
    }

    fun deleteServer(pubkey: String) {
        val list = servers().filterNot { it.pubkey == pubkey }
        prefs.edit().putString("servers", json.encodeToString(ListSerializer(SavedServer.serializer()), list)).apply()
    }

    // ---- layouts -------------------------------------------------------------------------

    fun userLayouts(): List<Layout> =
        (layoutsDir.listFiles { f -> f.name.endsWith(".glayout.json") } ?: emptyArray())
            .sortedBy { it.name }
            .mapNotNull { LayoutJson.parse(it.readText()).layout }

    fun allLayouts(): List<Layout> = Presets.all + userLayouts()

    fun layout(id: String): Layout? = Presets.byId(id) ?: userLayouts().firstOrNull { it.id == id }

    fun saveLayout(l: Layout) {
        require(!Presets.isPreset(l.id)) { "built-in layouts are read-only" }
        // write-then-rename so a crash never leaves a half-written layout
        val f = File(layoutsDir, "${l.id}.glayout.json")
        val tmp = File(layoutsDir, "${l.id}.tmp")
        tmp.writeText(LayoutJson.encode(l))
        if (!tmp.renameTo(f)) { f.writeText(tmp.readText()); tmp.delete() }
    }

    fun deleteLayout(id: String) {
        File(layoutsDir, "$id.glayout.json").delete()
    }

    /** An unsaved copy with a fresh id and a unique "X copy", "X copy 2" name. Nothing is written until the editor saves it. */
    fun copyOf(l: Layout): Layout {
        val taken = allLayouts().map { it.name }.toSet()
        val base = l.name.removeSuffix(" copy").replace(Regex(" copy \\d+$"), "")
        var name = "$base copy"
        var n = 2
        while (name in taken) name = "$base copy ${n++}"
        return l.copy(id = java.util.UUID.randomUUID().toString(), name = name.take(60), author = null)
    }

    /** Copy and save in one step (the Copy button in the layout list). */
    fun duplicate(l: Layout): Layout = copyOf(l).also { saveLayout(it) }

    fun newBlank(): Layout {
        val taken = allLayouts().map { it.name }.toSet()
        var n = 1
        while ("My layout $n" in taken) n++
        return Layout(id = java.util.UUID.randomUUID().toString(), name = "My layout $n", mode = "both", defaults = com.gamepadlink.layout.Defaults(opacity = 0.9f), controls = emptyList())
    }
}
