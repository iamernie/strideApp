package dev.stride.hud

/**
 * Fork (ernie/stride), EV9: runs one program session. Shaped like [CoolDown]:
 * pure, with the clock passed in, so every rule here is tested on the JVM
 * (ProgramEngineTest) rather than on a moving belt.
 *
 * MainActivity feeds it the program clock (session time less any abandoned
 * cool-down, so a pause holds it) and the metres walked, and asks it for the
 * next speed from the write chain, after the resume ramp and before the
 * cool-down. It never touches the board itself.
 *
 * The rules, all from the design:
 * - speed moves only at a step boundary, up at [UP_KPH_PER_SEC] and down at
 *   [DOWN_KPH_PER_SEC], on the 0.1 grid, and a stopped belt first goes to the
 *   board minimum;
 * - a change by hand sets a scale factor against the step's original speed
 *   (10 to 9 is 90 %, a second press to 8 is 80 %), floored at [MIN_SCALE];
 *   a speed-up raises it to at most 100 %, and a speed above the program, or a
 *   cut below the floor, is held for the rest of that step only;
 * - the incline is never scaled;
 * - nothing is written while the safety key is out;
 * - RESUME PLAN clears the factor and ramps back at the rising rate;
 * - every speed is capped at [cap], the lowest of board, program, level and
 *   walker ([capOf]), except a physical key above it, which is followed and
 *   never pulled down.
 */
class ProgramEngine(
    val programName: String,
    val programId: String,
    val levelId: String,
    val week: Int,
    val day: Int,
    val steps: List<Program.Step>,
    /** km/h, already the lowest of the four. See [capOf]. */
    val cap: Double,
    private val minKph: Double,
) {
    companion object {
        const val UP_KPH_PER_SEC = 0.5
        const val DOWN_KPH_PER_SEC = 1.0
        const val NOTICE_S = Coach.LOOKAHEAD_S
        const val MIN_SCALE = 0.5
        const val MAX_SCALE = 1.0
        /** The same test CoolDown uses: further than this from our own last write is a hand. */
        const val BY_HAND_KPH = CoolDown.BY_HAND_KPH
        /** A gap longer than this is a stall or a pause, not time to catch up on. */
        const val MAX_STEP_MS = 1_000L

        /** On the 0.1 km/h grid, killing float drift. */
        fun grid(kph: Double): Double = Math.round(kph * 10.0) / 10.0

        /** The lowest of the limits that are set; a zero or less means "not set". */
        fun capOf(board: Double, program: Double, level: Double, walker: Double): Double =
            listOf(board, program, level, walker).filter { it > 0.0 }.minOrNull() ?: 0.0

        /**
         * The scale after a change by hand to [chosen] on a step whose program
         * speed is [original]. Measured from the original every time, so two
         * presses add up the way they read: 10, 9, 8 is 80 %.
         */
        fun scaleFor(chosen: Double, original: Double): Double =
            if (original <= 0.0) MAX_SCALE else (chosen / original).coerceIn(MIN_SCALE, MAX_SCALE)

        /**
         * True when a change by hand to [chosen] is held for the rest of the
         * step rather than turned into a factor: above the program speed (the
         * walker wants more, and is not pulled down mid-step), or below the
         * floor (a near stop must not slow every later step).
         */
        fun holdsStep(chosen: Double, original: Double): Boolean =
            chosen > grid(original * MAX_SCALE) + 0.05 || chosen < grid(original * MIN_SCALE) - 0.05

        /** A step's speed under [scale], on the grid, inside the board minimum and [cap]. */
        fun scaled(original: Double, scale: Double, trim: Double, minKph: Double, cap: Double): Double {
            val v = grid(original * scale - trim).coerceAtLeast(minKph)
            return if (cap > 0.0) minOf(v, grid(cap)) else v
        }

        /**
         * Where a press on SPEED may take the belt during a program. Up to the
         * cap; and a belt already above it (a physical key) may be stepped down
         * a little at a time rather than dropped to the cap in one press.
         */
        fun clampPress(next: Double, current: Double, cap: Double): Double = when {
            cap <= 0.0 || next <= cap -> next
            current > cap -> minOf(next, current)
            else -> cap
        }
    }

    /** What the tick found. */
    enum class Tick { SAME, NEXT, DONE }

    /** The 15-second warning before a step boundary. */
    data class Notice(
        val index: Int,
        val kind: Program.Kind,
        val label: String,
        val kph: Double,
        val grade: Double,
        val inSec: Double,
    )

    var index = 0
        private set
    var scale = 1.0
        private set
    /** Heart-rate trim, km/h taken off the scaled speed. Always 0 until heart-rate control lands. */
    var trimKph = 0.0
        private set
    /** A speed held for the rest of this step, or null. */
    var heldKph: Double? = null
        private set
    /** The belt was taken below the board minimum by hand: leave it alone until RESUME PLAN. */
    var stoppedByHand = false
        private set
    var finished = false
        private set

    private var stepStartSec = 0.0
    private var stepStartM = 0.0
    private var lastSec = 0.0
    private var lastM = 0.0
    private var asked: Double? = null
    private var pos = 0.0
    private var lastAt = -1L
    private var noticed = -1

    val step: Program.Step? get() = steps.getOrNull(index)
    val next: Program.Step? get() = steps.getOrNull(index + 1)
    val scalePct: Int get() = Math.round(scale * 100).toInt()

    /** The speed the engine is aiming for now. */
    @Synchronized fun goalKph(): Double {
        val s = step ?: return 0.0
        return heldKph ?: scaled(s.kph, scale, trimKph, minKph, cap)
    }

    /** What the next step will run at, as the notice and the page show it. */
    @Synchronized fun nextKph(): Double = next?.let { scaled(it.kph, scale, 0.0, minKph, cap) } ?: 0.0

    /**
     * Move along the program. [sec] is the program clock, which does not run
     * while paused; [metres] is the ground covered. More than one boundary in
     * one tick (a stall) is walked through in order.
     */
    @Synchronized fun tick(sec: Double, metres: Double): Tick {
        if (finished) return Tick.DONE
        lastSec = sec
        lastM = metres
        var moved = false
        while (true) {
            val s = step ?: break
            if (s.byDistance) {
                if (metres - stepStartM < s.metres) break
                stepStartM += s.metres
                stepStartSec = sec
            } else {
                if (sec - stepStartSec < s.sec) break
                stepStartSec += s.sec
                stepStartM = metres
            }
            index++
            moved = true
            // A hold belongs to the step it was made in.
            heldKph = null
        }
        if (index >= steps.size) { finished = true; return Tick.DONE }
        return if (moved) Tick.NEXT else Tick.SAME
    }

    /** Seconds or metres left in this step, as the step counts. */
    @Synchronized fun left(): Double {
        val s = step ?: return 0.0
        return if (s.byDistance) (s.metres - (lastM - stepStartM)).coerceAtLeast(0.0)
               else (s.sec - (lastSec - stepStartSec)).coerceAtLeast(0.0)
    }

    /**
     * Seconds to the next boundary. A distance step is estimated from [kph],
     * the belt's pace now; a belt standing still never arrives.
     */
    @Synchronized fun secondsLeft(kph: Double): Double {
        val s = step ?: return 0.0
        if (!s.byDistance) return left()
        return if (kph > 0.1) left() / (kph / 3.6) else Double.MAX_VALUE
    }

    /** The notice for the coming boundary while it is within [NOTICE_S], or null. */
    @Synchronized fun notice(kph: Double): Notice? {
        val n = next ?: return null
        val inSec = secondsLeft(kph)
        if (inSec > NOTICE_S) return null
        return Notice(index + 1, n.kind, n.label, nextKph(), n.grade, inSec)
    }

    /** The same notice, once per boundary: for the voice and the log. */
    @Synchronized fun takeNotice(kph: Double): Notice? {
        val n = notice(kph) ?: return null
        if (noticed == n.index) return null
        noticed = n.index
        return n
    }

    /** The grade to drive the deck to. Never scaled. */
    @Synchronized fun grade(): Double = step?.grade ?: 0.0

    /**
     * A speed chosen by the walker, from the page or a physical key. Sets the
     * factor against this step's original speed, clears the heart-rate trim,
     * and holds the step when the choice is above the program or below the floor.
     */
    @Synchronized fun manual(chosen: Double) {
        val s = step ?: return
        trimKph = 0.0
        asked = chosen
        pos = chosen
        if (chosen < minKph - 0.05) {
            stoppedByHand = true
            heldKph = chosen
            return
        }
        stoppedByHand = false
        scale = scaleFor(chosen, s.kph)
        heldKph = if (holdsStep(chosen, s.kph)) chosen else null
    }

    /** RESUME PLAN: back to the program speed, at the rising rate, inside the cap. */
    @Synchronized fun resumePlan() {
        scale = 1.0
        trimKph = 0.0
        heldKph = null
        stoppedByHand = false
    }

    /**
     * The speed to write now, or null to write nothing. [current] is what the
     * belt is set to (the board's own report once our write has settled, so a
     * physical key shows up here). [now] is a monotonic clock in ms.
     */
    @Synchronized fun speedStep(current: Double, now: Long, keyOut: Boolean): Double? {
        val gap = if (lastAt < 0L) 0L else now - lastAt
        lastAt = now
        if (keyOut || finished) return null
        val s = step ?: return null
        val a = asked
        // Far from our own last write is somebody on the machine's own keys.
        if (a != null && Math.abs(current - a) > BY_HAND_KPH) manual(current)
        if (stoppedByHand) return null
        // Within the board's rounding of our write, our write is the truth.
        val here = if (a != null && Math.abs(current - a) <= BY_HAND_KPH) a else current
        val goal = heldKph ?: scaled(s.kph, scale, trimKph, minKph, cap)
        if (Math.abs(here - goal) < 0.05) { pos = goal; return null }
        // Below the board minimum there is no slow, only stopped.
        if (here < minKph) return send(minKph)
        if (Math.abs(pos - here) > BY_HAND_KPH) pos = here
        // A long gap (a pause, a stall) is not time to catch up on.
        val dt = if (gap in 0..MAX_STEP_MS) gap / 1000.0 else 0.0
        pos = if (goal > pos) minOf(goal, pos + UP_KPH_PER_SEC * dt)
              else maxOf(goal, pos - DOWN_KPH_PER_SEC * dt)
        val out = grid(pos)
        if (Math.abs(out - here) < 0.05) return null
        return send(out)
    }

    private fun send(v: Double): Double {
        asked = v
        pos = v
        return v
    }
}
