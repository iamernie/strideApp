package dev.stride.hud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fork (ernie/stride), EV9: the program engine. See ProgramEngine. */
class ProgramEngineTest {

    private fun t(sec: Int, kph: Double, grade: Double = 0.0, kind: Program.Kind = Program.Kind.WORK) =
        Program.Step(kind, kind.word, sec.toDouble(), 0.0, kph, grade)

    private fun m(metres: Int, kph: Double) =
        Program.Step(Program.Kind.WORK, "Work", 0.0, metres.toDouble(), kph, 0.0)

    private fun engine(vararg steps: Program.Step, cap: Double = 19.3) =
        ProgramEngine("Test", "test", "a", 1, 1, steps.toList(), cap, minKph = 1.6)

    /** The belt as MainActivity holds it: targetKph, polled every 200 ms. */
    private class Belt(var kph: Double = 0.0) {
        var now = 0L
        val sent = ArrayList<Double>()
        fun poll(e: ProgramEngine, keyOut: Boolean = false): Double? {
            now += 200
            return e.speedStep(kph, now, keyOut)?.also { kph = it; sent.add(it) }
        }
        /** Poll until the engine has nothing more to write (or give up). */
        fun settle(e: ProgramEngine) { repeat(600) { poll(e) } }
    }

    private fun onGrid(v: Double) = Math.abs(v * 10 - Math.round(v * 10)) < 1e-9

    // --- steps ---------------------------------------------------------------

    @Test fun `time steps change on the program clock`() {
        val e = engine(t(60, 5.0), t(60, 8.0))
        assertEquals(ProgramEngine.Tick.SAME, e.tick(59.0, 0.0))
        assertEquals(0, e.index)
        assertEquals(ProgramEngine.Tick.NEXT, e.tick(60.0, 0.0))
        assertEquals(1, e.index)
        assertEquals(60.0, e.left(), 1e-9)
        assertEquals(ProgramEngine.Tick.DONE, e.tick(120.0, 0.0))
        assertTrue(e.finished)
    }

    @Test fun `distance steps follow the metres walked, not the clock`() {
        val e = engine(m(500, 6.0), t(60, 5.0))
        assertEquals(ProgramEngine.Tick.SAME, e.tick(900.0, 499.0))
        assertEquals(1.0, e.left(), 1e-9)
        assertEquals(ProgramEngine.Tick.NEXT, e.tick(901.0, 500.0))
        assertEquals(60.0, e.left(), 1e-9)
        assertEquals(ProgramEngine.Tick.DONE, e.tick(961.0, 700.0))
    }

    @Test fun `a long stall walks through every boundary it missed`() {
        val e = engine(t(10, 5.0), t(10, 5.0), t(10, 5.0))
        assertEquals(ProgramEngine.Tick.NEXT, e.tick(25.0, 0.0))
        assertEquals(2, e.index)
        assertEquals(5.0, e.left(), 1e-9)
    }

    @Test fun `the last step ending finishes the program and writes nothing after`() {
        val e = engine(t(30, 5.0))
        val belt = Belt()
        belt.settle(e)
        assertEquals(ProgramEngine.Tick.DONE, e.tick(30.0, 0.0))
        assertEquals(ProgramEngine.Tick.DONE, e.tick(31.0, 0.0))
        assertNull(belt.poll(e))
        assertNull(e.notice(5.0))
    }

    @Test fun `a pause holds the clock and the ramp does not catch up afterwards`() {
        val e = engine(t(60, 5.0), t(60, 8.0))
        val belt = Belt()
        belt.settle(e)
        e.tick(30.0, 0.0)
        // Paused for two minutes: the program clock did not move, so nor does the step.
        belt.now += 120_000
        assertEquals(ProgramEngine.Tick.SAME, e.tick(30.0, 0.0))
        assertEquals(30.0, e.left(), 1e-9)
        // Back to the 8.0 step after a long gap: no jump, one grid step at a time.
        e.tick(60.0, 0.0)
        belt.now += 60_000
        assertNull(belt.poll(e))
        assertEquals(5.1, belt.poll(e)!!, 1e-9)
    }

    // --- ramps ---------------------------------------------------------------

    @Test fun `a stopped belt goes to the board minimum, then climbs at 0_5 kph a second`() {
        val e = engine(t(600, 5.0))
        val belt = Belt()
        belt.settle(e)
        assertEquals(1.6, belt.sent.first(), 1e-9)
        assertEquals(5.0, belt.kph, 1e-9)
        // 1.6 to 5.0 in 0.1 steps, one per 200 ms poll.
        assertEquals(35, belt.sent.size)
        assertTrue(belt.sent.all(::onGrid))
        assertTrue(belt.sent.zipWithNext().all { (a, b) -> b - a in 0.0..0.1 + 1e-9 })
    }

    @Test fun `speed comes down at 1 kph a second`() {
        val e = engine(t(600, 8.0), t(600, 5.0))
        val belt = Belt()
        belt.settle(e)
        belt.sent.clear()
        e.tick(600.0, 0.0)
        belt.settle(e)
        assertEquals(listOf(7.8, 7.6, 7.4, 7.2, 7.0, 6.8, 6.6, 6.4, 6.2, 6.0, 5.8, 5.6, 5.4, 5.2, 5.0),
            belt.sent)
    }

    @Test fun `speed changes only at a step boundary`() {
        val e = engine(t(60, 5.0), t(60, 8.0))
        val belt = Belt()
        belt.settle(e)
        e.tick(59.0, 0.0)
        assertNull(belt.poll(e))
        e.tick(60.0, 0.0)
        assertEquals(5.1, belt.poll(e)!!, 1e-9)
    }

    @Test fun `the board rounding our own write is not a hand on the keys`() {
        val e = engine(t(600, 10.0))
        val belt = Belt()
        belt.settle(e)
        belt.kph = 10.1
        assertNull(belt.poll(e))
        assertEquals(100, e.scalePct)
    }

    // --- scale factor ----------------------------------------------------------

    @Test fun `10 to 9 gives 90 percent of every later step`() {
        val e = engine(t(60, 10.0), t(60, 8.0))
        val belt = Belt()
        belt.settle(e)
        belt.kph = 9.0; e.manual(9.0)
        assertEquals(90, e.scalePct)
        assertNull(belt.poll(e))
        e.tick(60.0, 0.0)
        assertEquals(7.2, e.goalKph(), 1e-9)
    }

    @Test fun `a second press to 8 gives 80, measured from the original`() {
        val e = engine(t(60, 10.0), t(60, 8.0))
        e.manual(9.0)
        e.manual(8.0)
        assertEquals(80, e.scalePct)
        e.tick(60.0, 0.0)
        assertEquals(6.4, e.goalKph(), 1e-9)
    }

    @Test fun `speeding up raises the factor and never passes 100`() {
        val e = engine(t(60, 10.0), t(60, 8.0))
        e.manual(8.0)
        e.manual(9.5)
        assertEquals(95, e.scalePct)
        e.manual(10.0)
        assertEquals(100, e.scalePct)
        assertNull(e.heldKph)
        e.manual(10.5)
        assertEquals(100, e.scalePct)
    }

    @Test fun `a speed above the program is held for that step only`() {
        val e = engine(t(60, 10.0), t(60, 8.0))
        val belt = Belt()
        belt.settle(e)
        belt.kph = 10.5; e.manual(10.5)
        assertEquals(10.5, e.goalKph(), 1e-9)
        repeat(20) { assertNull(belt.poll(e)) }
        e.tick(60.0, 0.0)
        assertEquals(8.0, e.goalKph(), 1e-9)
    }

    @Test fun `below half the factor holds at 50 and the cut holds for that step`() {
        val e = engine(t(60, 10.0), t(60, 9.0))
        e.manual(4.0)
        assertEquals(50, e.scalePct)
        assertEquals(4.0, e.goalKph(), 1e-9)
        e.tick(60.0, 0.0)
        assertEquals(4.5, e.goalKph(), 1e-9)
    }

    @Test fun `a physical key counts as a change by hand`() {
        val e = engine(t(60, 10.0), t(60, 8.0))
        val belt = Belt()
        belt.settle(e)
        // The board reports 9.0 once our write has settled.
        belt.kph = 9.0
        assertNull(belt.poll(e))
        assertEquals(90, e.scalePct)
    }

    @Test fun `incline is never scaled`() {
        val e = engine(t(60, 10.0, grade = 6.0), t(60, 8.0, grade = 3.0))
        e.manual(5.0)
        assertEquals(6.0, e.grade(), 0.0)
        e.tick(60.0, 0.0)
        assertEquals(3.0, e.grade(), 0.0)
    }

    @Test fun `RESUME PLAN clears the factor and climbs back at 0_5 kph a second`() {
        val e = engine(t(600, 10.0))
        val belt = Belt()
        belt.settle(e)
        belt.kph = 8.0; e.manual(8.0)
        assertEquals(80, e.scalePct)
        belt.sent.clear()
        e.resumePlan()
        assertEquals(100, e.scalePct)
        belt.settle(e)
        assertEquals(20, belt.sent.size)
        assertEquals(8.1, belt.sent.first(), 1e-9)
        assertEquals(10.0, belt.kph, 1e-9)
        assertTrue(belt.sent.zipWithNext().all { (a, b) -> b - a in 0.0..0.1 + 1e-9 })
    }

    @Test fun `taken below the board minimum by hand, the program leaves the belt until RESUME PLAN`() {
        val e = engine(t(60, 5.0), t(60, 8.0))
        val belt = Belt()
        belt.settle(e)
        belt.kph = 0.0; e.manual(0.0)
        assertTrue(e.stoppedByHand)
        assertNull(belt.poll(e))
        e.tick(60.0, 0.0)
        assertNull(belt.poll(e))
        e.resumePlan()
        assertEquals(1.6, belt.poll(e)!!, 1e-9)
    }

    // --- max speed -------------------------------------------------------------

    @Test fun `the cap is the lowest of board, program, level and walker`() {
        assertEquals(9.0, ProgramEngine.capOf(19.3, 10.0, 9.0, 0.0), 0.0)
        assertEquals(8.5, ProgramEngine.capOf(19.3, 10.0, 9.0, 8.5), 0.0)
        assertEquals(7.5, ProgramEngine.capOf(7.5, 10.0, 9.0, 0.0), 0.0)
        assertEquals(9.5, ProgramEngine.capOf(19.3, 9.5, 0.0, 0.0), 0.0)
        assertEquals(19.3, ProgramEngine.capOf(19.3, 0.0, 0.0, 0.0), 0.0)
    }

    @Test fun `program speeds and RESUME PLAN stay under the cap`() {
        val e = engine(t(60, 10.0), t(60, 12.0), cap = 9.0)
        assertEquals(9.0, e.goalKph(), 0.0)
        e.manual(8.0)
        e.resumePlan()
        assertEquals(9.0, e.goalKph(), 0.0)
        assertEquals(9.0, e.nextKph(), 0.0)
    }

    @Test fun `a press on SPEED stops at the cap, and steps down from above it`() {
        assertEquals(10.0, ProgramEngine.clampPress(10.5, 10.0, 10.0), 0.0)
        assertEquals(9.0, ProgramEngine.clampPress(9.0, 8.9, 10.0), 0.0)
        assertEquals(10.9, ProgramEngine.clampPress(10.9, 11.0, 10.0), 0.0)
        assertEquals(11.0, ProgramEngine.clampPress(11.1, 11.0, 10.0), 0.0)
    }

    @Test fun `a physical key above the cap is followed and never pulled down`() {
        val e = engine(t(60, 9.0), t(60, 9.0), cap = 9.0)
        val belt = Belt()
        belt.settle(e)
        belt.kph = 10.0
        repeat(20) { assertNull(belt.poll(e)) }
        assertEquals(10.0, belt.kph, 0.0)
        assertEquals(100, e.scalePct)
    }

    // --- notice ----------------------------------------------------------------

    @Test fun `the next step is announced 15 seconds ahead, once`() {
        val e = engine(t(60, 5.0), t(60, 8.0, grade = 2.0))
        e.tick(44.0, 0.0)
        assertNull(e.notice(5.0))
        e.tick(45.0, 0.0)
        val n = e.notice(5.0)
        assertNotNull(n)
        assertEquals(ProgramEngine.Notice(1, Program.Kind.WORK, "Work", 8.0, 2.0, 15.0), n)
        assertNotNull(e.takeNotice(5.0))
        e.tick(50.0, 0.0)
        assertNull(e.takeNotice(5.0))
        assertNotNull(e.notice(5.0))
    }

    @Test fun `the notice carries the scaled speed`() {
        val e = engine(t(60, 10.0), t(60, 8.0))
        e.manual(9.0)
        e.tick(50.0, 0.0)
        assertEquals(7.2, e.notice(9.0)!!.kph, 1e-9)
    }

    @Test fun `a distance step is announced from the pace it is walked at`() {
        val e = engine(m(100, 7.2), t(60, 5.0))
        // 7.2 km/h is 2 m/s: 30 m left is 15 s.
        e.tick(10.0, 69.0)
        assertNull(e.notice(7.2))
        e.tick(11.0, 70.0)
        assertEquals(15.0, e.notice(7.2)!!.inSec, 1e-9)
        // Standing still, it never arrives.
        assertNull(e.notice(0.0))
    }

    @Test fun `the last step has no notice`() {
        val e = engine(t(60, 5.0))
        e.tick(59.0, 0.0)
        assertNull(e.notice(5.0))
    }

    // --- safety key -------------------------------------------------------------

    @Test fun `nothing is written while the safety key is out`() {
        val e = engine(t(600, 5.0))
        val belt = Belt()
        repeat(50) { assertNull(belt.poll(e, keyOut = true)) }
        assertTrue(belt.sent.isEmpty())
    }

    @Test fun `a key pulled mid-ramp stops the writes, and the belt is not restarted on its own`() {
        val e = engine(t(600, 8.0))
        val belt = Belt()
        repeat(10) { belt.poll(e) }
        assertFalse(belt.sent.isEmpty())
        val before = belt.sent.size
        repeat(10) { assertNull(belt.poll(e, keyOut = true)) }
        // The board stopped the belt; the key goes back in.
        belt.kph = 0.0
        repeat(10) { assertNull(belt.poll(e)) }
        assertEquals(before, belt.sent.size)
        assertTrue(e.stoppedByHand)
    }
}
