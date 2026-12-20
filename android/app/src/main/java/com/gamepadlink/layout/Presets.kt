package com.gamepadlink.layout

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject

/** Built-in layouts. Read-only: editing one saves a copy (LAYOUT_SCHEMA.md section 9). */
object Presets {
    private fun arr(vararg s: String): JsonArray = buildJsonArray { s.forEach { add(JsonPrimitive(it)) } }
    private fun obj(vararg p: Pair<String, String>): JsonObject = buildJsonObject { p.forEach { put(it.first, JsonPrimitive(it.second)) } }

    private fun btn(id: String, x: Float, y: Float, w: Float, label: String, color: String?, vararg bind: String, shape: String? = null, h: Float = w, behavior: String? = null) =
        Control(id, "button", x, y, w, h, shape = shape, label = label, color = color, bind = arr(*bind), behavior = behavior)

    private fun pad(id: String, x: Float, y: Float, w: Float, label: String, vararg bind: String) =
        Control(id, "button", x, y, w, w, shape = "circle", label = label, bind = arr(*bind))

    private fun trig(id: String, x: Float, y: Float, w: Float, label: String, axis: String) =
        Control(id, "trigger", x, y, w, w, shape = "circle", label = label, bind = JsonPrimitive(axis), mode = "digital")

    // Positions follow the familiar twin-stick phone layout: d-pad and left stick on the left,
    // right stick and face buttons on the right, bumpers/triggers in columns beside the sticks.
    private fun Layout.grouped(vararg g: Pair<String, List<String>>): Layout =
        copy(controls = controls.map { c -> g.firstOrNull { c.id in it.second }?.let { c.copy(group = it.first) } ?: c })

    val xbox = Layout(
        id = "preset-xbox",
        name = "Xbox",
        author = "Ctrlio",
        mode = "gamepad",
        defaults = Defaults(opacity = 0.9f),
        controls = listOf(
            Control("dpad", "dpad", 0.22f, 0.26f, 0.17f, bind = obj("up" to "pad:up", "down" to "pad:down", "left" to "pad:left", "right" to "pad:right"), diagonals = true),
            Control("ls", "stick", 0.13f, 0.72f, 0.174f, bind = obj("x" to "axis:lx", "y" to "axis:ly"), mode = "fixed", click = "pad:ls"),
            Control("rs", "stick", 0.78f, 0.26f, 0.155f, bind = obj("x" to "axis:rx", "y" to "axis:ry"), mode = "fixed", click = "pad:rs"),
            trig("lt", 0.068f, 0.39f, 0.08f, "LT", "axis:lt"),
            pad("lb", 0.28f, 0.61f, 0.08f, "LB", "pad:lb"),
            trig("lt2", 0.28f, 0.86f, 0.08f, "LT", "axis:lt"),
            trig("rt", 0.932f, 0.39f, 0.08f, "RT", "axis:rt"),
            pad("rb", 0.718f, 0.61f, 0.08f, "RB", "pad:rb"),
            trig("rt2", 0.718f, 0.86f, 0.08f, "RT", "axis:rt"),
            pad("y", 0.868f, 0.578f, 0.08f, "Y", "pad:y"),
            pad("x", 0.804f, 0.72f, 0.08f, "X", "pad:x"),
            pad("b", 0.932f, 0.72f, 0.08f, "B", "pad:b"),
            pad("a", 0.868f, 0.863f, 0.08f, "A", "pad:a"),
            pad("back", 0.3946f, 0.3232f, 0.044f, "←", "pad:back"),
            Control("gyro", "gyro", 0.5f, 0.3232f, 0.047f, 0.047f, shape = "circle", label = "⟳"),
            pad("start", 0.605f, 0.3232f, 0.044f, "▶", "pad:start"),
        ),
    ).grouped("face" to listOf("y", "x", "b", "a"), "centre" to listOf("back", "gyro", "start"))

    // Second twin-stick arrangement: d-pad on the left edge, both sticks low in the middle.
    val xbox2 = xbox.copy(
        id = "preset-xbox2",
        name = "Xbox 2",
        controls = listOf(
            Control("dpad", "dpad", 0.131f, 0.545f, 0.19f, bind = obj("up" to "pad:up", "down" to "pad:down", "left" to "pad:left", "right" to "pad:right"), diagonals = true),
            Control("ls", "stick", 0.341f, 0.724f, 0.17f, bind = obj("x" to "axis:lx", "y" to "axis:ly"), mode = "fixed"),
            Control("rs", "stick", 0.6575f, 0.724f, 0.17f, bind = obj("x" to "axis:rx", "y" to "axis:ry"), mode = "fixed"),
            trig("lt", 0.082f, 0.169f, 0.107f, "LT", "axis:lt"),
            pad("lb", 0.20f, 0.22f, 0.08f, "LB", "pad:lb"),
            trig("rt", 0.918f, 0.169f, 0.107f, "RT", "axis:rt"),
            pad("rb", 0.80f, 0.22f, 0.08f, "RB", "pad:rb"),
            pad("lsb", 0.192f, 0.857f, 0.084f, "LS", "pad:ls"),
            pad("rsb", 0.8075f, 0.857f, 0.084f, "RS", "pad:rs"),
            pad("y", 0.869f, 0.406f, 0.0775f, "Y", "pad:y"),
            pad("x", 0.806f, 0.545f, 0.0775f, "X", "pad:x"),
            pad("b", 0.931f, 0.545f, 0.0775f, "B", "pad:b"),
            pad("a", 0.869f, 0.684f, 0.0775f, "A", "pad:a"),
            pad("back", 0.3946f, 0.3232f, 0.044f, "←", "pad:back"),
            Control("gyro", "gyro", 0.5f, 0.3232f, 0.047f, 0.047f, shape = "circle", label = "⟳"),
            pad("start", 0.605f, 0.3232f, 0.044f, "▶", "pad:start"),
        ),
    ).grouped("face" to listOf("y", "x", "b", "a"), "centre" to listOf("back", "gyro", "start"), "shoulder-l" to listOf("lt", "lb"), "shoulder-r" to listOf("rt", "rb"))

    // Keyboard and mouse on ONE screen: the main keyboard block takes the left two thirds, the right panel
    // holds the touchpad, scroll strip, the three click buttons and the arrow keys. Everything is live at once,
    // so you can type, click and move the pointer with different fingers at the same time.
    val keyboard: Layout = run {
        val rows = listOf(
            listOf("esc" to 1f) + (1..12).map { "f$it" to 14f / 12f },
            ('1'..'9').map { it.toString() to 1f } + listOf("0" to 1f, "minus" to 1f, "equals" to 1f, "backspace" to 3f),
            listOf("tab" to 1.5f) + "qwertyuiop".map { it.toString() to 1f } + listOf("lbracket" to 1f, "rbracket" to 1f, "backslash" to 1.5f),
            listOf("capslock" to 1.75f) + "asdfghjkl".map { it.toString() to 1f } + listOf("semicolon" to 1f, "quote" to 1f, "enter" to 2.25f),
            listOf("lshift" to 2.25f) + "zxcvbnm".map { it.toString() to 1f } + listOf("comma" to 1f, "period" to 1f, "slash" to 1f, "rshift" to 2.75f),
            listOf("lctrl" to 1.25f, "lwin" to 1.25f, "lalt" to 1.25f, "space" to 7.5f, "ralt" to 1.25f, "rwin" to 1.25f, "rctrl" to 1.25f),
        )
        val caption = mapOf("esc" to "Esc", "backspace" to "⌫", "tab" to "Tab", "capslock" to "Caps", "enter" to "Enter", "lshift" to "Shift", "rshift" to "Shift",
            "lctrl" to "Ctrl", "rctrl" to "Ctrl", "lalt" to "Alt", "ralt" to "Alt", "lwin" to "Win", "rwin" to "Win", "space" to "", "minus" to "-", "equals" to "=",
            "lbracket" to "[", "rbracket" to "]", "backslash" to "\\", "semicolon" to ";", "quote" to "'", "comma" to ",", "period" to ".", "slash" to "/",
            "left" to "◀", "right" to "▶", "up" to "▲", "down" to "▼")
        val left = 0.012f
        val u = 0.66f / 15f
        val rowH = 0.145f; val pitch = 0.158f; val top = 0.095f
        val out = mutableListOf<Control>()
        fun key(id: String, x: Float, y: Float, w: Float, name: String) {
            val label = caption[name] ?: name.uppercase()
            val mod = name in setOf("lctrl", "rctrl", "lshift", "rshift", "lalt", "ralt", "lwin", "rwin")
            out += Control(id, "button", x, y, w * u - 0.004f, rowH, shape = "rounded", label = label.ifEmpty { null }, bind = arr("key:$name"), behavior = if (mod) "latch" else null)
        }
        rows.forEachIndexed { r, row ->
            var cum = 0f
            for ((name, w) in row) { key("k-$name-$r", left + (cum + w / 2f) * u, top + r * pitch, w, name); cum += w }
        }
        // right panel: x from 0.69 to 0.99
        out += Control("m-pad", "touchpad", 0.8175f, 0.325f, 0.235f, 0.31f, shape = "rounded", label = "Touchpad", bind = obj("move" to "mouse:move"), sensitivity = 1.0f, tapToClick = true)
        out += Control("m-scroll", "scroll", 0.9655f, 0.325f, 0.05f, 0.31f, shape = "rounded", label = "", bind = JsonPrimitive("mouse:wheel"), orientation = "vertical")
        out += Control("m-left", "button", 0.7465f, top + 3 * pitch, 0.093f, rowH, shape = "rounded", label = "Left", bind = arr("mouse:left"))
        out += Control("m-mid", "button", 0.845f, top + 3 * pitch, 0.093f, rowH, shape = "rounded", label = "Mid", bind = arr("mouse:middle"))
        out += Control("m-right", "button", 0.9435f, top + 3 * pitch, 0.093f, rowH, shape = "rounded", label = "Right", bind = arr("mouse:right"))
        val kw = 0.075f
        fun arrow(name: String, x: Float, y: Float) {
            out += Control("k-$name", "button", x, y, kw, rowH, shape = "rounded", label = caption[name], bind = arr("key:$name"))
        }
        arrow("up", 0.845f, top + 4 * pitch)
        arrow("left", 0.845f - 0.08f, top + 5 * pitch); arrow("down", 0.845f, top + 5 * pitch); arrow("right", 0.845f + 0.08f, top + 5 * pitch)
        Layout(id = "preset-keyboard", name = "Keyboard", author = "Ctrlio", mode = "kbm", defaults = Defaults(opacity = 0.9f), controls = out)
    }

    val touchpad = Layout(
        id = "preset-touchpad",
        name = "Touchpad",
        author = "Ctrlio",
        mode = "kbm",
        controls = listOf(
            Control("pad", "touchpad", 0.42f, 0.40f, 0.76f, 0.70f, shape = "rounded", label = "Touchpad", bind = obj("move" to "mouse:move"), sensitivity = 1.0f, tapToClick = true),
            Control("scroll", "scroll", 0.90f, 0.40f, 0.1f, 0.70f, shape = "rounded", label = "Scroll", bind = JsonPrimitive("mouse:wheel"), orientation = "vertical", sensitivity = 1f),
            Control("lmb", "button", 0.30f, 0.93f, 0.2f, 0.12f, shape = "rounded", label = "Left", bind = arr("mouse:left")),
            Control("mmb", "button", 0.50f, 0.93f, 0.1f, 0.12f, shape = "rounded", label = "Mid", bind = arr("mouse:middle")),
            Control("rmb", "button", 0.70f, 0.93f, 0.2f, 0.12f, shape = "rounded", label = "Right", bind = arr("mouse:right")),
        ),
    )

    // Presentation remote, tuned for Google Slides in a browser (also fine for PowerPoint's Prev/Next, Esc, Home, B, W).
    // The top band is left clear for the connect / settings icons. Every small key is a "tap": a clean 50 ms press.
    // Start = Ctrl+F5 (present from the beginning), From here = Ctrl+Shift+F5. Laser = L (Google Slides laser pointer).
    // Highlight = the reserved key 0x6F: the PC app draws a translucent circle that follows the pointer (no other app needed).
    val presentation: Layout = run {
        fun key(id: String, x: Float, y: Float, w: Float, label: String, vararg bind: String) =
            Control(id, "button", x, y, w, 0.13f, shape = "rounded", label = label, bind = arr(*bind), behavior = "tap")
        Layout(
            id = "preset-slides",
            name = "Present",
            author = "Ctrlio",
            mode = "kbm",
            defaults = Defaults(opacity = 0.9f),
            controls = listOf(
                key("start", 0.10f, 0.235f, 0.15f, "Start", "key:lctrl", "key:f5"),
                key("here", 0.27f, 0.235f, 0.17f, "From here", "key:lctrl", "key:lshift", "key:f5"),
                key("black", 0.44f, 0.235f, 0.15f, "Black", "key:b"),
                key("white", 0.60f, 0.235f, 0.15f, "White", "key:w"),
                key("esc", 0.76f, 0.235f, 0.12f, "End", "key:esc"),
                key("home", 0.92f, 0.235f, 0.12f, "First", "key:home"),
                key("laser", 0.10f, 0.395f, 0.15f, "Laser", "key:l"),
                key("hilite", 0.27f, 0.395f, 0.17f, "Highlight", "key:0x6f"),
                Control("prev", "button", 0.17f, 0.665f, 0.30f, 0.27f, shape = "rounded", label = "◀  Prev", bind = arr("key:left")),
                Control("next", "button", 0.50f, 0.665f, 0.30f, 0.27f, shape = "rounded", label = "Next  ▶", bind = arr("key:right")),
                Control("pointer", "touchpad", 0.84f, 0.64f, 0.28f, 0.30f, shape = "rounded", label = "Pointer", bind = obj("move" to "mouse:move"), sensitivity = 1.0f, tapToClick = true),
                Control("click", "button", 0.84f, 0.88f, 0.28f, 0.13f, shape = "rounded", label = "Click", bind = arr("mouse:left")),
            ),
        )
    }

    // Racing: tilt the phone to steer, four analog pedals, gear shifters, lights and horn (the Racepad look).
    val racepad: Layout = run {
        val purple = "#A855F7"
        fun pedal(id: String, x: Float, label: String, bind: String) =
            Control(id, "trigger", x, 0.486f, 0.1175f, 0.611f, shape = "pedal", label = label, bind = JsonPrimitive(bind), mode = "analog", color = purple)
        fun round(id: String, x: Float, y: Float, label: String?, icon: String?, vararg bind: String) =
            Control(id, "button", x, y, 0.0633f, 0.0633f, shape = "circle", label = label, icon = icon, bind = arr(*bind), style = "outline", color = purple)
        fun cap(id: String, x: Float, text: String) = Control(id, "label", x, 0.966f, 0.1f, 0.05f, label = text)
        Layout(
            id = "preset-racepad", name = "Racing", author = "Ctrlio", mode = "both", defaults = Defaults(opacity = 0.9f),
            controls = listOf(
                pedal("hbrake", 0.096f, "H-BRAKE", "key:space"), pedal("clutch", 0.22f, "CLUTCH", "key:lshift"),
                pedal("brake", 0.78f, "BRAKE", "axis:lt"), pedal("speed", 0.903f, "SPEED", "axis:rt"),
                Control("wheel", "wheel", 0.5f, 0.30f, 0.17f, 0.22f, bind = JsonPrimitive("axis:lx"), range = 90f, color = purple),
                Control("title", "label", 0.5f, 0.535f, 0.2f, 0.06f, label = "RACING"),
                round("rewind", 0.5f, 0.655f, null, "rewind", "pad:y"), cap("c-rewind", 0.5f, "REWIND").copy(y = 0.765f),
                Control("gdown", "button", 0.78f, 0.093f, 0.117f, 0.095f, shape = "rounded", label = "GEAR ▼", bind = arr("pad:lb"), style = "outline", color = purple),
                Control("gup", "button", 0.903f, 0.093f, 0.117f, 0.095f, shape = "rounded", label = "GEAR ▲", bind = arr("pad:rb"), style = "outline", color = purple),
                round("up", 0.3217f, 0.731f, "▲", null, "pad:up"), round("left", 0.2525f, 0.887f, "◀", null, "pad:left"),
                round("down", 0.3217f, 0.887f, "▼", null, "pad:down"), round("right", 0.391f, 0.887f, "▶", null, "pad:right"),
                round("y", 0.678f, 0.731f, "Y", null, "pad:y"), round("x", 0.608f, 0.887f, "X", null, "pad:x"),
                round("a", 0.678f, 0.887f, "A", null, "pad:a"), round("b", 0.7475f, 0.887f, "B", null, "pad:b"),
                round("lights", 0.0775f, 0.869f, null, "lights", "key:l"), round("horn", 0.158f, 0.869f, null, "horn", "key:h"),
                round("cam", 0.835f, 0.869f, null, "cam", "pad:rs").copy(w = 0.056f, h = 0.056f), round("back", 0.9f, 0.869f, "←", null, "pad:back").copy(w = 0.056f, h = 0.056f), round("start", 0.965f, 0.869f, "▶", null, "pad:start").copy(w = 0.056f, h = 0.056f),
                cap("c-lights", 0.0775f, "LIGHTS"), cap("c-horn", 0.158f, "HORN"), cap("c-cam", 0.835f, "CAM"), cap("c-back", 0.9f, "BACK"), cap("c-start", 0.965f, "START"),
            ),
        )
    }

    val all: List<Layout> = listOf(xbox, xbox2, racepad, touchpad, presentation, keyboard)
    fun byId(id: String): Layout? = all.firstOrNull { it.id == id }
    fun isPreset(id: String) = id.startsWith("preset-")
}
