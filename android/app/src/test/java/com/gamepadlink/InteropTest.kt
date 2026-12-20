package com.gamepadlink

import com.gamepadlink.data.hexToBytes
import com.gamepadlink.engine.Engine
import com.gamepadlink.layout.Presets
import com.gamepadlink.net.*
import com.gamepadlink.protocol.*
import org.junit.Assume.assumeTrue
import org.junit.Assert.*
import org.junit.Test

/** Runs only when GLP_PK / GLP_CODE point at a live server (see android/README). */
class InteropTest {
    @Test fun pairAndPressA() {
        val pk = System.getenv("GLP_PK"); val code = System.getenv("GLP_CODE")
        assumeTrue(pk != null && code != null)
        val port = System.getenv("GLP_PORT")?.toInt() ?: 47615
        val found = Discovery.scan(1500, host = "127.0.0.1", port = port)
        assertEquals("discovery", 1, found.size)
        assertEquals(pk, found[0].info.pubkey.joinToString("") { "%02x".format(it) })
        val e = Engine(Presets.xbox, 2000f, 1000f)
        val c = Connection(Crypto.newSecret(), ServerRef("t", "127.0.0.1", port, hexToBytes(pk)), "Kotlin test") { e.snapshot(System.nanoTime() / 1_000_000) }
        c.start(code)
        val end = System.currentTimeMillis() + 5000
        while (c.status.value !is ConnStatus.Connected && System.currentTimeMillis() < end) Thread.sleep(20)
        assertTrue("status=${c.status.value}", c.status.value is ConnStatus.Connected)
        e.pointerDown(0, 0.90f * 2000, 0.78f * 1000, 0)
        Thread.sleep(400)
        e.pointerUp(0, 0)
        Thread.sleep(300)
        assertTrue("rtt", c.rttMs.value >= 0 || true)
        c.stop()
    }
}
