package dev.stride.hud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Fork (ernie/stride), EV9: the program format and the six built-ins. See Program. */
class ProgramTest {

    private val builtins: Program.Loaded by lazy {
        Program.parseAll(File("src/main/assets/programs/builtin.json").readText())
    }

    private fun one(json: String): Program =
        (Program.parse(json) as? Program.Parsed.Ok)?.program
            ?: throw AssertionError("did not parse: ${Program.parse(json)}")

    private fun bad(json: String): String =
        (Program.parse(json) as? Program.Parsed.Bad)?.why
            ?: throw AssertionError("parsed, but should not have")

    /** A small program with one level; [weeks] is the JSON of the weeks array. */
    private fun tiny(weeks: String, wrap: String = "") = """
        {"id":"t","name":"Tiny","maxKph":9.0,
         "levels":[{"id":"a","name":"A","paces":{"walk":5.0,"jog":8.0},"grades":{"flat":0,"up":4},"maxKph":9.0}],
         $wrap
         "weeks":$weeks}"""

    @Test fun `all six built-ins parse with no errors`() {
        assertEquals(emptyList<String>(), builtins.errors)
        assertEquals(listOf("c25k", "10k", "hills", "steady30", "firststeps", "speedwalk"),
            builtins.programs.map { it.id })
    }

    @Test fun `every built-in session stays inside 4_8 to 11_5 kph and 0 to 12 percent`() {
        for (p in builtins.programs) for (lv in p.levels) for (w in p.weeks)
            for (d in 1..w.sessions.size) {
                val steps = p.session(lv.id, w.week, d)
                assertNotNull("${p.id} ${lv.id} w${w.week} d$d", steps)
                for (s in steps!!) {
                    assertTrue("${p.id} ${s.kph} kph", s.kph in 4.8..11.5)
                    assertTrue("${p.id} ${s.kph} inside the board", s.kph in 1.61..19.31)
                    assertTrue("${p.id} ${s.grade} %", s.grade in 0.0..12.0)
                }
            }
    }

    @Test fun `the built-ins have the weeks and days the design lists`() {
        val shape = builtins.programs.associate { p -> p.id to p.weeks.map { it.sessions.size } }
        assertEquals(List(9) { 3 }, shape["c25k"])
        assertEquals(List(8) { 3 }, shape["10k"])
        assertEquals(List(6) { 3 }, shape["hills"])
        assertEquals(listOf(7), shape["steady30"])
        assertEquals(List(4) { 3 }, shape["firststeps"])
        assertEquals(List(6) { 3 }, shape["speedwalk"])
    }

    @Test fun `hill walk beginner week 1 is warm-up, five hill pairs, cool-down`() {
        val hills = builtins.programs.first { it.id == "hills" }
        val s = hills.session("beginner", 1, 1)!!
        assertEquals(12, s.size)
        assertEquals(Program.Step(Program.Kind.WARMUP, "Warm-up", 300.0, 0.0, 4.8, 0.0), s.first())
        assertEquals(Program.Step(Program.Kind.WORK, "Work", 120.0, 0.0, 5.0, 3.0), s[1])
        assertEquals(Program.Step(Program.Kind.REST, "Rest", 120.0, 0.0, 5.0, 0.0), s[2])
        assertEquals(Program.Kind.COOLDOWN, s.last().kind)
    }

    @Test fun `pace and grade names resolve per level`() {
        val hills = builtins.programs.first { it.id == "hills" }
        assertEquals(6.0, hills.session("beginner", 3, 1)!![2].grade, 0.0)
        assertEquals(11.0, hills.session("advanced", 3, 1)!![2].grade, 0.0)
        assertEquals(6.0, hills.session("advanced", 3, 1)!![2].kph, 0.0)
    }

    @Test fun `heart-rate ranges are stored`() {
        val hills = builtins.programs.first { it.id == "hills" }
        val s = hills.session("intermediate", 5, 2)!![1]
        assertEquals(0.65, s.hrLo, 0.0)
        assertEquals(0.80, s.hrHi, 0.0)
        assertEquals("easy", hills.hrFloorPace)
    }

    @Test fun `the 10K builder ends with a 10 km distance step`() {
        val tenK = builtins.programs.first { it.id == "10k" }
        val s = tenK.session("standard", 8, 3)!!
        val run = s[1]
        assertTrue(run.byDistance)
        assertEquals(10_000.0, run.metres, 0.0)
        assertEquals(0.0, run.sec, 0.0)
        assertEquals("10 km", run.label)
    }

    @Test fun `shorthand and object steps expand the same`() {
        val a = one(tiny("""[{"week":1,"steps":[["work",60,"jog","up"]]}]"""))
        val b = one(tiny("""[{"week":1,"steps":[{"kind":"work","sec":60,"pace":"jog","grade":"up"}]}]"""))
        assertEquals(a.session("a", 1, 1), b.session("a", 1, 1))
        assertEquals(Program.Step(Program.Kind.WORK, "Work", 60.0, 0.0, 8.0, 4.0), a.session("a", 1, 1)!![0])
    }

    @Test fun `a step may give kph and a grade as numbers`() {
        val p = one(tiny("""[{"week":1,"steps":[{"kind":"rest","label":"Easy","m":400,"kph":6.2,"grade":2}]}]"""))
        assertEquals(Program.Step(Program.Kind.REST, "Easy", 0.0, 400.0, 6.2, 2.0), p.session("a", 1, 1)!![0])
    }

    @Test fun `repeat unrolls its block in order`() {
        val p = one(tiny("""[{"week":1,"steps":[{"repeat":3,"steps":[["work",60,"jog"],["rest",90,"walk"]]}]}]"""))
        val s = p.session("a", 1, 1)!!
        assertEquals(6, s.size)
        assertEquals(listOf(8.0, 5.0, 8.0, 5.0, 8.0, 5.0), s.map { it.kph })
    }

    @Test fun `days repeats one session and sessions gives each day its own`() {
        val p = one(tiny("""[{"week":1,"days":3,"steps":[["work",60,"jog"]]},
                           {"week":2,"sessions":[[["work",60,"jog"]],[["rest",120,"walk"]]]}]"""))
        assertEquals(3, p.week(1)!!.sessions.size)
        assertEquals(p.session("a", 1, 1), p.session("a", 1, 3))
        assertEquals(120.0, p.session("a", 2, 2)!![0].sec, 0.0)
        assertNull(p.session("a", 2, 3))
    }

    @Test fun `wrap goes round every session`() {
        val p = one(tiny("""[{"week":1,"days":2,"steps":[["work",60,"jog"]]}]""",
            """"wrap":{"before":[["warmup",300,"walk"]],"after":[["cooldown",200,"walk"]]},"""))
        for (d in 1..2) assertEquals(listOf(Program.Kind.WARMUP, Program.Kind.WORK, Program.Kind.COOLDOWN),
            p.session("a", 1, d)!!.map { it.kind })
    }

    @Test fun `no such level, week or day is null`() {
        val p = one(tiny("""[{"week":1,"steps":[["work",60,"jog"]]}]"""))
        assertNull(p.session("z", 1, 1))
        assertNull(p.session("a", 2, 1))
        assertNull(p.session("a", 1, 2))
    }

    @Test fun `malformed programs are errors, never crashes`() {
        bad("not json")
        bad("""{"id":"t","name":"T","weeks":[]}""")
        bad(tiny("[]"))
        bad(tiny("""[{"week":1,"steps":[["sprint",60,"jog"]]}]"""))
        bad(tiny("""[{"week":1,"steps":[["work",60,"crawl"]]}]"""))
        bad(tiny("""[{"week":1,"steps":[["work",60,"jog","steep"]]}]"""))
        bad(tiny("""[{"week":1,"steps":[["work","sixty","jog"]]}]"""))
        bad(tiny("""[{"week":1,"steps":[["work",60]]}]"""))
        bad(tiny("""[{"week":1,"steps":[{"kind":"work","sec":60,"m":400,"pace":"jog"}]}]"""))
        bad(tiny("""[{"week":1,"steps":[{"kind":"work","pace":"jog"}]}]"""))
        bad(tiny("""[{"week":1,"steps":[["work",60,"jog","up",[0.9,0.6]]]}]"""))
        bad(tiny("""[{"week":1,"steps":[{"repeat":0,"steps":[["work",60,"jog"]]}]}]"""))
        bad(tiny("""[{"week":1,"steps":[{"repeat":2,"steps":[]}]}]"""))
        bad(tiny("""[{"week":1,"steps":[]}]"""))
        bad(tiny("""[{"week":1,"steps":[["work",60,12.0]]}]"""))
        bad(tiny("""[{"week":1,"steps":[["work",60,"jog"]]},{"week":1,"steps":[["work",60,"jog"]]}]"""))
        bad(tiny("""[{"week":1,"days":9,"steps":[["work",60,"jog"]]}]"""))
        bad(tiny("""[{"days":1,"steps":[["work",60,"jog"]]}]"""))
        bad(tiny("""[{"week":1,"steps":"work"}]"""))
    }

    @Test fun `a pace above the level's maxKph is refused`() {
        val why = bad(tiny("""[{"week":1,"steps":[["work",60,9.5]]}]"""))
        assertTrue(why, why.contains("maxKph"))
    }

    @Test fun `one bad program in a file leaves the rest`() {
        val good = tiny("""[{"week":1,"steps":[["work",60,"jog"]]}]""")
        val loaded = Program.parseAll("[$good, {\"id\":\"x\"}, 7]")
        assertEquals(listOf("t"), loaded.programs.map { it.id })
        assertEquals(2, loaded.errors.size)
        assertTrue(Program.parseAll("{}").programs.isEmpty())
    }
}
