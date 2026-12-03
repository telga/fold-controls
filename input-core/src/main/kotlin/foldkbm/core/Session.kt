package foldkbm.core

/**
 * Session lifecycle (spec section 6). The epoch changes on every transition except into ACTIVE, so work
 * started under one state (an arm, a split, a queued command) is recognisably stale once the session has
 * moved on, and arming then activating share one epoch (IN-04). Active key state is never persisted.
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
        State.SUSPENDED to setOf(State.ACTIVE, State.SUSPENDED, State.ERROR, State.STOPPING),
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
        if (next != State.ACTIVE) epoch++
        if (next != State.ERROR) error = null
        state = next
        return true
    }
}
