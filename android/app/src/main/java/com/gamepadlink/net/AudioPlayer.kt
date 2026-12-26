package com.gamepadlink.net

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Process

/**
 * Plays the PC's audio (48 kHz stereo 16-bit, sent uncompressed) with as little delay as the phone allows.
 *
 *  - Output uses the phone's low-latency path with a buffer of just two hardware bursts.
 *  - Incoming slices go into a small FIFO. The player waits for ~10 ms before it starts, plays on, and if the
 *    FIFO runs dry it plays silence and refills; if it ever grows past ~40 ms (Wi-Fi hiccup, clock drift) the
 *    oldest audio is dropped, so the delay can never build up.
 */
class AudioPlayer(ctx: Context) {
    private val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val burst = (am.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER)?.toIntOrNull() ?: 192).coerceIn(48, 960)

    private val cap = RATE * 4 / 5 // 200 ms of PCM
    private val ring = ByteArray(cap)
    private var head = 0
    private var count = 0
    private val lock = Object()

    @Volatile private var thread: Thread? = null
    @Volatile private var running = false
    @Volatile var volume = 1f
        set(v) { field = v.coerceIn(0f, 1f); track?.setVolume(field) }
    @Volatile private var track: AudioTrack? = null
    @Volatile private var lastFeed = 0L

    /** Times the FIFO ran dry while audio was flowing / times old audio was dropped to catch up. */
    @Volatile var underruns = 0; private set
    @Volatile var drops = 0; private set

    /**
     * How much audio is held back before playing, in ms. It starts roomy, grows by 15 ms every time the player runs dry
     * (a late packet would otherwise be an audible gap) and shrinks by 5 ms after a quiet stretch, so a clean link
     * settles low and a shaky one settles high.
     */
    @Volatile var targetMs = START_MS; private set

    /** Estimated delay from arriving at the phone to leaving the speaker (FIFO + output buffer), in ms. */
    val latencyMs: Int get() = synchronized(lock) { count } / 4 * 1000 / RATE + burst * 4 * 1000 / RATE

    fun start() {
        if (running) return
        running = true
        synchronized(lock) { head = 0; count = 0 }
        targetMs = START_MS; underruns = 0; drops = 0
        thread = Thread({ loop() }, "audio-play").also { it.priority = Thread.MAX_PRIORITY; it.start() }
    }

    fun stop() {
        running = false
        thread?.interrupt()
        thread = null
    }

    /** Called from the network thread with one decoded slice (stereo PCM16). Never blocks for long. */
    fun feed(pcm: ByteArray) {
        lastFeed = System.nanoTime()
        synchronized(lock) {
            val n = pcm.size.coerceAtMost(cap)
            if (count + n > cap) { val drop = count + n - cap; head = (head + drop) % cap; count -= drop; drops++ }
            val tail = (head + count) % cap
            val first = minOf(n, cap - tail)
            System.arraycopy(pcm, 0, ring, tail, first)
            if (n > first) System.arraycopy(pcm, first, ring, 0, n - first)
            count += n
        }
    }

    private fun loop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        val chunk = burst * 4
        val minBuf = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
        val t = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(maxOf(minBuf, chunk * 4))
            .build()
        try { t.bufferSizeInFrames = burst * 4 } catch (_: Exception) {}
        t.setVolume(volume)
        track = t
        t.play()
        val buf = ByteArray(chunk)
        val silence = ByteArray(chunk)
        var rebuffering = true
        var lastUnderrun = System.nanoTime()
        var lastShrink = lastUnderrun
        try {
            while (running) {
                var play = false
                val nowN = System.nanoTime()
                if (nowN - lastUnderrun > 8_000_000_000L && nowN - lastShrink > 4_000_000_000L && targetMs > MIN_MS) {
                    targetMs -= 5; lastShrink = nowN
                }
                val target = RATE * 4 * targetMs / 1000                 // wait for this much before (re)starting
                val ceiling = RATE * 4 * (targetMs + 40) / 1000          // never hold more than target + 40 ms
                synchronized(lock) {
                    if (count > ceiling) { val drop = count - target; head = (head + drop) % cap; count -= drop; drops++ }
                    if (rebuffering && count >= target) rebuffering = false
                    if (!rebuffering) {
                        if (count >= chunk) {
                            val first = minOf(chunk, cap - head)
                            System.arraycopy(ring, head, buf, 0, first)
                            if (chunk > first) System.arraycopy(ring, 0, buf, first, chunk - first)
                            head = (head + chunk) % cap; count -= chunk
                            play = true
                        } else {
                            rebuffering = true
                            if (System.nanoTime() - lastFeed < 300_000_000L) {
                                underruns++
                                targetMs = minOf(MAX_MS, targetMs + 15)
                                lastUnderrun = nowN; lastShrink = nowN
                            }
                        }
                    }
                }
                t.write(if (play) buf else silence, 0, chunk) // blocks until the device wants more: this paces the loop
            }
        } finally {
            try { t.stop() } catch (_: Exception) {}
            t.release()
            track = null
        }
    }

    companion object {
        const val RATE = 48_000
        const val START_MS = 30
        const val MIN_MS = 15
        const val MAX_MS = 120
    }
}
