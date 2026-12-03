package foldkbm.app

import android.app.Activity
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.Icon
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import foldkbm.core.ProfileError
import rikka.shizuku.Shizuku

/** Onboarding and settings: Shizuku status, tile, profile choice, import/export/reset, stop/recover, latency. */
class SettingsActivity : Activity() {
    private lateinit var root: LinearLayout
    private val refresh: () -> Unit = { runOnUiThread { render() } }
    private val permission = Shizuku.OnRequestPermissionResultListener { _, _ -> runOnUiThread { render() } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Controller.init(this)
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(8), dp(24), dp(32)) }
        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.rgb(20, 24, 25))
            addView(root)
            setOnApplyWindowInsetsListener { view, insets ->
                val safe = insets.getInsets(android.view.WindowInsets.Type.displayCutout() or android.view.WindowInsets.Type.systemBars())
                view.setPadding(safe.left, safe.top, safe.right, safe.bottom)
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
        heading("foldkbm", title = true)
        val running = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        val granted = running && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        heading("1. Shizuku")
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

        heading("2. Quick Settings tile")
        body("Unfold the phone and turn it sideways. Open your game, pull down Quick Settings and tap foldkbm. The game moves to the top and the controls appear below. Tap the tile again, or Stop in the control bar, to finish.\n\nIf the bar says PAUSED, tap the game once, then Resume.")
        button("Add tile to Quick Settings") {
            getSystemService(StatusBarManager::class.java).requestAddTileService(
                ComponentName(this, KbmTileService::class.java), "foldkbm",
                Icon.createWithResource(this, R.drawable.ic_tile), mainExecutor) { render() }
        }

        heading("3. Profile")
        val selected = Profiles.selectedId(this)
        val group = RadioGroup(this)
        Profiles.ids(this).forEach { id ->
            group.addView(RadioButton(this).apply {
                text = Profiles.load(context, id).name; setTextColor(Color.rgb(239, 244, 239)); isChecked = id == selected
                buttonTintList = ColorStateList.valueOf(Color.rgb(118, 185, 0))
                minHeight = dp(48)
                setOnClickListener { Controller.switchProfile(id); render() }
            })
        }
        root.addView(group)
        button("Import profile…") { startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/json"), IMPORT) }
        button("Export selected profile…") { startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/json").putExtra(Intent.EXTRA_TITLE, "$selected.json"), EXPORT) }
        button("Reset selected profile to default") { Profiles.resetToDefault(this, selected); Controller.switchProfile(selected); toast("Reset $selected") }

        heading("Session")
        body("State: ${Controller.session.state}" + (Controller.status.takeIf { it.isNotBlank() }?.let { "\n$it" } ?: ""))
        body("Latency (touch → backend ack): ${Controller.metrics.summary()}")
        button("Stop and restore layout", enabled = Controller.session.state != foldkbm.core.Session.State.DISABLED) { Controller.stop() }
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

    private fun heading(s: String, title: Boolean = false) = root.addView(TextView(this).apply {
        text = s; textSize = if (title) 28f else 18f; setTextColor(Color.rgb(239, 244, 239))
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        setPadding(0, dp(if (title) 20 else 24), 0, dp(8))
    })

    private fun body(s: String) = root.addView(TextView(this).apply {
        text = s; textSize = 15f; setTextColor(Color.rgb(192, 204, 196))
        setLineSpacing(dp(4).toFloat(), 1f)
    })

    private fun button(s: String, enabled: Boolean = true, onClick: () -> Unit) {
        val shape = GradientDrawable().apply {
            cornerRadius = dp(14).toFloat()
            setColor(Color.rgb(42, 51, 47))
            setStroke(dp(1), Color.rgb(85, 109, 89))
        }
        val b = Button(this).apply {
            text = s; isAllCaps = false; textSize = 14f; setTextColor(Color.rgb(239, 244, 239))
            gravity = Gravity.CENTER; minHeight = dp(48); isEnabled = enabled; alpha = if (enabled) 1f else 0.45f
            background = android.graphics.drawable.RippleDrawable(ColorStateList.valueOf(Color.rgb(84, 135, 28)), shape, null)
            setOnClickListener { onClick() }
        }
        root.addView(b, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
    }

    companion object { private const val IMPORT = 1; private const val EXPORT = 2 }
}
