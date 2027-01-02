package dev.stride.hud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Fork (ernie/stride), EV14: GPX files read on the console. Fixtures are in src/test/resources/gpx. */
class GpxTest {
    private fun fixture(name: String): ByteArray =
        javaClass.getResource("/gpx/$name")!!.readBytes()

    /** 0.001 degrees of latitude along a meridian, by the same earth radius. */
    private val step = 6_371_000.0 * Math.toRadians(0.001)

    private fun trouble(expect: String, block: () -> Unit) {
        try { block(); fail("expected: $expect") } catch (t: Gpx.Trouble) { assertEquals(expect, t.message) }
    }

    private fun line(n: Int, degrees: Double): String =
        "<gpx><trk><trkseg>" +
            (0 until n).joinToString("") { "<trkpt lat=\"${43.6 + it * degrees}\" lon=\"-79.4\"></trkpt>" } +
            "</trkseg></trk></gpx>"

    @Test fun `track points are read in order, both segments joined, the waypoint left out`() {
        val raw = Gpx.points(String(fixture("open.gpx")))
        assertEquals(21, raw.size)
        assertEquals(43.600, raw.first().lat, 1e-9)
        assertEquals(43.620, raw.last().lat, 1e-9)
        assertEquals(120.0, raw[10].ele, 0.0)
        assertEquals(115.0, raw[11].ele, 0.0)
    }

    @Test fun `distance along the track is right to within a metre`() {
        val t = Gpx.read(fixture("open.gpx"))
        assertEquals(20 * step, t.distanceM, 1.0)
        assertEquals(10 * step, t.shape[10].m, 1.0)
        assertEquals(2223.9, t.distanceM, 0.05)
    }

    @Test fun `heights are read off by distance`() {
        val t = Gpx.read(fixture("open.gpx"))
        assertEquals(101.0, t.eleAt(step / 2), 0.01)
        assertEquals(117.5, t.eleAt(10.5 * step), 0.01)
        assertEquals(100.0, t.eleAt(-5.0), 0.0)
        assertEquals(70.0, t.eleAt(99_999.0), 0.0)
    }

    @Test fun `the hills follow the grade rules`() {
        // Up 2 m in 111.2 m is 1.8 %, to the half: 2.0. Down 5 m is 4.5 %, held at the deck's -3.
        // Chunks of the same grade are one segment, so the whole route is two.
        val t = Gpx.read(fixture("open.gpx"))
        assertEquals(2, t.segments.size)
        assertEquals(Route.Segment(0.0, 1111.9, 2.0), t.segments[0])
        assertEquals(Route.Segment(1111.9, 2223.9, -3.0), t.segments[1])
        assertEquals(22.0, Math.round(t.climbM).toDouble(), 0.0)
        assertFalse(t.loop)
    }

    @Test fun `no heights, flat`() {
        val t = Gpx.read(fixture("loop.gpx"))
        assertTrue(t.elevation.isEmpty())
        assertEquals(1, t.segments.size)
        assertEquals(0.0, t.segments[0].incline, 0.0)
        assertEquals(t.distanceM, t.segments[0].endM, 0.0)
    }

    @Test fun `about one point every ten metres`() {
        val t = Gpx.read(line(2001, 0.000009))
        assertTrue("${t.shape.size}", t.shape.size in 195..205)
        assertEquals(43.6, t.shape.first().lat, 1e-9)
        assertEquals(t.distanceM, t.shape.last().m, 0.1)
    }

    @Test fun `a long track is held to the cap, ends kept`() {
        val t = Gpx.read(line(40_001, 0.000009))
        assertTrue("${t.shape.size}", t.shape.size <= Gpx.MAX_POINTS)
        // Points a metre apart and a 13.4 m step keep one in fourteen: about 2860.
        assertTrue("${t.shape.size}", t.shape.size > 2500)
        assertEquals(0.0, t.shape.first().m, 0.0)
        assertEquals(t.distanceM, t.shape.last().m, 0.1)
    }

    @Test fun `an open route is mirrored on the way home, shape and heights too`() {
        val t = Gpx.read(fixture("open.gpx"))
        val r = Route.fromJson(Gpx.routeJson(t, "gpx-open", "Open", "open.gpx", 1L))!!
        assertFalse(r.loop)
        val b = r.outAndBack()
        assertEquals(2 * r.distanceM, b.distanceM, 1e-6)
        assertEquals(4, b.segments.size)
        assertEquals(3.0, b.segments[2].incline, 0.0)
        assertEquals(-2.0, b.segments[3].incline, 0.0)
        assertEquals(2 * r.distanceM, b.segments[3].endM, 1e-6)
        // The turning point is not walked twice.
        assertEquals(2 * r.shape!!.size - 1, b.shape!!.size)
        assertEquals(r.shape!!.first().lat, b.shape!!.last().lat, 0.0)
        assertEquals(2 * r.distanceM, b.shape!!.last().m, 0.1)
        assertEquals(r.shape!![19].lat, b.shape!![r.shape!!.size].lat, 0.0)
        assertEquals(100.0, b.elevation!!.last().ele, 0.0)
        assertEquals(2 * r.elevation!!.size - 1, b.elevation!!.size)
    }

    @Test fun `a loop is one lap and never mirrored`() {
        val t = Gpx.read(fixture("loop.gpx"))
        assertTrue(t.loop)
        val r = Route.fromJson(Gpx.routeJson(t, "gpx-loop", "Loop", "loop.gpx", 1L))!!
        assertTrue(r.loop)
        assertSame(r, r.outAndBack())
        assertEquals(t.distanceM, r.outAndBack().distanceM, 0.0)
    }

    @Test fun `a slopes-only route is still mirrored, whatever it says about loops`() {
        val o = org.json.JSONObject("""{"id":"ha-1","name":"Beach","loop":true,"segments":[[0,500,2],[500,900,-1]]}""")
        val r = Route.fromJson(o)!!
        assertFalse(r.loop)
        assertEquals(null, r.shape)
        assertEquals(1800.0, r.outAndBack().distanceM, 0.0)
    }

    @Test fun `what is stored reads back the same`() {
        val t = Gpx.read(fixture("open.gpx"))
        val o = Gpx.routeJson(t, "gpx-open", "Open", "open.gpx", 42L, area = "Toronto", libraryId = "open")
        assertEquals(21, o.getJSONArray("shape").length())
        assertEquals(21, o.getJSONArray("elevation").length())
        assertEquals("open", o.getString("library_id"))
        assertEquals(42L, o.getLong("added"))
        assertEquals(22, o.getInt("climb_m"))
        val r = Route.fromJson(o)!!
        assertEquals(t.segments, r.segments)
        assertEquals(2223.9, r.distanceM, 0.05)
    }

    @Test fun `files that cannot be walked are refused in plain words`() {
        trouble(Gpx.NOT_GPX) { Gpx.read(line(1, 0.001)) }
        trouble(Gpx.NOT_GPX) { Gpx.read(line(5, 0.0)) }
        trouble(Gpx.NOT_GPX) { Gpx.read("<html><body>not a route</body></html>") }
        trouble(Gpx.NOT_GPX) { Gpx.read("<gpx><wpt lat=\"43.6\" lon=\"-79.4\"/><wpt lat=\"43.7\" lon=\"-79.4\"/></gpx>") }
        val big = ByteArray(6 * 1024 * 1024) { ' '.code.toByte() }
        trouble(Gpx.TOO_LARGE) { Gpx.read(big) }
    }
}
