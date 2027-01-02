package dev.stride.hud

import org.json.JSONArray
import org.json.JSONObject

/**
 * A GPX file turned into a route the deck can walk. Fork (ernie/stride), EV14.
 *
 * Until now every route reached the console as slopes only, the track thrown
 * away before it arrived. A GPX from the route library keeps the track, so a
 * map can be drawn of it later (pass 5b), and the hills are worked out here on
 * the console.
 *
 * What is kept:
 *  * the shape: `[lat, lon, metres]`, thinned to about one point every
 *    [STEP_M] and never more than [MAX_POINTS], metres along the track;
 *  * the elevation: `[metres, ele]` at the same points, or nothing when the
 *    file has no heights;
 *  * the segments: `[start_m, end_m, grade]`, the same triples every other
 *    route has, so the deck walks it exactly as it walks one from Home
 *    Assistant or a code.
 *
 * The grade rules are written here because there was nothing to port: the
 * Home Assistant script only passes finished segments along, and the code
 * service makes its own on theidea.works. They are kept plain on purpose:
 *  * the track is cut into equal chunks of about [CHUNK_M] metres, so no
 *    stub of a chunk is left at the end to carry a silly grade;
 *  * a chunk's grade is its rise over its length, heights read off the
 *    elevation by distance, rounded to the nearest half percent (GPS heights
 *    are not worth more than that, and the deck moves in halves anyway);
 *  * clamped at [MIN_GRADE], the deck's floor, and at [MAX_GRADE], the same
 *    ceiling the code service is held to; the board's own limits clamp again
 *    at walk time, as for every route;
 *  * neighbours with the same grade are joined, so a flat park is one segment.
 *
 * The file is read with a small tag scanner rather than an XML parser. GPX is
 * a flat list of points, the scanner never resolves an entity or fetches
 * anything a file points at, and it reads the same on the console and in a
 * unit test, where Android's parser is a stub.
 */
object Gpx {
    /** Over this the file is refused before it is read. */
    const val MAX_BYTES = 5 * 1024 * 1024
    /** Roughly one kept point per this many metres of track. */
    const val STEP_M = 10.0
    /** Never more points than this in the stored shape. */
    const val MAX_POINTS = 3000
    /** Last point this close to the first: a loop, walked once per lap and never mirrored. */
    const val LOOP_M = 150.0
    /** About this long per grade chunk. */
    const val CHUNK_M = 100.0
    const val MIN_GRADE = -3.0
    const val MAX_GRADE = 40.0
    /** Shorter than this there is nothing to walk; the code service draws the same line. */
    const val MIN_LENGTH_M = 200.0

    const val TOO_LARGE = "file too large"
    const val NOT_GPX = "not a usable GPX"

    /** What went wrong, in words for the screen. */
    class Trouble(message: String) : Exception(message)

    /** A point as the file has it. [ele] is NaN when the file gave none. */
    data class Raw(val lat: Double, val lon: Double, val ele: Double)

    /** A file, read and reduced. */
    data class Track(
        val shape: List<Route.ShapePoint>,
        val elevation: List<Route.ElePoint>,
        val distanceM: Double,
        val loop: Boolean,
        val segments: List<Route.Segment>,
        val climbM: Double,
    ) {
        /** The height at a distance along the track, or NaN without heights. */
        fun eleAt(m: Double): Double = Gpx.eleAt(elevation, m)
    }

    /** Read a whole file. Throws [Trouble] with [TOO_LARGE] or [NOT_GPX]. */
    fun read(bytes: ByteArray): Track {
        if (bytes.size > MAX_BYTES) throw Trouble(TOO_LARGE)
        return read(String(bytes, Charsets.UTF_8))
    }

    fun read(text: String): Track {
        if (text.length > MAX_BYTES) throw Trouble(TOO_LARGE)
        val raw = points(text)
        if (raw.size < 2) throw Trouble(NOT_GPX)
        val along = cumulative(raw)
        val total = along.last()
        if (total < MIN_LENGTH_M) throw Trouble(NOT_GPX)
        val keep = thin(along)
        val shape = keep.map { Route.ShapePoint(raw[it].lat, raw[it].lon, along[it]) }
        // Heights only when most of the points have one: a file with a few is
        // a file whose heights cannot be trusted to mean the ground.
        val withEle = keep.filter { !raw[it].ele.isNaN() }
        val elevation = if (withEle.size * 2 >= keep.size && withEle.size >= 2)
            withEle.map { Route.ElePoint(along[it], raw[it].ele) } else emptyList()
        val segs = segments(elevation, total)
        val climb = segs.sumOf { maxOf(0.0, it.incline) * (it.endM - it.startM) / 100.0 }
        val loop = haversine(raw.first(), raw.last()) <= LOOP_M
        return Track(shape, elevation, segs.last().endM, loop, segs, climb)
    }

    /* ---- the file ---------------------------------------------------------- */

    private val TAG = Regex("<(/?)([A-Za-z_][\\w.:-]*)([^>]*)>")
    private val COMMENT = Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL)
    private val CDATA = Regex("<!\\[CDATA\\[.*?]]>", RegexOption.DOT_MATCHES_ALL)

    private fun attr(attrs: String, name: String): Double =
        Regex("(?:^|\\s)$name\\s*=\\s*[\"']([^\"']*)[\"']").find(attrs)?.groupValues?.get(1)?.trim()
            ?.toDoubleOrNull() ?: Double.NaN

    /**
     * Track points in file order, every `trkseg` of every `trk` run together.
     * Waypoints and route points are not the track and are left out. A point
     * with no usable position is skipped rather than failing the file.
     */
    fun points(text: String): List<Raw> {
        val clean = CDATA.replace(COMMENT.replace(text, ""), "")
        val out = ArrayList<Raw>()
        var inTrk = false
        var lat = Double.NaN
        var lon = Double.NaN
        var ele = Double.NaN
        var open = false
        for (m in TAG.findAll(clean)) {
            val closing = m.groupValues[1] == "/"
            val name = m.groupValues[2].substringAfterLast(':').lowercase()
            val attrs = m.groupValues[3]
            when (name) {
                "trk" -> inTrk = !closing && !attrs.endsWith("/")
                "trkpt" -> if (!closing && inTrk) {
                    lat = attr(attrs, "lat"); lon = attr(attrs, "lon"); ele = Double.NaN
                    if (attrs.trimEnd().endsWith("/")) add(out, lat, lon, ele) else open = true
                } else if (closing && open) {
                    add(out, lat, lon, ele)
                    open = false
                }
                "ele" -> if (!closing && open) {
                    val from = m.range.last + 1
                    val to = clean.indexOf('<', from).let { if (it < 0) clean.length else it }
                    ele = clean.substring(from, to).trim().toDoubleOrNull() ?: Double.NaN
                }
            }
        }
        return out
    }

    private fun add(out: MutableList<Raw>, lat: Double, lon: Double, ele: Double) {
        if (lat.isNaN() || lon.isNaN() || Math.abs(lat) > 90 || Math.abs(lon) > 180) return
        out.add(Raw(lat, lon, if (ele.isNaN() || ele < -500 || ele > 9000) Double.NaN else ele))
    }

    /* ---- distance ---------------------------------------------------------- */

    private const val EARTH_M = 6_371_000.0

    fun haversine(a: Raw, b: Raw): Double = haversine(a.lat, a.lon, b.lat, b.lon)

    fun haversine(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val p1 = Math.toRadians(lat1)
        val p2 = Math.toRadians(lat2)
        val dp = p2 - p1
        val dl = Math.toRadians(lon2 - lon1)
        val h = Math.sin(dp / 2).let { it * it } +
                Math.cos(p1) * Math.cos(p2) * Math.sin(dl / 2).let { it * it }
        return 2 * EARTH_M * Math.atan2(Math.sqrt(h), Math.sqrt(1 - h))
    }

    /** Metres along the track at every point, the first at 0. */
    fun cumulative(raw: List<Raw>): DoubleArray {
        val out = DoubleArray(raw.size)
        for (i in 1 until raw.size) out[i] = out[i - 1] + haversine(raw[i - 1], raw[i])
        return out
    }

    /**
     * The indices worth keeping: the first, then the next point at least
     * [STEP_M] further on, and always the last. A long track gets a wider step
     * so it stays under [MAX_POINTS]. Distances stay the true ones along the
     * whole track, so thinning never shortens a route.
     */
    fun thin(along: DoubleArray): List<Int> {
        val total = along.last()
        var step = STEP_M
        if (total / step + 2 > MAX_POINTS) step = total / (MAX_POINTS - 2)
        val out = ArrayList<Int>()
        var last = Double.NEGATIVE_INFINITY
        for (i in along.indices) {
            if (i == 0 || along[i] - last >= step) { out.add(i); last = along[i] }
        }
        if (out.last() != along.size - 1) out.add(along.size - 1)
        return out
    }

    /** The height at [m] metres, by straight lines between the kept points; NaN without heights. */
    fun eleAt(elevation: List<Route.ElePoint>, m: Double): Double {
        if (elevation.isEmpty()) return Double.NaN
        if (m <= elevation.first().m) return elevation.first().ele
        if (m >= elevation.last().m) return elevation.last().ele
        var lo = 0
        var hi = elevation.size - 1
        while (hi - lo > 1) { val mid = (lo + hi) / 2; if (elevation[mid].m <= m) lo = mid else hi = mid }
        val a = elevation[lo]
        val b = elevation[hi]
        if (b.m <= a.m) return a.ele
        return a.ele + (b.ele - a.ele) * (m - a.m) / (b.m - a.m)
    }

    /* ---- the hills --------------------------------------------------------- */

    private fun tenth(v: Double): Double = Math.round(v * 10) / 10.0

    /** See the class comment for the rules. Without heights the route is flat. */
    fun segments(elevation: List<Route.ElePoint>, total: Double): List<Route.Segment> {
        val n = maxOf(1, Math.round(total / CHUNK_M).toInt())
        val out = ArrayList<Route.Segment>()
        var start = 0.0
        for (i in 0 until n) {
            val a = total * i / n
            val b = if (i == n - 1) total else total * (i + 1) / n
            val end = tenth(b)
            val grade = if (elevation.isEmpty()) 0.0 else {
                val g = (eleAt(elevation, b) - eleAt(elevation, a)) / (b - a) * 100.0
                (Math.round(g * 2) / 2.0).coerceIn(MIN_GRADE, MAX_GRADE)
            }
            val prev = out.lastOrNull()
            if (prev != null && prev.incline == grade) out[out.size - 1] = prev.copy(endM = end)
            else if (end > start) out.add(Route.Segment(start, end, grade))
            start = end
        }
        return out
    }

    /* ---- stored ------------------------------------------------------------ */

    private fun six(v: Double): Double = Math.round(v * 1e6) / 1e6

    /**
     * The route as [Routes] keeps it on disk: the fields every route has, and
     * the shape, the elevation, `loop`, where it came from and when.
     */
    fun routeJson(track: Track, id: String, name: String, file: String, addedMs: Long,
                  area: String = "", libraryId: String = ""): JSONObject {
        val segs = JSONArray()
        track.segments.forEach { segs.put(JSONArray().put(it.startM).put(it.endM).put(it.incline)) }
        val shape = JSONArray()
        track.shape.forEach { shape.put(JSONArray().put(six(it.lat)).put(six(it.lon)).put(tenth(it.m))) }
        val ele = JSONArray()
        track.elevation.forEach { ele.put(JSONArray().put(tenth(it.m)).put(tenth(it.ele))) }
        return JSONObject()
            .put("id", id)
            .put("name", name)
            .put("source", "gpx")
            .put("library_id", libraryId)
            .put("area", area)
            .put("file", file)
            .put("added", addedMs)
            .put("loop", track.loop)
            .put("distance_m", track.distanceM)
            .put("climb_m", Math.round(track.climbM))
            .put("segments", segs)
            .put("shape", shape)
            .put("elevation", ele)
    }
}
