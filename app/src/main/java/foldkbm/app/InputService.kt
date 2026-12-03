package foldkbm.app

import android.os.IBinder
import android.os.SystemClock
import foldkbm.core.InputCommand
import foldkbm.core.Keys
import foldkbm.core.Wire
import java.io.BufferedWriter
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/**
 * Shizuku UserService, running as the shell user (uid 2000) in its own process.
 *
 * Input goes through one persistent `/system/bin/uinput -` child that owns a virtual keyboard+mouse: the
 * shell user may open /dev/uinput (group uhid), and a real evdev device gives true relative mouse motion
 * and held keys with normal Android key repeat. If this process dies the child sees EOF and destroys the
 * device, and Android then cancels every key and button that device held. That is the backstop for IN-05.
 */
class InputService : IInputService.Stub() {
    private val lock = Any()
    private val uinput: Process = ProcessBuilder("/system/bin/uinput", "-").redirectErrorStream(true).start()
    private val out: BufferedWriter = uinput.outputStream.bufferedWriter()
    private val ledger = sortedSetOf<Int>()
    private var epoch = -1L
    private var target: String? = null
    private var listener: IStatusListener? = null
    private var lastFocusCheck = 0L
    private var lastFocusOk = false
    private val watchdog = Executors.newSingleThreadScheduledExecutor()
    private val clientDeath = IBinder.DeathRecipient { synchronized(lock) { releaseLocked(); disarmLocked() } }

    init {
        val keyBits = (Keys.byName.values + Keys.mouseButtons).toSortedSet().joinToString(",")
        write("""{"id":1,"command":"register","name":"$DEVICE_NAME","vid":6353,"pid":20201,"bus":"virtual",""" +
            """"configuration":[{"type":"UI_SET_EVBIT","data":[1,2]},{"type":"UI_SET_KEYBIT","data":[$keyBits]},""" +
            """{"type":"UI_SET_RELBIT","data":[0,1,6,8]}]}""")
        // While anything is held, keep checking that the target still has focus (IN-06). Idle sessions cost nothing.
        watchdog.scheduleWithFixedDelay({
            // An exception would cancel every later run, so any failure here blocks instead.
            synchronized(lock) {
                try {
                    if (ledger.isNotEmpty() && target != null && !targetFocusedLocked(force = true)) block("focus left target")
                } catch (t: Throwable) {
                    runCatching { block("focus check failed") }
                }
            }
        }, 250, 250, TimeUnit.MILLISECONDS)
    }

    override fun findTarget(excluded: Array<String>): String = Shell.findTarget(excluded.toSet())

    override fun split(targetTask: Int, controlTask: Int): String = Shell.split(targetTask, controlTask)

    override fun unsplit(targetTask: Int): String = Shell.unsplit(targetTask)

    override fun focusedPackage(): String = Shell.focusedPackage().orEmpty()

    override fun arm(newEpoch: Long, targetPackage: String, l: IStatusListener): Int = synchronized(lock) {
        releaseLocked()
        listener?.asBinder()?.unlinkToDeath(clientDeath, 0)
        epoch = newEpoch; target = targetPackage; listener = l
        l.asBinder().linkToDeath(clientDeath, 0)
        if (!Shell.waitForDevice(DEVICE_NAME)) return DEVICE
        // Focus settles a few frames after a split transition; give it a bounded moment before refusing.
        repeat(ARM_FOCUS_TRIES) {
            if (targetFocusedLocked(force = true)) return OK
            Thread.sleep(100)
        }
        target = null
        FOCUS_LOST
    }

    override fun submit(e: Long, commands: IntArray): Int = synchronized(lock) {
        if (e != epoch || target == null) return STALE
        val cmds = try { Wire.unpack(commands) } catch (_: IllegalArgumentException) { return BLOCKED }
        // A new press must only land on the target. Motion and releases are harmless and stay cheap.
        if (cmds.any { it is InputCommand.Press } && !targetFocusedLocked(force = false)) { block("focus left target"); return FOCUS_LOST }
        val events = ArrayList<Int>(cmds.size * 6)
        for (c in cmds) when (c) {
            is InputCommand.Press -> if (c.code in allowedKeys && ledger.add(c.code)) events.ev(1, c.code, 1).syn()
            is InputCommand.Release -> if (ledger.remove(c.code)) events.ev(1, c.code, 0).syn()
            is InputCommand.Move -> events.ev(2, 0, c.dx).ev(2, 1, c.dy).syn()
            is InputCommand.Scroll -> events.ev(2, 8, c.vertical).ev(2, 6, c.horizontal).syn()
        }
        if (events.isNotEmpty()) inject(events)
        OK
    }

    override fun releaseAll() = synchronized(lock) { releaseLocked() }

    override fun disarm() = synchronized(lock) { releaseLocked(); disarmLocked() }

    override fun destroy() {
        synchronized(lock) { releaseLocked() }
        runCatching { out.close() }
        uinput.destroy()
        exitProcess(0)
    }

    private fun block(reason: String) {
        releaseLocked()
        val l = listener; val e = epoch
        disarmLocked()
        runCatching { l?.onBlocked(e, reason) }
    }

    private fun disarmLocked() {
        listener?.asBinder()?.unlinkToDeath(clientDeath, 0)
        listener = null; target = null; epoch = -1
    }

    private fun releaseLocked() {
        if (ledger.isEmpty()) return
        val events = ArrayList<Int>()
        ledger.forEach { events.ev(1, it, 0).syn() }
        ledger.clear()
        inject(events)
    }

    private fun targetFocusedLocked(force: Boolean): Boolean {
        val now = SystemClock.uptimeMillis()
        if (!force && now - lastFocusCheck < FOCUS_CACHE_MS) return lastFocusOk
        lastFocusCheck = now
        lastFocusOk = Shell.focusedPackage() == target
        return lastFocusOk
    }

    /** uinput takes flat [type, code, value] triples; zero-valued axes are skipped, SYN_REPORT closes a frame. */
    private fun MutableList<Int>.ev(type: Int, code: Int, value: Int) = apply { if (type == 1 || value != 0) { add(type); add(code); add(value) } }
    private fun MutableList<Int>.syn() = apply { if (isNotEmpty() && !(size >= 3 && this[size - 3] == 0)) { add(0); add(0); add(0) } }

    private fun inject(events: List<Int>) = write("""{"id":1,"command":"inject","events":[${events.joinToString(",")}]}""")

    private fun write(line: String) { out.write(line); out.newLine(); out.flush() }

    companion object {
        const val OK = 0
        const val STALE = 1
        const val BLOCKED = 2
        const val FOCUS_LOST = 3
        const val DEVICE = 4
        const val DEVICE_NAME = "foldkbm Virtual Input"
        private const val FOCUS_CACHE_MS = 100L
        private const val ARM_FOCUS_TRIES = 20
        private val allowedKeys = Keys.byName.values.toSet()
    }
}
