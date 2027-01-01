package dev.stride.hud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fork (ernie/stride), EV8: when the speaker keep-alive runs. See SpeakerRule. */
class SpeakerRuleTest {

    private val workout = listOf(Session.WARMUP, Session.ACTIVE, Session.COOLDOWN, Session.PAUSED)
    private val idle = listOf(Session.WELCOME, Session.SUMMARY)

    @Test fun `runs with the screen off in any workout state, paused included`() {
        workout.forEach { assertTrue(SpeakerRule.shouldRun(enabled = true, screenOff = true, session = it)) }
    }

    @Test fun `never with the screen on`() {
        (workout + idle).forEach { assertFalse(SpeakerRule.shouldRun(true, screenOff = false, session = it)) }
        assertEquals("screen on", SpeakerRule.stopReason(true, false, Session.ACTIVE))
    }

    @Test fun `never outside a workout`() {
        idle.forEach { assertFalse(SpeakerRule.shouldRun(true, screenOff = true, session = it)) }
        assertEquals("workout ended", SpeakerRule.stopReason(true, true, Session.SUMMARY))
    }

    @Test fun `never with the setting off`() {
        (workout + idle).forEach { assertFalse(SpeakerRule.shouldRun(enabled = false, screenOff = true, session = it)) }
        assertEquals("setting off", SpeakerRule.stopReason(false, true, Session.ACTIVE))
    }
}
