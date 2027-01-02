package dev.stride.hud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Fork (ernie/stride), EV12: heart-rate control in a program. See
 * ProgramEngine.heart. The clock is passed in, so 15 seconds are 15 000 ms of
 * numbers, not a wait.
 *
 * Most tests use a walker of 20 (220 minus 20 is 200) on the standard band,
 * 0.55 to 0.65: the zone is 110 to 130 bpm, so 150 is high and 100 is low.
 */
class ProgramHeartTest {

    private fun t(sec: Int, kph: Double) =
        Program.Step(Program.Kind.WORK, "Work", sec.toDouble(), 0.0, kph, 0.0)

    private fun engine(vararg steps: Program.Step, hrMax: Int = 200) =
        ProgramEngine("Test", "test", "a", 1, 1, steps.toList(), 19.3, 1.6,
            Program.DEFAULT_ZONE_LO, Program.DEFAULT_ZONE_HI, hrMax)

    private val HIGH = 150
    private val LOW = 100

    @Test fun `the zone is the band against the walker's maximum`() {
        val e = engine(t(600, 6.0))
        assertEquals(110, e.zoneLoBpm)
        assertEquals(130, e.zoneHiBpm)
        assertFalse(e.hrMaxAssumed)
    }

    @Test fun `above the zone trims 0_2 after 15 seconds and not before`() {
        val e = engine(t(600, 6.0))
        assertFalse(e.heart(HIGH, 0))
        assertFalse(e.heart(HIGH, 14_999))
        assertEquals(0.0, e.trimKph, 0.0)
        assertEquals(6.0, e.goalKph(), 0.0)
        assertTrue(e.heart(HIGH, 15_000))
        assertEquals(0.2, e.trimKph, 1e-9)
        assertEquals(5.8, e.goalKph(), 1e-9)
        assertEquals(ProgramEngine.Hr.TRIM, e.hrState())
        assertEquals(ProgramEngine.HrNote.HIGH, e.hrNoteNow(15_000))
        // Once per 15 seconds, however many polls come in between.
        assertFalse(e.heart(HIGH, 29_999))
        assertEquals(0.2, e.trimKph, 1e-9)
        assertTrue(e.heart(HIGH, 30_000))
        assertEquals(0.4, e.trimKph, 1e-9)
    }

    @Test fun `below the zone gives back 0_2 and never above the step speed`() {
        val e = engine(t(600, 6.0))
        e.heart(HIGH, 0)
        e.heart(HIGH, 15_000)
        assertEquals(5.8, e.goalKph(), 1e-9)
        assertTrue(e.heart(LOW, 30_000))
        assertEquals(0.0, e.trimKph, 1e-9)
        assertEquals(6.0, e.goalKph(), 1e-9)
        assertEquals(ProgramEngine.HrNote.LOW, e.hrNoteNow(30_000))
        // Nothing left to give: the step's own speed is the ceiling.
        assertFalse(e.heart(LOW, 45_000))
        assertEquals(6.0, e.goalKph(), 1e-9)
        assertEquals(ProgramEngine.Hr.STEADY, e.hrState())
        assertEquals(false, e.hrInZone())
    }

    @Test fun `inside the zone nothing changes`() {
        val e = engine(t(600, 6.0))
        e.heart(120, 0)
        assertFalse(e.heart(120, 15_000))
        assertEquals(6.0, e.goalKph(), 0.0)
        assertEquals(true, e.hrInZone())
        assertEquals(ProgramEngine.Hr.STEADY, e.hrState())
    }

    @Test fun `a trim never takes the target under half the step speed`() {
        val e = engine(t(3600, 6.0))
        var now = 0L
        repeat(40) { e.heart(HIGH, now); now += 15_000 }
        assertEquals(3.0, e.goalKph(), 1e-9)
        // With the walker's own 80 %, the floor is still half the step's speed.
        val f = engine(t(3600, 6.0))
        f.manual(4.8)
        assertEquals(80, f.scalePct)
        now = 0L
        repeat(40) { f.heart(HIGH, now); now += 15_000 }
        assertEquals(3.0, f.goalKph(), 1e-9)
        assertEquals(80, f.scalePct)
    }

    @Test fun `a step change starts the trim again at the new step's speed`() {
        val e = engine(t(20, 6.0), t(600, 7.0))
        e.tick(0.0, 0.0)
        e.heart(HIGH, 0)
        e.heart(HIGH, 15_000)
        assertEquals(5.8, e.goalKph(), 1e-9)
        assertEquals(ProgramEngine.Tick.NEXT, e.tick(21.0, 30.0))
        assertEquals(0.0, e.trimKph, 0.0)
        assertEquals(7.0, e.goalKph(), 1e-9)
        // And the 15 seconds start from the first look in the new step.
        assertFalse(e.heart(HIGH, 16_000))
        assertFalse(e.heart(HIGH, 30_999))
        assertTrue(e.heart(HIGH, 31_000))
        assertEquals(6.8, e.goalKph(), 1e-9)
    }

    @Test fun `no reading or a bad one means control is off`() {
        val e = engine(t(3600, 6.0))
        assertFalse(e.heart(0, 0))
        assertFalse(e.heart(300, 15_000))
        assertFalse(e.hrOn)
        assertEquals(ProgramEngine.Hr.OFF, e.hrState())
        assertNull(e.hrInZone())
        assertEquals(6.0, e.goalKph(), 0.0)
    }

    @Test fun `a missing reading at the moment of a look changes nothing`() {
        val e = engine(t(3600, 6.0))
        e.heart(HIGH, 0)
        assertFalse(e.heart(0, 15_000))
        assertEquals(0.0, e.trimKph, 0.0)
        // The next good reading takes the look that was due.
        assertTrue(e.heart(HIGH, 15_200))
        assertEquals(0.2, e.trimKph, 1e-9)
    }

    @Test fun `30 seconds without a reading turns control off and the belt follows the steps`() {
        val e = engine(t(3600, 6.0))
        e.heart(HIGH, 0)
        e.heart(HIGH, 15_000)
        assertEquals(5.8, e.goalKph(), 1e-9)
        e.heart(0, 44_999)
        assertTrue(e.hrOn)
        e.heart(0, 45_000)
        assertFalse(e.hrOn)
        assertEquals(ProgramEngine.Hr.OFF, e.hrState())
        assertEquals(6.0, e.goalKph(), 1e-9)
    }

    @Test fun `trims leave the walker's scale alone and RESUME PLAN leaves the trim`() {
        val e = engine(t(3600, 6.0))
        e.manual(5.4)
        assertEquals(90, e.scalePct)
        e.heart(HIGH, 0)
        e.heart(HIGH, 15_000)
        assertEquals(90, e.scalePct)
        assertEquals(5.2, e.goalKph(), 1e-9)
        e.resumePlan()
        assertEquals(100, e.scalePct)
        assertEquals(0.2, e.trimKph, 1e-9)
        assertEquals(5.8, e.goalKph(), 1e-9)
    }

    @Test fun `a speed-up while trimming keeps the scale and the next trim carries on from it`() {
        val e = engine(t(3600, 6.0))
        e.heart(HIGH, 0)
        e.heart(HIGH, 15_000)
        e.heart(HIGH, 30_000)
        assertEquals(5.6, e.goalKph(), 1e-9)
        e.manual(5.7)
        assertEquals(100, e.scalePct)
        assertEquals(5.7, e.goalKph(), 1e-9)
        e.heart(HIGH, 45_000)
        assertEquals(5.5, e.goalKph(), 1e-9)
    }

    @Test fun `a walker with no age is worked out from 220 minus 40, said once`() {
        val e = engine(t(3600, 6.0), hrMax = 0)
        assertTrue(e.hrMaxAssumed)
        assertEquals(180, e.hrMax)
        assertEquals(99, e.zoneLoBpm)
        assertEquals(117, e.zoneHiBpm)
        e.heart(120, 0)
        assertEquals(ProgramEngine.HrNote.NO_AGE, e.hrNoteNow(0))
        assertNull(e.hrNoteNow(ProgramEngine.HR_NOTE_MS))
        // Lost and found again: not said a second time.
        e.heart(0, 40_000)
        assertFalse(e.hrOn)
        e.heart(110, 50_000)
        assertNull(e.hrNoteNow(50_000))
    }

    @Test fun `a level without a zone loads with the standard band`() {
        val p = (Program.parse("""
            {"id":"t","name":"Tiny",
             "levels":[{"id":"a","name":"A","paces":{"walk":5.0}}],
             "weeks":[{"week":1,"steps":[["work",600,"walk"]]}]}""") as Program.Parsed.Ok).program
        assertEquals(0.55, p.levels[0].zoneLo, 0.0)
        assertEquals(0.65, p.levels[0].zoneHi, 0.0)
    }

    @Test fun `a zone is both numbers and in order`() {
        val half = Program.parse("""
            {"id":"t","name":"Tiny",
             "levels":[{"id":"a","name":"A","paces":{"walk":5.0},"zone_lo":0.6}],
             "weeks":[{"week":1,"steps":[["work",600,"walk"]]}]}""")
        assertTrue(half is Program.Parsed.Bad)
        val upside = Program.parse("""
            {"id":"t","name":"Tiny",
             "levels":[{"id":"a","name":"A","paces":{"walk":5.0},"zone_lo":0.8,"zone_hi":0.7}],
             "weeks":[{"week":1,"steps":[["work",600,"walk"]]}]}""")
        assertTrue(upside is Program.Parsed.Bad)
    }

    @Test fun `every built-in level names its own zone`() {
        val text = java.io.File("src/main/assets/programs/builtin.json").readText()
        val loaded = Program.parseAll(text)
        assertEquals(emptyList<String>(), loaded.errors)
        val raw = org.json.JSONArray(text)
        for (i in 0 until raw.length()) {
            val levels = raw.getJSONObject(i).getJSONArray("levels")
            for (j in 0 until levels.length()) {
                val lv = levels.getJSONObject(j)
                assertTrue("${lv.getString("id")} has zone_lo", lv.has("zone_lo"))
                assertTrue("${lv.getString("id")} has zone_hi", lv.has("zone_hi"))
            }
        }
    }
}
