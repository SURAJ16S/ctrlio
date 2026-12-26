package com.gamepadlink.protocol

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Wire format of PROTOCOL.md (as built, section 13). All integers little-endian. */
object W {
    const val MAGIC = 0x474C
    const val VERSION = 1
    const val HEADER_LEN = 16
    const val TAG_LEN = 16
    const val MAX_DATAGRAM = 512
    const val MAX_KEYS = 24
    const val MAX_NAME = 32
    const val DISCOVER_MIN_PAYLOAD = 80

    const val T_DISCOVER = 0x01
    const val T_ANNOUNCE = 0x02
    const val T_HELLO = 0x03
    const val T_ACCEPT = 0x04
    const val T_REJECT = 0x05
    const val T_STATE = 0x10
    const val T_STATE_ACK = 0x11
    const val T_PING = 0x20
    const val T_PONG = 0x21
    const val T_RUMBLE = 0x30
    const val T_TEXT = 0x31
    const val T_AUDIO_CTL = 0x50
    const val T_AUDIO_DATA = 0x51
    const val AUDIO_FMT_PCM16_48K_STEREO = 1
    const val T_BYE = 0x40

    const val MODE_PAD = 0
    const val MODE_KBM = 1
    const val MODE_BOTH = 2

    const val REJECT_BAD_CODE = 1
    const val REJECT_FULL = 2
    const val REJECT_REVOKED = 3
    const val REJECT_VERSION = 4
    const val REJECT_RATE = 5

    fun isPlain(type: Int) = type == T_DISCOVER || type == T_ANNOUNCE || type == T_HELLO || type == T_REJECT
}

fun leBuffer(n: Int): ByteBuffer = ByteBuffer.allocate(n).order(ByteOrder.LITTLE_ENDIAN)
fun leWrap(b: ByteArray): ByteBuffer = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)

/** `sessionId` is a u32 kept in an Int; `seq` is a u64 kept in a Long (never reaches 2^63). */
data class Header(val version: Int, val type: Int, val sessionId: Int, val seq: Long) {
    fun toBytes(): ByteArray {
        val b = leBuffer(W.HEADER_LEN)
        b.putShort(W.MAGIC.toShort())
        b.put(version.toByte())
        b.put(type.toByte())
        b.putInt(sessionId)
        b.putLong(seq)
        return b.array()
    }

    companion object {
        fun parse(d: ByteArray): Header? {
            if (d.size < W.HEADER_LEN) return null
            val b = leWrap(d)
            if ((b.short.toInt() and 0xFFFF) != W.MAGIC) return null
            val v = b.get().toInt() and 0xFF
            val t = b.get().toInt() and 0xFF
            val sid = b.int
            val seq = b.long
            return Header(v, t, sid, seq)
        }
    }
}

/** Full input snapshot (PROTOCOL.md section 6). `padButtons` bits equal the XInput mask. */
data class GState(
    val stateSeq: Int = 0,
    val clientMs: Int = 0,
    val mode: Int = W.MODE_BOTH,
    val padButtons: Int = 0,
    val lt: Int = 0,
    val rt: Int = 0,
    val lx: Int = 0,
    val ly: Int = 0,
    val rx: Int = 0,
    val ry: Int = 0,
    val keys: List<Int> = emptyList(),
    val mouseButtons: Int = 0,
    val mouseDx: Int = 0,
    val mouseDy: Int = 0,
    val wheelV: Int = 0,
    val wheelH: Int = 0,
) {
    fun encode(): ByteArray {
        val ks = keys.take(W.MAX_KEYS)
        val b = leBuffer(4 + 4 + 1 + 4 + 2 + 8 + 1 + 2 * ks.size + 1 + 4 + 2)
        b.putInt(stateSeq)
        b.putInt(clientMs)
        b.put(mode.toByte())
        b.putInt(padButtons and 0xFFFF)
        b.put(lt.coerceIn(0, 255).toByte())
        b.put(rt.coerceIn(0, 255).toByte())
        for (v in intArrayOf(lx, ly, rx, ry)) b.putShort(v.coerceIn(-32768, 32767).toShort())
        b.put(ks.size.toByte())
        for (k in ks) b.putShort(k.toShort())
        b.put((mouseButtons and 0x1F).toByte())
        b.putShort(mouseDx.coerceIn(-32768, 32767).toShort())
        b.putShort(mouseDy.coerceIn(-32768, 32767).toShort())
        b.put(wheelV.coerceIn(-128, 127).toByte())
        b.put(wheelH.coerceIn(-128, 127).toByte())
        return b.array()
    }

    /** True when nothing is held and nothing is moving. */
    val isNeutral: Boolean
        get() = padButtons == 0 && lt == 0 && rt == 0 && keys.isEmpty() && mouseButtons == 0 &&
            lx == 0 && ly == 0 && rx == 0 && ry == 0 && mouseDx == 0 && mouseDy == 0 && wheelV == 0 && wheelH == 0

    /** What counts as an "edge": a press or release, as opposed to analogue motion. */
    fun edgeSignature(): List<Int> = listOf(mode, padButtons, if (lt > 0) 1 else 0, if (rt > 0) 1 else 0, mouseButtons,
        // A stick leaving or returning to centre is an edge too: letting go must reach the PC at once, in triplicate.
        (if (lx != 0) 1 else 0) or (if (ly != 0) 2 else 0) or (if (rx != 0) 4 else 0) or (if (ry != 0) 8 else 0)) + keys

    companion object {
        fun decode(d: ByteArray): GState? = try {
            val b = leWrap(d)
            val seq = b.int
            val ms = b.int
            val mode = b.get().toInt()
            val pad = b.int
            val lt = b.get().toInt() and 0xFF
            val rt = b.get().toInt() and 0xFF
            val lx = b.short.toInt()
            val ly = b.short.toInt()
            val rx = b.short.toInt()
            val ry = b.short.toInt()
            val n = b.get().toInt() and 0xFF
            if (n > W.MAX_KEYS || mode > 2) null else {
                val keys = List(n) { b.short.toInt() and 0xFFFF }
                val mb = b.get().toInt() and 0xFF
                GState(seq, ms, mode, pad, lt, rt, lx, ly, rx, ry, keys, mb, b.short.toInt(), b.short.toInt(), b.get().toInt(), b.get().toInt())
            }
        } catch (e: Exception) {
            null
        }
    }
}
