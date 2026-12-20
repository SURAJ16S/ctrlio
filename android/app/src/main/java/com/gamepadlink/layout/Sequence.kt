package com.gamepadlink.layout

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull

/**
 * What the sequence editor works with. A sequence is a short list of presses, holds and waits that runs
 * once, in order, when the button is tapped. It is stored in the layout as macro `steps` (LAYOUT_SCHEMA.md).
 */
sealed interface SeqItem {
    /** Press these together for a moment (about 50 ms), then let go. */
    data class Press(val keys: List<String>) : SeqItem
    /** Hold these down for [ms], then let go. */
    data class Hold(val keys: List<String>, val ms: Int) : SeqItem
    /** Do nothing for [ms]. */
    data class Wait(val ms: Int) : SeqItem
}

object Sequence {
    const val MAX_STEPS = 32
    const val MAX_TOTAL_MS = 4800
    const val PRESS_MS = 50

    fun toSteps(items: List<SeqItem>): List<JsonElement> = items.flatMap { it ->
        when (it) {
            is SeqItem.Press -> listOf(buildJsonObject { put("tap", JsonArray(it.keys.map { k -> JsonPrimitive(k) })) })
            is SeqItem.Hold -> listOf(
                buildJsonObject { put("down", JsonArray(it.keys.map { k -> JsonPrimitive(k) })) },
                buildJsonObject { put("wait", JsonPrimitive(it.ms)) },
                buildJsonObject { put("up", JsonArray(it.keys.map { k -> JsonPrimitive(k) })) },
            )
            is SeqItem.Wait -> listOf(buildJsonObject { put("wait", JsonPrimitive(it.ms)) })
        }
    }

    fun stepCount(items: List<SeqItem>) = toSteps(items).size

    /** How long the whole thing runs, including the final release. */
    fun totalMs(items: List<SeqItem>): Int = items.sumOf {
        when (it) { is SeqItem.Press -> PRESS_MS; is SeqItem.Hold -> it.ms; is SeqItem.Wait -> it.ms }
    }

    /** Longest the engine may keep this running. A little slack so the last release always happens. */
    fun maxMs(items: List<SeqItem>): Int = (totalMs(items) + 250).coerceIn(300, 5000)

    /** Read steps back into editor items. Null when the steps use shapes this editor does not make. */
    fun fromSteps(steps: List<JsonElement>?): List<SeqItem>? {
        val out = mutableListOf<SeqItem>()
        val s = steps ?: return out
        var i = 0
        fun list(o: JsonObject, k: String) = (o[k] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        while (i < s.size) {
            val o = s[i] as? JsonObject ?: return null
            val tap = list(o, "tap"); val down = list(o, "down"); val up = list(o, "up"); val wait = LayoutJson.num(o["wait"])
            when {
                tap != null && down == null && up == null && wait == null -> { out += SeqItem.Press(tap); i++ }
                down != null && tap == null && up == null && wait == null -> {
                    val w = (s.getOrNull(i + 1) as? JsonObject)?.let { LayoutJson.num(it["wait"]) }
                    val u = (s.getOrNull(i + 2) as? JsonObject)?.let { list(it, "up") }
                    if (w == null || u == null || u.toSet() != down.toSet()) return null
                    out += SeqItem.Hold(down, w.toInt()); i += 3
                }
                wait != null && tap == null && down == null && up == null -> { out += SeqItem.Wait(wait.toInt()); i++ }
                else -> return null
            }
        }
        return out
    }

    /** One-line description of an item for the editor list. */
    fun describe(it: SeqItem, name: (String) -> String): String = when (it) {
        is SeqItem.Press -> "Press " + it.keys.joinToString(" + ", transform = name)
        is SeqItem.Hold -> "Hold " + it.keys.joinToString(" + ", transform = name) + " for " + fmt(it.ms)
        is SeqItem.Wait -> "Wait " + fmt(it.ms)
    }

    fun fmt(ms: Int) = if (ms % 1000 == 0) "${ms / 1000} s" else if (ms >= 1000) "%.2f s".format(ms / 1000.0) else "$ms ms"
}
