package dev.stride.hud

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Fork (ernie/stride), EV14: the map's tiles and the folder they are kept in. No network: every fetch is a fake. */
class TilesTest {
    @get:Rule val tmp = TemporaryFolder()

    private val png = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 1, 2, 3)

    /** A fake network that counts what it was asked. */
    private class Net(val answer: ByteArray? = null) : Tiles.Fetch {
        val asked = ArrayList<String>()
        override fun get(url: String): ByteArray {
            asked.add(url)
            return answer ?: throw Tiles.Trouble("no network")
        }
    }

    @Test fun `a page's tile address becomes a tile, and nothing else does`() {
        assertEquals(Tiles.Key(15, 9158, 11963), Tiles.keyFor("file:///android_asset/tiles/15/9158/11963.png"))
        assertEquals("15/9158/11963.png", Tiles.keyFor(Tiles.BASE + "15/9158/11963.png")!!.path)
        assertEquals("https://tile.openstreetmap.org/15/9158/11963.png", Tiles.Key(15, 9158, 11963).url)
        assertNull(Tiles.keyFor("file:///android_asset/tiles/20/1/1.png"))          // deeper than the server goes
        assertNull(Tiles.keyFor("file:///android_asset/tiles/2/4/1.png"))           // no column 4 at zoom 2
        assertNull(Tiles.keyFor("file:///android_asset/tiles/15/9158/11963.png?x")) // nothing extra passes
        assertNull(Tiles.keyFor("file:///android_asset/tiles/../ui/clay.html"))
        assertNull(Tiles.keyFor("https://tile.openstreetmap.org/15/9158/11963.png"))
        assertNull(Tiles.keyFor("file:///android_asset/ui/clay.html"))
    }

    @Test fun `a tile is kept under z, x, y`() {
        val t = Tiles(tmp.root, Net())
        assertEquals(File(tmp.root, "15/9158/11963.png"), t.file(Tiles.Key(15, 9158, 11963)))
    }

    @Test fun `the first time it is fetched and kept, the second time it is not fetched`() {
        val net = Net(png)
        val t = Tiles(tmp.root, net)
        val k = Tiles.Key(3, 2, 5)
        assertArrayEquals(png, t.get(k))
        assertEquals(listOf("https://tile.openstreetmap.org/3/2/5.png"), net.asked)
        assertArrayEquals(png, t.file(k).readBytes())
        assertArrayEquals(png, t.get(k))
        assertEquals(1, net.asked.size)
    }

    @Test fun `a kept tile is served with no network at all`() {
        val k = Tiles.Key(15, 9158, 11963)
        File(tmp.root, k.path).apply { parentFile!!.mkdirs(); writeBytes(png) }
        val net = Net(null)
        assertArrayEquals(png, Tiles(tmp.root, net).get(k))
        assertTrue(net.asked.isEmpty())
    }

    @Test fun `a tile that cannot be had is trouble, and nothing is kept`() {
        val t = Tiles(tmp.root, Net(null))
        try { t.get(Tiles.Key(1, 0, 0)); fail() } catch (e: Tiles.Trouble) { }
        assertFalse(File(tmp.root, "1/0/0.png").exists())
    }

    @Test fun `reading a tile marks it as read now`() {
        val k = Tiles.Key(4, 1, 1)
        val f = File(tmp.root, k.path).apply { parentFile!!.mkdirs(); writeBytes(png); setLastModified(1_000_000L) }
        Tiles(tmp.root, Net(null), now = { 9_000_000L }).get(k)
        assertEquals(9_000_000L, f.lastModified())
    }

    @Test fun `past the cap the longest unread tiles go until it is under the keep`() {
        // Twelve tiles read at 1000, 2000 ... 12000; a cap of 10 and a keep of 6.
        for (i in 1..12) {
            File(tmp.root, "10/$i/0.png").apply { parentFile!!.mkdirs(); writeBytes(png); setLastModified(i * 1000L) }
        }
        var clock = 20_000L
        val t = Tiles(tmp.root, Net(png), now = { clock++ }, cap = 10, keep = 6)
        t.get(Tiles.Key(10, 1, 0))    // read, so the oldest is now the newest
        t.get(Tiles.Key(10, 20, 0))   // a thirteenth tile, past the cap
        val left = tmp.root.walkTopDown().filter { it.isFile && it.name.endsWith(".png") }.map { it.parentFile!!.name }.toSet()
        assertEquals(5, left.size)
        assertEquals(setOf("1", "20", "12", "11", "10"), left)
    }

    @Test fun `under the cap nothing is swept`() {
        for (i in 1..5) File(tmp.root, "10/$i/0.png").apply { parentFile!!.mkdirs(); writeBytes(png) }
        val t = Tiles(tmp.root, Net(png), cap = 10, keep = 6)
        t.get(Tiles.Key(10, 9, 0))
        assertEquals(6, tmp.root.walkTopDown().count { it.isFile })
    }

    @Test fun `the real fetcher only ever asks the tile host`() {
        try { Tiles.http.get("https://example.com/1/0/0.png"); fail() } catch (e: Tiles.Trouble) { }
        assertEquals("https://tile.openstreetmap.org", Tiles.HOST)
        assertEquals(6000, Tiles.TIMEOUT_MS)
        assertEquals(4000, Tiles.CAP)
        assertEquals(3000, Tiles.KEEP)
        assertTrue(Tiles.USER_AGENT.startsWith("STRIDE"))
    }
}
