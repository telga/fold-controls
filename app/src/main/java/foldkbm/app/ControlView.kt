package foldkbm.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import foldkbm.core.ButtonControl
import foldkbm.core.CameraControl
import foldkbm.core.InputCommand
import foldkbm.core.JoystickControl
import foldkbm.core.KeyboardControl
import foldkbm.core.Profile
import foldkbm.core.RadialControl
import foldkbm.core.Session
import foldkbm.core.Surface
import foldkbm.core.TrackpadControl
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Renders the active profile and feeds raw MotionEvents to the engine by pointer ID (GM-12). No privileged
 * work here: the view only hands engine output to the Controller.
 */
class ControlView(context: Context) : View(context) {
    private var surface: Surface? = null
    private var builtFor: Triple<Profile?, Int, Int>? = null
    private val dp = resources.displayMetrics.density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.5f * dp }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(239, 244, 239); textAlign = Paint.Align.CENTER; textSize = 13 * dp; isFakeBoldText = true }
    private val header = Paint(label).apply { textAlign = Paint.Align.LEFT; textSize = 12 * dp; isFakeBoldText = false }
    private val onChange: () -> Unit = { post { rebuildIfNeeded(); invalidate() } }
    private var modeBar = RectF()
    private var stopRect = RectF()
    private var resumeRect = RectF()

    init {
        setBackgroundColor(Color.rgb(20, 24, 25))
        isHapticFeedbackEnabled = true
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); Controller.observe(onChange) }
    override fun onDetachedFromWindow() { Controller.unobserve(onChange); cancelGestures(); super.onDetachedFromWindow() }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        // Rotation or resize mid-gesture: cancel everything, never re-map a held pointer (QS-05).
        cancelGestures()
        rebuildIfNeeded()
    }

    /** Navigation bar and gesture areas; controls are laid out inside them so none sit on a system gesture. */
    private var insets = android.graphics.Insets.NONE

    override fun onApplyWindowInsets(wi: android.view.WindowInsets): android.view.WindowInsets {
        val t = android.view.WindowInsets.Type.navigationBars() or android.view.WindowInsets.Type.mandatorySystemGestures()
        val next = wi.getInsets(t).let { android.graphics.Insets.of(it.left, 0, it.right, it.bottom) }
        if (next != insets) { insets = next; cancelGestures(); builtFor = null; rebuildIfNeeded(); invalidate() }
        return wi
    }

    private val barHeight get() = 28 * dp
    private val padding get() = 6 * dp

    /** Where controls live: below the bar, inside the system insets. Touch and draw both use this origin. */
    private val areaLeft get() = insets.left + padding
    private val areaTop get() = barHeight + padding

    private fun rebuildIfNeeded() {
        val p = Controller.profile ?: return
        val key = Triple(p, width, height)
        if (key == builtFor || width == 0) return
        surface?.let { Controller.dispatch(it.cancelAll(SystemClock.uptimeMillis()), SystemClock.elapsedRealtimeNanos()) }
        builtFor = key
        val w = width - insets.left - insets.right - 2 * padding
        val h = height - barHeight - insets.bottom - 2 * padding
        surface = Surface(p, w.toFloat(), h, dp)
    }

    fun cancelGestures() {
        val s = surface ?: return
        Controller.dispatch(s.cancelAll(SystemClock.uptimeMillis()), SystemClock.elapsedRealtimeNanos())
        invalidate()
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        // Only fingers drive controls. Our own virtual mouse must never click the surface it is driven from.
        if (!e.isFromSource(android.view.InputDevice.SOURCE_TOUCHSCREEN)) return false
        val now = SystemClock.elapsedRealtimeNanos()
        val idx = e.actionIndex
        // A bar tap is a fresh finger landing in the bar; a finger already owned by a control never reaches it.
        val isDown = e.actionMasked == MotionEvent.ACTION_DOWN || e.actionMasked == MotionEvent.ACTION_POINTER_DOWN
        if (isDown && e.getY(idx) < barHeight) { barTap(e.getX(idx)); return true }
        val s = surface ?: return true
        val active = Controller.session.state == Session.State.ACTIVE
        val out = mutableListOf<InputCommand>()
        val t = e.eventTime
        val ox = areaLeft; val oy = areaTop
        val sectorsBefore = wheelSectors(s)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN ->
                if (active) out += s.down(e.getPointerId(idx), e.getX(idx) - ox, e.getY(idx) - oy, t)
            MotionEvent.ACTION_MOVE -> for (i in 0 until e.pointerCount) {
                for (h in 0 until e.historySize) out += s.move(e.getPointerId(i), e.getHistoricalX(i, h) - ox, e.getHistoricalY(i, h) - oy)
                out += s.move(e.getPointerId(i), e.getX(i) - ox, e.getY(i) - oy)
            }
            // A lifted finger the system cancelled (palm rejection) must not commit a wheel sector or a tap.
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP ->
                out += if (e.flags and MotionEvent.FLAG_CANCELED != 0) s.cancel(e.getPointerId(idx), t) else s.up(e.getPointerId(idx), t)
            MotionEvent.ACTION_CANCEL -> out += s.cancelAll(t)
        }
        if (out.any { it !is InputCommand.Move }) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        if (wheelSectors(s).zip(sectorsBefore).any { (now, was) -> now != was && now != null }) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        Controller.dispatch(out, now)
        invalidate()
        return true
    }

    private fun wheelSectors(s: Surface) = s.controls.filterIsInstance<RadialControl>().map { it.highlighted }

    /** UX-04: the mode bar only reacts to a fresh touch-down in the bar, so a gesture can never switch modes. */
    private fun barTap(x: Float) {
        when {
            stopRect.contains(x, barHeight / 2) -> Controller.stop()
            resumeRect.contains(x, barHeight / 2) && Controller.session.state == Session.State.SUSPENDED -> Controller.arm()
            modeBar.contains(x, barHeight / 2) -> {
                val ids = Profiles.ids(context)
                val next = ids[(ids.indexOf(Profiles.selectedId(context)) + 1) % ids.size]
                Controller.switchProfile(next)
            }
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        rebuildIfNeeded()
        drawBar(canvas)
        val s = surface ?: return
        canvas.save()
        canvas.translate(areaLeft, areaTop)
        var openWheel: RadialControl? = null
        for (c in s.controls.reversed()) when (c) {
            is JoystickControl -> {
                circle(canvas, c.originX, c.originY, c.radius, if (c.active) 70 else 35, if (c.direction != null) ACCENT else LINE)
                circle(canvas, c.knobX, c.knobY, c.radius * 0.38f, if (c.active) 200 else 110, if (c.active) ACCENT else LINE)
            }
            is CameraControl -> {
                shape(canvas, c, if (c.active) 70 else 24, if (c.active) ACCENT else LINE)
                text(canvas, "Camera", c.rect.centerX, c.rect.centerY, small = true)
            }
            is ButtonControl -> {
                shape(canvas, c, if (c.pressed) 210 else 60, if (c.pressed) ACCENT else LINE)
                text(canvas, c.component.label ?: c.component.action.code, c.rect.centerX, c.rect.centerY)
            }
            is RadialControl -> {
                shape(canvas, c, if (c.open) 210 else 60, if (c.open) ACCENT else LINE)
                text(canvas, c.component.label ?: "Menu", c.rect.centerX, c.rect.centerY, small = true)
                if (c.open) openWheel = c
            }
            is KeyboardControl -> c.cells.forEach { cell ->
                val on = cell.code in c.pressedCodes || cell.code in c.latched
                box(canvas, cell.rect.let { foldkbm.core.Rect(it.left + 2 * dp, it.top + 2 * dp, it.right - 2 * dp, it.bottom - 2 * dp) }, if (on) 160 else 36, if (cell.code in c.latched) ACCENT else LINE)
                text(canvas, cell.key.label ?: shortName(cell.key.key), cell.rect.centerX, cell.rect.centerY)
            }
            is TrackpadControl -> { box(canvas, c.rect, if (c.dragging) 60 else 22, LINE); text(canvas, if (c.dragging) "Dragging" else "Trackpad", c.rect.centerX, c.rect.centerY) }
        }
        openWheel?.let { drawWheel(canvas, it) } // on top of everything it covers
        canvas.restore()
    }

    private fun drawBar(canvas: Canvas) {
        val st = Controller.session.state
        val p = Controller.profile
        val stateText = when (st) {
            Session.State.ACTIVE -> "ACTIVE"
            Session.State.SUSPENDED -> "PAUSED"
            Session.State.ERROR -> "ERROR"
            else -> st.name
        }
        fill.color = Color.rgb(29, 35, 34)
        canvas.drawRect(0f, 0f, width.toFloat(), barHeight, fill)
        val y = barHeight / 2 + 4 * dp
        stopRect = RectF(width - 70 * dp, 0f, width.toFloat(), barHeight)
        resumeRect = RectF(width - 150 * dp, 0f, width - 74 * dp, barHeight)
        val compact = width < 550 * dp
        val profileWidth = if (compact) minOf(176 * dp, maxOf(48 * dp, width - 241 * dp)) else 176 * dp
        modeBar = RectF(width - 154 * dp - profileWidth, 0f, width - 154 * dp, barHeight)
        val inset = 3 * dp
        fill.color = if (st == Session.State.ACTIVE) ACCENT else Color.rgb(222, 139, 100)
        canvas.drawCircle(13 * dp, barHeight / 2, 3 * dp, fill)
        canvas.save()
        canvas.clipRect(22 * dp, 0f, modeBar.left - 5 * dp, barHeight)
        canvas.drawText(if (compact) stateText else "$stateText  ·  ${Controller.status}", 22 * dp, y, header)
        canvas.restore()
        fill.color = Color.rgb(42, 51, 47)
        canvas.drawRoundRect(RectF(modeBar.left + inset, inset, modeBar.right - inset, barHeight - inset), 11 * dp, 11 * dp, fill)
        val profileName = android.text.TextUtils.ellipsize(p?.name ?: "Profile", android.text.TextPaint(label), profileWidth - 38 * dp, android.text.TextUtils.TruncateAt.END)
        canvas.drawText(if (profileWidth < 90 * dp) "⇄" else "$profileName  ⇄", modeBar.centerX(), y, label)
        if (st == Session.State.SUSPENDED) {
            fill.color = Color.rgb(55, 78, 40)
            canvas.drawRoundRect(RectF(resumeRect.left + inset, inset, resumeRect.right - inset, barHeight - inset), 11 * dp, 11 * dp, fill)
            canvas.drawText("Resume", resumeRect.centerX(), y, label)
        }
        fill.color = Color.rgb(95, 45, 44)
        canvas.drawRoundRect(RectF(stopRect.left + inset, inset, stopRect.right - inset, barHeight - inset), 11 * dp, 11 * dp, fill)
        canvas.drawText("Stop", stopRect.centerX(), y, label)
    }

    private fun drawWheel(canvas: Canvas, c: RadialControl) {
        val n = c.component.sectors.size
        val r = c.wheelRadius
        // Drawn where the engine clamped it; selection still uses the touch-down origin (RM-03).
        val cx = c.wheelX; val cy = c.wheelY
        val oval = RectF(cx - r, cy - r, cx + r, cy + r)
        fill.color = Color.rgb(32, 39, 37); canvas.drawCircle(cx, cy, r, fill)
        c.highlighted?.let { i ->
            val start = -90f + (i - 0.5f) * 360f / n
            fill.color = Color.rgb(55, 110, 0)
            canvas.drawArc(oval, start, 360f / n, true, fill)
            stroke.color = ACCENT
            canvas.drawArc(oval, start, 360f / n, true, stroke)
        }
        stroke.color = LINE
        for (i in 0 until n) {
            val a = (-90.0 + (i + 0.5) * 360.0 / n) * PI / 180
            canvas.drawLine(cx + (c.component.deadzoneDp * dp * cos(a)).toFloat(), cy + (c.component.deadzoneDp * dp * sin(a)).toFloat(),
                cx + (r * cos(a)).toFloat(), cy + (r * sin(a)).toFloat(), stroke)
        }
        canvas.drawCircle(cx, cy, r, stroke)
        fill.color = Color.rgb(32, 39, 37); canvas.drawCircle(cx, cy, c.component.deadzoneDp * dp, fill)
        canvas.drawCircle(cx, cy, c.component.deadzoneDp * dp, stroke)
        c.component.sectors.forEachIndexed { i, sector ->
            val a = (i * 360.0 / n - 90) * PI / 180
            text(canvas, sector.label, cx + (r * 0.66f * cos(a)).toFloat(), cy + (r * 0.66f * sin(a)).toFloat(), small = true)
        }
        text(canvas, if (c.highlighted == null) "Cancel" else "", cx, cy, small = true)
    }

    /** Soft graphite controls; held controls are vivid green without sacrificing label contrast. */
    private fun tint(alpha: Int, line: Int) =
        if (line == ACCENT) Color.argb(minOf(alpha, 170), 68, 116, 10) else Color.argb(alpha, 53, 63, 60)

    private fun circle(canvas: Canvas, x: Float, y: Float, r: Float, alpha: Int, line: Int) {
        fill.color = tint(alpha, line); canvas.drawCircle(x, y, r, fill)
        stroke.color = line; canvas.drawCircle(x, y, r, stroke)
    }

    private fun box(canvas: Canvas, r: foldkbm.core.Rect, alpha: Int, line: Int) {
        val rf = RectF(r.left + 2 * dp, r.top + 2 * dp, r.right - 2 * dp, r.bottom - 2 * dp)
        val corner = minOf(rf.height() / 2, 10 * dp)
        fill.color = tint(alpha, line); canvas.drawRoundRect(rf, corner, corner, fill)
        stroke.color = line; canvas.drawRoundRect(rf, corner, corner, stroke)
    }

    private fun text(canvas: Canvas, s: String, x: Float, y: Float, small: Boolean = false) {
        label.textSize = (if (small) 11 else 13) * dp
        canvas.drawText(s, x, y + label.textSize / 3, label)
    }

    private fun shape(canvas: Canvas, c: foldkbm.core.Control, alpha: Int, line: Int) {
        if (c.component.shape == foldkbm.core.Shape.CIRCLE) circle(canvas, c.rect.centerX, c.rect.centerY, c.rect.inscribed - dp, alpha, line)
        else box(canvas, c.rect, alpha, line)
    }

    private fun shortName(k: String) = SHORT[k] ?: k.removePrefix("KEYCODE_")

    companion object {
        private val LINE = Color.argb(185, 103, 121, 113)
        private val ACCENT = Color.rgb(118, 185, 0)
        private val SHORT = mapOf(
            "KEYCODE_DEL" to "⌫", "KEYCODE_FORWARD_DEL" to "Del", "KEYCODE_MOVE_HOME" to "Home", "KEYCODE_MOVE_END" to "End",
            "KEYCODE_PAGE_UP" to "PgUp", "KEYCODE_PAGE_DOWN" to "PgDn", "KEYCODE_INSERT" to "Ins", "KEYCODE_ESCAPE" to "Esc",
            "KEYCODE_DPAD_UP" to "↑", "KEYCODE_DPAD_DOWN" to "↓", "KEYCODE_DPAD_LEFT" to "←", "KEYCODE_DPAD_RIGHT" to "→",
            "KEYCODE_SPACE" to "", "KEYCODE_GRAVE" to "`", "KEYCODE_MINUS" to "-", "KEYCODE_EQUALS" to "=",
            "KEYCODE_LEFT_BRACKET" to "[", "KEYCODE_RIGHT_BRACKET" to "]", "KEYCODE_BACKSLASH" to "\\", "KEYCODE_SEMICOLON" to ";",
            "KEYCODE_APOSTROPHE" to "'", "KEYCODE_COMMA" to ",", "KEYCODE_PERIOD" to ".", "KEYCODE_SLASH" to "/",
            "KEYCODE_SHIFT_LEFT" to "Shift", "KEYCODE_SHIFT_RIGHT" to "Shift", "KEYCODE_CTRL_LEFT" to "Ctrl", "KEYCODE_CTRL_RIGHT" to "Ctrl",
            "KEYCODE_ALT_LEFT" to "Alt", "KEYCODE_ALT_RIGHT" to "Alt", "KEYCODE_META_LEFT" to "Super", "KEYCODE_CAPS_LOCK" to "Caps",
            "KEYCODE_TAB" to "Tab", "KEYCODE_ENTER" to "Enter",
        )
    }
}
