package foldkbm.core

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Pixel rectangle of a component on the control surface. */
data class Rect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width get() = right - left
    val height get() = bottom - top
    val centerX get() = (left + right) / 2
    val centerY get() = (top + bottom) / 2
    val inscribed get() = minOf(width, height) / 2
    fun contains(x: Float, y: Float) = x >= left && x < right && y >= top && y < bottom
}

/**
 * One gesture component. Pointer callbacks append commands to `out`; all key/button state goes through
 * [HeldInputs] so ownership and reference counting live in one place. `cancel` must never commit an action.
 */
sealed class Control(val rect: Rect, protected val density: Float) {
    abstract val component: Component
    /** Hit test by shape; a touch in the corner of a round button's bounds misses it. */
    fun hits(x: Float, y: Float) =
        if (component.shape == Shape.CIRCLE) hypot(x - rect.centerX, y - rect.centerY) <= rect.inscribed else rect.contains(x, y)
    abstract fun accepts(pointer: Int): Boolean
    abstract fun down(pointer: Int, x: Float, y: Float, t: Long, keys: HeldInputs, out: MutableList<InputCommand>)
    abstract fun move(pointer: Int, x: Float, y: Float, keys: HeldInputs, out: MutableList<InputCommand>)
    abstract fun up(pointer: Int, t: Long, cancelled: Boolean, keys: HeldInputs, out: MutableList<InputCommand>)
}

/** Converts float deltas to integer counts without losing the fractional remainder (GM-07). */
class Accumulator {
    private var rx = 0f
    private var ry = 0f
    fun take(dx: Float, dy: Float): Pair<Int, Int> {
        rx += dx; ry += dy
        val ix = rx.toInt(); val iy = ry.toInt()
        rx -= ix; ry -= iy
        return ix to iy
    }
    fun reset() { rx = 0f; ry = 0f }
}

class JoystickControl(override val component: Component.Joystick, rect: Rect, density: Float) : Control(rect, density) {
    private val keyFor = component.keys.mapValues { Keys.code(it.value) }
    private var owner: Int? = null
    var originX = rect.centerX; private set
    var originY = rect.centerY; private set
    var knobX = originX; private set
    var knobY = originY; private set
    /** 0..7 counter-clockwise from east, null when neutral. */
    var direction: Int? = null; private set
    val radius get() = component.radiusDp?.let { it * density } ?: rect.inscribed
    val active get() = owner != null

    override fun accepts(pointer: Int) = owner == null

    override fun down(pointer: Int, x: Float, y: Float, t: Long, keys: HeldInputs, out: MutableList<InputCommand>) {
        owner = pointer
        if (component.floating) { originX = x; originY = y }
        move(pointer, x, y, keys, out)
    }

    override fun move(pointer: Int, x: Float, y: Float, keys: HeldInputs, out: MutableList<InputCommand>) {
        knobX = x; knobY = y
        val dx = x - originX; val dy = originY - y
        val magnitude = hypot(dx, dy) / radius
        val next = if (magnitude < component.deadzone) null else sector(Math.toDegrees(atan2(dy, dx).toDouble()))
        apply(next, keys, out)
    }

    private fun sector(angle: Double): Int {
        val a = (angle + 360) % 360
        val current = direction
        if (current != null) {
            var off = abs(a - current * 45.0)
            if (off > 180) off = 360 - off
            if (off <= 22.5 + component.hysteresisDegrees) return current
        }
        return ((a + 22.5) / 45).toInt() % 8
    }

    private fun apply(next: Int?, keys: HeldInputs, out: MutableList<InputCommand>) {
        val want = next?.let(::keysFor).orEmpty()
        val have = keysFor(direction)
        (have - want).forEach { keys.release(component.id, it, out) }
        (want - have).forEach { keys.hold(component.id, it, out) }
        direction = next
    }

    private fun keysFor(dir: Int?): Set<Int> {
        dir ?: return emptySet()
        val names = when (dir) {
            0 -> listOf("right"); 1 -> listOf("up", "right"); 2 -> listOf("up"); 3 -> listOf("up", "left")
            4 -> listOf("left"); 5 -> listOf("down", "left"); 6 -> listOf("down"); else -> listOf("down", "right")
        }
        return names.map { keyFor.getValue(it) }.toSet()
    }

    override fun up(pointer: Int, t: Long, cancelled: Boolean, keys: HeldInputs, out: MutableList<InputCommand>) {
        apply(null, keys, out)
        owner = null
        originX = rect.centerX; originY = rect.centerY; knobX = originX; knobY = originY
    }
}

/** Relative mouse from finger displacement. Touch-down and lift emit no motion, so the camera never jumps. */
class CameraControl(override val component: Component.CameraZone, rect: Rect, density: Float) : Control(rect, density) {
    private var owner: Int? = null
    private var lastX = 0f
    private var lastY = 0f
    private var travel = 0f
    private var downAt = 0L
    private val acc = Accumulator()
    val active get() = owner != null

    override fun accepts(pointer: Int) = owner == null

    override fun down(pointer: Int, x: Float, y: Float, t: Long, keys: HeldInputs, out: MutableList<InputCommand>) {
        owner = pointer; lastX = x; lastY = y; travel = 0f; downAt = t
    }

    override fun move(pointer: Int, x: Float, y: Float, keys: HeldInputs, out: MutableList<InputCommand>) {
        val dx = (x - lastX) / density; val dy = (y - lastY) / density
        lastX = x; lastY = y
        travel += hypot(dx, dy)
        val sy = if (component.invertY) -component.sensitivityY else component.sensitivityY
        val (ix, iy) = acc.take(dx * COUNTS_PER_DP * component.sensitivityX, dy * COUNTS_PER_DP * sy)
        if (ix != 0 || iy != 0) out += InputCommand.Move(ix, iy)
    }

    override fun up(pointer: Int, t: Long, cancelled: Boolean, keys: HeldInputs, out: MutableList<InputCommand>) {
        val tap = component.tapAction
        if (!cancelled && tap != null && travel < TAP_SLOP_DP && t - downAt < TAP_MS) {
            keys.hold(component.id, tap.keyCode, out); keys.release(component.id, tap.keyCode, out)
        }
        owner = null
        acc.reset()
    }

    companion object {
        const val COUNTS_PER_DP = 2f
        const val TAP_SLOP_DP = 8f
        const val TAP_MS = 250L
    }
}

class ButtonControl(override val component: Component.Button, rect: Rect, density: Float) : Control(rect, density) {
    private var owner: Int? = null
    val pressed get() = owner != null

    override fun accepts(pointer: Int) = owner == null
    override fun down(pointer: Int, x: Float, y: Float, t: Long, keys: HeldInputs, out: MutableList<InputCommand>) {
        owner = pointer
        keys.hold(component.id, component.action.keyCode, out)
    }
    override fun move(pointer: Int, x: Float, y: Float, keys: HeldInputs, out: MutableList<InputCommand>) {}
    override fun up(pointer: Int, t: Long, cancelled: Boolean, keys: HeldInputs, out: MutableList<InputCommand>) {
        keys.release(component.id, component.action.keyCode, out)
        owner = null
    }
}

/**
 * Hold to open, swipe or flick to highlight, release to commit exactly one action. Release in the centre
 * deadzone or cancel commits nothing. Selection is by direction from the touch-down point (RM-03), so a short
 * flick works; the drawn wheel is clamped into [area] without moving that logical origin.
 */
class RadialControl(override val component: Component.RadialMenu, rect: Rect, density: Float, private val area: Rect) : Control(rect, density) {
    private var owner: Int? = null
    var originX = 0f; private set
    var originY = 0f; private set
    var highlighted: Int? = null; private set
    val open get() = owner != null

    override fun accepts(pointer: Int) = owner == null
    override fun down(pointer: Int, x: Float, y: Float, t: Long, keys: HeldInputs, out: MutableList<InputCommand>) {
        owner = pointer; originX = x; originY = y; highlighted = null
    }

    override fun move(pointer: Int, x: Float, y: Float, keys: HeldInputs, out: MutableList<InputCommand>) {
        highlighted = sectorAt(x - originX, y - originY)
    }

    val wheelRadius get() = component.wheelRadiusDp * density
    val wheelX get() = clampCentre(originX, area.left, area.right)
    val wheelY get() = clampCentre(originY, area.top, area.bottom)
    private fun clampCentre(v: Float, lo: Float, hi: Float) =
        if (hi - lo < 2 * wheelRadius) (lo + hi) / 2 else v.coerceIn(lo + wheelRadius, hi - wheelRadius)

    /** While open, the drawn wheel covers whatever is under it. */
    fun covers(x: Float, y: Float) = open && hypot(x - wheelX, y - wheelY) <= wheelRadius

    /** Sector 0 is centred straight up; sectors run clockwise. */
    fun sectorAt(dx: Float, dy: Float): Int? {
        if (hypot(dx, dy) < component.deadzoneDp * density) return null
        val n = component.sectors.size
        val clockwiseFromUp = (Math.toDegrees(atan2(dx, -dy).toDouble()) + 360) % 360
        return ((clockwiseFromUp + 180.0 / n) / (360.0 / n)).toInt() % n
    }

    override fun up(pointer: Int, t: Long, cancelled: Boolean, keys: HeldInputs, out: MutableList<InputCommand>) {
        val pick = highlighted
        if (!cancelled && pick != null) {
            val code = component.sectors[pick].action.keyCode
            keys.hold(component.id, code, out); keys.release(component.id, code, out)
        }
        owner = null; highlighted = null
    }
}

/**
 * Full keyboard. Each finger owns the key it landed on (chords work). Tapping a modifier alone latches it
 * for the next key; tapping a latched modifier unlatches it. Holding a modifier works as a normal chord.
 */
class KeyboardControl(override val component: Component.Keyboard, rect: Rect, density: Float) : Control(rect, density) {
    class Cell(val key: KeyCell, val code: Int, val rect: Rect)

    val cells: List<Cell> = run {
        val rowH = rect.height / component.rows.size
        component.rows.flatMapIndexed { r, row ->
            val unit = rect.width / row.sumOf { it.width.toDouble() }.toFloat()
            var x = rect.left
            row.map { k ->
                Cell(k, Keys.code(k.key), Rect(x, rect.top + r * rowH, x + k.width * unit, rect.top + (r + 1) * rowH)).also { x += k.width * unit }
            }
        }
    }
    private val fingers = mutableMapOf<Int, Cell>()
    private val chorded = mutableSetOf<Int>()
    val latched = mutableSetOf<Int>()
    val pressedCodes get() = fingers.values.map { it.code }.toSet()

    override fun accepts(pointer: Int) = true

    override fun down(pointer: Int, x: Float, y: Float, t: Long, keys: HeldInputs, out: MutableList<InputCommand>) {
        val cell = cells.firstOrNull { it.rect.contains(x, y) } ?: cells.minBy { hypot(it.rect.centerX - x, it.rect.centerY - y) }
        fingers[pointer] = cell
        if (cell.code !in Keys.modifiers) chorded += fingers.values.map { it.code }.filter { it in Keys.modifiers }
        keys.hold(owner(pointer), cell.code, out)
    }

    override fun move(pointer: Int, x: Float, y: Float, keys: HeldInputs, out: MutableList<InputCommand>) {}

    override fun up(pointer: Int, t: Long, cancelled: Boolean, keys: HeldInputs, out: MutableList<InputCommand>) {
        val cell = fingers.remove(pointer) ?: return
        val code = cell.code
        if (code in Keys.modifiers) {
            val tapped = code !in chorded
            chorded -= code
            if (!cancelled && tapped) {
                if (code in latched) { latched -= code; keys.release(LATCH, code, out) }
                else { latched += code; keys.hold(LATCH, code, out) }
            }
            keys.release(owner(pointer), code, out)
        } else {
            keys.release(owner(pointer), code, out)
            latched.forEach { keys.release(LATCH, it, out) }
            latched.clear()
        }
    }

    private fun owner(pointer: Int) = "${component.id}#$pointer"
    private val LATCH get() = "${component.id}#latch"

    fun reset() { fingers.clear(); chorded.clear(); latched.clear() }
}

/**
 * Laptop trackpad: one finger moves the cursor, tap clicks, tap-then-touch drags with the left button,
 * two fingers scroll, two-finger tap right-clicks.
 */
class TrackpadControl(override val component: Component.Trackpad, rect: Rect, density: Float) : Control(rect, density) {
    private class Finger(var x: Float, var y: Float, val downAt: Long, var travel: Float = 0f)
    private val fingers = mutableMapOf<Int, Finger>()
    private val acc = Accumulator()
    private val scrollAcc = Accumulator()
    private var maxFingers = 0
    private var lastTapAt = Long.MIN_VALUE / 2
    var dragging = false; private set

    override fun accepts(pointer: Int) = fingers.size < 2

    override fun down(pointer: Int, x: Float, y: Float, t: Long, keys: HeldInputs, out: MutableList<InputCommand>) {
        if (fingers.isEmpty()) {
            maxFingers = 0
            if (component.tapToClick && t - lastTapAt < DRAG_WINDOW_MS) {
                dragging = true
                keys.hold(component.id, Keys.MOUSE_LEFT, out)
            }
        }
        fingers[pointer] = Finger(x, y, t)
        maxFingers = maxOf(maxFingers, fingers.size)
    }

    override fun move(pointer: Int, x: Float, y: Float, keys: HeldInputs, out: MutableList<InputCommand>) {
        val f = fingers[pointer] ?: return
        val dx = (x - f.x) / density; val dy = (y - f.y) / density
        f.x = x; f.y = y; f.travel += hypot(dx, dy)
        if (fingers.size == 1) {
            val s = component.sensitivity * CameraControl.COUNTS_PER_DP
            val (ix, iy) = acc.take(dx * s, dy * s)
            if (ix != 0 || iy != 0) out += InputCommand.Move(ix, iy)
        } else if (pointer == fingers.keys.first()) {
            val (h, v) = scrollAcc.take(-dx / SCROLL_DP, -dy / SCROLL_DP)
            if (h != 0 || v != 0) out += InputCommand.Scroll(v, h)
        }
    }

    override fun up(pointer: Int, t: Long, cancelled: Boolean, keys: HeldInputs, out: MutableList<InputCommand>) {
        val f = fingers.remove(pointer) ?: return
        if (fingers.isNotEmpty()) return
        acc.reset(); scrollAcc.reset()
        if (dragging) {
            dragging = false
            keys.release(component.id, Keys.MOUSE_LEFT, out)
            lastTapAt = Long.MIN_VALUE / 2
            return
        }
        val tap = !cancelled && component.tapToClick && f.travel < CameraControl.TAP_SLOP_DP && t - f.downAt < CameraControl.TAP_MS
        if (tap) {
            val button = if (maxFingers >= 2) Keys.MOUSE_RIGHT else Keys.MOUSE_LEFT
            keys.hold(component.id, button, out); keys.release(component.id, button, out)
            lastTapAt = if (maxFingers == 1) t else Long.MIN_VALUE / 2
        }
    }

    fun reset() { fingers.clear(); dragging = false; acc.reset(); scrollAcc.reset() }

    companion object {
        const val DRAG_WINDOW_MS = 300L
        const val SCROLL_DP = 16f
    }
}
