package fold.controls

import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import fold.core.Session

/** QS-01..03: the tile only toggles the Controller and mirrors its real state; it needs no Shizuku itself. */
class FoldTileService : TileService() {
    private val refresh: () -> Unit = { render() }

    override fun onStartListening() { Controller.init(this); Controller.observe(refresh); render() }
    override fun onStopListening() { Controller.unobserve(refresh) }

    override fun onClick() {
        Controller.init(this)
        android.util.Log.i("FoldControls", "tile click in state ${Controller.session.state}")
        when (Controller.session.state) {
            Session.State.DISABLED, Session.State.ERROR -> {
                if (!Controller.start()) {
                    openSettings()
                } else {
                    val intent = Intent(this, ControlActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    startActivityAndCollapse(PendingIntent.getActivity(this, 1, intent, PendingIntent.FLAG_IMMUTABLE))
                }
            }
            else -> Controller.stop()
        }
        render()
    }

    private fun openSettings() {
        val intent = Intent(this, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivityAndCollapse(PendingIntent.getActivity(this, 2, intent, PendingIntent.FLAG_IMMUTABLE))
    }

    private fun render() {
        val tile = qsTile ?: return
        val st = Controller.session.state
        val profile = Controller.profile?.name ?: Profiles.current(this).name
        tile.state = when {
            st == Session.State.ACTIVE || st == Session.State.STARTING || st == Session.State.SUSPENDED -> Tile.STATE_ACTIVE
            !Controller.shizukuReady -> Tile.STATE_UNAVAILABLE
            else -> Tile.STATE_INACTIVE
        }
        tile.label = "Fold Controls"
        tile.subtitle = when (st) {
            Session.State.ACTIVE -> profile
            Session.State.STARTING -> "Starting…"
            Session.State.SUSPENDED -> "Paused"
            Session.State.ERROR -> "Error: tap to retry"
            else -> if (Controller.shizukuReady) profile else "Needs Shizuku"
        }
        tile.icon = Icon.createWithResource(this, R.drawable.ic_tile)
        tile.updateTile()
    }
}
