package foldkbm.core

sealed interface InputCommand {
    data class Press(val code: Int) : InputCommand
    data class Release(val code: Int) : InputCommand
    data class Move(val dx: Int, val dy: Int) : InputCommand
    data class Scroll(val vertical: Int, val horizontal: Int) : InputCommand
}

/** Flat wire form for the Binder call: [kind, a, b] triples. Keeps AIDL free of parcelables. */
object Wire {
    fun pack(commands: List<InputCommand>): IntArray {
        val out = IntArray(commands.size * 3)
        commands.forEachIndexed { i, c ->
            val (k, a, b) = when (c) {
                is InputCommand.Press -> Triple(1, c.code, 0)
                is InputCommand.Release -> Triple(2, c.code, 0)
                is InputCommand.Move -> Triple(3, c.dx, c.dy)
                is InputCommand.Scroll -> Triple(4, c.vertical, c.horizontal)
            }
            out[i * 3] = k; out[i * 3 + 1] = a; out[i * 3 + 2] = b
        }
        return out
    }

    fun unpack(data: IntArray): List<InputCommand> {
        require(data.size % 3 == 0) { "malformed command batch" }
        return (data.indices step 3).map { i ->
            val a = data[i + 1]; val b = data[i + 2]
            when (data[i]) {
                1 -> InputCommand.Press(a)
                2 -> InputCommand.Release(a)
                3 -> InputCommand.Move(a, b)
                4 -> InputCommand.Scroll(a, b)
                else -> throw IllegalArgumentException("unknown command kind ${data[i]}")
            }
        }
    }
}

/**
 * IN-02 ownership registry: a key or button goes down when its first owner holds it and
 * comes up only when its last owner lets go. This is the single place Press/Release are emitted.
 */
class HeldInputs {
    private val owners = mutableMapOf<Int, MutableSet<String>>()

    val held: Set<Int> get() = owners.keys

    fun isHeld(owner: String, code: Int) = owners[code]?.contains(owner) == true

    fun hold(owner: String, code: Int, out: MutableList<InputCommand>) {
        val set = owners.getOrPut(code) { mutableSetOf() }
        if (set.isEmpty()) out += InputCommand.Press(code)
        set += owner
    }

    fun release(owner: String, code: Int, out: MutableList<InputCommand>) {
        val set = owners[code] ?: return
        if (set.remove(owner) && set.isEmpty()) {
            owners.remove(code)
            out += InputCommand.Release(code)
        }
    }

    fun releaseAll(out: MutableList<InputCommand>) {
        owners.keys.sorted().forEach { out += InputCommand.Release(it) }
        owners.clear()
    }
}
