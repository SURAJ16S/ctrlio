package com.gamepadlink.protocol

sealed interface GlpEvent {
    data class Accepted(val slot: Int, val allowText: Boolean = false) : GlpEvent
    data class Rejected(val reason: Int) : GlpEvent
    data class StateAck(val stateSeq: Int, val textAck: Int) : GlpEvent
    data class Pong(val ts: Int, val maxPlayers: Int = 0, val players: Int = 0) : GlpEvent
    data class Rumble(val large: Int, val small: Int, val ms: Int) : GlpEvent
    data class Audio(val seq: Int, val tsMs: Int, val pcm: ByteArray) : GlpEvent
}

/** Server info from an ANNOUNCE datagram. */
data class Announce(val pubkey: ByteArray, val pairingOpen: Boolean, val port: Int, val name: String)

/**
 * Client side of the protocol, pure (no sockets, no clock): feed it datagrams, it returns events;
 * ask it to build packets. Mirrors server/src/client.rs.
 */
class GlpSession(private val staticSecret: ByteArray, private val serverPub: ByteArray, private val name: String) {
    private var nonce = ByteArray(16)
    private var eph: ByteArray? = null
    private var txKey: ByteArray? = null
    private var rxKey: ByteArray? = null
    private var sessionId = 0
    private var txSeq = 1L
    private var replay = ReplayWindow()
    private var nextStateSeq = 1

    val publicKey: ByteArray get() = Crypto.publicOf(staticSecret)
    val connected: Boolean get() = txKey != null

    /** Build a HELLO. `pairingCode != null` pairs a new device; null resumes a trusted one. */
    fun hello(pairingCode: String?): ByteArray {
        nonce = Crypto.randomBytes(16)
        val e = Crypto.newSecret()
        val cs = publicKey
        val ce = Crypto.publicOf(e)
        val flags = if (pairingCode != null) 1 else 0
        val transcript = "glp1-hello".toByteArray() + cs + ce + nonce + byteArrayOf(flags.toByte())
        val ss2 = Crypto.dh(staticSecret, serverPub) ?: error("server key is a low-order point")
        val proof = Crypto.helloProof(ss2, pairingCode, nonce, transcript)
        val nm = name.toByteArray(Charsets.UTF_8).let { if (it.size > W.MAX_NAME) it.copyOf(W.MAX_NAME) else it }
        val payload = cs + ce + nonce + byteArrayOf(flags.toByte()) + proof + byteArrayOf(nm.size.toByte()) + nm
        eph = e
        txKey = null
        rxKey = null
        txSeq = 1 // new session => new keys => counters restart
        replay = ReplayWindow()
        return Crypto.plain(W.T_HELLO, 0, 1, payload)
    }

    fun handle(data: ByteArray): GlpEvent? {
        val h = Header.parse(data) ?: return null
        when (h.type) {
            W.T_REJECT -> return if (data.size > W.HEADER_LEN) GlpEvent.Rejected(data[W.HEADER_LEN].toInt() and 0xFF) else null
            W.T_ACCEPT -> {
                val e = eph ?: return null
                val ss1 = Crypto.dh(e, serverPub) ?: return null
                val ss2 = Crypto.dh(staticSecret, serverPub) ?: return null
                val k = Crypto.sessionKeys(ss1, ss2, nonce, h.sessionId)
                val (_, pl) = Crypto.open(data, k.s2c) ?: return null
                if (!replay.check(h.seq)) return null
                replay.mark(h.seq)
                txKey = k.c2s
                rxKey = k.s2c
                sessionId = h.sessionId
                return GlpEvent.Accepted(pl.firstOrNull()?.toInt()?.and(0xFF) ?: return null, ((pl.getOrNull(1)?.toInt() ?: 0) and 1) == 1)
            }
            else -> {
                val rx = rxKey ?: return null
                if (h.sessionId != sessionId || !replay.check(h.seq)) return null
                val (_, pl) = Crypto.open(data, rx) ?: return null
                replay.mark(h.seq)
                val b = leWrap(pl)
                return try {
                    when (h.type) {
                        W.T_STATE_ACK -> GlpEvent.StateAck(b.int, b.short.toInt() and 0xFFFF)
                        W.T_PONG -> { val ts = b.int; if (b.remaining() >= 3) GlpEvent.Pong(ts, b.get().toInt() and 0xFF, b.short.toInt() and 0xFFFF) else GlpEvent.Pong(ts) }
                        W.T_AUDIO_DATA -> { val seq = b.int; val ts = b.int; val frames = b.short.toInt() and 0xFFFF; val pcm = ByteArray(minOf(frames * 4, b.remaining())); b.get(pcm); GlpEvent.Audio(seq, ts, pcm) }
                        W.T_RUMBLE -> GlpEvent.Rumble(b.get().toInt() and 0xFF, b.get().toInt() and 0xFF, b.short.toInt() and 0xFFFF)
                        else -> null
                    }
                } catch (ex: java.nio.BufferUnderflowException) {
                    null
                }
            }
        }
    }

    private fun send(type: Int, payload: ByteArray): ByteArray? {
        val k = txKey ?: return null
        return Crypto.seal(type, sessionId, txSeq++, k, payload)
    }

    /** Give a snapshot its sequence number. Re-send the *same* stamped snapshot via [statePacket]. */
    fun stamp(s: GState): GState = s.copy(stateSeq = nextStateSeq++)

    fun statePacket(s: GState): ByteArray? = send(W.T_STATE, s.encode())
    fun pingPacket(ts: Int): ByteArray? = send(W.T_PING, leBuffer(4).putInt(ts).array())
    fun audioCtlPacket(on: Boolean): ByteArray? = send(W.T_AUDIO_CTL, byteArrayOf(if (on) 1 else 0, W.AUDIO_FMT_PCM16_48K_STEREO.toByte()))
    fun byePacket(): ByteArray? = send(W.T_BYE, ByteArray(0))
    fun textPacket(id: Int, text: String): ByteArray? =
        send(W.T_TEXT, leBuffer(2).putShort(id.toShort()).array() + text.toByteArray(Charsets.UTF_8))

    companion object {
        fun discoverPacket(): ByteArray = Crypto.plain(W.T_DISCOVER, 0, 0, ByteArray(W.DISCOVER_MIN_PAYLOAD))

        fun parseAnnounce(d: ByteArray): Announce? {
            val h = Header.parse(d) ?: return null
            if (h.type != W.T_ANNOUNCE || h.version != W.VERSION) return null
            return try {
                val b = leWrap(d.copyOfRange(W.HEADER_LEN, d.size))
                val pk = ByteArray(32).also { b.get(it) }
                val flags = b.get().toInt()
                val port = b.short.toInt() and 0xFFFF
                val n = b.get().toInt() and 0xFF
                val nm = ByteArray(n).also { b.get(it) }
                Announce(pk, flags and 1 == 1, port, String(nm, Charsets.UTF_8))
            } catch (e: Exception) {
                null
            }
        }
    }
}
