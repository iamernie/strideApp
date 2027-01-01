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

    @Test fun `a column is never narrower than its widest text plus padding, nor 44 dp`() {
        // "bpm" (22.4) and "HEART" (38.9) at 12 sp: ceil(38.9) = 39, +2 antialiasing,
        // +4 padding each side = 49, so the text wins over the floor.
        assertEquals(49, HudFormat.columnMinWidth(listOf(22.4f, 38.9f), 4, 44))
        // Both labels narrow enough (ceil(29.6) = 30, +2, +8 = 40) that the floor wins.
        assertEquals(44, HudFormat.columnMinWidth(listOf(22.4f, 29.6f), 4, 44))
        // A wider text: ceil(50.2) = 51, +2 antialiasing, +4 padding each side.
        assertEquals(61, HudFormat.columnMinWidth(listOf(22.4f, 50.2f), 4, 44))
        assertEquals(44, HudFormat.columnMinWidth(emptyList(), 4, 44))
    }

    @Test fun `corner parse keeps the four names and defaults to top-right`() {
        HudCorner.ALL.forEach { assertEquals(it, HudCorner.parse(it)) }
        assertEquals("top-right", HudCorner.parse(null))
        assertEquals("top-right", HudCorner.parse(""))
        assertEquals("top-right", HudCorner.parse("middle"))
        assertTrue(HudCorner.isRight("bottom-right"))
        assertFalse(HudCorner.isRight("top-left"))
        assertTrue(HudCorner.isBottom("bottom-left"))
        assertFalse(HudCorner.isBottom("top-right"))
    }

    @Test fun `snap goes to the corner of the quarter holding the centre`() {
        assertEquals("top-left", HudCorner.nearest(100f, 100f, 1280f, 800f))
        assertEquals("top-right", HudCorner.nearest(1100f, 100f, 1280f, 800f))
        assertEquals("bottom-left", HudCorner.nearest(100f, 700f, 1280f, 800f))
        assertEquals("bottom-right", HudCorner.nearest(1100f, 700f, 1280f, 800f))
        assertEquals("bottom-right", HudCorner.nearest(640f, 400f, 1280f, 800f))
    }

    @Test fun `a press within 12 px is not a drag`() {
        assertFalse(HudCorner.isDrag(0f, 0f, 12f))
        assertFalse(HudCorner.isDrag(12f, -12f, 12f))
        assertTrue(HudCorner.isDrag(13f, 0f, 12f))
        assertTrue(HudCorner.isDrag(0f, -13f, 12f))
    }

    @Test fun `the chevron points at the edge the card folds toward`() {
        assertEquals("›", HudCorner.chevron("top-right"))
        assertEquals("›", HudCorner.chevron("bottom-right"))
        assertEquals("‹", HudCorner.chevron("top-left"))
        assertEquals("‹", HudCorner.chevron("bottom-left"))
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
