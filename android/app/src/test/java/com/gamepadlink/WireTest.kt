package com.gamepadlink

import com.gamepadlink.protocol.*
import org.junit.Assert.*
import org.junit.Test

class WireTest {
    @Test fun stateRoundTrip() {
        val s = GState(7, 1234, 2, 0x1001, 10, 200, -5, 6, 32767, -32768, listOf(0x1A, 0xE1), 3, 4, -5, 1, 0)
        assertEquals(s, GState.decode(s.encode()))
    }

    @Test fun sealOpenAndTamper() {
        val k = ByteArray(32) { it.toByte() }
        val d = Crypto.seal(W.T_STATE, 9, 5, k, byteArrayOf(1, 2, 3))
        assertArrayEquals(byteArrayOf(1, 2, 3), Crypto.open(d, k)!!.second)
        d[d.size - 1] = (d[d.size - 1].toInt() xor 1).toByte()
        assertNull(Crypto.open(d, k))
    }

    @Test fun x25519Rfc7748() {
        fun h(s: String) = ByteArray(s.length / 2) { s.substring(2 * it, 2 * it + 2).toInt(16).toByte() }
        val a = h("77076d0a7318a57d3c16c17251b26645df4c2f87ebc0992ab177fba51db92c2a")
        val b = h("5dab087e624a8a4b79e17f8b83800ee66f3bb1292618b6fd1c2f8b27ff88e0eb")
        val shared = Crypto.dh(a, Crypto.publicOf(b))!!
        assertEquals("4a5d9d5ba4ce2de1728e3bf480350f25e07e21c947d19e3376f09b3c1e161742", shared.joinToString("") { "%02x".format(it) })
    }

    @Test fun replayWindow() {
        val r = ReplayWindow()
        assertTrue(r.check(1)); r.mark(1)
        assertFalse(r.check(1))
        assertTrue(r.check(100)); r.mark(100)
        assertFalse(r.check(30)) // outside the 64 window
        assertTrue(r.check(50)); r.mark(50)
        assertFalse(r.check(50))
    }

    @Test fun helloIsPlainAndWellFormed() {
        val sec = Crypto.newSecret()
        val srv = Crypto.publicOf(Crypto.newSecret())
        val p = GlpSession(sec, srv, "Test phone").hello("123456")
        val h = Header.parse(p)!!
        assertEquals(W.T_HELLO, h.type)
        assertEquals(1L, h.seq)
        assertEquals(16 + 32 + 32 + 16 + 1 + 32 + 1 + "Test phone".length, p.size)
    }

    @Test fun discoverIsLargeEnough() {
        assertTrue(GlpSession.discoverPacket().size >= 16 + W.DISCOVER_MIN_PAYLOAD)
    }

    @Test fun stickReleaseIsAnEdge() {
        val held = GState(lx = 20000)
        val released = GState(lx = 0)
        assertNotEquals(held.edgeSignature(), released.edgeSignature())
        // ordinary motion while held is not an edge
        assertEquals(GState(lx = 20000).edgeSignature(), GState(lx = 12000).edgeSignature())
    }

    @Test fun audioPacketsRoundTrip() {
        val (sid, key) = 7 to ByteArray(32) { it.toByte() }
        val pcm = ByteArray(960) { (it * 5).toByte() }
        val payload = java.nio.ByteBuffer.allocate(10 + pcm.size).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            .putInt(42).putInt(1234).putShort(240).put(pcm).array()
        val pkt = Crypto.seal(W.T_AUDIO_DATA, sid, 1, key, payload)
        val (hdr, pl) = Crypto.open(pkt, key)!!
        assertEquals(W.T_AUDIO_DATA, hdr.type)
        assertArrayEquals(payload, pl)
    }
}
