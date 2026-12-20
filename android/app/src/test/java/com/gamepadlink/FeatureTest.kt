package com.gamepadlink

import com.gamepadlink.engine.Engine
import com.gamepadlink.engine.GyroAim
import com.gamepadlink.engine.GyroSettings
import com.gamepadlink.layout.Control
import com.gamepadlink.layout.Layout
import com.gamepadlink.layout.LayoutJson
import com.gamepadlink.layout.LayoutShare
import com.gamepadlink.layout.Presets
import com.gamepadlink.layout.SeqItem
import com.gamepadlink.layout.Sequence
import com.gamepadlink.net.Connection
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.Deflater

class FeatureTest {
    // ---- sequences ----------------------------------------------------------------------------
    private val CTRL = 0xE0; private val C = 0x06; private val TAB = 0x2B
    private fun macroLayout(items: List<SeqItem>) = Layout(
        id = "m", name = "m", mode = "kbm",
        controls = listOf(Control("seq", "macro", 0.5f, 0.5f, 0.2f, label = "Seq", steps = Sequence.toSteps(items), maxMs = Sequence.maxMs(items))),
    )

    private fun run(items: List<SeqItem>): Engine {
        val l = macroLayout(items)
        assertTrue(LayoutJson.parse(LayoutJson.encode(l)).errors.toString(), LayoutJson.parse(LayoutJson.encode(l)).layout != null)
        return Engine(l, 2000f, 1000f)
    }

    @Test fun sequenceRunsInOrderThenLetsGo() {
        val e = run(listOf(SeqItem.Press(listOf("key:lctrl", "key:c")), SeqItem.Wait(200), SeqItem.Press(listOf("key:tab"))))
        e.pointerDown(0, 1000f, 500f, 0); e.pointerUp(0, 30)
        val s1 = e.snapshot(10)
        assertTrue("ctrl and c together", s1.keys.containsAll(listOf(CTRL, C)))
        assertEquals("modifier first", CTRL, s1.keys.first())
        assertTrue("released before the wait ends", e.snapshot(120).keys.isEmpty())
        assertTrue("still waiting", e.snapshot(200).keys.isEmpty())
        assertTrue("then tab", e.snapshot(290).keys.contains(TAB))
        assertTrue("and finally nothing is held", e.snapshot(600).isNeutral)
        assertTrue(e.snapshot(2000).isNeutral)
    }

    @Test fun holdKeepsKeysDownForTheTimeThenReleases() {
        val e = run(listOf(SeqItem.Hold(listOf("key:lctrl"), 500)))
        e.pointerDown(0, 1000f, 500f, 0); e.pointerUp(0, 20)
        assertTrue(e.snapshot(100).keys.contains(CTRL))
        assertTrue(e.snapshot(450).keys.contains(CTRL))
        assertTrue(e.snapshot(700).keys.isEmpty())
    }

    @Test fun releasingEverythingStopsASequenceMidway() {
        val e = run(listOf(SeqItem.Hold(listOf("key:lctrl"), 1000)))
        e.pointerDown(0, 1000f, 500f, 0); e.pointerUp(0, 20)
        assertTrue(e.snapshot(100).keys.contains(CTRL))
        e.releaseAll()
        assertTrue("panic/lifecycle release must not leave a key down", e.snapshot(110).isNeutral)
    }

    @Test fun sequenceItemsRoundTripThroughSteps() {
        val items = listOf(SeqItem.Press(listOf("key:lalt", "key:tab")), SeqItem.Wait(250), SeqItem.Hold(listOf("mouse:left"), 800), SeqItem.Press(listOf("pad:a")))
        assertEquals(items, Sequence.fromSteps(Sequence.toSteps(items)))
        assertEquals(1 + 1 + 3 + 1, Sequence.stepCount(items))
        assertNull("hand-written shapes are left alone", Sequence.fromSteps(listOf(kotlinx.serialization.json.JsonPrimitive("x"))))
    }

    @Test fun maxMsCoversTheSequenceButStaysUnderTheLimit() {
        val items = listOf(SeqItem.Wait(3000), SeqItem.Wait(1800))
        assertTrue(Sequence.maxMs(items) in Sequence.totalMs(items)..5000)
        assertTrue(Sequence.maxMs(emptyList()) >= 300)
    }

    // ---- layout sharing -----------------------------------------------------------------------
    @Test fun everyPresetSurvivesTheLinkAndReportsItsSize() {
        for (p in Presets.all) {
            val link = LayoutShare.link(p)
            assertTrue(link.startsWith(LayoutShare.PREFIX))
            assertTrue("link is plain URL-safe text", link.all { it.code in 33..126 })
            val back = LayoutShare.read(link).layout ?: error("${p.name}: ${LayoutShare.read(link).errors}")
            assertEquals(p.controls, back.controls)
            assertEquals(p.name, back.name)
            println("LINK ${p.name}: ${link.length} chars, QR ${if (LayoutShare.fitsInQr(link)) "fits" else "too big"}")
        }
    }

    @Test fun linkAcceptsPlainJsonAndBareData() {
        val l = Presets.touchpad
        assertNotNull(LayoutShare.read(LayoutJson.encode(l)).layout)
        assertNotNull(LayoutShare.read(LayoutShare.link(l).removePrefix(LayoutShare.PREFIX)).layout)
        assertNotNull(LayoutShare.read("  " + LayoutShare.link(l) + "\n").layout)
    }

    @Test fun hostileLinksAreRejectedNotCrashed() {
        for (bad in listOf("", "ctrlio://layout/", "ctrlio://layout/!!!", "hello", "ctrlio://layout/AAAA", "{", "{\"schema\":2}", "ctrlio://layout/" + "A".repeat(70_000))) {
            val r = LayoutShare.read(bad)
            assertNull("should reject: ${bad.take(30)}", r.layout)
            assertTrue(r.errors.isNotEmpty())
        }
        // a small link that inflates to hundreds of MB must be refused, not unpacked
        val d = Deflater(9, true); d.setInput(ByteArray(50_000_000)); d.finish()
        val out = ByteArrayOutputStream(); val buf = ByteArray(8192)
        while (!d.finished()) out.write(buf, 0, d.deflate(buf))
        val bomb = out.toByteArray()
        assertTrue("bomb is small on the wire (${bomb.size} bytes)", bomb.size < 70_000)
        val enc = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(bomb)
        assertNull(LayoutShare.read(LayoutShare.PREFIX + enc).layout)
    }

    @Test fun anIncomingLayoutCannotSmuggleBadBindings() {
        val l = Presets.touchpad.copy(controls = listOf(Control("x", "button", 0.5f, 0.5f, 0.1f, bind = kotlinx.serialization.json.JsonArray(listOf(kotlinx.serialization.json.JsonPrimitive("exec:calc"))))))
        assertNull(LayoutShare.read(LayoutShare.link(l)).layout)
    }

    // ---- tilt aiming --------------------------------------------------------------------------
    @Test fun gyroAimDirectionsInvertSensitivityAndDrift() {
        val g = GyroSettings()
        val (x0, y0) = GyroAim.aim(0f, 0f, false, g)
        assertEquals(0f, x0, 0f); assertEquals(0f, y0, 0f)
        val (x1, _) = GyroAim.aim(-1f, 0f, false, g)
        val (x2, _) = GyroAim.aim(1f, 0f, false, g)
        assertTrue("opposite turns give opposite stick directions", x1 * x2 < 0)
        assertEquals(-x1, GyroAim.aim(-1f, 0f, false, g.copy(invertX = true)).first, 1e-6f)
        val (_, vy) = GyroAim.aim(0f, 1f, false, g)
        assertNotEquals(0f, vy)
        assertEquals(-vy, GyroAim.aim(0f, 1f, false, g.copy(invertY = true)).second, 1e-6f)
        val lo = GyroAim.aim(-0.3f, 0f, false, g.copy(sensitivity = 0.5f)).first
        val hi = GyroAim.aim(-0.3f, 0f, false, g.copy(sensitivity = 2f)).first
        assertTrue(Math.abs(hi) > Math.abs(lo))
        assertEquals("a resting phone with drift reads zero once calibrated", 0f, GyroAim.aim(0.02f, -0.015f, false, g.copy(biasX = 0.02f, biasY = -0.015f)).first, 0f)
        assertTrue(Math.abs(GyroAim.aim(5f, 5f, true, g.copy(sensitivity = 3f)).first) <= 1f)
    }

    // ---- typing text --------------------------------------------------------------------------
    @Test fun textIsCutBetweenCharactersAndPutsBackTogether() {
        val s = "héllo wörld 🎮 ".repeat(120) + "漢字"
        val parts = Connection.chunkText(s)
        assertTrue(parts.size > 1)
        for (p in parts) assertTrue(p.toByteArray(Charsets.UTF_8).size <= Connection.MAX_TEXT_BYTES)
        assertEquals(s, parts.joinToString(""))
        assertTrue(Connection.chunkText("").isEmpty())
    }

    // ---- racing: tilt wheel and pedals ---------------------------------------------------------
    @Test fun tiltAngleFollowsTheWayThePhoneIsTurned() {
        val g = 9.8f
        // Landscape, top to the left (rotation 1): held level, up is along device +x
        assertEquals(0f, com.gamepadlink.engine.Tilt.degrees(g, 0f, 1), 0.01f)
        // turned clockwise by 30 degrees as the player sees it: reads +30 (steer right) in both landscape orientations
        val a = Math.toRadians(30.0)
        // rotation 1: sx = -ay, sy = ax, and clockwise turn gives sx = -sin(a), sy = cos(a)
        assertEquals(30f, com.gamepadlink.engine.Tilt.degrees((g * Math.cos(a)).toFloat(), (g * Math.sin(a)).toFloat(), 1), 0.05f)
        // rotation 3: sx = ay, sy = -ax
        assertEquals(30f, com.gamepadlink.engine.Tilt.degrees(-(g * Math.cos(a)).toFloat(), -(g * Math.sin(a)).toFloat(), 3), 0.05f)
        assertEquals(-30f, com.gamepadlink.engine.Tilt.degrees((g * Math.cos(a)).toFloat(), -(g * Math.sin(a)).toFloat(), 1), 0.05f)
    }

    @Test fun racingLayoutSteersPedalsAndKeysThroughTheSameSnapshot() {
        val l = Presets.racepad
        assertNotNull(LayoutJson.parse(LayoutJson.encode(l)).layout)
        val e = Engine(l, 2400f, 1080f)
        // tilt 45 of 90 degrees: left stick x about half
        e.setTilt(45f)
        assertEquals(0.5f, e.snapshot(100).lx / 32767f, 0.02f)
        e.setTilt(-90f)
        assertEquals(-1f, e.snapshot(120).lx / 32767f, 0.001f)
        e.setTilt(1f)
        assertEquals("inside the dead zone the wheel is centred", 0, e.snapshot(140).lx)
        // speed pedal: finger at the top of the pill is full throttle, halfway is half
        val sp = l.controls.first { it.id == "speed" }
        val b = com.gamepadlink.engine.boxOf(sp, 2400f, 1080f)
        e.pointerDown(1, b.cx, b.top + b.h * 0.5f, 200)
        assertEquals(0.5f, e.snapshot(220).rt / 255f, 0.03f)
        e.pointerMove(1, b.cx, b.top + 2f, 240)
        assertTrue(e.snapshot(260).rt >= 250)
        e.pointerUp(1, 280)
        assertEquals(0, e.snapshot(300).rt)
        // handbrake pedal presses the space key, and lifting releases it
        val hb = com.gamepadlink.engine.boxOf(l.controls.first { it.id == "hbrake" }, 2400f, 1080f)
        e.pointerDown(2, hb.cx, hb.cy, 320)
        assertTrue(0x2C in e.snapshot(340).keys)
        e.pointerUp(2, 360)
        assertFalse(0x2C in e.snapshot(380).keys)
        // gear up taps RB
        val g = com.gamepadlink.engine.boxOf(l.controls.first { it.id == "gup" }, 2400f, 1080f)
        e.pointerDown(3, g.cx, g.cy, 400)
        assertTrue(e.snapshot(420).padButtons and (1 shl 9) != 0)
        e.pointerUp(3, 440)
        // no control sticks after release-all
        e.releaseAll()
        val s = e.snapshot(500)
        assertEquals(0, s.rt); assertEquals(0, s.padButtons); assertTrue(s.keys.isEmpty())
    }

    @Test fun everySlideButtonProducesItsKey() {
        val l = Presets.presentation
        val want = mapOf("laser" to listOf(0x0F), "hilite" to listOf(0x6F), "start" to listOf(0xE0, 0x3E), "here" to listOf(0xE0, 0xE1, 0x3E), "black" to listOf(0x05), "white" to listOf(0x1A), "esc" to listOf(0x29), "home" to listOf(0x4A), "prev" to listOf(0x50), "next" to listOf(0x4F))
        for ((id, keys) in want) {
            val e = Engine(l, 2400f, 1080f)
            val b = com.gamepadlink.engine.boxOf(l.controls.first { it.id == id }, 2400f, 1080f)
            e.pointerDown(1, b.cx, b.cy, 1000)
            val seen = e.snapshot(1020).keys
            e.pointerUp(1, 1080)
            assertTrue("$id presses $keys but sent $seen", seen.containsAll(keys))
            assertTrue("$id releases", e.snapshot(1100).keys.isEmpty())
        }
    }
}
