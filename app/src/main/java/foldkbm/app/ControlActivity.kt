package foldkbm.app

import android.app.Activity
import android.os.Bundle
import android.view.WindowInsets
import android.view.WindowInsetsController

/**
 * The lower control surface. A normal activity, placed in the bottom split by the Controller, so the target
 * app keeps its own window above (G1). It must not take key focus away from the target: the window is
 * FLAG_NOT_FOCUSABLE, so touches land here while keyboard focus stays with the game.
 */
class ControlActivity : Activity() {
    private lateinit var surface: ControlView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Controller.init(this)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        surface = ControlView(this)
        setContentView(surface)
        window.insetsController?.apply {
            hide(WindowInsets.Type.statusBars())
            systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        current = this
        if (Controller.session.state == foldkbm.core.Session.State.DISABLED) { finishAndRemoveTask(); return }
        Controller.attach(taskId)
    }

    /** Tile tapped again (retry after an error) while this window still exists. */
    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        Controller.attach(taskId)
    }

    override fun onStop() {
        super.onStop()
        // Screen off, lock, fold closed or app switch: never keep input held while not visible (UX-07, T11).
        if (!isChangingConfigurations) Controller.suspendNow("controls hidden")
    }

    override fun onDestroy() {
        super.onDestroy()
        if (current !== this) return // an old instance finishing after a new session started
        current = null
        if (!isChangingConfigurations && Controller.session.state != foldkbm.core.Session.State.DISABLED) Controller.stop()
    }

    fun cancelGestures() = surface.cancelGestures()

    companion object {
        @Volatile var current: ControlActivity? = null
    }
}
