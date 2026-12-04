package foldkbm.app

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import foldkbm.core.Glyph

/** One visual language for both control surfaces and Settings. Input state remains in the core engine. */
internal object Ui {
    val background = Color.rgb(16, 17, 20)
    val surface = Color.rgb(24, 26, 32)
    val elevated = Color.rgb(34, 37, 45)
    val border = Color.rgb(53, 57, 68)
    val text = Color.rgb(241, 243, 245)
    val secondary = Color.rgb(146, 153, 166)
    val wheelText = Color.rgb(195, 201, 214)
    val accent = Color.rgb(165, 180, 252)
    val accentSurface = Color.rgb(58, 63, 88)
    val active = Color.rgb(107, 190, 143)
    val destructive = Color.rgb(209, 128, 133)
    val destructiveSurface = Color.rgb(62, 38, 45)

    const val spaceSmallDp = 6
    const val spaceDp = 8
    const val spaceLargeDp = 16
    const val controlRadiusDp = 11
    const val cardRadiusDp = 20
    const val buttonRadiusDp = 14
    const val elevationDp = 2
    const val disabledAlpha = 100
    const val pressMs = 120L
    const val openMs = 120L
    const val selectMs = 80L
    const val closeMs = 100L

    fun controlFill(pressed: Boolean, primary: Boolean = false): Int =
        if (pressed) accentSurface else if (primary) elevated else surface

    private var interBase: Typeface? = null
    private var icons: Typeface? = null
    fun font(c: Context, weight: Int): Typeface {
        val base = interBase ?: Typeface.createFromAsset(c.assets, "fonts/InterVariable.ttf").also { interBase = it }
        return Typeface.create(base, weight, false)
    }
    fun iconFont(c: Context): Typeface =
        icons ?: Typeface.createFromAsset(c.assets, "fonts/MaterialIconsRound-Regular.otf").also { icons = it }

    /** Material Icons Round glyph names are profile metadata, not input actions. */
    fun icon(g: Glyph): String = when (g) {
        Glyph.RADIAL -> 0xe918 // donut_small
        Glyph.JUMP -> 0xe316 // keyboard_arrow_up
        Glyph.DODGE -> 0xe566 // directions_run
        Glyph.INTERACT -> 0xe913 // touch_app
        Glyph.SWAP -> 0xe8d4 // swap_horiz
        Glyph.MAP -> 0xe55b
        Glyph.INVENTORY -> 0xe179
        Glyph.HERO -> 0xe9e0 // shield
        Glyph.TRADING -> 0xe8d1 // store
        Glyph.CLOSE -> 0xe5cd
        Glyph.GUILD -> 0xe7ef // group
        Glyph.MASTERY -> 0xe8d0 // stars
        Glyph.MOUNT -> 0xe50a // hiking
        Glyph.AUTORUN -> 0xea50 // double_arrow
    }.toChar().toString()

    fun card(c: Context, color: Int = surface, radiusDp: Int = cardRadiusDp): GradientDrawable = GradientDrawable().apply {
        cornerRadius = radiusDp * c.resources.displayMetrics.density
        setColor(color)
        setStroke((c.resources.displayMetrics.density).toInt().coerceAtLeast(1), border)
    }

    fun button(c: Context, color: Int = elevated, radiusDp: Int = buttonRadiusDp): RippleDrawable =
        RippleDrawable(ColorStateList.valueOf(accentSurface), card(c, color, radiusDp), null)
}
