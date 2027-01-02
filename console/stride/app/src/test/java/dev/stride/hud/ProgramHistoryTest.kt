package dev.stride.hud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fork (ernie/stride), EV10: the program sessions kept for the summary screen. See ProgramHistory. */
class ProgramHistoryTest {

    private fun run(week: Int = 1, day: Int = 1, completed: Boolean = true, sec: Double = 1800.0) =
        ProgramHistory.Run(week, day, 1_800_000_000_000L, sec, 3150.0, 6.3, 6.0, 142.0, completed, 90)

    @Test fun `a run keeps every field`() {
        val all = ProgramHistory.add(null, "sam", "hills", "beginner", run(2, 3))
        assertEquals(listOf(run(2, 3)), ProgramHistory.read(all, "sam", "hills", "beginner"))
        val o = org.json.JSONObject(all).getJSONObject("sam").getJSONObject("hills")
            .getJSONArray("beginner").getJSONObject(0)
        assertEquals(2, o.getInt("week"))
        assertEquals(3, o.getInt("day"))
        assertEquals(1_800_000_000_000L, o.getLong("started_epoch_ms"))
        assertEquals(1800, o.getInt("sec"))
        assertEquals(3150, o.getInt("m"))
        assertEquals(6.3, o.getDouble("avg_kph"), 1e-9)
        assertEquals(6.0, o.getDouble("max_grade"), 1e-9)
        assertEquals(142, o.getInt("kcal"))
        assertTrue(o.getBoolean("completed"))
        assertFalse(o.getBoolean("ended_early"))
        assertEquals(90, o.getInt("scale_avg"))
    }

    @Test fun `newest first, and no more than 60 per program and level`() {
        var all: String? = null
        for (i in 1..65) all = ProgramHistory.add(all, "sam", "hills", "beginner", run(day = i))
        val runs = ProgramHistory.read(all, "sam", "hills", "beginner")
        assertEquals(60, runs.size)
        assertEquals(65, runs.first().day)
        assertEquals(6, runs.last().day)
    }

    @Test fun `an early end is kept only after five minutes`() {
        assertTrue(ProgramHistory.keeps(completed = true, sec = 60.0))
        assertTrue(ProgramHistory.keeps(completed = false, sec = 300.0))
        assertFalse(ProgramHistory.keeps(completed = false, sec = 299.0))
        assertTrue(run(completed = false, sec = 400.0).endedEarly)
    }

    @Test fun `reset clears progress and history for that program and level only`() {
        var runs = ProgramHistory.add(null, "sam", "hills", "beginner", run())
        runs = ProgramHistory.add(runs, "sam", "hills", "advanced", run())
        var at = ProgramProgress.write(null, "sam", "hills", "beginner", ProgramProgress.Spot(2, 1, listOf(1 to 1)))
        at = ProgramProgress.write(at, "sam", "c25k", "beginner", ProgramProgress.Spot(1, 2))
        runs = ProgramHistory.drop(runs, "sam", "hills", "beginner")
        at = ProgramProgress.clear(at, "sam", "hills", "beginner")
        assertTrue(ProgramHistory.read(runs, "sam", "hills", "beginner").isEmpty())
        assertEquals(1, ProgramHistory.read(runs, "sam", "hills", "advanced").size)
        assertNull(ProgramProgress.read(at, "sam", "hills", "beginner"))
        assertEquals(ProgramProgress.Spot(1, 2), ProgramProgress.read(at, "sam", "c25k", "beginner"))
    }

    @Test fun `restart sets the position and keeps the done marks`() {
        val order = listOf(1 to 1, 1 to 2, 1 to 3, 2 to 1)
        val s = ProgramProgress.restart(ProgramProgress.Spot(2, 1, listOf(1 to 1, 1 to 2, 1 to 3)), order, 1, 2)
        assertEquals(ProgramProgress.Spot(1, 2, listOf(1 to 1, 1 to 2, 1 to 3)), s)
        // A session the program does not have changes nothing.
        assertEquals(ProgramProgress.Spot(2, 1), ProgramProgress.restart(ProgramProgress.Spot(2, 1), order, 5, 1))
    }

    @Test fun `malformed stored history loads as nothing stored`() {
        assertTrue(ProgramHistory.read("not json", "sam", "hills", "beginner").isEmpty())
        assertTrue(ProgramHistory.read("""{"sam":{"hills":{"beginner":"oops"}}}""", "sam", "hills", "beginner").isEmpty())
        // One unreadable entry is dropped, the rest kept.
        val mixed = """{"sam":{"hills":{"beginner":[7,{"week":0},{"week":1,"day":2,"sec":600}]}}}"""
        val runs = ProgramHistory.read(mixed, "sam", "hills", "beginner")
        assertEquals(1, runs.size)
        assertEquals(600.0, runs[0].sec, 0.0)
        assertEquals(100, runs[0].scaleAvg)
        // And adding to it starts a clean store rather than failing.
        val all = ProgramHistory.add("not json", "sam", "hills", "beginner", run())
        assertEquals(1, ProgramHistory.read(all, "sam", "hills", "beginner").size)
    }

    @Test fun `a Guest is never read and never written`() {
        val all = ProgramHistory.add(null, "sam", "hills", "beginner", run())
        assertEquals(org.json.JSONObject(all).toString(), ProgramHistory.add(all, "", "hills", "beginner", run()))
        assertTrue(ProgramHistory.read(all, "", "hills", "beginner").isEmpty())
        assertEquals(org.json.JSONObject(all).toString(), ProgramHistory.drop(all, "", "hills", "beginner"))
    }

    @Test fun `the scale average weighs the factor by program time`() {
        val e = ProgramEngine("T", "t", "a", 1, 1, listOf(
            Program.Step(Program.Kind.WORK, "Work", 600.0, 0.0, 10.0, 0.0)), 19.3, 1.6)
        assertEquals(100, e.scaleAvgPct())
        var sec = 0.0
        repeat(300) { sec += 1.0; e.tick(sec, 0.0) }
        e.manual(8.0)
        repeat(300) { sec += 1.0; e.tick(sec, 0.0) }
        assertEquals(90, e.scaleAvgPct())
    }
}
