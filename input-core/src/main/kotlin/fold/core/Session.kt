package fold.core

/**
 * Session lifecycle (spec section 6). The epoch increases whenever a session starts or leaves ACTIVE, so
 * commands produced before a suspend, error or stop are recognisably stale and dropped (IN-04). The backend
 * is armed with the epoch before ACTIVE is entered, so arming and activation share one epoch. Active key state is never persisted.
 */
class Session {
    enum class State { DISABLED, STARTING, ACTIVE, SUSPENDED, STOPPING, ERROR }

    var state = State.DISABLED; private set
    var epoch = 0L; private set
    var error: String? = null; private set

    private val allowed = mapOf(
        State.DISABLED to setOf(State.STARTING),
        State.STARTING to setOf(State.ACTIVE, State.SUSPENDED, State.ERROR, State.STOPPING),
        State.ACTIVE to setOf(State.SUSPENDED, State.ERROR, State.STOPPING),
        State.SUSPENDED to setOf(State.ACTIVE, State.ERROR, State.STOPPING),
        State.ERROR to setOf(State.STARTING, State.STOPPING),
        State.STOPPING to setOf(State.DISABLED),
    )

    fun start() = go(State.STARTING)
    fun activate() = go(State.ACTIVE)
    fun suspend() = go(State.SUSPENDED)
    fun fail(reason: String) { if (go(State.ERROR)) error = reason }
    /** Idempotent: stopping from any state ends DISABLED. */
    fun stop() { if (state != State.DISABLED) { if (state != State.STOPPING) go(State.STOPPING); go(State.DISABLED) } }

    fun isCurrent(e: Long) = e == epoch && state == State.ACTIVE

    private fun go(next: State): Boolean {
        if (next !in allowed.getValue(state)) return false
        if (state == State.ACTIVE || next == State.STARTING) epoch++
        if (next != State.ERROR) error = null
        state = next
        return true
    }
}
