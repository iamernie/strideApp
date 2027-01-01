package dev.stride.hud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fork (ernie/stride): the floating workout HUD's text, show rule and palette. See WorkoutHud. */
class WorkoutHudTest {

    @Test fun `speed is one decimal in km per hour or mph`() {
        // 7.56, not the plan's 7.55: a binary tie would test the JDK's rounding, not ours.
        assertEquals("7.6", HudFormat.speed(7.56, false))
        assertEquals("4.7", HudFormat.speed(7.56, true))
        assertEquals("0.0", HudFormat.speed(0.0, false))
        assertEquals("km/h", HudFormat.speedUnit(false))
        assertEquals("mph", HudFormat.speedUnit(true))
    }

    @Test fun `paused shows PAUSED in place of the speed`() {
        assertEquals("PAUSED", HudFormat.speedOrPaused(0.0, false, Session.PAUSED))
        assertEquals("7.6", HudFormat.speedOrPaused(7.56, false, Session.ACTIVE))
        assertEquals("II", HudFormat.bubble(0.0, false, Session.PAUSED))
        assertEquals("3.0", HudFormat.bubble(3.0, false, Session.COOLDOWN))
    }

    @Test fun `distance is two decimals in km or mi`() {
        assertEquals("1.23", HudFormat.distance(1234.0, false))
        assertEquals("0.77", HudFormat.distance(1234.0, true))
        assertEquals("0.00", HudFormat.distance(0.0, false))
        assertEquals("0.00", HudFormat.distance(-5.0, false))
        assertEquals("km", HudFormat.unit(false))
        assertEquals("mi", HudFormat.unit(true))
    }

    @Test fun `no pulse reading is a dash, never zero`() {
        assertEquals("—", HudFormat.pulse(0))
        assertEquals("—", HudFormat.pulse(-1))
        assertEquals("132", HudFormat.pulse(132))
    }

    @Test fun `incline is one decimal across the board range`() {
        assertEquals("-3.0", HudFormat.incline(-3.0))
        assertEquals("12.0", HudFormat.incline(12.0))
    }

    @Test fun `collapse toggles`() {
        assertTrue(HudState.toggle(false))
        assertFalse(HudState.toggle(true))
    }

    @Test fun `shown over a running, warming, cooling or paused workout`() {
        listOf(Session.WARMUP, Session.ACTIVE, Session.COOLDOWN, Session.PAUSED).forEach {
            assertTrue(Session.name(it), HudState.visible(armed = true, session = it, canDraw = true))
        }
    }

    @Test fun `hidden on summary and welcome, when not armed, or without permission`() {
        assertFalse(HudState.visible(true, Session.SUMMARY, true))
        assertFalse(HudState.visible(true, Session.WELCOME, true))
        assertFalse(HudState.visible(false, Session.ACTIVE, true))
        assertFalse(HudState.visible(true, Session.ACTIVE, false))
    }

    @Test fun `every theme has a palette, unknown names get the neutral card`() {
        listOf("clay", "cluster", "daylight", "ember", "original", "pacer", "vista").forEach {
            assertNotNull(it, HudTheme.TABLE[it])
        }
        assertEquals(HudTheme.NEUTRAL, HudTheme.of("nosuch"))
        assertEquals(HudTheme.NEUTRAL, HudTheme.of(null))
    }

    @Test fun `the card is drawn at about 88 percent alpha, colours opaque`() {
        val p = HudTheme.of("clay")
        assertEquals(0xFF, p.text ushr 24)
        assertEquals(0xF7F3E9, p.card and 0xFFFFFF)
        val c = HudTheme.cardColor(p)
        assertEquals(0xE0, c ushr 24)
        assertEquals(0xF7F3E9, c and 0xFFFFFF)
    }
}
