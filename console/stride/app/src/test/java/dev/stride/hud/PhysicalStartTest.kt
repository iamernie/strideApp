package dev.stride.hud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fork (ernie/stride), EV5: the treadmill's START key on the profile screen. See PhysicalStart. */
class PhysicalStartTest {

    @Test fun `START on an idle, awake console asks the page`() {
        assertTrue(PhysicalStart.shouldAsk(PhysicalStart.KEY_START, Session.WELCOME, false, false, 0))
    }

    @Test fun `STOP and the other keys never ask`() {
        listOf(PhysicalStart.KEY_STOP, 0, 3, 4, 5, 6).forEach {
            assertFalse("key $it", PhysicalStart.shouldAsk(it, Session.WELCOME, false, false, 0))
        }
    }

    @Test fun `START during or after a workout does nothing new`() {
        listOf(Session.WARMUP, Session.ACTIVE, Session.PAUSED, Session.COOLDOWN, Session.SUMMARY).forEach {
            assertFalse(Session.name(it),
                PhysicalStart.shouldAsk(PhysicalStart.KEY_START, it, false, false, 0))
        }
    }

    @Test fun `not while winding down, with the safety key out, or with the screen asleep`() {
        assertFalse(PhysicalStart.shouldAsk(PhysicalStart.KEY_START, Session.WELCOME, true, false, 0))
        assertFalse(PhysicalStart.shouldAsk(PhysicalStart.KEY_START, Session.WELCOME, false, true, 0))
        assertFalse(PhysicalStart.shouldAsk(PhysicalStart.KEY_START, Session.WELCOME, false, false, 1))
        assertFalse(PhysicalStart.shouldAsk(PhysicalStart.KEY_START, Session.WELCOME, false, false, 2))
    }

    @Test fun `the answer from the page becomes one log line`() {
        // evaluateJavascript hands back the string JSON-quoted.
        assertEquals("fp2: physical START with nobody chosen: Guest session",
            PhysicalStart.logLine("\"guest\""))
        assertEquals("fp2: physical START with nobody chosen: Guest is off in Settings, nothing started",
            PhysicalStart.logLine("\"noguest\""))
        assertEquals("fp2: physical START ignored: not on the profile screen",
            PhysicalStart.logLine("\"notprofile\""))
        assertEquals("fp2: physical START ignored: page did not answer (null)",
            PhysicalStart.logLine(null))
    }
}
