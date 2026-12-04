package foldkbm.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.text.TextUtils
import android.text.TextPaint
import foldkbm.core.ButtonControl
import foldkbm.core.CameraControl
import foldkbm.core.Control
import foldkbm.core.Glyph
import foldkbm.core.JoystickControl
import foldkbm.core.KeyboardControl
import foldkbm.core.RadialControl
import foldkbm.core.Shape
import foldkbm.core.Surface
import foldkbm.core.TrackpadControl
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** Draw-only: geometry comes from the engine; none of these treatments changes touch ownership. */
internal class ControlArtwork(context: Context) {
    private val dp = context.resources.displayMetrics.density
    private val sp = context.resources.displayMetrics.scaledDensity
    private val regular = Ui.font(context, 500)
    private val medium = Ui.font(context, 600)
    private val icons = Ui.iconFont(context)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = dp }
    private val type = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = medium }
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = icons }
    private val downSince = mutableMapOf<String, Long>()
    private var animatingPress = false

    fun resetPresses() { downSince.clear() }

    private fun firstPress(id: String, pressed: Boolean, now: Long): Boolean {
        if (!pressed) { downSince.remove(id); return false }
        val fresh = now - downSince.getOrPut(id) { now } < Ui.pressMs
        if (fresh) animatingPress = true
        return fresh
    }

    fun toolbar(canvas: Canvas, width: Int, height: Float) {
        paint.color = Ui.surface
        canvas.drawRect(0f, 0f, width.toFloat(), height, paint)
        paint.color = Ui.border
        canvas.drawRect(0f, height - dp, width.toFloat(), height, paint)
    }

    fun labelWidth(s: String, sizeSp: Float = 12f): Float {
        type.textSize = sizeSp * sp
        return type.measureText(s)
    }

    fun ellipsize(s: String, width: Float): String {
        type.textSize = 12 * sp
        return TextUtils.ellipsize(s, TextPaint(type), width, TextUtils.TruncateAt.END).toString()
    }

    fun caption(canvas: Canvas, s: String, x: Float, y: Float, sizeSp: Float = 11f, color: Int = Ui.secondary, bold: Boolean = false) {
        type.typeface = if (bold) medium else regular
        type.color = color
        type.textSize = sizeSp * sp
        type.letterSpacing = 0f
        canvas.drawText(s, x, y - (type.ascent() + type.descent()) / 2, type)
    }

    fun statusDot(canvas: Canvas, x: Float, y: Float, color: Int) { paint.color = color; canvas.drawCircle(x, y, 3 * dp, paint) }

    fun chip(canvas: Canvas, rect: RectF, s: String, destructive: Boolean = false, icon: Glyph? = null, disabled: Boolean = false) {
        val r = RectF(rect.left + 3 * dp, rect.top + 3 * dp, rect.right - 3 * dp, rect.bottom - 3 * dp)
        paint.color = if (disabled) Ui.surface else if (destructive) Ui.destructiveSurface else Ui.elevated
        canvas.drawRoundRect(r, 9 * dp, 9 * dp, paint)
        if (icon == null) caption(canvas, s, r.centerX(), r.centerY(), 11f, if (disabled) Ui.secondary else if (destructive) Ui.destructive else Ui.text, true)
        else {
            glyph(canvas, icon, r.left + 17 * dp, r.centerY(), 15f, Ui.secondary)
            caption(canvas, s, (r.left + 32 * dp + r.right) / 2, r.centerY(), 11f, Ui.text, true)
        }
    }

    fun controls(canvas: Canvas, surface: Surface, enabled: Boolean, wheelOpen: Boolean, now: Long): Boolean {
        animatingPress = false
        canvas.saveLayerAlpha(0f, 0f, canvas.width.toFloat(), canvas.height.toFloat(), if (enabled) 255 else Ui.disabledAlpha)
        for (c in surface.controls.reversed()) when (c) {
            is JoystickControl -> joystick(canvas, c)
            is CameraControl -> camera(canvas, c)
            is ButtonControl -> button(canvas, c, firstPress(c.component.id, c.pressed, now))
            is RadialControl -> trigger(canvas, c)
            is KeyboardControl -> keyboard(canvas, c, now)
            is TrackpadControl -> trackpad(canvas, c)
        }
        canvas.restore()
        if (wheelOpen) {
            paint.color = Color.argb(105, 8, 9, 13)
            canvas.drawRect(0f, 0f, canvas.width.toFloat(), canvas.height.toFloat(), paint)
        }
        return animatingPress
    }

    private fun disc(canvas: Canvas, x: Float, y: Float, radius: Float, color: Int, pressed: Boolean = false, shadow: Boolean = true) {
        if (shadow) {
            paint.color = Color.argb(100, 0, 0, 0)
            canvas.drawCircle(x, y + Ui.elevationDp * dp, radius + dp, paint)
        }
        paint.color = color
        canvas.drawCircle(x, y, radius, paint)
        if (pressed) {
            line.color = Ui.accent; line.strokeWidth = 1.6f * dp
            canvas.drawCircle(x, y, radius - dp, line)
            line.strokeWidth = dp
        }
    }

    private fun pill(canvas: Canvas, rect: RectF, color: Int, pressed: Boolean = false) {
        val r = RectF(rect.left + dp, rect.top + dp, rect.right - dp, rect.bottom - dp)
        paint.color = Color.argb(110, 0, 0, 0)
        canvas.drawRoundRect(RectF(r.left, r.top + Ui.elevationDp * dp, r.right, r.bottom + Ui.elevationDp * dp), Ui.controlRadiusDp * dp, Ui.controlRadiusDp * dp, paint)
        paint.color = color
        canvas.drawRoundRect(r, Ui.controlRadiusDp * dp, Ui.controlRadiusDp * dp, paint)
        if (pressed) { line.color = Ui.accent; canvas.drawRoundRect(r, Ui.controlRadiusDp * dp, Ui.controlRadiusDp * dp, line) }
    }

    private fun joystick(canvas: Canvas, c: JoystickControl) {
        val x = c.originX; val y = c.originY; val r = c.radius
        disc(canvas, x, y, r, Ui.surface)
        line.color = if (c.direction == null) Ui.border else Ui.accent
        line.strokeWidth = 2 * dp
        canvas.drawCircle(x, y, r - 5 * dp, line)
        line.color = Ui.border; line.strokeWidth = dp
        canvas.drawCircle(x, y, r * 0.7f, line)
        for (i in 0..3) {
            val a = i * PI / 2
            val dx = cos(a).toFloat(); val dy = sin(a).toFloat()
            paint.color = if (c.direction?.let { it % 2 == 0 && (4 - it / 2) % 4 == i } == true) Ui.accent else Ui.secondary
            canvas.drawRoundRect(RectF(x + dx * r * .84f - 2 * dp, y + dy * r * .84f - 2 * dp,
                x + dx * r * .84f + 2 * dp, y + dy * r * .84f + 2 * dp), 2 * dp, 2 * dp, paint)
        }
        disc(canvas, c.knobX, c.knobY, r * .37f, if (c.active) Ui.accentSurface else Ui.elevated)
        line.color = if (c.active) Ui.accent else Ui.border
        canvas.drawCircle(c.knobX, c.knobY, r * .37f - 2 * dp, line)
        paint.color = if (c.active) Ui.accent else Ui.secondary
        canvas.drawCircle(c.knobX, c.knobY, 2.2f * dp, paint)
    }

    private fun camera(canvas: Canvas, c: CameraControl) {
        val x = c.rect.centerX; val y = c.rect.centerY; val r = c.rect.inscribed
        disc(canvas, x, y, r - dp, Ui.surface)
        line.color = if (c.active) Ui.accent else Ui.border
        line.strokeWidth = 1.5f * dp
        canvas.drawCircle(x, y, r - 4 * dp, line)
        line.strokeWidth = dp
        paint.color = Color.argb(150, 102, 108, 124)
        val step = 18 * dp
        for (row in -4..4) for (col in -4..4) {
            val dx = col * step; val dy = row * step
            if (hypot(dx, dy) < r - 16 * dp) canvas.drawCircle(x + dx, y + dy, .85f * dp, paint)
        }
        line.color = if (c.active) Ui.accent else Ui.secondary
        canvas.drawLine(x - 13 * dp, y, x - 5 * dp, y, line)
        canvas.drawLine(x + 5 * dp, y, x + 13 * dp, y, line)
        canvas.drawLine(x, y - 13 * dp, x, y - 5 * dp, line)
        canvas.drawLine(x, y + 5 * dp, x, y + 13 * dp, line)
        paint.color = Ui.accent; canvas.drawCircle(x, y, 2 * dp, paint)
        caption(canvas, "LOOK", x, y + r * .64f, 9f, Ui.secondary, true)
    }

    private fun button(canvas: Canvas, c: ButtonControl, justPressed: Boolean) {
        val x = c.rect.centerX; val y = c.rect.centerY
        val comp = c.component
        val pressed = c.pressed
        val color = Ui.controlFill(pressed, comp.id.startsWith("skill") && comp.id.removePrefix("skill").toIntOrNull() in 1..5)
        if (comp.shape == Shape.CIRCLE) {
            val r = c.rect.inscribed - dp
            disc(canvas, x, y, r, color, justPressed)
            if (pressed && !justPressed) { paint.color = Ui.accent; canvas.drawCircle(x, y - r + 6 * dp, 2 * dp, paint) }
            when {
                comp.icon != null -> {
                    glyph(canvas, comp.icon!!, x, y - 6 * dp, if (r > 30 * dp) 26f else 21f, if (pressed) Ui.accent else Ui.text)
                    caption(canvas, comp.label ?: "", x, y + r * .51f, 9f, if (pressed) Ui.text else Ui.secondary, true)
                }
                else -> caption(canvas, comp.label ?: comp.action.code, x, y, if (r >= 26 * dp) 18f else 15f,
                    if (pressed) Ui.accent else Ui.text, true)
            }
        } else {
            pill(canvas, RectF(c.rect.left, c.rect.top, c.rect.right, c.rect.bottom), Ui.controlFill(pressed, true), justPressed)
            if (pressed && !justPressed) {
                paint.color = Ui.accent
                canvas.drawRoundRect(RectF(x - 10 * dp, c.rect.top + 4 * dp, x + 10 * dp, c.rect.top + 6 * dp), 2 * dp, 2 * dp, paint)
            }
            caption(canvas, comp.label ?: comp.action.code, x, y, 11f, if (pressed) Ui.accent else Ui.text, true)
        }
    }

    private fun trigger(canvas: Canvas, c: RadialControl) {
        val x = c.rect.centerX; val y = c.rect.centerY; val r = c.rect.inscribed - dp
        disc(canvas, x, y, r, if (c.open) Ui.accentSurface else Ui.elevated, c.open)
        if (c.component.icon != null) glyph(canvas, c.component.icon!!, x, y - 5 * dp, 25f, if (c.open) Ui.accent else Ui.text)
        caption(canvas, c.component.label?.uppercase() ?: "MENU", x, y + r * .52f, 8f, Ui.secondary, true)
    }

    private fun keyboard(canvas: Canvas, c: KeyboardControl, now: Long) {
        c.cells.forEach { cell ->
            val on = cell.code in c.pressedCodes || cell.code in c.latched
            val justPressed = firstPress("${c.component.id}/${cell.code}", on, now)
            val rect = RectF(cell.rect.left + 2 * dp, cell.rect.top + 2 * dp, cell.rect.right - 2 * dp, cell.rect.bottom - 2 * dp)
            pill(canvas, rect, Ui.controlFill(on, true), justPressed)
            if (on && !justPressed) {
                paint.color = Ui.accent
                canvas.drawRoundRect(RectF(rect.centerX() - 8 * dp, rect.top + 4 * dp, rect.centerX() + 8 * dp, rect.top + 6 * dp), 2 * dp, 2 * dp, paint)
            }
            val name = cell.key.label ?: shortKey(cell.key.key)
            // Shrink long names to the key, never past 8sp; narrow keys keep their label inside their own cap.
            var size = if (name.length > 3) 11f else 12f
            while (size > 8f && labelWidth(name, size) > rect.width() - 6 * dp) size -= .5f
            caption(canvas, name, rect.centerX(), rect.centerY(), size,
                if (on) Ui.accent else if (name.length > 1) Ui.secondary else Ui.text, on)
        }
    }

    private fun trackpad(canvas: Canvas, c: TrackpadControl) {
        val r = RectF(c.rect.left + dp, c.rect.top + dp, c.rect.right - dp, c.rect.bottom - dp)
        paint.color = if (c.dragging) Ui.accentSurface else Ui.surface
        canvas.drawRoundRect(r, 18 * dp, 18 * dp, paint)
        line.color = if (c.dragging) Ui.accent else Ui.border
        canvas.drawRoundRect(r, 18 * dp, 18 * dp, line)
        paint.color = Ui.secondary
        val x = r.centerX(); val y = r.centerY()
        for (row in -2..2) for (col in -5..5) canvas.drawCircle(x + col * 16 * dp, y + row * 16 * dp, .75f * dp, paint)
        caption(canvas, if (c.dragging) "DRAGGING" else "TRACKPAD", x, y - 24 * dp, 12f, Ui.text, true)
        caption(canvas, "TAP  ·  DRAG  ·  SCROLL", x, y + 34 * dp, 9f, Ui.secondary)
    }

    fun wheel(canvas: Canvas, c: RadialControl, selected: Int?, selectionProgress: Float) {
        val x = c.wheelX; val y = c.wheelY; val r = c.wheelRadius
        disc(canvas, x, y, r, Ui.elevated)
        val n = c.component.sectors.size
        val outer = RectF(x - r + 5 * dp, y - r + 5 * dp, x + r - 5 * dp, y + r - 5 * dp)
        val gap = 2.5f
        c.component.sectors.forEachIndexed { i, sector ->
            val start = -90f + (i - .5f) * 360f / n + gap / 2
            val sweep = 360f / n - gap
            paint.color = if (i == selected) Ui.accentSurface else Ui.surface
            canvas.drawArc(outer, start, sweep, true, paint)
            val a = (i * 360.0 / n - 90) * PI / 180
            val sx = x + (r * .7f * cos(a)).toFloat(); val sy = y + (r * .7f * sin(a)).toFloat()
            val color = if (i == selected) Ui.accent else Ui.wheelText
            sector.icon?.let { glyph(canvas, it, sx, sy - 8 * dp, if (i == selected) 20f + 2f * (1f - selectionProgress) else 18f, color) }
            caption(canvas, sector.label, sx, sy + 12 * dp, if (sector.label.length > 8) 10f else 11f,
                if (i == selected) Ui.text else Ui.wheelText, i == selected)
        }
        disc(canvas, x, y, c.component.deadzoneDp * dp + 6 * dp, Ui.elevated, false, false)
        line.color = Ui.border
        canvas.drawCircle(x, y, c.component.deadzoneDp * dp + 5 * dp, line)
        glyph(canvas, Glyph.CLOSE, x, y - 6 * dp, 18f, Ui.wheelText)
        caption(canvas, "CANCEL", x, y + 13 * dp, 9f, Ui.text, true)
    }

    private fun glyph(canvas: Canvas, glyph: Glyph, x: Float, y: Float, sizeSp: Float, color: Int) {
        iconPaint.color = color; iconPaint.textSize = sizeSp * sp
        canvas.drawText(Ui.icon(glyph), x, y - (iconPaint.ascent() + iconPaint.descent()) / 2, iconPaint)
    }

    private fun shortKey(s: String) = when (s) {
        "KEYCODE_DEL" -> "⌫"; "KEYCODE_FORWARD_DEL" -> "Del"; "KEYCODE_MOVE_HOME" -> "Home"
        "KEYCODE_MOVE_END" -> "End"; "KEYCODE_PAGE_UP" -> "PgUp"; "KEYCODE_PAGE_DOWN" -> "PgDn"
        "KEYCODE_INSERT" -> "Ins"; "KEYCODE_ESCAPE" -> "Esc"; "KEYCODE_DPAD_UP" -> "↑"
        "KEYCODE_DPAD_DOWN" -> "↓"; "KEYCODE_DPAD_LEFT" -> "←"; "KEYCODE_DPAD_RIGHT" -> "→"
        "KEYCODE_SPACE" -> ""; "KEYCODE_TAB" -> "Tab"; "KEYCODE_ENTER" -> "Enter"
        "KEYCODE_GRAVE" -> "`"; "KEYCODE_MINUS" -> "−"; "KEYCODE_EQUALS" -> "="
        "KEYCODE_LEFT_BRACKET" -> "["; "KEYCODE_RIGHT_BRACKET" -> "]"; "KEYCODE_BACKSLASH" -> "\\"
        "KEYCODE_SEMICOLON" -> ";"; "KEYCODE_APOSTROPHE" -> "'"; "KEYCODE_COMMA" -> ","
        "KEYCODE_PERIOD" -> "."; "KEYCODE_SLASH" -> "/"; "KEYCODE_CAPS_LOCK" -> "Caps"
        "KEYCODE_SHIFT_LEFT" -> "Shift"; "KEYCODE_SHIFT_RIGHT" -> "Shift"
        "KEYCODE_CTRL_LEFT" -> "Ctrl"; "KEYCODE_CTRL_RIGHT" -> "Ctrl"
        "KEYCODE_ALT_LEFT" -> "Alt"; "KEYCODE_ALT_RIGHT" -> "Alt"; "KEYCODE_META_LEFT" -> "Super"
        else -> s.removePrefix("KEYCODE_")
    }
}
