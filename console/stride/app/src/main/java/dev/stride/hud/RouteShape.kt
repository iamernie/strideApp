package dev.stride.hud

/**
 * Where the walker is on a route's map. Fork (ernie/stride), EV14.
 *
 * The page places the dot itself, in stride-route.js, from the metres the
 * session sends it; this is the same rule written once more where a unit test
 * can hold it still. If one changes, change the other.
 *
 * The shape is the track as the GPX gave it, one way, with metres along it.
 * The belt's metres become metres along that shape by one of three rules:
 *
 *  * one way: as they are, and the dot waits at the end once the walk is over;
 *  * there and back ([Route.outAndBack]): out to the end, then back the way it
 *    came, so at `length + x` the dot is where it was at `length - x`, and it
 *    waits at the start once home;
 *  * a loop: round again, the metres taken modulo the lap.
 */
object RouteShape {
    data class At(val lat: Double, val lon: Double, val m: Double)

    /** Metres along the one-way shape for [d] metres walked. */
    fun along(lengthM: Double, loop: Boolean, back: Boolean, d: Double): Double {
        if (lengthM <= 0.0 || d.isNaN() || d <= 0.0) return 0.0
        if (loop) return d % lengthM
        if (!back) return minOf(d, lengthM)
        if (d <= lengthM) return d
        return maxOf(0.0, 2 * lengthM - d)
    }

    /**
     * The point [d] metres into the walk: found by halving on the shape's
     * metres, then a straight line between the two points either side. Points
     * are about ten metres apart, so the line is never far from the road.
     */
    fun positionAt(shape: List<Route.ShapePoint>, lengthM: Double, loop: Boolean, back: Boolean, d: Double): At? {
        if (shape.isEmpty()) return null
        val m = along(lengthM, loop, back, d)
        if (m <= shape.first().m) return At(shape.first().lat, shape.first().lon, m)
        if (m >= shape.last().m) return At(shape.last().lat, shape.last().lon, m)
        var lo = 0
        var hi = shape.size - 1
        while (hi - lo > 1) {
            val mid = (lo + hi) ushr 1
            if (shape[mid].m <= m) lo = mid else hi = mid
        }
        val a = shape[lo]
        val b = shape[hi]
        val f = if (b.m > a.m) (m - a.m) / (b.m - a.m) else 0.0
        return At(a.lat + (b.lat - a.lat) * f, a.lon + (b.lon - a.lon) * f, m)
    }
}
