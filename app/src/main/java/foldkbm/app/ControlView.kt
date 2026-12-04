package foldkbm.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.RectF
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import foldkbm.core.InputCommand
import foldkbm.core.Profile
import foldkbm.core.RadialControl
import foldkbm.core.Session
import foldkbm.core.Surface

/** Geometry and input delivery stay in Surface; animation is only a drawing state. */
class ControlView(context: Context) : View(context) {
    private var surface: Surface? = null
    private var builtFor: Triple<Profile?, Int, Int>? = null
    private val dp = resources.displayMetrics.density
    private val art = ControlArtwork(context)
    private val onChange: () -> Unit = { post { rebuildIfNeeded(); if (Controller.session.state != Session.State.ACTIVE) { clearWheel(); art.resetPresses() }; invalidate() } }
    private var modeBar = RectF()
    private var stopRect = RectF()
    private var resumeRect = RectF()

    private var wheelVisual: RadialControl? = null
    private var wheelOpenedAt = 0L
    private var wheelClosedAt = 0L
    private var wheelSelectedAt = 0L
    private var wheelLastSector: Int? = null

    init { setBackgroundColor(Ui.background); isHapticFeedbackEnabled = true }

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
    private val padding get() = Ui.spaceSmallDp * dp
    /** Drawing and touch share this origin. The wheel stays clamped inside the same surface. */
    private val areaLeft get() = insets.left + padding
    private val areaTop get() = barHeight + padding

    private fun clearWheel() {
        wheelVisual = null; wheelClosedAt = 0L; wheelLastSector = null
    }

    private fun rebuildIfNeeded() {
        val p = Controller.profile ?: return
        val key = Triple(p, width, height)
        if (key == builtFor || width == 0) return
        surface?.let { Controller.dispatch(it.cancelAll(SystemClock.uptimeMillis()), SystemClock.elapsedRealtimeNanos()) }
        clearWheel()
        art.resetPresses()
        builtFor = key
        val w = width - insets.left - insets.right - 2 * padding
        val h = height - barHeight - insets.bottom - 2 * padding
        surface = Surface(p, w.toFloat(), h, dp)
    }

    fun cancelGestures() {
        clearWheel()
        art.resetPresses()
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
        val wheelBefore = s.controls.filterIsInstance<RadialControl>().firstOrNull { it.open }
        val sectorBefore = wheelBefore?.highlighted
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
        val wheelAfter = s.controls.filterIsInstance<RadialControl>().firstOrNull { it.open }
        if (out.any { it !is InputCommand.Move }) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        if (wheelSectors(s).zip(sectorsBefore).any { (next, was) -> next != was && next != null }) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        // Dispatch input first. All timestamps below are cosmetic; animations cannot hold a key or delay a flick.
        Controller.dispatch(out, now)
        if (e.actionMasked == MotionEvent.ACTION_CANCEL || e.flags and MotionEvent.FLAG_CANCELED != 0) clearWheel()
        else when {
            wheelBefore == null && wheelAfter != null -> { wheelVisual = wheelAfter; wheelOpenedAt = t; wheelClosedAt = 0L; wheelLastSector = null }
            wheelBefore != null && wheelAfter == null -> { wheelVisual = wheelBefore; wheelClosedAt = t; wheelLastSector = sectorBefore }
            wheelAfter != null && wheelAfter.highlighted != wheelLastSector -> {
                wheelVisual = wheelAfter; wheelLastSector = wheelAfter.highlighted; wheelSelectedAt = t
            }
        }
        invalidate()
        return true
    }

    private fun wheelSectors(s: Surface) = s.controls.filterIsInstance<RadialControl>().map { it.highlighted }

    /** UX-04: fresh touches in the bar only; no held gesture can switch modes. */
    private fun barTap(x: Float) {
        when {
            stopRect.contains(x, barHeight / 2) && Controller.session.state != Session.State.DISABLED -> Controller.stop()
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
        val now = SystemClock.uptimeMillis()
        val open = s.controls.filterIsInstance<RadialControl>().firstOrNull { it.open }
        val closing = open == null && wheelClosedAt != 0L
        val closeProgress = if (closing) ((now - wheelClosedAt).toFloat() / Ui.closeMs).coerceIn(0f, 1f) else 0f
        if (closing && closeProgress >= 1f) clearWheel()
        val wheel = open ?: wheelVisual?.takeIf { closing && closeProgress < 1f && Controller.session.state == Session.State.ACTIVE }
        canvas.save()
        canvas.translate(areaLeft, areaTop)
        art.controls(canvas, s, Controller.session.state == Session.State.ACTIVE, open != null, now).let { if (it) postInvalidateOnAnimation() }
        if (wheel != null) {
            val opening = open != null && now - wheelOpenedAt < Ui.openMs
            val progress = if (opening) ((now - wheelOpenedAt).toFloat() / Ui.openMs).coerceIn(0f, 1f) else 1f
            val alpha = if (closing) (150 * (1f - closeProgress)).toInt() else (255 * (.5f + .5f * progress)).toInt()
            val layer = canvas.saveLayerAlpha(wheel.wheelX - wheel.wheelRadius - 5 * dp, wheel.wheelY - wheel.wheelRadius - 5 * dp,
                wheel.wheelX + wheel.wheelRadius + 5 * dp, wheel.wheelY + wheel.wheelRadius + 5 * dp, alpha)
            // Closing collapses into the trigger at once: controls beneath are live again at release.
            val scale = if (closing) .3f - .1f * closeProgress else .94f + .06f * progress
            canvas.scale(scale, scale, wheel.wheelX, wheel.wheelY)
            val selected = if (open != null) open.highlighted else wheelLastSector
            val selectionProgress = ((now - wheelSelectedAt).toFloat() / Ui.selectMs).coerceIn(0f, 1f)
            art.wheel(canvas, wheel, selected, selectionProgress)
            canvas.restoreToCount(layer)
            if (opening || closing || selected != null && selectionProgress < 1f) postInvalidateOnAnimation()
        }
        canvas.restore()
    }

    private fun drawBar(canvas: Canvas) {
        val state = Controller.session.state
        val compact = width < 550 * dp
        stopRect = RectF(width - 70 * dp, 0f, width.toFloat(), barHeight)
        resumeRect = RectF(width - 150 * dp, 0f, width - 74 * dp, barHeight)
        val profileWidth = if (compact) minOf(176 * dp, maxOf(48 * dp, width - 241 * dp)) else 176 * dp
        modeBar = RectF(width - 154 * dp - profileWidth, 0f, width - 154 * dp, barHeight)
        art.toolbar(canvas, width, barHeight)
        art.statusDot(canvas, 13 * dp, barHeight / 2, when (state) {
            Session.State.ACTIVE -> Ui.active; Session.State.ERROR -> Ui.destructive; else -> Ui.secondary
        })
        val status = if (compact) state.name else "${state.name}  ·  ${Controller.status}"
        val clipped = art.ellipsize(status, modeBar.left - 30 * dp)
        art.caption(canvas, clipped, (modeBar.left + 22 * dp) / 2, barHeight / 2, 10f, Ui.secondary, true)
        val name = art.ellipsize(Controller.profile?.name ?: "Profile", profileWidth - if (profileWidth >= 100 * dp) 47 * dp else 15 * dp)
        art.chip(canvas, modeBar, name, icon = if (profileWidth >= 100 * dp) foldkbm.core.Glyph.SWAP else null)
        if (state == Session.State.SUSPENDED) art.chip(canvas, resumeRect, "Resume")
        art.chip(canvas, stopRect, "Stop", destructive = state != Session.State.DISABLED, disabled = state == Session.State.DISABLED)
    }
}
