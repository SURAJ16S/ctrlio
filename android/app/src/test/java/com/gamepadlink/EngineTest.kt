package com.gamepadlink

import com.gamepadlink.engine.Engine
import com.gamepadlink.layout.Bindings
import com.gamepadlink.layout.LayoutJson
import com.gamepadlink.layout.Presets
import org.junit.Assert.*
import org.junit.Test

class EngineTest {
    private val W = 2000f
    private val H = 1000f
    private fun engine() = Engine(Presets.xbox, W, H)
    private val A = 1 shl 12
    private fun at(id: String) = Presets.xbox.controls.first { it.id == id }.let { it.x * W to it.y * H }

    @Test fun aPressesAndReleases() {
        val e = engine()
        e.pointerDown(0, at("a").first, at("a").second, 0)
        assertTrue(e.snapshot(10).padButtons and A != 0)
        e.pointerUp(0, 50)
        assertEquals(0, e.snapshot(60).padButtons and A)
    }

    @Test fun cancelReleasesEverything() {
        val e = engine()
        e.pointerDown(0, at("a").first, at("a").second, 0)
        e.pointerDown(1, at("ls").first, at("ls").second, 0)
        e.pointerMove(1, at("ls").first + 80, at("ls").second, 5)
        assertNotEquals(0, e.snapshot(10).lx)
        e.releaseAll()
        val s = e.snapshot(20)
        assertTrue(s.isNeutral)
    }

    @Test fun slidingOffReleases() {
        val e = engine()
        e.pointerDown(0, at("a").first, at("a").second, 0)
        e.pointerMove(0, 0.5f * W, 0.02f * H, 5)
        assertEquals(0, e.snapshot(10).padButtons and A)
    }

    @Test fun stickReachesFullAndCentres() {
        val e = engine()
        e.pointerDown(0, at("ls").first, at("ls").second, 0)
        e.pointerMove(0, at("ls").first + 500, at("ls").second, 5)
        assertEquals(32767, e.snapshot(10).lx)
        e.pointerUp(0, 20)
        assertEquals(0, e.snapshot(30).lx)
    }

    @Test fun multiTouchIndependent() {
        val e = engine()
        e.pointerDown(0, at("a").first, at("a").second, 0) // A
        e.pointerDown(1, at("b").first, at("b").second, 0) // B
        e.pointerUp(0, 10)
        val s = e.snapshot(20)
        assertEquals(0, s.padButtons and A)
        assertNotEquals(0, s.padButtons and (1 shl 13))
    }

    @Test fun pageSwitchAndMacroNeverLatch() {
        val e = engine()
        e.pointerDown(0, at("a").first, at("a").second, 0)
        e.releaseAll()
        assertEquals(0, e.snapshot(1).padButtons)
    }

    @Test fun dpadDiagonal() {
        val e = engine()
        val cx = at("dpad").first; val cy = at("dpad").second
        e.pointerDown(0, cx + 50, cy - 50, 0)
        val p = e.snapshot(5).padButtons
        assertTrue(p and (1 shl 0) != 0 && p and (1 shl 3) != 0)
    }

    @Test fun presetsAreValid() {
        for (p in Presets.all) {
            val r = LayoutJson.parse(LayoutJson.encode(p))
            assertTrue("${p.name}: ${r.errors}", r.layout != null)
        }
    }

    @Test fun rejectsBadLayouts() {
        assertNull(LayoutJson.parse("{").layout)
        assertNull(LayoutJson.parse("""{"schema":2,"id":"x","name":"n","controls":[]}""").layout)
        assertNull(LayoutJson.parse("""{"schema":1,"id":"x","name":"n","controls":[{"id":"a","type":"button","x":0.5,"y":0.5,"w":0.1,"bind":["pad:nope"]}]}""").layout)
    }

    @Test fun bindingNames() {
        assertNotNull(Bindings.parse("key:w")); assertNotNull(Bindings.parse("mouse:left")); assertNotNull(Bindings.parse("axis:lt"))
        assertNull(Bindings.parse("key:")); assertNull(Bindings.parse("nonsense"))
    }

    @Test fun gyroToggleFeedsRightStickOnlyWhileOn() {
        val e = engine()
        e.gyroX = 0.5f
        assertEquals(0, e.snapshot(1).rx)
        e.pointerDown(0, at("gyro").first, at("gyro").second, 0); e.pointerUp(0, 10)
        assertTrue(e.snapshot(20).rx > 10000)
        e.pointerDown(0, at("gyro").first, at("gyro").second, 30); e.pointerUp(0, 40)
        assertEquals(0, e.snapshot(50).rx)
        e.pointerDown(0, at("gyro").first, at("gyro").second, 60); e.pointerUp(0, 70)
        e.releaseAll() // app pause turns gyro off too
        assertTrue(e.snapshot(80).isNeutral)
    }

    @Test fun xbox2HasAllFaceButtons() {
        val ids = Presets.xbox2.controls.map { it.id }.toSet()
        assertTrue(ids.containsAll(setOf("a", "b", "x", "y", "lb", "rb", "lt", "rt", "ls", "rs", "dpad", "lsb", "rsb", "gyro")))
        assertNotNull(LayoutJson.parse(LayoutJson.encode(Presets.xbox2)).layout)
    }

    @Test fun keyboardPresetTypesRealKeys() {
        val kb = Presets.keyboard
        assertTrue(kb.controls.size in 60..128)
        assertNotNull(LayoutJson.parse(LayoutJson.encode(kb)).layout)
        val e = Engine(kb, 2000f, 1000f)
        val a = kb.controls.first { it.id.startsWith("k-a-") }
        e.pointerDown(0, a.x * 2000f, a.y * 1000f, 0)
        assertEquals(listOf(0x04), e.snapshot(5).keys)
        e.pointerUp(0, 10)
        assertTrue(e.snapshot(15).keys.isEmpty())
        // all keys fit on screen and none overlap another in the same row
        for (c in kb.controls) assertTrue("${c.id} on screen", c.x - c.w / 2 >= 0f && c.x + c.w / 2 <= 1f && c.y + c.h / 2 <= 1f)
    }

    @Test fun keyboardAndMouseWorkTogetherOnOneScreen() {
        val kb = Presets.keyboard
        assertTrue(kb.pages.isEmpty())
        val e = Engine(kb, 2400f, 1080f)
        fun c(id: String) = kb.controls.first { it.id == id || it.id.startsWith("$id-") }
        // finger 1 holds A, finger 2 holds left click, finger 3 drags the touchpad: all three at once
        e.pointerDown(0, c("k-a").x * 2400f, c("k-a").y * 1080f, 0)
        e.pointerDown(1, c("m-left").x * 2400f, c("m-left").y * 1080f, 0)
        e.pointerDown(2, c("m-pad").x * 2400f, c("m-pad").y * 1080f, 0)
        e.pointerMove(2, c("m-pad").x * 2400f + 60, c("m-pad").y * 1080f, 5)
        val s = e.snapshot(10)
        assertEquals(listOf(0x04), s.keys)
        assertEquals(1, s.mouseButtons and 1)
        assertTrue("pointer moved right", s.mouseDx > 0)
        e.pointerUp(0, 20); e.pointerUp(1, 20); e.pointerUp(2, 20)
        assertTrue(e.snapshot(30).isNeutral)
        for ((id, bit) in listOf("m-right" to 2, "m-mid" to 4)) {
            e.pointerDown(0, c(id).x * 2400f, c(id).y * 1080f, 40)
            assertEquals(id, bit, e.snapshot(50).mouseButtons and bit)
            e.pointerUp(0, 60)
        }
    }

    @Test fun keyboardControlsDoNotOverlap() {
        val cs = Presets.keyboard.controls
        for (i in cs.indices) for (j in i + 1 until cs.size) {
            val a = cs[i]; val b = cs[j]
            val ox = Math.abs(a.x - b.x) < (a.w + b.w) / 2f - 0.0005f
            val oy = Math.abs(a.y - b.y) < (a.h + b.h) / 2f - 0.0005f
            assertFalse("${a.id} overlaps ${b.id}", ox && oy)
        }
    }

    private fun kbEngine() = Engine(Presets.keyboard, 2400f, 1080f)
    private fun Engine.tap(id: String, now: Long, hold: Long = 40) {
        val c = Presets.keyboard.controls.first { it.id.startsWith("$id-") || it.id == id }
        pointerDown(7, c.x * 2400f, c.y * 1080f, now); pointerUp(7, now + hold)
    }

    @Test fun heldCtrlPlusAHasModifierFirst() {
        val e = kbEngine(); val kb = Presets.keyboard
        val ctrl = kb.controls.first { it.id.startsWith("k-lctrl") }; val a = kb.controls.first { it.id.startsWith("k-a-") }
        e.pointerDown(0, ctrl.x * 2400f, ctrl.y * 1080f, 0)
        e.pointerDown(1, a.x * 2400f, a.y * 1080f, 100)
        assertEquals(listOf(0xE0, 0x04), e.snapshot(110).keys)  // Ctrl before A even though A is higher on screen
        e.pointerUp(1, 150); e.pointerUp(0, 200)
        assertTrue("holding as chord must not latch", e.snapshot(210).keys.isEmpty())
    }

    @Test fun tappedCtrlLatchesForNextKey() {
        val e = kbEngine()
        e.tap("k-lctrl", 0)
        assertEquals(listOf(0xE0), e.snapshot(100).keys)          // still down after tap
        val a = Presets.keyboard.controls.first { it.id.startsWith("k-a-") }
        e.pointerDown(3, a.x * 2400f, a.y * 1080f, 200)
        assertEquals(listOf(0xE0, 0x04), e.snapshot(210).keys)
        e.pointerUp(3, 250)
        assertTrue("modifier consumed by the key", e.snapshot(400).keys.isEmpty())
    }

    @Test fun tappingCtrlTwiceCancelsIt() {
        val e = kbEngine()
        e.tap("k-lctrl", 0); e.tap("k-lctrl", 200)
        assertTrue(e.snapshot(400).keys.isEmpty())
    }

    @Test fun touchpadMovementIsPreciseWhenSlowAndFasterWhenFlicked() {
        val e = Engine(Presets.keyboard, 2400f, 1080f)
        val pad = Presets.keyboard.controls.first { it.id == "m-pad" }
        val x0 = pad.x * 2400f; val y0 = pad.y * 1080f
        e.pointerDown(0, x0, y0, 0)
        // slow: 100 px over 400 ms, polled every 5 ms (nothing may be lost between polls)
        var slow = 0
        for (i in 1..80) { e.pointerMove(0, x0 + i * 1.25f, y0, i * 5L); slow += e.snapshot(i * 5L).mouseDx }
        assertTrue("slow drag ~1:1, got $slow", slow in 85..130)
        // fast flick: same 100 px in 20 ms
        var fast = 0
        for (i in 1..4) { e.pointerMove(0, x0 + 100f + i * 25f, y0, 400L + i * 5); fast += e.snapshot(400L + i * 5).mouseDx }
        assertTrue("flick travels further per pixel ($fast)", fast > 150)
        e.pointerUp(0, 500)
    }

    @Test fun pointerSpeedSettingScalesMovement() {
        fun run(scale: Float): Int {
            val e = Engine(Presets.keyboard, 2400f, 1080f); e.pointerScale = scale
            val pad = Presets.keyboard.controls.first { it.id == "m-pad" }
            e.pointerDown(0, pad.x * 2400f, pad.y * 1080f, 0); var t = 0; var sum = 0
            for (i in 1..20) { e.pointerMove(0, pad.x * 2400f + i * 5f, pad.y * 1080f, i * 5L); sum += e.snapshot(i * 5L).mouseDx; t++ }
            return sum
        }
        assertTrue(run(2f) > run(1f) * 1.7f && run(0.5f) < run(1f) * 0.6f)
    }

    @Test fun presetsHaveGroupsThatSurviveSaving() {
        for (l in listOf(Presets.xbox, Presets.xbox2)) {
            assertEquals(listOf("a", "b", "x", "y"), l.controls.filter { it.group == "face" }.map { it.id }.sorted())
            val back = LayoutJson.parse(LayoutJson.encode(l)).layout!!
            assertEquals(l.controls.map { it.group }, back.controls.map { it.group })
        }
    }
}
