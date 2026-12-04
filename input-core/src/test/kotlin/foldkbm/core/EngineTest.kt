package foldkbm.core

import foldkbm.core.InputCommand.Move
import foldkbm.core.InputCommand.Press
import foldkbm.core.InputCommand.Release
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

private const val W = 2000f
private const val H = 1000f
private const val W_KEY = 17; private const val A = 30; private const val S = 31; private const val D = 32

private fun gw2() = Surface(Profiles.builtIn("gw2-casual"), W, H, 1f)
private fun desk() = Surface(Profiles.builtIn("desktop"), W, H, 1f)
private fun Surface.rect(id: String) = controls.first { it.component.id == id }.rect
private fun presses(c: List<InputCommand>) = c.filterIsInstance<Press>().map { it.code }
private fun releases(c: List<InputCommand>) = c.filterIsInstance<Release>().map { it.code }

class EngineTest {
    @Test fun builtInProfilesValidate() { Profiles.builtInIds.forEach { Profiles.builtIn(it) } }

    @Test fun joystickCardinalDiagonalNeutral() { // T02
        val s = gw2(); val r = s.rect("move"); val rad = minOf(r.width, r.height) / 2
        s.down(1, r.centerX, r.centerY, 0)
        assertEquals(listOf(Press(W_KEY)), s.move(1, r.centerX, r.centerY - rad))
        assertEquals(setOf(W_KEY), s.held)
        val diag = s.move(1, r.centerX + rad, r.centerY - rad)
        assertEquals(listOf(Press(D)), diag) // W stays held, no repeat
        assertEquals(setOf(W_KEY, D), s.held)
        assertEquals(listOf(Release(W_KEY)), s.move(1, r.centerX + rad, r.centerY))
        assertEquals(emptyList(), s.move(1, r.centerX + rad * 0.9f, r.centerY))
        assertEquals(listOf(Release(D)), s.move(1, r.centerX + 1, r.centerY))
        s.move(1, r.centerX - rad, r.centerY + rad)
        assertEquals(setOf(A, S), s.held)
        s.up(1, 10)
        assertEquals(emptySet(), s.held)
    }

    @Test fun joystickHysteresisPreventsChatter() { // T03
        val s = gw2(); val r = s.rect("move"); val rad = minOf(r.width, r.height) / 2
        s.down(1, r.centerX, r.centerY, 0)
        fun at(deg: Double) = s.move(1, r.centerX + (rad * cos(Math.toRadians(deg))).toFloat(), r.centerY - (rad * sin(Math.toRadians(deg))).toFloat())
        at(10.0)
        var transitions = 0
        repeat(20) { i -> transitions += at(if (i % 2 == 0) 25.0 else 20.0).size } // wobble across the 22.5 boundary
        assertEquals(0, transitions)
        assertEquals(listOf(Press(W_KEY)), at(30.0)) // beyond hysteresis: east -> north-east
        s.up(1, 1)
    }

    @Test fun cameraIsRelativeWithNoJumpAndKeepsFractions() { // T04
        val s = gw2(); val r = s.rect("camera")
        assertEquals(emptyList(), s.down(2, r.centerX, r.centerY, 0))
        var dx = 0
        repeat(10) { i -> s.move(2, r.centerX + (i + 1) * 0.3f, r.centerY).forEach { if (it is Move) dx += it.dx } }
        assertEquals(6, dx) // 3dp * 2 counts/dp, fractions retained
        assertEquals(emptyList(), s.up(2, 100))
        val (rx, ry) = r.centerX - r.inscribed / 2 to r.centerY // reposition elsewhere in the circle: no jump
        assertEquals(emptyList(), s.down(3, rx, ry, 200))
        assertEquals(listOf(Move(20, -10)), s.move(3, rx + 10, ry - 5))
    }

    @Test fun movementCameraAndSkillConcurrently() { // T05
        val s = gw2(); val mv = s.rect("move"); val cam = s.rect("camera"); val sk = s.rect("skill1")
        s.down(1, mv.centerX, mv.centerY, 0); s.move(1, mv.centerX, mv.top)
        s.down(2, cam.centerX, cam.centerY, 0)
        assertEquals(listOf(Press(2)), s.down(3, sk.centerX, sk.centerY, 0))
        assertEquals(listOf(Move(20, 0)), s.move(2, cam.centerX + 10, cam.centerY))
        assertEquals(setOf(W_KEY, 2), s.held)
        s.up(3, 5); s.up(2, 5); s.up(1, 5)
        assertEquals(emptySet(), s.held)
    }

    @Test fun skillHoldReleaseAndCancel() { // T06
        val s = gw2(); val sk = s.rect("skill1")
        assertEquals(listOf(Press(2)), s.down(1, sk.centerX, sk.centerY, 0))
        assertEquals(emptyList(), s.down(1, sk.centerX, sk.centerY, 0)) // duplicate down ignored
        assertEquals(listOf(Release(2)), s.up(1, 10))
        assertEquals(emptyList(), s.up(1, 10))
        s.down(2, sk.centerX, sk.centerY, 20)
        assertEquals(listOf(Release(2)), s.cancel(2, 30))
    }

    @Test fun radialTriggerRelocationKeepsJoystickIndependent() {
        val s = gw2(); val w = s.rect("wheel"); val move = s.rect("move"); val camera = s.rect("camera")
        assertTrue(kotlin.math.abs(w.centerX / W - 0.82f) < 0.015f)
        assertTrue(kotlin.math.abs(w.centerY / H - 0.39f) < 0.015f)
        assertTrue(kotlin.math.abs(camera.centerX / W - 610f / 870f) < 0.002f)
        assertTrue(kotlin.math.abs(camera.centerY / H - 256f / 349f) < 0.002f)
        val radial = s.controls.filterIsInstance<RadialControl>().single()
        s.down(1, move.centerX, move.centerY, 0)
        assertEquals(listOf(Press(W_KEY)), s.move(1, move.centerX, move.centerY - 100))
        s.down(2, w.centerX, w.centerY, 1)
        assertEquals(w.centerX, radial.wheelX)
        assertEquals(w.centerY, radial.wheelY)
        assertTrue(radial.wheelX + radial.wheelRadius <= W && radial.wheelY - radial.wheelRadius >= 0)
        s.move(2, w.centerX, w.centerY - 30)
        assertEquals(0, radial.highlighted)
        assertEquals(listOf(Press(50), Release(50)), s.up(2, 10))
        assertEquals(setOf(W_KEY), s.held)
        assertEquals(listOf(Release(W_KEY)), s.cancelAll(11))
    }

    @Test fun wheelCommitsExactlyOneActionWithoutCameraLeak() { // T07
        val s = gw2(); val w = s.rect("wheel")
        assertEquals(emptyList(), s.down(4, w.centerX, w.centerY, 0))
        assertEquals(emptyList(), s.move(4, w.centerX, w.centerY - 100)) // sector 0 = Map
        assertEquals(emptyList(), s.move(4, w.centerX + 400, w.centerY - 50)) // flies over the camera zone
        assertEquals(emptyList(), s.move(4, w.centerX, w.centerY - 100))
        assertEquals(listOf(Press(50), Release(50)), s.up(4, 10))
    }

    @Test fun wheelCentreOrCancelEmitsNothing() { // T08
        val s = gw2(); val w = s.rect("wheel")
        s.down(4, w.centerX, w.centerY, 0); s.move(4, w.centerX, w.centerY - 100); s.move(4, w.centerX + 2, w.centerY)
        assertEquals(emptyList(), s.up(4, 10))
        s.down(5, w.centerX, w.centerY, 0); s.move(5, w.centerX, w.centerY - 100)
        assertEquals(emptyList(), s.cancel(5, 10))
        s.down(6, w.centerX, w.centerY, 0); s.move(6, w.centerX, w.centerY - 100)
        assertEquals(emptyList(), s.cancelAll(10))
    }

    @Test fun sharedKeyHeldUntilLastOwnerReleases() { // T09: the Esc pill and the wheel's Escape sector
        val s = gw2(); val a = s.rect("escape"); val w = s.rect("wheel")
        val esc = Keys.code("KEYCODE_ESCAPE")
        assertEquals(listOf(Press(esc)), s.down(1, a.centerX, a.centerY, 0))
        s.down(2, w.centerX, w.centerY, 0); s.move(2, w.centerX, w.centerY + 100) // sector 4 of 8 is straight down
        assertEquals(emptyList(), s.up(2, 10)) // wheel commit of an already-held Esc emits nothing
        assertEquals(listOf(Release(esc)), s.up(1, 20))
    }

    @Test fun roundControlsHitByShape() {
        val s = gw2(); val r = s.rect("skill1")
        assertEquals(emptyList(), s.down(1, r.left + 1, r.top + 1, 0)) // bounding-box corner: outside the circle
        assertEquals(listOf(Press(2)), s.down(2, r.centerX, r.centerY, 0))
    }

    @Test fun joystickThrowUsesConfiguredRadius() {
        val s = gw2(); val r = s.rect("move")
        val stick = s.controls.first { it.component.id == "move" } as JoystickControl
        assertEquals(95f, stick.radius) // radiusDp 95 at density 1, not the bounds
        s.down(1, r.centerX, r.centerY, 0)
        assertEquals(emptyList(), s.move(1, r.centerX, r.centerY - 95 * 0.17f)) // inside the 0.18 deadzone
        assertEquals(listOf(Press(W_KEY)), s.move(1, r.centerX, r.centerY - 95 * 0.2f))
        s.up(1, 1)
    }

    @Test fun wheelSectorBoundariesAndShortFlick() {
        val s = gw2(); val w = s.rect("wheel")
        val radial = s.controls.first { it is RadialControl } as RadialControl
        val n = radial.component.sectors.size; val half = 180.0 / n
        fun at(deg: Double, d: Float) = radial.sectorAt((d * kotlin.math.sin(Math.toRadians(deg))).toFloat(), (-d * kotlin.math.cos(Math.toRadians(deg))).toFloat())
        assertEquals(0, at(half - 1, 100f)); assertEquals(1, at(half + 1, 100f))
        assertEquals(0, at(360 - half + 1, 100f)); assertEquals(n - 1, at(360 - half - 1, 100f))
        assertEquals(null, at(45.0, 23f)) // inside the 24dp deadzone
        // A 30dp flick selects as well as a drag all the way to the drawn label.
        s.down(1, w.centerX, w.centerY, 0); s.move(1, w.centerX + 30, w.centerY)
        assertEquals(2, radial.highlighted)
        val code = radial.component.sectors[2].action.keyCode
        assertEquals(listOf(Press(code), Release(code)), s.up(1, 5))
    }

    @Test fun openWheelBlocksControlsUnderIt() { // RM-04, at the Fold's real surface size
        val s = Surface(Profiles.builtIn("gw2-casual"), 811f, 343f, 1f)
        val radial = s.controls.first { it is RadialControl } as RadialControl
        s.down(1, radial.rect.centerX, radial.rect.centerY, 0)
        val under = s.controls.filterIsInstance<ButtonControl>().first { radial.covers(it.rect.centerX, it.rect.centerY) }
        assertEquals(emptyList(), s.down(2, under.rect.centerX, under.rect.centerY, 1)) // hidden by the wheel
        assertEquals(emptyList(), s.up(2, 2))
        assertEquals(emptyList(), s.cancel(1, 3)) // wheel closed, nothing committed
        assertEquals(listOf(Press(under.component.action.keyCode)), s.down(3, under.rect.centerX, under.rect.centerY, 4))
        s.cancelAll(5)
    }

    @Test fun wheelStaysInsideSurface() {
        val s = gw2()
        val radial = s.controls.first { it is RadialControl } as RadialControl
        s.down(1, radial.rect.centerX, H - 1, 0) // touch near the bottom edge
        assertTrue(radial.wheelY + radial.wheelRadius <= H && radial.wheelY - radial.wheelRadius >= 0)
        assertTrue(radial.wheelX - radial.wheelRadius >= 0 && radial.wheelX + radial.wheelRadius <= W)
        s.cancelAll(1)
    }

    @Test fun randomizedGesturesNeverLeaveStuckInput() { // NF-03
        val rnd = Random(42)
        repeat(1000) { round ->
            val s = if (round % 2 == 0) gw2() else desk()
            val down = mutableSetOf<Int>()
            val log = mutableListOf<InputCommand>()
            repeat(rnd.nextInt(5, 40)) { step ->
                val p = rnd.nextInt(5)
                val x = rnd.nextFloat() * W; val y = rnd.nextFloat() * H
                log += when {
                    p !in down -> { down += p; s.down(p, x, y, step.toLong()) }
                    rnd.nextInt(4) == 0 -> { down -= p; if (rnd.nextBoolean()) s.cancel(p, step.toLong()) else s.up(p, step.toLong()) }
                    else -> s.move(p, x, y)
                }
            }
            log += if (rnd.nextBoolean()) s.cancelAll(99) else down.flatMap { s.up(it, 99) }
            val net = mutableMapOf<Int, Int>()
            log.forEach { if (it is Press) net.merge(it.code, 1, Int::plus); if (it is Release) net.merge(it.code, -1, Int::plus) }
            val stuck = net.filterValues { it != 0 } + s.held.associateWith { 1 }
            // a latched modifier is legitimately held after up(); cancelAll must clear even that
            s.cancelAll(100).let { rel -> rel.forEach { if (it is Release) net.merge(it.code, -1, Int::plus) } }
            assertTrue(net.values.all { it == 0 } && s.held.isEmpty(), "round $round stuck=$stuck")
            // press/release must strictly alternate per code
            val state = mutableMapOf<Int, Boolean>()
            log.forEach {
                if (it is Press) { assertTrue(state[it.code] != true, "double press in round $round"); state[it.code] = true }
                if (it is Release) { assertTrue(state[it.code] == true, "release without press in round $round"); state[it.code] = false }
            }
        }
    }

    @Test fun keyboardChordStickyModifierAndRelease() { // T18 core
        val s = desk()
        val kb = s.controls.first { it is KeyboardControl } as KeyboardControl
        fun at(code: Int) = kb.cells.first { it.code == code }.rect
        val ctrl = at(29); val c = at(46)
        s.down(1, ctrl.centerX, ctrl.centerY, 0)
        assertEquals(listOf(Press(46)), s.down(2, c.centerX, c.centerY, 1))
        s.up(2, 2)
        assertEquals(listOf(Release(29)), s.up(1, 3)) // used in a chord: does not latch
        assertEquals(listOf(Press(29)), s.down(1, ctrl.centerX, ctrl.centerY, 10))
        assertEquals(emptyList(), s.up(1, 11)) // tapped alone: latched
        assertEquals(setOf(29), kb.latched)
        s.down(1, c.centerX, c.centerY, 12)
        assertEquals(listOf(Release(46), Release(29)), s.up(1, 13)) // latch consumed by next key
        assertEquals(emptySet(), s.held)
        s.down(1, ctrl.centerX, ctrl.centerY, 20); s.up(1, 21)
        assertEquals(listOf(Release(29)), s.cancelAll(22)) // DT-07: latched modifier released on reset
    }

    @Test fun trackpadMoveTapDragScroll() { // T19 core
        val s = desk(); val r = s.rect("pad")
        s.down(1, r.centerX, r.centerY, 0)
        assertEquals(listOf(Move(30, 0)), s.move(1, r.centerX + 10, r.centerY))
        assertEquals(emptyList(), s.up(1, 50)) // moved: not a tap
        s.down(1, r.centerX, r.centerY, 100)
        assertEquals(listOf(Press(272), Release(272)), s.up(1, 150))
        assertEquals(listOf(Press(272)), s.down(1, r.centerX, r.centerY, 300)) // tap-then-touch: drag
        s.move(1, r.centerX + 30, r.centerY)
        assertEquals(listOf(Release(272)), s.up(1, 900))
        s.down(1, r.centerX, r.centerY, 2000); s.down(2, r.centerX + 50, r.centerY, 2000)
        assertEquals(listOf(InputCommand.Scroll(-2, 0)), s.move(1, r.centerX, r.centerY + 32))
        s.up(2, 2300); s.up(1, 2300)
        s.down(1, r.centerX, r.centerY, 5000); s.down(2, r.centerX + 50, r.centerY, 5000)
        s.up(2, 5050)
        assertEquals(listOf(Press(273), Release(273)), s.up(1, 5060)) // two-finger tap: right click
    }

    @Test fun profileIconsRoundTripAndRejectUnknownValues() {
        val p = Profiles.builtIn("gw2-casual")
        val jump = p.components.filterIsInstance<Component.Button>().first { it.id == "jump" }
        val wheel = p.components.filterIsInstance<Component.RadialMenu>().single()
        assertEquals(Glyph.JUMP, jump.icon)
        assertEquals(Glyph.RADIAL, wheel.icon)
        val buttons = p.components.filterIsInstance<Component.Button>().associateBy { it.id }
        assertEquals("KEYCODE_R", buttons.getValue("autorun").action.code)
        assertEquals("KEYCODE_Q", buttons.getValue("weapon-swap").action.code)
        assertEquals("KEYCODE_F1", buttons.getValue("swap").action.code)
        assertEquals("F1", buttons.getValue("swap").label)
        // Dodge and Jump moved left of the new far-right column.
        assertTrue(buttons.getValue("dodge").bounds[0] < buttons.getValue("autorun").bounds[0])
        assertEquals(Glyph.MAP, wheel.sectors[0].icon)
        val encoded = Profiles.encode(p)
        assertEquals(p, Profiles.parse(encoded))
        val legacy = Profiles.builtIn("desktop")
        assertEquals(legacy, Profiles.parse(Profiles.encode(legacy)))
        assertTrue(legacy.components.filterIsInstance<Component.Button>().all { it.icon == null })
        assertFailsWith<ProfileError> { Profiles.parse(encoded.replace("\"icon\": \"jump\"", "\"icon\": \"unknown\"")) }
    }

    @Test fun malformedProfilesRejected() { // T15
        val good = Profiles.encode(Profiles.builtIn("gw2-casual"))
        assertFailsWith<ProfileError> { Profiles.parse("{") }
        assertFailsWith<ProfileError> { Profiles.parse(good.replace("\"schemaVersion\": 1", "\"schemaVersion\": 9")) }
        assertFailsWith<ProfileError> { Profiles.parse(good.replace("KEYCODE_M", "rm -rf")) }
        assertFailsWith<ProfileError> { Profiles.parse(good.replace("\"type\": \"key\"", "\"type\": \"shell\"")) }
        // Camera disc grown to swallow the skill arc: rejected as an overlap.
        val grown = Profiles.builtIn("gw2-casual").let { p ->
            p.copy(components = p.components.map { if (it is Component.CameraZone) it.copy(bounds = listOf(0.45f, 0.2f, 0.4f, 0.8f)) else it })
        }
        assertFailsWith<ProfileError> { Profiles.validate(grown) }
        // A non-square circle could overlap a neighbour on a wider screen than designed for: rejected.
        val oval = Profiles.builtIn("gw2-casual").let { p ->
            p.copy(components = p.components.map { if (it.id == "jump" && it is Component.Button) it.copy(bounds = it.bounds.toMutableList().also { b -> b[3] = b[3] * 0.8f }) else it })
        }
        assertFailsWith<ProfileError> { Profiles.validate(oval) }
        assertFailsWith<ProfileError> { Profiles.parse(" ".repeat(Profiles.MAX_BYTES + 1)) }
        assertEquals(Profiles.builtIn("gw2-casual"), Profiles.parse(good)) // round trip
    }

    @Test fun sessionEpochsAndIdempotentStop() {
        val s = Session()
        s.start(); s.activate(); val e = s.epoch
        assertTrue(s.isCurrent(e))
        s.suspend(); assertTrue(!s.isCurrent(e))
        s.activate(); assertTrue(!s.isCurrent(e)) // resumed session never accepts pre-suspend commands
        s.stop(); s.stop()
        assertEquals(Session.State.DISABLED, s.state)
        s.start(); s.fail("shizuku died"); assertEquals("shizuku died", s.error)
        s.stop(); assertEquals(Session.State.DISABLED, s.state)
    }

    @Test fun everyTransitionExceptActivationInvalidatesPendingWork() {
        val s = Session()
        s.start(); val starting = s.epoch
        s.suspend() // screen off while the first arm is in flight
        assertTrue(s.epoch != starting) // so that arm's result is stale
        val resumeArm = s.epoch
        s.suspend() // screen off again while a resume arm is in flight
        assertTrue(s.epoch != resumeArm)
        val arm = s.epoch
        s.activate()
        assertEquals(arm, s.epoch) // arming and activation share one epoch
        s.stop()
        assertTrue(s.epoch != arm) // a split or arm finishing after stop is stale
    }

    @Test fun wireRoundTrip() {
        val cmds = listOf(Press(17), Move(-3, 4), InputCommand.Scroll(1, -1), Release(17))
        assertEquals(cmds, Wire.unpack(Wire.pack(cmds)))
    }
}
