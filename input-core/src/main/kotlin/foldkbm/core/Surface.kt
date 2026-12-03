package foldkbm.core

/**
 * The pointer router for one profile laid out on one surface. Every touch goes in here and ordered
 * keyboard/mouse commands come out. Pointers are tracked by stable ID (GM-12); each belongs to the
 * component it landed on until it lifts or is cancelled.
 */
class Surface(val profile: Profile, width: Float, height: Float, density: Float) {
    val controls: List<Control> = profile.components.sortedByDescending { it.z }.map { c ->
        val b = c.bounds
        val rect = Rect(b[0] * width, b[1] * height, (b[0] + b[2]) * width, (b[1] + b[3]) * height)
        when (c) {
            is Component.Joystick -> JoystickControl(c, rect, density)
            is Component.CameraZone -> CameraControl(c, rect, density)
            is Component.Button -> ButtonControl(c, rect, density)
            is Component.RadialMenu -> RadialControl(c, rect, density, Rect(0f, 0f, width, height))
            is Component.Keyboard -> KeyboardControl(c, rect, density)
            is Component.Trackpad -> TrackpadControl(c, rect, density)
        }
    }
    private val keys = HeldInputs()
    private val owners = mutableMapOf<Int, Control>()

    val held: Set<Int> get() = keys.held

    fun down(pointer: Int, x: Float, y: Float, t: Long): List<InputCommand> = emit { out ->
        if (pointer in owners) return@emit
        // RM-04: a finger landing on an open wheel must not press the control hidden under it.
        if (controls.any { it is RadialControl && it.covers(x, y) }) return@emit
        val target = controls.firstOrNull { it.hits(x, y) } ?: return@emit
        if (!target.accepts(pointer)) return@emit
        owners[pointer] = target
        target.down(pointer, x, y, t, keys, out)
    }

    fun move(pointer: Int, x: Float, y: Float): List<InputCommand> = emit { out ->
        owners[pointer]?.move(pointer, x, y, keys, out)
    }

    fun up(pointer: Int, t: Long): List<InputCommand> = emit { out ->
        owners.remove(pointer)?.up(pointer, t, false, keys, out)
    }

    fun cancel(pointer: Int, t: Long): List<InputCommand> = emit { out ->
        owners.remove(pointer)?.up(pointer, t, true, keys, out)
    }

    /** IN-03: cancels every gesture without committing anything and releases every held key and button. */
    fun cancelAll(t: Long): List<InputCommand> = emit { out ->
        owners.keys.toList().forEach { p -> owners.remove(p)?.up(p, t, true, keys, out) }
        controls.forEach { if (it is KeyboardControl) it.reset(); if (it is TrackpadControl) it.reset() }
        keys.releaseAll(out)
    }

    private inline fun emit(block: (MutableList<InputCommand>) -> Unit): List<InputCommand> =
        mutableListOf<InputCommand>().also(block)
}
