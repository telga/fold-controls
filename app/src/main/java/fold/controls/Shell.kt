package fold.controls

/**
 * Fixed shell operations the UserService performs as uid 2000. Arguments are integers or package names
 * parsed from the system's own output, never caller-supplied strings, so nothing here builds an arbitrary
 * command. ponytail: parses dumpsys/am text; swap to hidden IActivityTaskManager calls if output drifts.
 */
object Shell {
    private val focusRe = Regex("""mCurrentFocus=Window\{\S+ u\d+ ([\w.]+)/""")
    private val taskRe = Regex("""taskId=(\d+): ([\w.]+)/\S+ bounds=\[(-?\d+),(-?\d+)]\[(-?\d+),(-?\d+)].*visible=(\w+)""")

    fun run(vararg argv: String): String {
        val p = ProcessBuilder(*argv).redirectErrorStream(true).start()
        val text = p.inputStream.bufferedReader().readText()
        p.waitFor()
        return text
    }

    fun focusedPackage(): String? =
        focusRe.find(run("/system/bin/dumpsys", "window", "displays"))?.groupValues?.get(1)

    data class Task(val id: Int, val pkg: String, val bounds: List<Int>, val visible: Boolean)

    fun tasks(): List<Task> = run("/system/bin/am", "stack", "list").lineSequence().mapNotNull { line ->
        taskRe.find(line)?.groupValues?.let { g -> Task(g[1].toInt(), g[2], g.subList(3, 7).map(String::toInt), g[7] == "true") }
    }.toList()

    /** `am stack list` is top-first, so this is the app the user was in when the controls opened above it. */
    fun findTarget(excluded: Set<String>): String {
        val t = tasks().firstOrNull { it.pkg !in excluded } ?: return ""
        return "${t.id} ${t.pkg}"
    }

    /**
     * Native split-screen through WM Shell, target on top (spec 2.1 option 1). The target (already running
     * behind the controls) goes into the side stage at position 0, top; the controls stay as the main stage.
     * Moving the brand-new control task instead crashes WM Shell on API 36 ("Unknown taskId").
     */
    fun split(targetTask: Int, controlTask: Int): String {
        val ids = tasks().map { it.id }
        if (targetTask !in ids || controlTask !in ids) return "error task missing"
        shellCmd("moveToSideStage", targetTask.toString(), "0")
        for (i in 0 until 20) {
            val t = tasks()
            val target = t.firstOrNull { it.id == targetTask }
            val control = t.firstOrNull { it.id == controlTask }
            // WM Shell splits across the hinge: top/bottom in landscape, left/right in portrait book posture.
            // Either is accepted; the target must be first (top or left).
            if (target != null && control != null) {
                val (tl, tt, tr, tb) = target.bounds
                val (cl, ct, cr, cb) = control.bounds
                if (tb <= ct || tr <= cl) return "ok ${target.bounds.joinToString(",")} ${control.bounds.joinToString(",")}"
                if (cb <= tt || cr <= tl) shellCmd("switchSplitPosition")
            }
            Thread.sleep(100)
        }
        return "error split did not settle"
    }

    fun unsplit(targetTask: Int): String {
        shellCmd("exitSplitScreen", targetTask.toString())
        return "ok"
    }

    private fun shellCmd(vararg args: String) {
        run("/system/bin/dumpsys", "activity", "service", "SystemUIService", "WMShell", "splitscreen", *args)
    }

    /** Waits until InputReader has registered our uinput device. */
    fun waitForDevice(name: String): Boolean {
        repeat(30) {
            if (run("/system/bin/dumpsys", "input").contains(": $name")) return true
            Thread.sleep(50)
        }
        return false
    }
}
