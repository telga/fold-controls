package foldkbm.app

import android.app.Activity
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.drawable.Icon
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import foldkbm.core.Glyph
import foldkbm.core.ProfileError
import rikka.shizuku.Shizuku

/** Onboarding and settings: Shizuku status, tile, profile choice, import/export/reset, stop/recover, latency. */
class SettingsActivity : Activity() {
    private lateinit var root: LinearLayout
    private lateinit var section: LinearLayout
    private val refresh: () -> Unit = { runOnUiThread { render() } }
    private val permission = Shizuku.OnRequestPermissionResultListener { _, _ -> runOnUiThread { render() } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Controller.init(this)
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(Ui.spaceDp), 0, dp(Ui.spaceLargeDp * 2)) }
        val frame = FrameLayout(this).apply {
            addView(root, FrameLayout.LayoutParams(
                minOf(resources.displayMetrics.widthPixels - dp(48), dp(680)).coerceAtLeast(dp(240)),
                FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        }
        val scroll = ScrollView(this).apply {
            setBackgroundColor(Ui.background)
            clipToPadding = true
            addView(frame)
            setOnApplyWindowInsetsListener { view, insets ->
                val safe = insets.getInsets(android.view.WindowInsets.Type.displayCutout() or android.view.WindowInsets.Type.systemBars())
                view.setPadding(safe.left, safe.top, safe.right, safe.bottom)
                // Size the column from the post-inset viewport so side cutouts never crop the cards.
                root.layoutParams = (root.layoutParams as FrameLayout.LayoutParams).apply {
                    width = minOf(resources.displayMetrics.widthPixels - safe.left - safe.right - dp(48), dp(680)).coerceAtLeast(dp(240))
                }
                insets
            }
        }
        setContentView(scroll)
        Shizuku.addRequestPermissionResultListener(permission)
    }

    override fun onResume() { super.onResume(); Controller.observe(refresh); render() }
    override fun onPause() { Controller.unobserve(refresh); super.onPause() }
    override fun onDestroy() { Shizuku.removeRequestPermissionResultListener(permission); super.onDestroy() }

    private fun render() {
        root.removeAllViews()
        heading("FoldKBM", title = true)
        val running = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        val granted = running && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        heading("01   /   SHIZUKU", Glyph.HERO)
        body(when {
            !running -> "Shizuku is not running. Install Shizuku from the Play Store, open it, start it with Wireless debugging, then come back here."
            !granted -> "Shizuku is running. Allow foldkbm to use it."
            else -> "Ready."
        })
        if (running && !granted) button("Allow Shizuku access") { Shizuku.requestPermission(1) }
        if (!running) button("Open Shizuku") {
            packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")?.let(::startActivity)
                ?: startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://shizuku.rikka.app/download/")))
        }

        heading("02   /   QUICK SETTINGS", Glyph.SWAP)
        body("Unfold the phone and turn it sideways. Open your game, pull down Quick Settings and tap foldkbm. The game moves to the top and the controls appear below. Tap the tile again, or Stop in the control bar, to finish.\n\nIf the bar says PAUSED, tap the game once, then Resume.")
        button("Add tile to Quick Settings") {
            getSystemService(StatusBarManager::class.java).requestAddTileService(
                ComponentName(this, KbmTileService::class.java), "foldkbm",
                Icon.createWithResource(this, R.drawable.ic_tile), mainExecutor) { render() }
        }

        heading("03   /   PROFILES", Glyph.RADIAL)
        val selected = Profiles.selectedId(this)
        val group = RadioGroup(this).apply { orientation = RadioGroup.VERTICAL }
        Profiles.ids(this).forEach { id ->
            group.addView(RadioButton(this).apply {
                this.id = View.generateViewId()
                text = Profiles.load(context, id).name
                setTextColor(Ui.text); textSize = 14f; typeface = Ui.font(context, 600)
                isChecked = id == selected; minHeight = dp(52)
                setPadding(dp(12), 0, dp(12), 0)
                background = Ui.button(context, if (isChecked) Ui.accentSurface else Ui.elevated)
                buttonTintList = ColorStateList.valueOf(Ui.accent)
                setOnClickListener { Controller.switchProfile(id); render() }
            }, RadioGroup.LayoutParams(-1, -2).apply { topMargin = dp(Ui.spaceSmallDp) })
        }
        section.addView(group)
        button("Import profile…") { startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/json"), IMPORT) }
        button("Export selected profile…") { startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/json").putExtra(Intent.EXTRA_TITLE, "$selected.json"), EXPORT) }
        button("Reset selected profile to default") { Profiles.resetToDefault(this, selected); Controller.switchProfile(selected); toast("Reset $selected") }

        heading("04   /   SESSION", Glyph.DODGE)
        body("State: ${Controller.session.state}" + (Controller.status.takeIf { it.isNotBlank() }?.let { "\n$it" } ?: ""))
        body("Latency (touch → backend ack): ${Controller.metrics.summary()}")
        button("Stop and restore layout", enabled = Controller.session.state != foldkbm.core.Session.State.DISABLED, destructive = true) { Controller.stop() }
        button("Copy debug report") { copyReport() }
    }

    /** Dogfood report (spec section 13): device and build facts plus the app's own recent log. No input is logged. */
    private fun copyReport() {
        val log = runCatching {
            ProcessBuilder("logcat", "-d", "-t", "300", "-s", "FoldKbm:*", "-v", "time").start().inputStream.bufferedReader().readText()
        }.getOrDefault("(log unavailable)")
        val shizuku = runCatching { "v${Shizuku.getVersion()} uid ${Shizuku.getUid()}" }.getOrDefault("not running")
        val report = """
            Title:
            Profile / app / device / posture: ${Profiles.selectedId(this)} / ${Controller.targetPackage ?: "-"} / ${android.os.Build.MODEL} / ${resources.configuration.orientation.let { if (it == 2) "landscape" else "portrait" }}
            Build / Android / Shizuku: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) / ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT}) / $shizuku
            State: ${Controller.session.state} ${Controller.status}
            Latency: ${Controller.metrics.summary()}
            Scenario and expected behavior:
            Observed behavior / frequency:
            Reproduction steps:
            Severity: critical | high | normal | polish

            --- log ---
        """.trimIndent() + "\n" + log
        getSystemService(android.content.ClipboardManager::class.java)
            .setPrimaryClip(android.content.ClipData.newPlainText("foldkbm report", report))
        toast("Report copied. Paste it into a note or issue.")
    }

    @Deprecated("platform API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data ?: return
        if (resultCode != RESULT_OK) return
        try {
            when (requestCode) {
                IMPORT -> {
                    val text = contentResolver.openInputStream(uri)!!.use { it.readNBytes(foldkbm.core.Profiles.MAX_BYTES + 1) }.decodeToString()
                    val p = Profiles.import(this, text)
                    toast("Imported ${p.name}")
                }
                EXPORT -> contentResolver.openOutputStream(uri)!!.use { it.write(Profiles.export(this, Profiles.selectedId(this)).toByteArray()) }
            }
        } catch (e: ProfileError) {
            toast("Not imported: ${e.message}")
        }
        render()
    }

    private fun toast(s: String) = android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_LONG).show()

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun heading(s: String, icon: Glyph? = null, title: Boolean = false) {
        if (title) {
            root.addView(TextView(this).apply {
                text = s; textSize = 30f; typeface = Ui.font(context, 700); setTextColor(Ui.text)
                setPadding(dp(4), dp(18), 0, 0)
            })
            root.addView(TextView(this).apply {
                text = "YOUR HANDHELD CONTROL SURFACE"; textSize = 11f; letterSpacing = .13f
                typeface = Ui.font(context, 500); setTextColor(Ui.secondary)
                setPadding(dp(4), dp(2), 0, dp(12))
            })
            return
        }
        section = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(Ui.spaceLargeDp), dp(Ui.spaceLargeDp), dp(Ui.spaceLargeDp), dp(Ui.spaceLargeDp))
            background = Ui.card(context)
        }
        root.addView(section, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(Ui.spaceLargeDp) })
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        icon?.let { glyph ->
            row.addView(TextView(this).apply {
                text = Ui.icon(glyph); textSize = 21f; typeface = Ui.iconFont(context)
                setTextColor(Ui.accent); gravity = Gravity.CENTER
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(dp(30), dp(28)))
        }
        row.addView(TextView(this).apply {
            text = s; textSize = 12f; letterSpacing = .09f
            typeface = Ui.font(context, 600); setTextColor(Ui.text)
        })
        section.addView(row, LinearLayout.LayoutParams(-1, dp(32)))
    }

    private fun body(s: String) = section.addView(TextView(this).apply {
        text = s; textSize = 14f; typeface = Ui.font(context, 500); setTextColor(Ui.secondary)
        setLineSpacing(dp(4).toFloat(), 1f)
    }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(Ui.spaceSmallDp) })

    private fun button(s: String, enabled: Boolean = true, destructive: Boolean = false, onClick: () -> Unit) {
        val b = Button(this).apply {
            text = s; isAllCaps = false; textSize = 14f; typeface = Ui.font(context, 600)
            setTextColor(if (enabled) { if (destructive) Ui.destructive else Ui.text } else Ui.secondary)
            gravity = Gravity.CENTER; minHeight = dp(48); isEnabled = enabled
            background = Ui.button(context, if (destructive && enabled) Ui.destructiveSurface else Ui.elevated)
            setOnClickListener { onClick() }
        }
        section.addView(b, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(Ui.spaceDp) })
    }

    companion object { private const val IMPORT = 1; private const val EXPORT = 2 }
}
