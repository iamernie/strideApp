package dev.stride.hud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fork (ernie/stride): the Apps panel filter. See AppList. */
class AppListTest {
    private val self = "dev.stride.hud"

    @Test fun `the Android Settings app is kept`() {
        assertTrue(AppList.keep("com.android.settings", self))
    }

    @Test fun `platform, Google, iFIT and STRIDE itself are dropped`() {
        listOf("com.android.launcher3", "android", "com.google.android.youtube",
            "com.ifit.eru", "dev.stride.hud").forEach {
            assertFalse(it, AppList.keep(it, self))
        }
    }

    @Test fun `an ordinary third-party app is kept`() {
        assertTrue(AppList.keep("org.example.player", self))
    }

    @Test fun `hiding adds once, showing removes, others are kept`() {
        val a = AppList.toggleHidden(emptyList(), "org.example.player", true)
        assertEquals(listOf("org.example.player"), a)
        assertEquals(a, AppList.toggleHidden(a, "org.example.player", true))
        val b = AppList.toggleHidden(a, "org.example.news", true)
        assertEquals(listOf("org.example.player", "org.example.news"), b)
        assertEquals(listOf("org.example.news"), AppList.toggleHidden(b, "org.example.player", false))
        assertEquals(b, AppList.toggleHidden(b, "org.example.other", false))
    }

    @Test fun `sorting ignores case`() {
        val rows = listOf("moonfin", "Alpha", "beta", "Zeta")
        assertEquals(listOf("Alpha", "beta", "moonfin", "Zeta"), AppList.sorted(rows) { it })
    }
}
