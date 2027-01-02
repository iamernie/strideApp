package dev.stride.hud

import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import javax.net.ssl.SSLException

/**
 * Map tiles for the route map. Fork (ernie/stride), EV14.
 *
 * The page never reaches the network for a tile. It asks for
 * `file:///android_asset/tiles/<z>/<x>/<y>.png` ([BASE]), a folder the app
 * does not ship, and MainActivity's WebViewClient hands every such request
 * here instead. So there is no listener on any port, and the only place a
 * tile can come from is [HOST].
 *
 * A tile is kept in `files/tiles/<z>/<x>/<y>.png` the first time it arrives
 * and answered from there ever after, with no network at all. That matters
 * on a treadmill: the same route is walked over and over, and the tile
 * service asks its users not to fetch the same tile twice.
 *
 * The folder is kept small. Past [CAP] tiles it is swept back under [KEEP],
 * oldest first, by the time each tile was last *read* rather than written, so
 * the route walked this morning keeps its map and the one tried once last
 * spring gives its up. The last-read time is the file's modified time, set on
 * every read; it is the one time stamp every Android file system keeps.
 *
 * https, with the system's own trust. The console boots believing it is 2009
 * until the network time arrives, and a tile asked for in that minute fails
 * its certificate check; that is a [Trouble] like any other, the page shows a
 * grey square, and the next draw after the clock is right gets the tile.
 */
class Tiles(
    private val dir: File,
    private val fetch: Fetch = http,
    private val now: () -> Long = System::currentTimeMillis,
    /** [CAP] and [KEEP] on the console; a test sweeps a smaller folder. */
    private val cap: Int = CAP,
    private val keep: Int = KEEP,
) {

    /** Thrown when a tile cannot be had. The message is for the log. */
    class Trouble(message: String) : Exception(message)

    /** One GET of [url], the bytes or a [Trouble]. A test passes its own. */
    fun interface Fetch { fun get(url: String): ByteArray }

    /** Which tile a page's address names. */
    data class Key(val z: Int, val x: Int, val y: Int) {
        val path get() = "$z/$x/$y.png"
        val url get() = "$HOST/$path"
    }

    /** Counted once, on the first tile written, then kept by hand. */
    private var count = -1

    /** Where a tile lives on disk. */
    fun file(k: Key) = File(dir, k.path)

    /**
     * The tile's bytes, from the cache when it is there, from [HOST] when it
     * is not (and kept for next time). Throws [Trouble] when neither has it.
     */
    fun get(k: Key): ByteArray {
        cached(k)?.let { return it }
        // Outside the lock: the WebView asks for a screenful of tiles at once,
        // and one slow answer must not keep the others waiting behind it.
        val bytes = fetch.get(k.url)
        if (bytes.isEmpty()) throw Trouble("empty tile ${k.path}")
        keep(k, bytes)
        return bytes
    }

    @Synchronized
    private fun cached(k: Key): ByteArray? {
        val f = file(k)
        if (!f.isFile) return null
        return try {
            val bytes = f.readBytes()
            f.setLastModified(now())
            bytes
        } catch (e: IOException) {
            f.delete()   // unreadable; fetch it again
            null
        }
    }

    /** Written beside and then renamed, so a tile on disk is always a whole one. */
    @Synchronized
    private fun keep(k: Key, bytes: ByteArray) {
        val f = file(k)
        try {
            f.parentFile?.mkdirs()
            val part = File(f.parentFile, f.name + ".part")
            part.writeBytes(bytes)
            val fresh = !f.exists()
            if (!part.renameTo(f)) { part.delete(); return }
            f.setLastModified(now())
            if (count < 0) count = all().size else if (fresh) count++
            if (count > cap) sweep()
        } catch (e: IOException) {
            // A full disk costs the cache, not the map.
        }
    }

    /** Every tile kept, oldest read first. */
    private fun all(): List<File> =
        dir.walkTopDown().filter { it.isFile && it.name.endsWith(".png") }.sortedBy { it.lastModified() }.toList()

    /** Delete the longest unread tiles until fewer than `keep` are left. */
    @Synchronized
    fun sweep() {
        val tiles = all()
        var left = tiles.size
        for (f in tiles) {
            if (left < keep) break
            if (f.delete()) left--
        }
        count = left
    }

    companion object {
        /** The only tile server the console ever asks. */
        const val HOST = "https://tile.openstreetmap.org"

        /** What the page puts in front of `<z>/<x>/<y>.png`. See the class comment. */
        const val BASE = "file:///android_asset/tiles/"

        const val CAP = 4000
        const val KEEP = 3000
        const val TIMEOUT_MS = 6000

        /** Deeper than the map ever goes, and the server's own limit. */
        const val MAX_ZOOM = 19

        /**
         * The tile policy asks each app to say who it is and how to reach
         * whoever runs it. Put the fork's own contact here when it has a
         * public one; until then the project's page is the way to its people.
         */
        const val USER_AGENT = "STRIDE/1.0.3 (treadmill console; fork ernie/stride; +https://github.com/keranm/strideApp)"

        private val PATH = Regex("""^file:///android_asset/tiles/(\d{1,2})/(\d{1,7})/(\d{1,7})\.png$""")

        /**
         * The tile a page's address asks for, or null when it is not one of
         * ours or names a tile that cannot exist. Nothing else in the address
         * is passed on, so no request from the page can reach another host.
         */
        fun keyFor(url: String): Key? {
            val m = PATH.matchEntire(url) ?: return null
            val z = m.groupValues[1].toInt()
            if (z > MAX_ZOOM) return null
            val x = m.groupValues[2].toLong()
            val y = m.groupValues[3].toLong()
            val side = 1L shl z
            if (x >= side || y >= side) return null
            return Key(z, x.toInt(), y.toInt())
        }

        /** The real network: one GET to [HOST], six seconds, no redirects. */
        val http = Fetch { url ->
            if (!url.startsWith("$HOST/")) throw Trouble("not the tile host")
            try {
                val c = URL(url).openConnection() as HttpURLConnection
                try {
                    c.connectTimeout = TIMEOUT_MS
                    c.readTimeout = TIMEOUT_MS
                    c.instanceFollowRedirects = false
                    c.setRequestProperty("User-Agent", USER_AGENT)
                    if (c.responseCode != 200) throw Trouble("tile server said ${c.responseCode}")
                    c.inputStream.use { s ->
                        val out = java.io.ByteArrayOutputStream()
                        val buf = ByteArray(8192)
                        while (true) {
                            val n = s.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            if (out.size() > MAX_TILE_BYTES) throw Trouble("tile too large")
                        }
                        out.toByteArray()
                    }
                } finally {
                    c.disconnect()
                }
            } catch (e: SSLException) {
                throw Trouble("secure connection failed (is the clock right yet?)")
            } catch (e: IOException) {
                throw Trouble("no network")
            } catch (e: ClassCastException) {
                throw Trouble("no network")
            }
        }

        private const val MAX_TILE_BYTES = 1_000_000
    }
}
