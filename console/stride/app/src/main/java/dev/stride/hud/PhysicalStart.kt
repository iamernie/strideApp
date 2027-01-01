package dev.stride.hud

/**
 * Fork (ernie/stride), EV5: the treadmill's own START key on the "Who's up?"
 * screen (owner 2027-01-01).
 *
 * Before EV5 a physical key press was only logged (FitPro2Board.take, "fp2:
 * key N"); nothing acted on it. STOP needs nothing here: the board pauses
 * itself and MainActivity follows it ("board paused itself (console STOP
 * key?)"), and with no session there is nothing to pause. START on an idle
 * console now asks the page to do what a tap on the Guest tile and then the
 * casual start would do (STRIDE.physicalStart in stride-core.js). The page
 * decides whether it is on the profile step and whether Guest is offered;
 * Kotlin decides only whether the machine is idle enough to ask.
 *
 * Pure: JVM-tested (PhysicalStartTest).
 */
object PhysicalStart {
    /** KEY_COOKED values, protocol/FITPRO2_PROTOCOL.md. */
    const val KEY_STOP = 1
    const val KEY_START = 2

    /**
     * Ask the page for a Guest start: START, no session (the welcome screen),
     * no belt still winding down, the safety key in, and the screen awake (a
     * belt is not started behind a dark panel).
     */
    fun shouldAsk(key: Int, session: Int, stopping: Boolean, dmk: Boolean, sleepStage: Int): Boolean =
        key == KEY_START && session == Session.WELCOME && !stopping && !dmk && sleepStage == 0

    /** What the page answered, as the log line says it. Null: nothing to log. */
    fun logLine(answer: String?): String? = when (answer?.trim('"')) {
        "guest" -> "fp2: physical START with nobody chosen: Guest session"
        "noguest" -> "fp2: physical START with nobody chosen: Guest is off in Settings, nothing started"
        "notprofile" -> "fp2: physical START ignored: not on the profile screen"
        else -> "fp2: physical START ignored: page did not answer (${answer ?: "null"})"
    }
}
