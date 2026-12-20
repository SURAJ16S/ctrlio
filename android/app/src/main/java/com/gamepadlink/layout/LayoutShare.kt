package com.gamepadlink.layout

import java.io.ByteArrayOutputStream
import java.util.zip.Deflater
import java.util.zip.Inflater

/**
 * Turns a layout into a short link (`ctrlio://layout/<data>`) and back, so layouts can travel as a QR code
 * or a chat message. The data is the layout JSON, compressed. A layout is pure data and is always checked by
 * [LayoutJson.parse] before it is used, so a link can never run anything.
 */
object LayoutShare {
    const val PREFIX = "ctrlio://layout/"
    /** Largest link we try to read. */
    const val MAX_LINK = 60_000
    /** Largest layout JSON we will unpack (a decompression-bomb guard). */
    const val MAX_JSON = 300_000
    /** Binary capacity of the biggest QR code at low error correction. */
    const val QR_MAX = 2900

    private val compact = kotlinx.serialization.json.Json { ignoreUnknownKeys = true; encodeDefaults = false; explicitNulls = false }

    fun link(l: Layout): String {
        val json = compact.encodeToString(Layout.serializer(), l.copy(author = l.author)).toByteArray(Charsets.UTF_8)
        val d = Deflater(9, true)
        d.setInput(json); d.finish()
        val out = ByteArrayOutputStream(); val buf = ByteArray(4096)
        while (!d.finished()) out.write(buf, 0, d.deflate(buf))
        d.end()
        return PREFIX + b64(out.toByteArray())
    }

    fun fitsInQr(link: String) = link.length <= QR_MAX

    /** Accepts a ctrlio link, the bare data part, or plain layout JSON. */
    fun read(text: String): LayoutJson.Result {
        val t = text.trim()
        if (t.startsWith("{")) return LayoutJson.parse(t)
        if (t.length > MAX_LINK) return LayoutJson.Result(null, listOf("That is too big to be a layout."), emptyList())
        val data = t.removePrefix(PREFIX).trim()
        val bytes = unb64(data) ?: return LayoutJson.Result(null, listOf("That is not a Ctrlio layout link."), emptyList())
        val json = inflate(bytes) ?: return LayoutJson.Result(null, listOf("The layout link is damaged or too large."), emptyList())
        return LayoutJson.parse(json)
    }

    fun looksLikeLayout(text: String) = text.trim().let { it.startsWith(PREFIX) || it.startsWith("{") }

    private fun inflate(b: ByteArray): String? {
        val inf = Inflater(true)
        return try {
            inf.setInput(b)
            val out = ByteArrayOutputStream(); val buf = ByteArray(4096)
            while (!inf.finished()) {
                val n = inf.inflate(buf)
                if (n == 0 && (inf.needsInput() || inf.needsDictionary())) return null
                out.write(buf, 0, n)
                if (out.size() > MAX_JSON) return null
            }
            out.toString(Charsets.UTF_8.name())
        } catch (e: Exception) { null } finally { inf.end() }
    }

    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
    private fun b64(b: ByteArray): String {
        val sb = StringBuilder((b.size * 4 + 2) / 3)
        var i = 0
        while (i < b.size) {
            val n = (b[i].toInt() and 0xFF shl 16) or ((b.getOrNull(i + 1)?.toInt() ?: 0) and 0xFF shl 8) or ((b.getOrNull(i + 2)?.toInt() ?: 0) and 0xFF)
            sb.append(ALPHABET[n shr 18 and 63]).append(ALPHABET[n shr 12 and 63])
            if (i + 1 < b.size) sb.append(ALPHABET[n shr 6 and 63])
            if (i + 2 < b.size) sb.append(ALPHABET[n and 63])
            i += 3
        }
        return sb.toString()
    }
    private fun unb64(s: String): ByteArray? {
        val out = ByteArrayOutputStream()
        var acc = 0; var bits = 0
        for (ch in s) {
            if (ch == '=' || ch.isWhitespace()) continue
            val v = ALPHABET.indexOf(ch)
            if (v < 0) return null
            acc = acc shl 6 or v; bits += 6
            if (bits >= 8) { bits -= 8; out.write(acc shr bits and 0xFF) }
        }
        return if (out.size() == 0) null else out.toByteArray()
    }
}
