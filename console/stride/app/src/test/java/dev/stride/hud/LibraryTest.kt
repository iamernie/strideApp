package dev.stride.hud

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Fork (ernie/stride), EV14: the route library, against a fake server. No network. */
class LibraryTest {
    @get:Rule val tmp = TemporaryFolder()

    private val base = "http://10.10.20.117:3200/ernie/stride-routes/raw/branch/main/"
    private val url = base + "index.json"

    private fun fixture(name: String): ByteArray = javaClass.getResource("/gpx/$name")!!.readBytes()

    private val index = """
        {"license": "CC BY 4.0",
         "routes": [
           {"id": "open", "name": "Open fixture", "area": "Toronto, Canada", "desc": "North and back down.",
            "distance_m": 2224, "climb_m": 20, "file": "gpx/open.gpx", "bytes": 2600, "points": 21},
           {"id": "toronto-10k", "name": "Toronto Marathon 10K", "area": "Toronto, Canada",
            "desc": "The 2027 race course at Exhibition Place: one flat loop of 10.1 km.",
            "distance_m": 10100, "climb_m": 8, "file": "gpx/loop.gpx", "bytes": 1400, "points": 17},
           {"id": "elsewhere", "name": "Elsewhere", "file": "http://evil.example/x.gpx"},
           {"id": "big", "name": "Big", "file": "gpx/big.gpx", "bytes": 6000000},
           {"id": "gone", "name": "Gone", "file": "gpx/gone.gpx"},
           {"id": "junk", "name": "Junk", "file": "gpx/junk.gpx"},
           {"id": "../up", "name": "Bad id", "file": "gpx/up.gpx"},
           {"id": "nofile", "name": "No file"}
         ]}""".trimIndent()

    /** A server: what it has, what it was asked for, and whether the wifi is down. */
    private inner class Fake : Library.Fetch {
        val files = HashMap<String, ByteArray>()
        val asked = ArrayList<String>()
        var offline = false
        override fun get(url: String, max: Int): ByteArray {
            asked.add(url)
            if (offline) throw Library.Trouble(Library.NO_NETWORK)
            val b = files[url] ?: throw Library.Trouble(Library.NOT_FOUND)
            return b
        }
    }

    private fun server() = Fake().apply {
        files[url] = index.toByteArray()
        files[base + "gpx/open.gpx"] = fixture("open.gpx")
        files[base + "gpx/loop.gpx"] = fixture("loop.gpx")
        files[base + "gpx/big.gpx"] = ByteArray(10)
        files[base + "gpx/junk.gpx"] = "<html>Sign in to continue</html>".toByteArray()
    }

    private fun trouble(expect: String, block: () -> Unit) {
        try { block(); fail("expected: $expect") } catch (t: Library.Trouble) { assertEquals(expect, t.message) }
    }

    @Test fun `files are found beside the index and never on another host`() {
        assertEquals(base + "gpx/open.gpx", Library.join(url, "gpx/open.gpx"))
        assertEquals(base + "open.gpx", Library.join(url, "open.gpx"))
        assertEquals("http://10.10.20.117:3200/ernie/other/x.gpx", Library.join(url, "/ernie/other/x.gpx"))
        assertNull(Library.join(url, "http://evil.example/x.gpx"))
        assertNull(Library.join(url, "//evil.example/x.gpx"))
        assertNull(Library.join(url, "https://10.10.20.117:3200/ernie/x.gpx"))
        assertNull(Library.join(url, "http://10.10.20.117:8080/ernie/x.gpx"))
        assertNull(Library.join(url, "file:///data/data/dev.stride.hud/files/routes.json"))
        assertNull(Library.join(url, ""))
        assertNull(Library.join(url, "a file with spaces.gpx"))
    }

    @Test fun `the index is read, and entries that make no sense are dropped`() {
        val ix = Library.index(url, server(), null)
        assertEquals("CC BY 4.0", ix.license)
        assertFalse(ix.stale)
        assertEquals(listOf("open", "toronto-10k", "elsewhere", "big", "gone", "junk"), ix.routes.map { it.id })
        val t = ix.routes[1]
        assertEquals("Toronto Marathon 10K", t.name)
        assertEquals("Toronto, Canada", t.area)
        assertEquals(10100.0, t.distanceM, 0.0)
    }

    @Test fun `with no network the last index is shown, marked stale`() {
        val cache = tmp.newFile("library-index.json")
        val s = server()
        Library.index(url, s, cache)
        s.offline = true
        val ix = Library.index(url, s, cache)
        assertTrue(ix.stale)
        assertEquals(6, ix.routes.size)
        // A copy of another library is not this one.
        trouble(Library.NO_NETWORK) { Library.index("http://10.10.20.117:3200/someone/else/index.json", s, cache) }
        // Nothing kept yet: nothing to show.
        trouble(Library.NO_NETWORK) { Library.index(url, s, tmp.root.resolve("none.json")) }
    }

    @Test fun `a missing index reads as no network, and a damaged one says so`() {
        trouble(Library.NO_NETWORK) { Library.index(base + "nothing.json", server(), null) }
        val s = server().apply { files[url] = "<html>".toByteArray() }
        trouble(Library.BAD_INDEX) { Library.index(url, s, null) }
    }

    @Test fun `GET reads the file and keeps it as a route`() {
        val r = Library.route(url, "open", server(), null, 99L)
        assertEquals("gpx-open", r.getString("id"))
        assertEquals("Open fixture", r.getString("name"))
        assertEquals("open", r.getString("library_id"))
        assertEquals("open.gpx", r.getString("file"))
        assertEquals("Toronto, Canada", r.getString("area"))
        assertEquals(99L, r.getLong("added"))
        assertFalse(r.getBoolean("loop"))
        assertEquals(2, r.getJSONArray("segments").length())

        val loop = Library.route(url, "toronto-10k", server(), null, 99L)
        assertTrue(loop.getBoolean("loop"))
        assertEquals("Toronto Marathon 10K", loop.getString("name"))
        assertTrue(Route.fromJson(loop)!!.loop)
    }

    @Test fun `GET fails in the words the page shows`() {
        val s = server()
        trouble(Library.NOT_FOUND) { Library.route(url, "nobody", s, null, 0L) }
        trouble(Library.NOT_FOUND) { Library.route(url, "gone", s, null, 0L) }
        trouble(Library.NOT_FOUND) { Library.route(url, "elsewhere", s, null, 0L) }
        assertTrue(s.asked.none { it.contains("evil") })
        trouble(Gpx.TOO_LARGE) { Library.route(url, "big", s, null, 0L) }
        s.files[base + "gpx/open.gpx"] = ByteArray(Gpx.MAX_BYTES + 1)
        trouble(Gpx.TOO_LARGE) { Library.route(url, "open", s, null, 0L) }
        trouble(Gpx.NOT_GPX) { Library.route(url, "junk", s, null, 0L) }
        s.offline = true
        trouble(Library.NO_NETWORK) { Library.route(url, "open", s, null, 0L) }
        assertEquals("no network", Library.NO_NETWORK)
        assertEquals("route not found", Library.NOT_FOUND)
        assertEquals("file too large", Gpx.TOO_LARGE)
        assertEquals("not a usable GPX", Gpx.NOT_GPX)
    }

    @Test fun `the page is told which routes are already here`() {
        val o: JSONObject = Library.listJson(Library.index(url, server(), null), setOf("toronto-10k"))
        assertTrue(o.getBoolean("ok"))
        val routes = o.getJSONArray("routes")
        assertFalse(routes.getJSONObject(0).getBoolean("onConsole"))
        assertTrue(routes.getJSONObject(1).getBoolean("onConsole"))
    }
}
