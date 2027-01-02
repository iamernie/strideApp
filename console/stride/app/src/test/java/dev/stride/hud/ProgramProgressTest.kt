package dev.stride.hud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fork (ernie/stride), EV10: where a walker is in a program. See ProgramProgress. */
class ProgramProgressTest {

    /** Two weeks: three days, then two. */
    private val order = listOf(1 to 1, 1 to 2, 1 to 3, 2 to 1, 2 to 2)
    private val start = ProgramProgress.start(order)

    @Test fun `the order runs day by day, then week by week`() {
        val p = (Program.parse("""
            {"id":"t","name":"T","levels":[{"id":"a","name":"A","paces":{"w":5.0}}],
             "weeks":[{"week":1,"days":3,"steps":[["work",60,"w"]]},
                      {"week":2,"sessions":[[["work",60,"w"]],[["work",60,"w"]]]}]}""")
            as Program.Parsed.Ok).program
        assertEquals(order, ProgramProgress.order(p))
        assertEquals(ProgramProgress.Spot(1, 1), start)
    }

    @Test fun `a finished session moves to the next day`() {
        val s = ProgramProgress.finish(start, order, 1, 1)
        assertEquals(ProgramProgress.Spot(1, 2, listOf(1 to 1)), s)
    }

    @Test fun `the last day of a week moves to day 1 of the next week`() {
        val s = ProgramProgress.finish(ProgramProgress.Spot(1, 3), order, 1, 3)
        assertEquals(2, s.week)
        assertEquals(1, s.day)
    }

    @Test fun `after the last session it stays there and the program is complete`() {
        val s = ProgramProgress.finish(ProgramProgress.Spot(2, 2), order, 2, 2)
        assertEquals(ProgramProgress.Spot(2, 2, listOf(2 to 2)), s)
        assertTrue(ProgramProgress.complete(s, order))
        assertFalse(ProgramProgress.complete(ProgramProgress.Spot(2, 2), order))
    }

    @Test fun `an earlier session walked again is marked but never moves the position back`() {
        val s = ProgramProgress.finish(ProgramProgress.Spot(2, 1, listOf(1 to 1)), order, 1, 2)
        assertEquals(ProgramProgress.Spot(2, 1, listOf(1 to 1, 1 to 2)), s)
    }

    @Test fun `a session ended early changes nothing, because finish is never called`() {
        // MainActivity calls finish only when the program's last step ran out.
        // Ending early is the absence of that call: the stored spot is the same one.
        val all = ProgramProgress.write(null, "sam", "hills", "beginner", ProgramProgress.Spot(1, 2, listOf(1 to 1)))
        assertEquals(ProgramProgress.Spot(1, 2, listOf(1 to 1)), ProgramProgress.read(all, "sam", "hills", "beginner"))
    }

    @Test fun `finishing the same session twice marks it once`() {
        val once = ProgramProgress.finish(start, order, 1, 1)
        val twice = ProgramProgress.finish(once, order, 1, 1)
        assertEquals(listOf(1 to 1), twice.done)
        assertEquals(ProgramProgress.Spot(1, 2, listOf(1 to 1)), twice)
    }

    @Test fun `a skip moves on without marking done`() {
        val s = ProgramProgress.skip(ProgramProgress.Spot(1, 3), order)
        assertEquals(ProgramProgress.Spot(2, 1), s)
        assertTrue(s.done.isEmpty())
    }

    @Test fun `a skip never goes past the last session`() {
        val s = ProgramProgress.skip(ProgramProgress.Spot(2, 2), order)
        assertEquals(ProgramProgress.Spot(2, 2), s)
        assertFalse(ProgramProgress.complete(s, order))
    }

    @Test fun `a Guest is never read and never written`() {
        val all = ProgramProgress.write(null, "sam", "hills", "beginner", ProgramProgress.Spot(1, 2))
        assertEquals(all, ProgramProgress.write(all, "", "hills", "beginner", ProgramProgress.Spot(2, 2)))
        assertNull(ProgramProgress.read(all, "", "hills", "beginner"))
    }

    @Test fun `progress is kept per walker, program and level`() {
        var all = ProgramProgress.write(null, "sam", "hills", "beginner", ProgramProgress.Spot(1, 2, listOf(1 to 1)))
        all = ProgramProgress.write(all, "sam", "hills", "advanced", ProgramProgress.Spot(3, 1))
        all = ProgramProgress.write(all, "alex", "hills", "beginner", ProgramProgress.Spot(2, 2))
        assertEquals(ProgramProgress.Spot(1, 2, listOf(1 to 1)), ProgramProgress.read(all, "sam", "hills", "beginner"))
        assertEquals(ProgramProgress.Spot(3, 1), ProgramProgress.read(all, "sam", "hills", "advanced"))
        assertEquals(ProgramProgress.Spot(2, 2), ProgramProgress.read(all, "alex", "hills", "beginner"))
        assertNull(ProgramProgress.read(all, "alex", "c25k", "beginner"))
    }

    @Test fun `malformed stored JSON loads as nothing stored`() {
        assertNull(ProgramProgress.read("not json", "sam", "hills", "beginner"))
        assertNull(ProgramProgress.read("""{"sam":"oops"}""", "sam", "hills", "beginner"))
        assertNull(ProgramProgress.read("""{"sam":{"hills":{"beginner":{"week":"x","day":1}}}}""", "sam", "hills", "beginner"))
        assertNull(ProgramProgress.read(null, "sam", "hills", "beginner"))
        // A bad done list keeps the position and drops what it cannot read.
        assertEquals(ProgramProgress.Spot(1, 2),
            ProgramProgress.read("""{"sam":{"hills":{"beginner":{"week":1,"day":2,"done":[7,[1]]}}}}""", "sam", "hills", "beginner"))
        // And writing over it starts a clean store rather than failing.
        val all = ProgramProgress.write("not json", "sam", "hills", "beginner", ProgramProgress.Spot(1, 1))
        assertEquals(ProgramProgress.Spot(1, 1), ProgramProgress.read(all, "sam", "hills", "beginner"))
    }

    @Test fun `a stored position the program no longer has goes back to the start`() {
        val s = ProgramProgress.fit(ProgramProgress.Spot(9, 4, listOf(1 to 1, 9 to 1)), order)
        assertEquals(ProgramProgress.Spot(1, 1, listOf(1 to 1)), s)
    }

    @Test fun `the bridge answer carries the complete flag`() {
        val o = org.json.JSONObject(ProgramProgress.json(ProgramProgress.Spot(2, 2, listOf(2 to 2)), order))
        assertEquals(2, o.getInt("week"))
        assertEquals(2, o.getInt("day"))
        assertEquals("[[2,2]]", o.getJSONArray("done").toString())
        assertTrue(o.getBoolean("complete"))
    }
}
