package foldkbm.diag

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import org.json.JSONObject

/**
 * Test-only input observer (spec 10.4). Every key and mouse event is logged as one JSON line under the
 * FoldKbmDiag logcat tag, which is the machine-readable export the host QA tool asserts on. Only run it with
 * synthetic test input; it is deliberately not part of the controller app.
 */
class ReceiverActivity : Activity() {
    private lateinit var view: ReceiverView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        view = ReceiverView(this)
        setContentView(view)
        view.requestFocus()
        emit(JSONObject().put("kind", "ready"))
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (hasWindowFocus()) applyCapture()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        emit(JSONObject().put("kind", "focus").put("focused", hasFocus))
        view.focused = hasFocus
        if (hasFocus) applyCapture()
    }

    /** Test fixture: `--ez capture true|false` makes pointer capture deterministic for the QA run. */
    private fun applyCapture() {
        if (!intent.hasExtra("capture")) return
        if (intent.getBooleanExtra("capture", false)) view.requestPointerCapture() else view.releasePointerCapture()
    }

    fun emit(o: JSONObject) {
        o.put("rx", SystemClock.uptimeNanos())
        Log.i(TAG, o.toString())
        view.history.addFirst(o.toString())
        while (view.history.size > 30) view.history.removeLast()
        view.invalidate()
    }

    companion object { const val TAG = "FoldKbmDiag" }
}

class ReceiverView(private val activity: ReceiverActivity) : View(activity) {
    val history = ArrayDeque<String>()
    private val held = sortedSetOf<String>()
    private var buttons = 0
    var focused = false
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 30f; typeface = android.graphics.Typeface.MONOSPACE }

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        setBackgroundColor(Color.rgb(18, 18, 24))
        setOnClickListener { if (hasPointerCapture()) releasePointerCapture() else requestPointerCapture() }
        setOnCapturedPointerListener { _, e -> motion("captured", e); true }
    }

    override fun onPointerCaptureChange(hasCapture: Boolean) {
        activity.emit(JSONObject().put("kind", "capture").put("captured", hasCapture))
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean = key(event)
    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean = key(event)

    private fun key(e: KeyEvent): Boolean {
        val name = KeyEvent.keyCodeToString(e.keyCode)
        when (e.action) {
            KeyEvent.ACTION_DOWN -> held += name
            KeyEvent.ACTION_UP -> held -= name
        }
        activity.emit(JSONObject()
            .put("kind", "key").put("action", if (e.action == KeyEvent.ACTION_DOWN) "down" else "up")
            .put("key", name).put("scan", e.scanCode).put("repeat", e.repeatCount).put("meta", e.metaState)
            .put("canceled", e.isCanceled).put("device", e.deviceId).put("source", e.source)
            .put("t", e.eventTime).put("down", e.downTime).put("held", held.joinToString(",")))
        return true
    }

    override fun onGenericMotionEvent(e: MotionEvent): Boolean {
        if (!e.isFromSource(InputDevice.SOURCE_MOUSE)) return false
        motion("mouse", e); return true
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.isFromSource(InputDevice.SOURCE_MOUSE)) { motion("mouse", e); return true }
        return super.onTouchEvent(e)
    }

    private fun motion(kind: String, e: MotionEvent) {
        if (e.actionMasked == MotionEvent.ACTION_HOVER_ENTER || e.actionMasked == MotionEvent.ACTION_HOVER_EXIT) return
        buttons = e.buttonState
        activity.emit(JSONObject()
            .put("kind", kind).put("action", MotionEvent.actionToString(e.actionMasked))
            .put("relX", e.getAxisValue(MotionEvent.AXIS_RELATIVE_X)).put("relY", e.getAxisValue(MotionEvent.AXIS_RELATIVE_Y))
            .put("x", e.x).put("y", e.y).put("buttons", e.buttonState)
            .put("vscroll", e.getAxisValue(MotionEvent.AXIS_VSCROLL)).put("hscroll", e.getAxisValue(MotionEvent.AXIS_HSCROLL))
            .put("device", e.deviceId).put("source", e.source).put("t", e.eventTimeNanos)
            .put("captured", hasPointerCapture()))
    }

    override fun onDraw(canvas: Canvas) {
        var y = 40f
        fun line(s: String) { canvas.drawText(s, 16f, y, text); y += 36f }
        line("focus=${focused} capture=${hasPointerCapture()} (tap to toggle capture)")
        line("held: ${held.joinToString(" ")}   buttons=$buttons")
        history.forEach { line(it.take(140)) }
    }
}
