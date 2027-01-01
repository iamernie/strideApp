package dev.stride.hud

import org.junit.Assert.assertEquals
import org.junit.Test

/** Fork (ernie/stride), EV7: the fan level follows the board. See FanSync. */
class FanSyncTest {

    @Test fun `the board report wins once our own write has settled`() {
        // Physical key raised the fan to 2 while the app still held 0.
        assertEquals(2, FanSync.fromBoard(2, 0, settling = false))
        assertEquals(0, FanSync.fromBoard(0, 3, settling = false))
    }

    @Test fun `a tile on AUTO shows the number the board runs`() {
        assertEquals(3, FanSync.fromBoard(3, FanSync.AUTO, settling = false))
    }

    @Test fun `no report, or a write still settling, keeps the app level`() {
        assertEquals(1, FanSync.fromBoard(null, 1, settling = false))
        assertEquals(2, FanSync.fromBoard(0, 2, settling = true))
    }

    @Test fun `out of range reports are clamped to the four board levels`() {
        assertEquals(3, FanSync.fromBoard(7, 0, settling = false))
        assertEquals(0, FanSync.fromBoard(-1, 2, settling = false))
    }

    @Test fun `a tap steps from the synced level and skips AUTO on FitPro 2`() {
        assertEquals(listOf(1, 2, 3, 0), (0..3).map { FanSync.next(it, fitPro2 = true) })
        assertEquals(0, FanSync.next(FanSync.AUTO, fitPro2 = true))
        // After the board reported 2 from a physical key, a tap goes to 3.
        assertEquals(3, FanSync.next(FanSync.fromBoard(2, 0, false), fitPro2 = true))
    }

    @Test fun `FitPro 1 keeps its five-step cycle`() {
        assertEquals(listOf(1, 2, 3, 4, 0), (0..4).map { FanSync.next(it, fitPro2 = false) })
    }
}
