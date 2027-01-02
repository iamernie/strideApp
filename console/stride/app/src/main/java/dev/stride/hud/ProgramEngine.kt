package dev.stride.hud

import org.json.JSONArray
import org.json.JSONObject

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
 *   never pulled down;
 * - EV12: with a heart strap, the speed is held in the level's zone by
 *   0.2 km/h at a time every 15 seconds ([heart]), apart from the scale.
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
    /** EV12: the level's heart-rate zone, fractions of HRmax. */
    val zoneLo: Double = Program.DEFAULT_ZONE_LO,
    val zoneHi: Double = Program.DEFAULT_ZONE_HI,
    /** EV12: the walker's 220 minus age, or 0 when no age is set (a Guest, or somebody who has not said). */
    walkerHrMax: Int = 0,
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

        /* EV12: heart-rate control (owner's decisions, 2027-01-01). */
        /** One look at the heart, and at most one change, this often. */
        const val HR_EVERY_MS = 15_000L
        /** No valid strap reading for this long and control is off. */
        const val HR_LOST_MS = 30_000L
        /** What one look takes off or gives back. */
        const val HR_STEP_KPH = 0.2
        /** 220 minus 40: the maximum for a walker with no age. */
        const val DEFAULT_HR_MAX = 180
        /** How long a heart message stays on the notice line. */
        const val HR_NOTE_MS = 8_000L

        /** A strap number the app believes: HeartRate drops 0 and anything above 250 already. */
        fun validBpm(bpm: Int): Boolean = bpm in 1..250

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

        /**
         * A step's speed under [scale], on the grid, inside the board minimum
         * and [cap]. EV12: [trim] comes off the capped speed, so a step the cap
         * already holds down still feels the first 0.2 of a trim.
         */
        fun scaled(original: Double, scale: Double, trim: Double, minKph: Double, cap: Double): Double {
            val v = grid(top(original, scale, cap) - trim).coerceAtLeast(minKph)
            return if (cap > 0.0) minOf(v, grid(cap)) else v
        }

        /** EV12: the step's speed times the scale, under [cap]: the most a give-back may return to. */
        fun top(original: Double, scale: Double, cap: Double): Double {
            val v = grid(original * scale)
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
    /**
     * EV12: heart-rate trim, km/h taken off the step's speed times the scale.
     * Never below 0, so a give-back can only return what was taken. Kept apart
     * from [scale] so the percent the walker sees is the walker's own; a step
     * change starts it again at 0, and RESUME PLAN leaves it alone.
     */
    var trimKph = 0.0
        private set

    /** EV12: what heart-rate control is doing. */
    enum class Hr(val key: String) { OFF("off"), STEADY("steady"), TRIM("trim"), GIVEBACK("giveback") }

    /** EV12: a line for the notice strip. */
    enum class HrNote(val key: String) { HIGH("high"), LOW("low"), NO_AGE("noage") }

    /** The maximum the zone is worked out from. */
    val hrMax: Int = if (walkerHrMax > 0) walkerHrMax else DEFAULT_HR_MAX
    /** True when there was no age, so the strip says "220 minus 40" once. */
    val hrMaxAssumed: Boolean = walkerHrMax <= 0
    val zoneLoBpm: Int get() = Math.round(zoneLo * hrMax).toInt()
    val zoneHiBpm: Int get() = Math.round(zoneHi * hrMax).toInt()

    /** True while a valid strap reading has come in within [HR_LOST_MS]. */
    var hrOn = false
        private set
    /** The last valid reading, 0 before the first. */
    var hrBpm = 0
        private set
    private var hrSeenAt = 0L
    private var hrNextAt = 0L
    private var hrRestart = true
    private var hrNote: HrNote? = null
    private var hrNoteAt = 0L
    private var noAgeSaid = false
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

    private var scaleSum = 0.0
    private var scaleSecs = 0.0

    /** EV10: the session is in the walker's history already, so it is never written twice. */
    var recorded = false

    /** EV10: the factor averaged over the program time walked, percent; 100 when never changed. */
    @Synchronized fun scaleAvgPct(): Int =
        if (scaleSecs > 0.0) Math.round(scaleSum / scaleSecs * 100).toInt() else scalePct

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
        // EV10: the factor over program time, for the session record. A jump
        // (the first tick, or a clock that went back) adds nothing.
        val dt = sec - lastSec
        if (dt > 0.0 && dt < 5.0) { scaleSum += scale * dt; scaleSecs += dt }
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
            // EV12: and so does a heart-rate trim. The new step starts at its own
            // speed times the scale, and the 15 seconds start again from there.
            trimKph = 0.0
            hrRestart = true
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
     * factor against this step's original speed, and holds the step when the
     * choice is above the program or below the floor.
     *
     * EV12: a speed-up that stays under the step's speed times the scale,
     * made while the heart trim has the belt lower, is the walker taking back
     * some of the trim: the scale stays where it is (a speed-up never lowers
     * it) and the trim shrinks to match, so the next trim carries on from the
     * speed chosen. Any other change sets the scale as before, with no trim.
     */
    @Synchronized fun manual(chosen: Double) {
        val s = step ?: return
        val before = heldKph ?: scaled(s.kph, scale, trimKph, minKph, cap)
        val full = top(s.kph, scale, cap)
        asked = chosen
        pos = chosen
        if (chosen < minKph - 0.05) {
            trimKph = 0.0
            stoppedByHand = true
            heldKph = chosen
            return
        }
        stoppedByHand = false
        if (trimKph > 0.0 && heldKph == null && chosen > before + 0.05 && chosen < full - 0.05) {
            trimKph = grid(full - chosen)
            return
        }
        trimKph = 0.0
        scale = scaleFor(chosen, s.kph)
        heldKph = if (holdsStep(chosen, s.kph)) chosen else null
    }

    /**
     * RESUME PLAN: back to the program speed, at the rising rate, inside the
     * cap. EV12: the heart trim stays; it answers the heart, not the walker.
     */
    @Synchronized fun resumePlan() {
        scale = 1.0
        heldKph = null
        stoppedByHand = false
    }

    /**
     * EV12: heart-rate control. Called every poll while the session is ACTIVE,
     * with the strap's reading ([bpm], 0 when there is none) and a monotonic
     * clock in ms. Strap only: the grips drop out on hills, so the caller
     * never passes their number.
     *
     * - A valid reading turns control on. Nothing valid for [HR_LOST_MS]
     *   turns it off and drops the trim, so the belt follows the step's own
     *   speed times the scale, as it does with no strap at all.
     * - Every [HR_EVERY_MS], on a valid reading: above the zone, take
     *   [HR_STEP_KPH] off; below it, give [HR_STEP_KPH] back. A give-back
     *   never passes the step's speed times the scale (the trim stops at 0),
     *   and a trim never takes the target under half the step's speed, the
     *   same floor as a slow-down by hand.
     * - A step held by hand, or a belt stopped by hand, is the walker's and is
     *   left alone.
     *
     * Returns true when the trim changed, for the log.
     */
    @Synchronized fun heart(bpm: Int, now: Long): Boolean {
        val s = step ?: return false
        if (finished) return false
        val valid = validBpm(bpm)
        if (valid) {
            hrBpm = bpm
            hrSeenAt = now
            if (!hrOn) {
                hrOn = true
                hrRestart = true
                if (hrMaxAssumed && !noAgeSaid) { noAgeSaid = true; note(HrNote.NO_AGE, now) }
            }
        }
        if (hrOn && now - hrSeenAt >= HR_LOST_MS) {
            hrOn = false
            trimKph = 0.0
            return false
        }
        if (!hrOn) return false
        if (hrRestart) { hrRestart = false; hrNextAt = now + HR_EVERY_MS }
        if (!valid || now < hrNextAt) return false
        hrNextAt = now + HR_EVERY_MS
        if (heldKph != null || stoppedByHand) return false
        val most = grid(top(s.kph, scale, cap) - s.kph * MIN_SCALE).coerceAtLeast(0.0)
        val was = trimKph
        when {
            bpm > zoneHiBpm -> trimKph = grid(minOf(trimKph + HR_STEP_KPH, most))
            bpm < zoneLoBpm -> trimKph = grid(maxOf(trimKph - HR_STEP_KPH, 0.0))
        }
        if (Math.abs(trimKph - was) < 0.05) return false
        note(if (trimKph > was) HrNote.HIGH else HrNote.LOW, now)
        return true
    }

    private fun note(n: HrNote, now: Long) { hrNote = n; hrNoteAt = now }

    /** EV12: the control state for the strip. */
    @Synchronized fun hrState(): Hr = when {
        !hrOn -> Hr.OFF
        hrBpm > zoneHiBpm && heldKph == null && !stoppedByHand -> Hr.TRIM
        hrBpm < zoneLoBpm && trimKph > 0.0 && heldKph == null && !stoppedByHand -> Hr.GIVEBACK
        else -> Hr.STEADY
    }

    /** EV12: inside the zone on the last reading, or null while control is off. */
    @Synchronized fun hrInZone(): Boolean? = if (!hrOn) null else hrBpm in zoneLoBpm..zoneHiBpm

    /** EV12: the heart message to show now, or null. Each one stays up [HR_NOTE_MS]. */
    @Synchronized fun hrNoteNow(now: Long): HrNote? =
        hrNote?.takeIf { now - hrNoteAt < HR_NOTE_MS }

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

/**
 * Fork (ernie/stride), EV10: where a walker is in a program (owner
 * 2027-01-01: the program remembers where he left off).
 *
 * Per walker, per program, per level: the session that is next, and the
 * sessions that were finished. A session counts as done only when the
 * program's own last step ran out; stopping, cooling down or a pulled key
 * leaves it to be walked again. A skip moves on without counting as done. A
 * Guest has no id and nothing is kept for them.
 *
 * Stored as one JSON string in Settings (`program_progress`):
 * `{walkerId: {programId: {levelId: {"week":2,"day":3,"done":[[1,1],[1,2]]}}}}`.
 * Pure, so the rules are tested on the JVM (ProgramProgressTest). A stored
 * value that cannot be read is treated as nothing stored.
 */
object ProgramProgress {

    /** The session that is next, and the sessions done, as (week, day). */
    data class Spot(val week: Int, val day: Int, val done: List<Pair<Int, Int>> = emptyList())

    /** Every session of [p] in the order it is walked: (week 1, day 1), (week 1, day 2) ... */
    fun order(p: Program): List<Pair<Int, Int>> =
        p.weeks.flatMap { w -> (1..w.sessions.size).map { w.week to it } }

    fun start(order: List<Pair<Int, Int>>): Spot =
        order.firstOrNull()?.let { Spot(it.first, it.second) } ?: Spot(1, 1)

    /** A stored spot made to fit the program as it is now: a position it no
     *  longer has goes back to the start, and done marks it no longer has go. */
    fun fit(s: Spot?, order: List<Pair<Int, Int>>): Spot {
        if (s == null || order.isEmpty()) return start(order)
        val done = s.done.filter { it in order }.distinct()
        return if ((s.week to s.day) in order) Spot(s.week, s.day, done) else start(order).copy(done = done)
    }

    /** The last session was done and it is the one that is next: nothing left to walk. */
    fun complete(s: Spot, order: List<Pair<Int, Int>>): Boolean {
        val last = order.lastOrNull() ?: return false
        return (s.week to s.day) == last && last in s.done
    }

    /**
     * Session ([week], [day]) ran to its last step. It is marked done, and the
     * position moves to the session after it. An earlier session walked again
     * is marked but never moves the position back. After the last session the
     * position stays on it.
     */
    fun finish(s: Spot, order: List<Pair<Int, Int>>, week: Int, day: Int): Spot {
        val f = fit(s, order)
        val run = order.indexOf(week to day)
        if (run < 0) return f
        val now = order.indexOf(f.week to f.day).coerceAtLeast(0)
        val next = order[maxOf(now, minOf(run + 1, order.size - 1))]
        val done = if ((week to day) in f.done) f.done else f.done + (week to day)
        return Spot(next.first, next.second, done)
    }

    /** SKIP THIS DAY: the next session, nothing marked. Never past the last one. */
    fun skip(s: Spot, order: List<Pair<Int, Int>>): Spot {
        val f = fit(s, order)
        if (order.isEmpty()) return f
        val now = order.indexOf(f.week to f.day).coerceAtLeast(0)
        val next = order[minOf(now + 1, order.size - 1)]
        return f.copy(week = next.first, day = next.second)
    }

    /** EV10: DO THIS ONE AGAIN: that session is next. Done marks stay. A session the program does not have changes nothing. */
    fun restart(s: Spot, order: List<Pair<Int, Int>>, week: Int, day: Int): Spot {
        val f = fit(s, order)
        return if ((week to day) in order) f.copy(week = week, day = day) else f
    }

    /** EV10: [all] without this walker's place in this program and level. */
    fun clear(all: String?, walker: String, program: String, level: String): String =
        ProgramHistory.drop(all, walker, program, level)

    /** The stored spot, or null: no walker id, nothing stored, or unreadable. */
    fun read(all: String?, walker: String, program: String, level: String): Spot? {
        if (walker.isBlank()) return null
        return try {
            val o = JSONObject(all ?: return null).optJSONObject(walker)
                ?.optJSONObject(program)?.optJSONObject(level) ?: return null
            val done = ArrayList<Pair<Int, Int>>()
            val a = o.optJSONArray("done")
            if (a != null) for (i in 0 until a.length()) {
                val p = a.optJSONArray(i) ?: continue
                if (p.length() == 2) done.add(p.getInt(0) to p.getInt(1))
            }
            val week = o.optInt("week", 0)
            val day = o.optInt("day", 0)
            if (week < 1 || day < 1) null else Spot(week, day, done)
        } catch (e: Exception) {
            null
        }
    }

    /** [all] with this walker's spot in it. A blank walker changes nothing. An
     *  unreadable [all] is started again rather than written into. */
    fun write(all: String?, walker: String, program: String, level: String, s: Spot): String {
        val root = try { JSONObject(all ?: "{}") } catch (e: Exception) { JSONObject() }
        if (walker.isBlank()) return root.toString()
        fun child(o: JSONObject, k: String): JSONObject =
            o.optJSONObject(k) ?: JSONObject().also { o.put(k, it) }
        val done = JSONArray()
        s.done.forEach { done.put(JSONArray().put(it.first).put(it.second)) }
        child(child(root, walker), program).put(level,
            JSONObject().put("week", s.week).put("day", s.day).put("done", done))
        return root.toString()
    }

    /** The bridge's answer: {week, day, done, complete}. */
    fun json(s: Spot, order: List<Pair<Int, Int>>): String {
        val done = JSONArray()
        s.done.forEach { done.put(JSONArray().put(it.first).put(it.second)) }
        return JSONObject().put("week", s.week).put("day", s.day).put("done", done)
            .put("complete", complete(s, order)).toString()
    }
}

/**
 * Fork (ernie/stride), EV10: each walker's program sessions, for the summary
 * screen (owner 2027-01-01: "see the program status and each runs stats").
 *
 * Per walker, per program, per level, newest first and at most [CAP]. A
 * session that ran to the program's own last step is `completed`; one ended
 * any other way is kept only after [MIN_EARLY_SEC], because a session stopped
 * in the first minutes is a false start, not a run worth listing. A Guest has
 * no id and nothing is kept.
 *
 * Stored in Settings (`program_history`), the same shape of nesting as
 * ProgramProgress:
 * `{walkerId: {programId: {levelId: [{week, day, started_epoch_ms, sec, m,
 *   avg_kph, max_grade, kcal, completed, ended_early, scale_avg}, ...]}}}`.
 * Pure (ProgramHistoryTest). A stored value that cannot be read is nothing stored.
 */
object ProgramHistory {
    const val CAP = 60
    const val MIN_EARLY_SEC = 300.0

    data class Run(
        val week: Int,
        val day: Int,
        /** Wall clock at the start, or 0 when the console could not know it (no network yet). */
        val startedMs: Long,
        val sec: Double,
        val metres: Double,
        val avgKph: Double,
        val maxGrade: Double,
        val kcal: Double,
        val completed: Boolean,
        /** Percent, 100 when the speed was never changed by hand. */
        val scaleAvg: Int,
    ) {
        val endedEarly: Boolean get() = !completed

        fun json(): JSONObject = JSONObject()
            .put("week", week).put("day", day).put("started_epoch_ms", startedMs)
            .put("sec", Math.round(sec)).put("m", Math.round(metres))
            .put("avg_kph", Math.round(avgKph * 10) / 10.0).put("max_grade", Math.round(maxGrade * 10) / 10.0)
            .put("kcal", Math.round(kcal)).put("completed", completed).put("ended_early", endedEarly)
            .put("scale_avg", scaleAvg)
    }

    /** Whether a session is kept: run to the end, or at least five minutes of it. */
    fun keeps(completed: Boolean, sec: Double): Boolean = completed || sec >= MIN_EARLY_SEC

    private fun root(all: String?): JSONObject =
        try { JSONObject(all ?: "{}") } catch (e: Exception) { JSONObject() }

    private fun run(o: JSONObject): Run? {
        val week = o.optInt("week", 0)
        val day = o.optInt("day", 0)
        if (week < 1 || day < 1) return null
        fun num(k: String) = o.optDouble(k, 0.0).takeIf { !it.isNaN() } ?: 0.0
        return Run(week, day, o.optLong("started_epoch_ms", 0L), num("sec"), num("m"), num("avg_kph"),
            num("max_grade"), num("kcal"), o.optBoolean("completed", false), o.optInt("scale_avg", 100))
    }

    /** This walker's runs in one program and level, newest first. Empty for a Guest or unreadable data. */
    fun read(all: String?, walker: String, program: String, level: String): List<Run> {
        if (walker.isBlank()) return emptyList()
        val a = root(all).optJSONObject(walker)?.optJSONObject(program)?.optJSONArray(level) ?: return emptyList()
        return (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { run(it) } }
    }

    /** [all] with [r] first in the list, the oldest past [CAP] dropped. A Guest changes nothing. */
    fun add(all: String?, walker: String, program: String, level: String, r: Run): String {
        val root = root(all)
        if (walker.isBlank()) return root.toString()
        val list = listOf(r) + read(root.toString(), walker, program, level)
        val a = JSONArray()
        list.take(CAP).forEach { a.put(it.json()) }
        fun child(o: JSONObject, k: String): JSONObject =
            o.optJSONObject(k) ?: JSONObject().also { o.put(k, it) }
        child(child(root, walker), program).put(level, a)
        return root.toString()
    }

    /**
     * [all] without this walker's entry for one program and level. The same
     * nesting serves progress and history, so RESTART PROGRAM uses this on both.
     */
    fun drop(all: String?, walker: String, program: String, level: String): String {
        val root = root(all)
        if (walker.isBlank()) return root.toString()
        val w = root.optJSONObject(walker) ?: return root.toString()
        val p = w.optJSONObject(program) ?: return root.toString()
        p.remove(level)
        if (p.length() == 0) w.remove(program)
        if (w.length() == 0) root.remove(walker)
        return root.toString()
    }
}
