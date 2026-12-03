package foldkbm.app

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import foldkbm.core.InputCommand
import foldkbm.core.Profile
import foldkbm.core.Session
import foldkbm.core.Wire
import rikka.shizuku.Shizuku
import java.util.concurrent.Executors

/**
 * Session controller (spec 6, 7). Owns the session state, the Shizuku UserService binding, the target task
 * and the ordered command queue. UI and tile only call start/stop/switchProfile/dispatch and observe state.
 * All state changes run on the main thread; Binder calls run on one worker thread so their order is kept.
 */
object Controller {
    private const val TAG = "FoldKbm"
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "fold-input").apply { priority = Thread.MAX_PRIORITY } }

    val session = Session()
    var profile: Profile? = null; private set
    var status: String = ""; private set
    var targetPackage: String? = null; private set
    private var targetTask = -1
    private var controlTask = -1
    private var service: IInputService? = null
    private val listeners = mutableSetOf<() -> Unit>()
    private lateinit var app: Context
    val metrics = Metrics()

    fun init(context: Context) {
        if (::app.isInitialized) return
        app = context.applicationContext
        Shizuku.addBinderDeadListener { main.post { fail("Shizuku stopped") } }
    }

    fun observe(l: () -> Unit) { listeners += l }
    fun unobserve(l: () -> Unit) { listeners -= l }
    private fun changed() {
        Log.i(TAG, "state=${session.state} epoch=${session.epoch} profile=${profile?.id} status=$status")
        listeners.toList().forEach { it() }
    }

    /** What the tile and settings show, derived from the real session and backend state (QS-03). */
    val shizukuReady: Boolean get() = runCatching { Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED }.getOrDefault(false)

    // --- lifecycle --------------------------------------------------------------------------------------

    /** Tile tap: validate Shizuku, find the target app, then open the control surface which calls [attach]. */
    fun start(): Boolean {
        if (session.state != Session.State.DISABLED && session.state != Session.State.ERROR) return true
        if (!shizukuReady) { session.start(); fail("Shizuku not running or not authorised"); return false }
        profile = Profiles.current(app)
        session.start(); status = "Starting"; changed()
        bind()
        return true
    }

    /** Called by ControlActivity once its task exists. Splits the screen and arms the backend. */
    fun attach(taskId: Int) {
        controlTask = taskId
        if (session.state != Session.State.STARTING) return
        val epoch = session.epoch
        worker.execute {
            val svc = awaitService() ?: return@execute main.post { fail("input service did not start") }.let { }
            val excluded = arrayOf(app.packageName, "com.android.systemui") + Profiles.launcherPackages(app)
            val found = svc.findTarget(excluded).split(" ")
            if (found.size != 2) return@execute main.post { fail("open the app to control first") }.let { }
            val (task, pkg) = found[0].toInt() to found[1]
            val split = svc.split(task, taskId)
            Log.i(TAG, "split $pkg task=$task -> $split")
            if (!split.startsWith("ok")) return@execute main.post { fail("could not split screen: $split") }.let { }
            main.post {
                if (session.epoch != epoch) return@post
                targetTask = task; targetPackage = pkg
                arm()
            }
        }
    }

    /** Arms the backend for the current epoch; also used to resume after SUSPENDED (revalidates focus). */
    fun arm() {
        val pkg = targetPackage ?: return fail("no target")
        if (session.state == Session.State.ACTIVE) return
        val epoch = session.epoch
        status = "Connecting to $pkg"; changed()
        worker.execute {
            val r = runCatching { service?.arm(epoch, pkg, statusListener) ?: InputService.DEVICE }.getOrDefault(InputService.DEVICE)
            main.post {
                if (session.epoch != epoch) return@post
                when (r) {
                    InputService.OK -> { session.activate(); status = "Controlling $pkg" }
                    InputService.FOCUS_LOST -> { suspendNow("tap the game once so it has focus, then Resume") }
                    else -> fail("virtual input device unavailable")
                }
                changed()
            }
        }
    }

    private val statusListener = object : IStatusListener.Stub() {
        override fun onBlocked(epoch: Long, reason: String) { main.post { if (session.epoch == epoch) suspendNow(reason) } }
    }

    /** Release everything and stop injecting, keep the layout; resuming requires [arm] (QS-05, UX-07). */
    fun suspendNow(reason: String) {
        if (session.state !in setOf(Session.State.ACTIVE, Session.State.STARTING, Session.State.SUSPENDED)) return
        reset()
        session.suspend()
        status = "Paused: $reason"
        changed()
    }

    fun stop() {
        if (session.state == Session.State.DISABLED) return
        Log.i(TAG, "latency ${metrics.summary()}")
        reset()
        val svc = service; val task = targetTask
        worker.execute { runCatching { if (task >= 0) svc?.unsplit(task) } }
        session.stop()
        targetTask = -1; targetPackage = null; controlTask = -1
        status = ""
        val activity = ControlActivity.current
        main.post { activity?.finishAndRemoveTask() }
        unbind()
        changed()
    }

    private fun fail(reason: String) {
        if (session.state == Session.State.DISABLED) return // a late death notice after a clean stop
        reset()
        session.fail(reason)
        status = reason
        Log.w(TAG, "session error: $reason")
        changed()
    }

    /** IN-03/IN-04: drop queued work, release every held input in the engine and in the backend. */
    private fun reset() {
        ControlActivity.current?.cancelGestures()
        synchronized(queue) { queue.clear() }
        val svc = service
        worker.execute { runCatching { svc?.disarm() } }
    }

    /** DT-07: release the old profile completely before the new layout takes input. */
    fun switchProfile(id: String) {
        Profiles.select(app, id)
        val wasActive = session.state == Session.State.ACTIVE
        if (wasActive) suspendNow("switching profile")
        profile = Profiles.current(app)
        changed()
        if (wasActive) arm()
    }

    // --- input path -------------------------------------------------------------------------------------

    private class Pending(val epoch: Long, val commands: List<InputCommand>, val touchAt: Long)
    private val queue = ArrayDeque<Pending>()
    private var draining = false

    /** Called from the touch thread with the engine's output; keeps order, coalesces only adjacent motion. */
    fun dispatch(commands: List<InputCommand>, touchAtNanos: Long) {
        if (commands.isEmpty() || session.state != Session.State.ACTIVE) return
        val epoch = session.epoch
        synchronized(queue) {
            // NF-04: the queue is bounded. Key transitions may never be dropped, so a stalled backend ends the
            // session (which releases everything) instead of growing the queue or discarding input.
            if (queue.size >= MAX_QUEUE) { metrics.overflow++; main.post { fail("input backend stalled") }; return }
            queue.addLast(Pending(epoch, commands, touchAtNanos))
            if (draining) return
            draining = true
        }
        worker.execute(::drain)
    }

    private fun drain() {
        while (true) {
            val batch = synchronized(queue) {
                if (queue.isEmpty()) { draining = false; return }
                val epoch = queue.first().epoch
                val items = mutableListOf<Pending>()
                while (queue.isNotEmpty() && queue.first().epoch == epoch) items += queue.removeFirst()
                items
            }
            val epoch = batch.first().epoch
            val merged = coalesce(batch.flatMap { it.commands })
            val svc = service ?: continue
            val r = runCatching { svc.submit(epoch, Wire.pack(merged)) }.getOrElse {
                main.post { fail("input service died") }; return
            }
            val done = SystemClock.elapsedRealtimeNanos()
            batch.forEach { metrics.record(done - it.touchAt) }
            if (r == InputService.FOCUS_LOST) main.post { suspendNow("target app lost focus") }
        }
    }

    private fun coalesce(cmds: List<InputCommand>): List<InputCommand> {
        val out = ArrayList<InputCommand>(cmds.size)
        for (c in cmds) {
            val last = out.lastOrNull()
            if (c is InputCommand.Move && last is InputCommand.Move) {
                out[out.size - 1] = InputCommand.Move(last.dx + c.dx, last.dy + c.dy); metrics.coalesced++
            } else out += c
        }
        return out
    }

    private const val MAX_QUEUE = 256

    // --- Shizuku UserService ----------------------------------------------------------------------------

    private val args by lazy {
        Shizuku.UserServiceArgs(ComponentName(app.packageName, InputService::class.java.name))
            .daemon(false).processNameSuffix("input").debuggable(BuildConfig.DEBUG).version(BuildConfig.VERSION_CODE)
    }
    private val bound = Object()

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            if (binder == null || !binder.pingBinder()) return
            synchronized(bound) { service = IInputService.Stub.asInterface(binder); bound.notifyAll() }
            binder.linkToDeath({ main.post { lost(binder, "input service died") } }, 0)
        }
        override fun onServiceDisconnected(name: ComponentName?) {
            val binder = service?.asBinder() ?: return
            main.post { lost(binder, "input service disconnected") }
        }
    }

    /** Only the binder of the current service may fail the session; an old one dying after a restart may not. */
    private fun lost(binder: IBinder, reason: String) {
        if (service?.asBinder() !== binder) return
        synchronized(bound) { service = null }
        fail(reason)
    }

    private fun bind() {
        worker.execute {
            if (service == null) runCatching { Shizuku.bindUserService(args, connection) }.onFailure { main.post { fail("bind failed: ${it.message}") } }
        }
    }

    /**
     * bind and unbind both run on the worker, after any queued disarm/unsplit, so a quick restart's bind can
     * never be undone by the previous session's unbind.
     */
    private fun unbind() {
        val svc = service ?: return
        synchronized(bound) { service = null }
        worker.execute { runCatching { svc.disarm() }; runCatching { Shizuku.unbindUserService(args, connection, true) } }
    }

    private fun awaitService(): IInputService? = synchronized(bound) {
        val until = SystemClock.uptimeMillis() + 10_000
        while (service == null && SystemClock.uptimeMillis() < until) bound.wait(200)
        service
    }
}

/** NF-01: touch receipt to backend acknowledgement. Not target delivery; the receiver measures that. */
class Metrics {
    private val samples = LongArray(2048)
    private var n = 0
    var coalesced = 0L
    var overflow = 0L

    @Synchronized fun record(nanos: Long) { samples[n % samples.size] = nanos; n++ }

    @Synchronized fun summary(): String {
        val count = minOf(n, samples.size)
        if (count == 0) return "no samples"
        val s = samples.copyOf(count).sorted()
        fun p(q: Double) = s[((count - 1) * q).toInt()] / 1e6
        return "n=$n p50=%.1fms p95=%.1fms p99=%.1fms coalesced=$coalesced overflow=$overflow".format(p(0.5), p(0.95), p(0.99))
    }
}
