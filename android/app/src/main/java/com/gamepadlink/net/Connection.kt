package com.gamepadlink.net

import com.gamepadlink.protocol.GState
import com.gamepadlink.protocol.GlpEvent
import com.gamepadlink.protocol.GlpSession
import com.gamepadlink.protocol.W
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.SocketTimeoutException

data class ServerRef(val name: String, val host: String, val port: Int, val pubkey: ByteArray)

/** [max] player slots on the PC; [players] has bit n set when slot n is taken. */
data class Roster(val max: Int = 0, val players: Int = 0) {
    val count get() = Integer.bitCount(players)
}

sealed interface ConnStatus {
    data object Connecting : ConnStatus
    data class Connected(val slot: Int, val allowText: Boolean = false) : ConnStatus
    /** reason is a W.REJECT_* code */
    data class Rejected(val reason: Int) : ConnStatus
    data class Failed(val message: String) : ConnStatus
    data object Closed : ConnStatus
}

/**
 * One link to one PC. A single worker thread owns the socket: it does the handshake, then sends
 * snapshots (PROTOCOL.md section 6):
 *  - every 20 ms while anything is held or moving, every 250 ms when idle (doubles as keepalive);
 *  - every press/release ("edge") is sent immediately and repeated twice, 2 ms apart, so a single
 *    lost datagram cannot hide it. Copies carry the same `stateSeq`; the server applies the first.
 * If the server goes silent for 3 s the link is re-established automatically.
 * On [stop] it sends neutral snapshots and BYE so the PC releases everything at once.
 */
class Connection(
    private val secret: ByteArray,
    private val server: ServerRef,
    private val deviceName: String,
    private val snapshot: (now: Long) -> GState,
) {
    val status: StateFlow<ConnStatus> get() = _status
    val rttMs: StateFlow<Int> get() = _rtt
    /** Who is playing, as last reported by the PC. */
    val roster: StateFlow<Roster> get() = _roster
    private val _roster = MutableStateFlow(Roster())
    private val _status = MutableStateFlow<ConnStatus>(ConnStatus.Connecting)
    private val _rtt = MutableStateFlow(-1)

    /** Text waiting to be typed on the PC (the one being sent plus the queue). */
    val textPending: StateFlow<Int> get() = _textPending
    private val _textPending = MutableStateFlow(0)
    private val textQueue = java.util.concurrent.ConcurrentLinkedQueue<String>()

    /**
     * Type [text] on the PC. Long text is cut into pieces the protocol can carry; each piece is resent until the
     * PC confirms it, so a lost packet cannot drop or double a word. Returns how many pieces were queued.
     */
    fun sendText(text: String): Int {
        val pieces = chunkText(text.take(MAX_TEXT_TOTAL))
        textQueue.addAll(pieces)
        _textPending.value = textQueue.size + (if (inflightText != null) 1 else 0)
        return pieces.size
    }

    @Volatile private var inflightText: String? = null

    @Volatile var onRumble: ((large: Int, small: Int, ms: Int) -> Unit)? = null
    /** PC audio slices (stereo PCM16, 48 kHz); only sent by the PC while [audioWanted]. */
    @Volatile var onAudio: ((ByteArray) -> Unit)? = null
    @Volatile var audioWanted = false
    @Volatile private var stopRequested = false
    @Volatile private var pairingCode: String? = null
    private var thread: Thread? = null

    fun start(code: String? = null) {
        pairingCode = code
        stopRequested = false
        _status.value = ConnStatus.Connecting
        thread = Thread({ run() }, "glp-connection").also { it.isDaemon = true; it.start() }
    }

    /** Neutral snapshots + BYE are sent by the worker before it exits. */
    fun stop() {
        stopRequested = true
        thread?.join(1500)
    }

    private fun run() {
        val sock = try { DatagramSocket().also { it.soTimeout = 2 } } catch (e: Exception) {
            _status.value = ConnStatus.Failed("Cannot open network socket: ${e.message}"); return
        }
        val dest = try { InetSocketAddress(server.host, server.port) } catch (e: Exception) {
            _status.value = ConnStatus.Failed("Bad address ${server.host}"); sock.close(); return
        }
        val session = GlpSession(secret, server.pubkey, deviceName)
        val buf = ByteArray(2048)
        val t0 = System.nanoTime()
        fun now() = (System.nanoTime() - t0) / 1_000_000
        fun send(b: ByteArray?) { if (b != null) try { sock.send(DatagramPacket(b, b.size, dest)) } catch (_: Exception) {} }

        var lastHello = -10_000L
        var helloTries = 0
        var lastRx = now()
        var lastSend = 0L
        var lastPing = -1000L
        var lastPoll = 0L
        var audioSent = false
        var lastAudioCtl = -10_000L
        var lastSig: List<Int>? = null
        var burstLeft = 0
        var burstAt = 0L
        var burstState: GState? = null
        var pdx = 0; var pdy = 0; var pwheel = 0 // mouse/scroll movement read between sends is kept, never dropped
        var triedPlainAfterReject = false
        var textId = 0; var textSentAt = -1000L; var textTries = 0

        try {
            while (!stopRequested) {
                // ---- receive (2 ms timeout doubles as the loop's pacing) ----
                try {
                    val p = DatagramPacket(buf, buf.size)
                    sock.receive(p)
                    if (p.address == dest.address) when (val ev = session.handle(buf.copyOf(p.length))) {
                        is GlpEvent.Accepted -> { _status.value = ConnStatus.Connected(ev.slot, ev.allowText); pairingCode = null; lastRx = now(); helloTries = 0 }
                        is GlpEvent.Rejected -> {
                            if (ev.reason == W.REJECT_BAD_CODE && pairingCode != null && !triedPlainAfterReject) {
                                // The code may already have been used by an earlier HELLO whose ACCEPT we lost.
                                triedPlainAfterReject = true; pairingCode = null; lastHello = -10_000L
                            } else if (ev.reason == W.REJECT_RATE) {
                                // slow down, keep trying
                            } else { _status.value = ConnStatus.Rejected(ev.reason); return }
                        }
                        is GlpEvent.StateAck -> { lastRx = now(); if (inflightText != null && ev.textAck == textId) { inflightText = null; textTries = 0; _textPending.value = textQueue.size } }
                        is GlpEvent.Pong -> { lastRx = now(); _rtt.value = (now().toInt() - ev.ts).coerceAtLeast(0); if (ev.maxPlayers > 0) _roster.value = Roster(ev.maxPlayers, ev.players) }
                        is GlpEvent.Audio -> { lastRx = now(); onAudio?.invoke(ev.pcm) }
                        is GlpEvent.Rumble -> { lastRx = now(); onRumble?.invoke(ev.large, ev.small, ev.ms) }
                        null -> {}
                    }
                } catch (_: SocketTimeoutException) {
                }

                val t = now()
                if (!session.connected) {
                    if (t - lastHello >= 500) {
                        if (helloTries >= 20 && _status.value is ConnStatus.Connecting && lastRx == 0L) { /* keep trying */ }
                        send(session.hello(pairingCode)); lastHello = t; helloTries++
                        if (helloTries == 12) _status.value = ConnStatus.Failed("No answer from ${server.host}. Is the server running and on the same network?")
                    }
                    continue
                }
                if (_status.value is ConnStatus.Failed) _status.value = ConnStatus.Connecting

                // ---- link watchdog: silent server => reconnect ----
                if (t - lastRx > 3000) {
                    _status.value = ConnStatus.Connecting
                    send(session.hello(null)); lastHello = t; lastRx = t
                    continue
                }
                // ---- typed text: one piece in flight, resent every 120 ms until acknowledged ----
                if (inflightText == null) textQueue.poll()?.let { textId = textId % 0xFFFD + 1; inflightText = it; textTries = 0; textSentAt = -1000L }
                inflightText?.let { piece ->
                    if (t - textSentAt >= 120) {
                        if (textTries++ >= 25) { inflightText = null; textQueue.clear(); _textPending.value = 0 }
                        else { send(session.textPacket(textId, piece)); textSentAt = t }
                    }
                }
                // ---- PC audio request: sent on change, then repeated every second (the PC stops after 4 s of silence) ----
                val aw = audioWanted
                if (aw != audioSent || (aw && t - lastAudioCtl >= 1000)) { send(session.audioCtlPacket(aw)); audioSent = aw; lastAudioCtl = t }
                if (t - lastPing >= 1000) { send(session.pingPacket(t.toInt())); lastPing = t }

                // ---- snapshots (polled every ~5 ms: cheap, and edge latency stays under 5 ms) ----
                if (t - lastPoll < 5) continue
                lastPoll = t
                val raw = snapshot(t)
                pdx += raw.mouseDx; pdy += raw.mouseDy; pwheel += raw.wheelV
                val s = raw.copy(mouseDx = pdx.coerceIn(-2000, 2000), mouseDy = pdy.coerceIn(-2000, 2000), wheelV = pwheel.coerceIn(-127, 127))
                fun sent(st: GState) { pdx -= st.mouseDx; pdy -= st.mouseDy; pwheel -= st.wheelV }
                val sig = s.edgeSignature()
                val busy = !s.isNeutral
                val moving = s.mouseDx != 0 || s.mouseDy != 0 || s.wheelV != 0
                if (burstLeft > 0 && t >= burstAt) {
                    send(burstState?.let { session.statePacket(it) }); burstLeft--; burstAt = t + 2
                }
                if (lastSig == null || sig != lastSig) {
                    val st = session.stamp(s)
                    send(session.statePacket(st)); sent(st)
                    lastSend = t; lastSig = sig
                    burstState = st; burstLeft = 2; burstAt = t + 2
                } else if (t - lastSend >= (if (busy) 20 else 250) || (moving && t - lastSend >= 8)) {
                    val st = session.stamp(s)
                    send(session.statePacket(st)); sent(st); lastSend = t
                }
            }
        } finally {
            // Release everything on the PC before leaving, whatever the reason we are leaving.
            if (session.connected) {
                val neutral = GState(mode = W.MODE_BOTH)
                repeat(3) { send(session.statePacket(session.stamp(neutral))); Thread.sleep(2) }
                repeat(3) { send(session.byePacket()); Thread.sleep(2) }
            }
            sock.close()
            if (_status.value !is ConnStatus.Rejected && _status.value !is ConnStatus.Failed) _status.value = ConnStatus.Closed
        }
    }

    companion object {
        const val MAX_TEXT_BYTES = 380
        const val MAX_TEXT_TOTAL = 4000

        /** Pieces of at most [MAX_TEXT_BYTES] UTF-8 bytes, cut only between characters. */
        fun chunkText(text: String): List<String> {
            val out = mutableListOf<String>(); val cur = StringBuilder(); var bytes = 0
            var i = 0
            while (i < text.length) {
                val cp = text.codePointAt(i); val n = Character.charCount(cp)
                val b = String(Character.toChars(cp)).toByteArray(Charsets.UTF_8).size
                if (bytes + b > MAX_TEXT_BYTES) { out += cur.toString(); cur.clear(); bytes = 0 }
                cur.appendCodePoint(cp); bytes += b; i += n
            }
            if (cur.isNotEmpty()) out += cur.toString()
            return out
        }
    }
}
