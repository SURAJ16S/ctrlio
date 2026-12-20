package com.gamepadlink.layout

/** What a control drives. Names map to the server's STATE fields (PROTOCOL.md section 6). */
sealed interface Target {
    /** XInput bit mask (bits 0-15). */
    data class Pad(val mask: Int, val name: String) : Target
    /** 0 lx, 1 ly, 2 rx, 3 ry, 4 lt, 5 rt */
    data class Axis(val index: Int) : Target
    data class Key(val hid: Int) : Target
    /** 0 left, 1 right, 2 middle, 3 x1, 4 x2 */
    data class Mouse(val button: Int) : Target
    data object MouseMove : Target
    data object Wheel : Target
}

object Bindings {
    private val PAD = mapOf(
        "up" to 0, "down" to 1, "left" to 2, "right" to 3, "start" to 4, "back" to 5, "ls" to 6, "rs" to 7,
        "lb" to 8, "rb" to 9, "guide" to 10, "a" to 12, "b" to 13, "x" to 14, "y" to 15,
    )
    private val AXES = mapOf("lx" to 0, "ly" to 1, "rx" to 2, "ry" to 3, "lt" to 4, "rt" to 5)
    private val MOUSE = mapOf("left" to 0, "right" to 1, "middle" to 2, "x1" to 3, "x2" to 4)

    /** USB HID keyboard usage names (page 0x07). Raw codes like key:0x04 are also accepted. */
    val KEYS: Map<String, Int> = buildMap {
        for (i in 0 until 26) put(('a' + i).toString(), 0x04 + i)
        for (i in 1..9) put(i.toString(), 0x1D + i)
        put("0", 0x27)
        put("enter", 0x28); put("esc", 0x29); put("backspace", 0x2A); put("tab", 0x2B); put("space", 0x2C)
        put("minus", 0x2D); put("equals", 0x2E); put("lbracket", 0x2F); put("rbracket", 0x30); put("backslash", 0x31)
        put("semicolon", 0x33); put("quote", 0x34); put("grave", 0x35); put("comma", 0x36); put("period", 0x37); put("slash", 0x38)
        put("capslock", 0x39)
        for (i in 1..12) put("f$i", 0x39 + i)
        put("printscreen", 0x46); put("scrolllock", 0x47); put("pause", 0x48); put("insert", 0x49); put("home", 0x4A)
        put("pageup", 0x4B); put("delete", 0x4C); put("end", 0x4D); put("pagedown", 0x4E)
        put("right", 0x4F); put("left", 0x50); put("down", 0x51); put("up", 0x52)
        put("lctrl", 0xE0); put("lshift", 0xE1); put("lalt", 0xE2); put("lwin", 0xE3)
        put("rctrl", 0xE4); put("rshift", 0xE5); put("ralt", 0xE6); put("rwin", 0xE7)
    }

    /** Parse "pad:a", "axis:lx", "key:w", "key:0x04", "mouse:left", "mouse:move", "mouse:wheel". */
    fun parse(s: String): Target? {
        val i = s.indexOf(':')
        if (i <= 0) return null
        val kind = s.substring(0, i)
        val name = s.substring(i + 1).lowercase()
        return when (kind) {
            "pad" -> PAD[name]?.let { Target.Pad(1 shl it, name) }
            "axis" -> AXES[name]?.let { Target.Axis(it) }
            "key" -> (KEYS[name] ?: if (name.startsWith("0x")) name.substring(2).toIntOrNull(16) else null)?.takeIf { it in 0x04..0xE7 }?.let { Target.Key(it) }
            "mouse" -> when (name) {
                "move" -> Target.MouseMove
                "wheel" -> Target.Wheel
                else -> MOUSE[name]?.let { Target.Mouse(it) }
            }
            else -> null
        }
    }

    /** A short caption for a binding, used for default labels. */
    fun caption(s: String): String = s.substringAfter(':').uppercase()

    val allExamples = listOf("pad:a", "pad:b", "pad:x", "pad:y", "pad:lb", "pad:rb", "pad:start", "pad:back", "key:space", "key:lshift", "key:e", "mouse:left", "mouse:right")
}
