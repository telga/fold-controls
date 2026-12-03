package fold.controls

import android.app.Activity
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.Icon
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import fold.core.ProfileError
import rikka.shizuku.Shizuku

/** Onboarding and settings: Shizuku status, tile, profile choice, import/export/reset, stop/recover, latency. */
class SettingsActivity : Activity() {
    private lateinit var root: LinearLayout
    private val refresh: () -> Unit = { runOnUiThread { render() } }
    private val permission = Shizuku.OnRequestPermissionResultListener { _, _ -> runOnUiThread { render() } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Controller.init(this)
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(48, 48, 48, 48) }
        setContentView(ScrollView(this).apply { setBackgroundColor(Color.rgb(16, 17, 22)); addView(root) })
        Shizuku.addRequestPermissionResultListener(permission)
    }

    override fun onResume() { super.onResume(); Controller.observe(refresh); render() }
    override fun onPause() { Controller.unobserve(refresh); super.onPause() }
    override fun onDestroy() { Shizuku.removeRequestPermissionResultListener(permission); super.onDestroy() }

    private fun render() {
        root.removeAllViews()
        heading("Fold Controls")
        val running = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        val granted = running && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        heading("1. Shizuku")
        body(when {
            !running -> "Shizuku is not running. Install Shizuku, start it with Wireless debugging, then come back."
            !granted -> "Shizuku is running. Allow Fold Controls to use it."
            else -> "Ready."
        })
        if (running && !granted) button("Allow Shizuku access") { Shizuku.requestPermission(1) }

        heading("2. Quick Settings tile")
        body("Open your game, pull down Quick Settings and tap Fold Controls. The game moves to the top and controls appear below. Tap again to stop.")
        button("Add tile to Quick Settings") {
            getSystemService(StatusBarManager::class.java).requestAddTileService(
                ComponentName(this, FoldTileService::class.java), "Fold Controls",
                Icon.createWithResource(this, R.drawable.ic_tile), mainExecutor) { render() }
        }

        heading("3. Profile")
        val selected = Profiles.selectedId(this)
        val group = RadioGroup(this)
        Profiles.ids(this).forEach { id ->
            group.addView(RadioButton(this).apply {
                text = Profiles.load(context, id).name; setTextColor(Color.WHITE); isChecked = id == selected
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
        button("Stop and restore layout") { Controller.stop() }
    }

    @Deprecated("platform API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data ?: return
        if (resultCode != RESULT_OK) return
        try {
            when (requestCode) {
                IMPORT -> {
                    val text = contentResolver.openInputStream(uri)!!.use { it.readNBytes(fold.core.Profiles.MAX_BYTES + 1) }.decodeToString()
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

    private fun heading(s: String) = root.addView(TextView(this).apply { text = s; textSize = 20f; setTextColor(Color.WHITE); setPadding(0, 32, 0, 8) })
    private fun body(s: String) = root.addView(TextView(this).apply { text = s; textSize = 15f; setTextColor(Color.LTGRAY) })
    private fun button(s: String, onClick: () -> Unit) = root.addView(Button(this).apply { text = s; gravity = Gravity.CENTER; minHeight = 48 * resources.displayMetrics.density.toInt(); setOnClickListener { onClick() } })

    companion object { private const val IMPORT = 1; private const val EXPORT = 2 }
}
