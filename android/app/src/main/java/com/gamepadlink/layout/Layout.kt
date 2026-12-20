package com.gamepadlink.layout

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Layout schema v1 (LAYOUT_SCHEMA.md). A layout is pure data: nothing in it is ever executed. */
@Serializable
data class Layout(
    val schema: Int = 1,
    val id: String,
    val name: String,
    val author: String? = null,
    val orientation: String = "landscape",
    val mode: String = "gamepad",
    val haptics: Haptics = Haptics(),
    val defaults: Defaults = Defaults(),
    val controls: List<Control> = emptyList(),
    val pages: List<Page> = emptyList(),
    val startPage: String? = null,
)

@Serializable
data class Haptics(val enabled: Boolean = true, val intensity: Float = 0.5f)

@Serializable
data class Defaults(val opacity: Float = 0.8f, val deadzone: Float = 0.1f)

@Serializable
data class Page(val id: String, val name: String = "")

@Serializable
data class Control(
    val id: String,
    val type: String,
    val x: Float,
    val y: Float,
    val w: Float,
    val h: Float = w,
    val shape: String? = null,
    val label: String? = null,
    val icon: String? = null,
    val color: String? = null,
    val opacity: Float? = null,
    val visible: Boolean = true,
    val layer: Int = 0,
    val page: String? = null,
    val bind: JsonElement? = null,
    val behavior: String? = null,
    val turboHz: Float? = null,
    val slideRelease: Boolean? = null,
    val diagonals: Boolean? = null,
    val deadzone: Float? = null,
    val curve: JsonElement? = null,
    val mode: String? = null,
    val invertY: Boolean? = null,
    val click: String? = null,
    val sensitivity: Float? = null,
    val tapToClick: Boolean? = null,
    val doubleTapDrag: Boolean? = null,
    val orientation: String? = null,
    val natural: Boolean? = null,
    val steps: List<JsonElement>? = null,
    val maxMs: Int? = null,
    val to: String? = null,
    val locked: Boolean? = null,
    /** Controls with the same group id move together in the editor (e.g. the A B X Y buttons). */
    val group: String? = null,
    /** Wheel: degrees of tilt from centre to full lock (default 90). */
    val range: Float? = null,
    /** "outline" draws a dark disc/pill with a thin ring (the racing look). */
    val style: String? = null,
) {
    /** `bind` as a list of target strings (string or array form). */
    fun bindList(): List<String> = when (val b = bind) {
        is JsonArray -> b.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        is JsonPrimitive -> listOfNotNull(b.contentOrNull)
        else -> emptyList()
    }

    /** `bind` as a name -> target map (object form). */
    fun bindMap(): Map<String, String> = (bind as? JsonObject)?.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }?.toMap() ?: emptyMap()

    val isRound: Boolean
        get() = when (type) {
            "stick", "dpad" -> true
            "button" -> (shape ?: "circle") == "circle"
            else -> shape == "circle"
        }
}

object LayoutJson {
    val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
        encodeDefaults = false
        explicitNulls = false
        isLenient = false
    }

    const val MAX_CONTROLS = 128
    val TYPES = setOf("button", "dpad", "stick", "trigger", "touchpad", "scroll", "label", "macro", "page_switch", "gyro", "wheel")

    fun encode(l: Layout): String = json.encodeToString(Layout.serializer(), l)

    class Result(val layout: Layout?, val errors: List<String>, val warnings: List<String>)

    /** Parse + validate. Errors reject the layout; positions are clamped instead of rejected. */
    fun parse(text: String): Result {
        val errors = mutableListOf<String>()
        val warnings = mutableListOf<String>()
        val l = try {
            json.decodeFromString(Layout.serializer(), text)
        } catch (e: Exception) {
            return Result(null, listOf("Not a valid layout file: ${e.message?.lines()?.firstOrNull()}"), emptyList())
        }
        if (l.schema != 1) errors += "Unsupported schema ${l.schema} (this app understands 1). Update the app."
        if (l.name.isBlank() || l.name.length > 60) errors += "Name must be 1-60 characters."
        if (l.orientation != "landscape" && l.orientation != "portrait") errors += "orientation must be landscape or portrait."
        if (l.mode !in setOf("gamepad", "kbm", "both")) errors += "mode must be gamepad, kbm or both."
        if (l.controls.size > MAX_CONTROLS) errors += "At most $MAX_CONTROLS controls (found ${l.controls.size})."
        val ids = HashSet<String>()
        val pageIds = l.pages.map { it.id }.toSet()
        val idRe = Regex("[a-z0-9_-]{1,32}")
        for (c in l.controls) {
            if (!idRe.matches(c.id)) errors += "Control id '${c.id}' must match [a-z0-9_-]{1,32}."
            if (!ids.add(c.id)) errors += "Duplicate control id '${c.id}'."
            if (c.type !in TYPES) errors += "Control '${c.id}': unknown type '${c.type}'."
            if (c.w !in 0.02f..1f) errors += "Control '${c.id}': w must be 0.02-1."
            if (c.page != null && c.page !in pageIds) errors += "Control '${c.id}': unknown page '${c.page}'."
            if (c.type == "macro") {
                val steps = c.steps ?: emptyList()
                if (steps.size > 32) errors += "Macro '${c.id}': at most 32 steps."
                if ((c.maxMs ?: 2000) > 5000) errors += "Macro '${c.id}': maxMs is at most 5000."
            }
            if (c.type == "page_switch" && c.to !in pageIds) errors += "Control '${c.id}': page_switch target '${c.to}' does not exist."
            for (t in c.bindList() + c.bindMap().values + listOfNotNull(c.click)) {
                if (Bindings.parse(t) == null) errors += "Control '${c.id}': unknown binding '$t'."
            }
            for (t in macroTargets(c)) if (Bindings.parse(t) == null) errors += "Macro '${c.id}': unknown binding '$t'."
            if (l.mode == "kbm" && c.bindList().any { it.startsWith("pad:") || it.startsWith("axis:") }) warnings += "Control '${c.id}' uses a gamepad binding in a keyboard/mouse layout."
        }
        if (l.startPage != null && l.startPage !in pageIds) errors += "startPage '${l.startPage}' does not exist."
        return Result(if (errors.isEmpty()) clamp(l) else null, errors, warnings)
    }

    private fun clamp(l: Layout) = l.copy(controls = l.controls.map { it.copy(x = it.x.coerceIn(0f, 1f), y = it.y.coerceIn(0f, 1f), h = it.h.coerceIn(0.02f, 1f)) })

    fun macroTargets(c: Control): List<String> = (c.steps ?: emptyList()).flatMap { s ->
        val o = s as? JsonObject ?: return@flatMap emptyList()
        listOf("down", "up", "tap").flatMap { k -> (o[k] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: emptyList() }
    }

    fun num(e: JsonElement?): Double? = (e as? JsonPrimitive)?.doubleOrNull
}
