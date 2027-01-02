package dev.stride.hud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Fork (ernie/stride), EV14: where the dot goes on the route map. See RouteShape, and stride-route.js which does the same. */
class RouteShapeTest {
    /** Three points 100 m apart going north, then 50 m going east. 250 m long. */
    private val shape = listOf(
        Route.ShapePoint(43.0, -79.0, 0.0),
        Route.ShapePoint(43.1, -79.0, 100.0),
        Route.ShapePoint(43.2, -79.0, 200.0),
        Route.ShapePoint(43.2, -78.9, 250.0),
    )
    private val len = 250.0

    private fun at(d: Double, loop: Boolean = false, back: Boolean = false) =
        RouteShape.positionAt(shape, len, loop, back, d)!!

    @Test fun `a point on the shape is that point`() {
        val p = at(100.0)
        assertEquals(43.1, p.lat, 1e-9)
        assertEquals(-79.0, p.lon, 1e-9)
    }

    @Test fun `between two points it is the straight line between them`() {
        val p = at(125.0)
        assertEquals(43.125, p.lat, 1e-9)
        assertEquals(-79.0, p.lon, 1e-9)
        val q = at(230.0)
        assertEquals(43.2, q.lat, 1e-9)
        assertEquals(-78.94, q.lon, 1e-9)
        assertEquals(230.0, q.m, 1e-9)
    }

    @Test fun `there and back, length plus x is where length minus x was`() {
        for (x in listOf(10.0, 60.0, 125.0, 249.0)) {
            val out = at(len - x, back = true)
            val home = at(len + x, back = true)
            assertEquals(out.lat, home.lat, 1e-9)
            assertEquals(out.lon, home.lon, 1e-9)
        }
        assertEquals(len, at(len, back = true).m, 1e-9)
    }

    @Test fun `a loop starts its lap again`() {
        val p = at(len + 125.0, loop = true)
        assertEquals(125.0, p.m, 1e-9)
        assertEquals(43.125, p.lat, 1e-9)
        assertEquals(50.0, at(3 * len + 50.0, loop = true).m, 1e-9)
        // A loop is never turned round, even when asked.
        assertEquals(10.0, at(len + 10.0, loop = true, back = true).m, 1e-9)
    }

    @Test fun `beyond the end the dot waits at the end, or at home`() {
        val oneWay = at(len + 40.0)
        assertEquals(43.2, oneWay.lat, 1e-9)
        assertEquals(-78.9, oneWay.lon, 1e-9)
        val home = at(2 * len + 40.0, back = true)
        assertEquals(43.0, home.lat, 1e-9)
        assertEquals(-79.0, home.lon, 1e-9)
    }

    @Test fun `before the start, or with no metres, it is the start`() {
        assertEquals(43.0, at(-5.0).lat, 1e-9)
        assertEquals(0.0, at(Double.NaN).m, 0.0)
        assertEquals(0.0, RouteShape.along(0.0, false, false, 100.0), 0.0)
        assertNull(RouteShape.positionAt(emptyList(), len, false, false, 10.0))
    }
}
