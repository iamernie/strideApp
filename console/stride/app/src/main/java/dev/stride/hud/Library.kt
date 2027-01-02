package dev.stride.hud

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import javax.net.ssl.SSLException

/**
 * The route library: an index file and GPX files beside it, on a plain web
 * server (the owner's Forgejo to begin with). Fork (ernie/stride), EV14.
 *
 * The console asks for two things and sends nothing about itself or anyone
 * on it: the index, when somebody opens BROWSE, and one GPX, when they press
 * GET. What comes back is read as if a stranger wrote it, because one may
 * have: the numbers go on to tilt the deck. The GPX goes through [Gpx] and is
 * kept by [Routes] like any other route.
 *
 * The index:
 * ```
 * {"license": "...",
 *  "routes": [{"id", "name", "area", "desc", "distance_m", "climb_m",
 *              "file", "bytes", "points"}]}
 * ```
 * `file` is a path next to the index. A file on another host, or under
 * another scheme or port, is refused ([join]): an index is trusted to name
 * its own files, not to send the console anywhere else.
 *
 * The clock. RouteCodes meets the console's wrong clock as a failed secure
 * connection (the board boots believing it is 2009 until the network time
 * arrives): network_security_config.xml gives theidea.works a root it can
 * check, and a failure is caught as SSLException and put in words. The same
 * catch is here. The library is plain HTTP on the house network for now,
 * which that config already allows and where the clock does not matter; a
 * later https address that fails on the clock reads as [NO_NETWORK], and the
 * cached index still answers. The owner's library sits on his Forgejo and is
 * reached over https at its public address; the treadmill's network cannot
 * reach the Forgejo's LAN address, and the public address is the one every
 * console will share. The owner's library sits on his Forgejo and is
 * reached over https at its public address; the treadmill's network cannot
 * reach the Forgejo's LAN address, and the public address is the one every
 * console will share.
 *
 * The errors the page shows are exactly [NO_NETWORK], [NOT_FOUND],
 * [Gpx.TOO_LARGE] and [Gpx.NOT_GPX], and [BAD_INDEX] for an index that is
 * not one.
 */
object Library {
    const val DEFAULT_URL = "https://git.ernieverse.net/ernie/stride-routes/raw/branch/main/index.json"

    const val NO_NETWORK = "no network"
    const val NOT_FOUND = "route not found"
    const val BAD_INDEX = "the library index is damaged"

    private const val MAX_INDEX_BYTES = 1_000_000
    private const val MAX_ROUTES = 500
    private val ID = Regex("[A-Za-z0-9_-]{1,64}")

    /** What went wrong, in words for the screen. */
    class Trouble(message: String) : Exception(message)

    /** One route as the index lists it. */
    data class Entry(
        val id: String, val name: String, val area: String, val desc: String,
        val distanceM: Double, val climbM: Double, val file: String, val bytes: Long, val points: Int,
    ) {
        fun json(): JSONObject = JSONObject()
            .put("id", id).put("name", name).put("area", area).put("desc", desc)
            .put("distance_m", distanceM).put("climb_m", climbM)
            .put("file", file).put("bytes", bytes).put("points", points)
    }

    data class Index(val license: String, val routes: List<Entry>, val stale: Boolean)

    /** Gets a URL's body, no more than [max] bytes. Throws [Trouble]. Swapped for a fake in tests. */
    fun interface Fetch {
        fun get(url: String, max: Int): ByteArray
    }

    /**
     * The address of [file] next to the index at [indexUrl], or null when it
     * would leave the index's own scheme, host and port.
     */
    fun join(indexUrl: String, file: String): String? = try {
        val base = URI(indexUrl.trim())
        val to = base.resolve(file.trim())
        val same = base.scheme != null && base.host != null &&
            base.scheme.equals(to.scheme, ignoreCase = true) &&
            base.host.equals(to.host, ignoreCase = true) &&
            port(base) == port(to)
        if (same && file.isNotBlank()) to.toString() else null
    } catch (e: Exception) {
        null
    }

    private fun port(u: URI): Int =
        if (u.port >= 0) u.port else when (u.scheme?.lowercase()) { "https" -> 443; "http" -> 80; else -> -1 }

    private fun text(o: JSONObject, key: String, max: Int): String =
        o.optString(key).filter { !it.isISOControl() }.trim().take(max)

    /** An index body, rebuilt from checked values, or null. Bad entries are dropped, not fatal. */
    fun parseIndex(body: String, stale: Boolean = false): Index? = try {
        val o = JSONObject(body)
        val arr = o.getJSONArray("routes")
        val out = ArrayList<Entry>()
        for (i in 0 until minOf(arr.length(), MAX_ROUTES)) {
            val r = arr.optJSONObject(i) ?: continue
            val id = r.optString("id")
            val file = text(r, "file", 200)
            if (!ID.matches(id) || file.isEmpty() || out.any { it.id == id }) continue
            out.add(Entry(id, text(r, "name", 60).ifEmpty { id }, text(r, "area", 60), text(r, "desc", 200),
                r.optDouble("distance_m", 0.0).takeIf { it.isFinite() && it >= 0 } ?: 0.0,
                r.optDouble("climb_m", 0.0).takeIf { it.isFinite() && it >= 0 } ?: 0.0,
                file, r.optLong("bytes", 0L), r.optInt("points", 0)))
        }
        Index(text(o, "license", 300), out, stale)
    } catch (e: JSONException) {
        null
    }

    /**
     * The index: fresh when the network answers, and kept in [cache] for the
     * next time it does not. A cached copy is only used for the same address,
     * and comes back with `stale` set, so the page can say it may be old.
     */
    fun index(url: String, fetch: Fetch, cache: File?): Index {
        try {
            val body = String(fetch.get(url, MAX_INDEX_BYTES), Charsets.UTF_8)
            val ix = parseIndex(body) ?: throw Trouble(BAD_INDEX)
            try { cache?.writeText(JSONObject().put("url", url).put("body", body).toString()) } catch (e: Exception) {}
            return ix
        } catch (t: Trouble) {
            // A missing index is a server that is not serving the library,
            // which to the walker is the same as no network.
            if (t.message != NO_NETWORK && t.message != NOT_FOUND) throw t
            val kept = try {
                cache?.takeIf { it.exists() }?.let { JSONObject(it.readText()) }
            } catch (e: Exception) { null }
            if (kept != null && kept.optString("url") == url) parseIndex(kept.optString("body"), stale = true)?.let { return it }
            throw Trouble(NO_NETWORK)
        }
    }

    /**
     * One route from the library, read and ready for [Routes.addGpx]. The id
     * it is kept under is `gpx-` and the library's own id, so getting it again
     * replaces it rather than adding a second copy.
     */
    fun route(url: String, id: String, fetch: Fetch, cache: File?, addedMs: Long): JSONObject {
        val e = index(url, fetch, cache).routes.firstOrNull { it.id == id } ?: throw Trouble(NOT_FOUND)
        if (e.bytes > Gpx.MAX_BYTES) throw Trouble(Gpx.TOO_LARGE)
        val where = join(url, e.file) ?: throw Trouble(NOT_FOUND)
        val bytes = fetch.get(where, Gpx.MAX_BYTES)
        if (bytes.size > Gpx.MAX_BYTES) throw Trouble(Gpx.TOO_LARGE)
        val track = try { Gpx.read(bytes) } catch (t: Gpx.Trouble) { throw Trouble(t.message ?: Gpx.NOT_GPX) }
        return Gpx.routeJson(track, "gpx-" + e.id, e.name, e.file.substringAfterLast('/'), addedMs,
                             area = e.area, libraryId = e.id)
    }

    /** The index as the page gets it, each route marked when it is already on this console. */
    fun listJson(ix: Index, onConsole: Set<String>): JSONObject {
        val arr = JSONArray()
        ix.routes.forEach { arr.put(it.json().put("onConsole", it.id in onConsole)) }
        return JSONObject().put("ok", true).put("stale", ix.stale).put("license", ix.license).put("routes", arr)
    }

    /** The real network: one GET, short timeouts, no redirects, and no more than [max] bytes read. */
    val http = Fetch { url, max ->
        try {
            val c = URL(url).openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 8000
                c.readTimeout = 10000
                c.instanceFollowRedirects = false
                c.setRequestProperty("User-Agent", "STRIDE")
                when (c.responseCode) {
                    200 -> {
                        if (c.contentLengthLong > max) throw Trouble(if (max >= Gpx.MAX_BYTES) Gpx.TOO_LARGE else BAD_INDEX)
                        read(c, max)
                    }
                    404 -> throw Trouble(NOT_FOUND)
                    else -> throw Trouble(NO_NETWORK)
                }
            } finally {
                c.disconnect()
            }
        } catch (e: SSLException) {
            throw Trouble(NO_NETWORK)
        } catch (e: IOException) {
            throw Trouble(NO_NETWORK)
        } catch (e: IllegalArgumentException) {
            throw Trouble(NO_NETWORK)
        } catch (e: ClassCastException) {
            throw Trouble(NO_NETWORK)
        }
    }

    private fun read(c: HttpURLConnection, max: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(8192)
        c.inputStream.use {
            while (true) {
                val n = it.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                if (out.size() > max) throw Trouble(if (max >= Gpx.MAX_BYTES) Gpx.TOO_LARGE else BAD_INDEX)
            }
        }
        return out.toByteArray()
    }
}
