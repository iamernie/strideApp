package dev.stride.hud

/**
 * Fork (ernie/stride): which installed apps the Apps panel offers.
 *
 * Pure on purpose, with no Android types, so the filter runs in the JVM unit
 * tests. The bridge (`apps()` in MainActivity) does the PackageManager work and
 * the icon encoding; this only says yes or no to a package name, and sorts.
 *
 * Dropped: the platform (`android`, `com.android.*`, `com.google.android.*`),
 * every iFIT package (`com.ifit.*`) and STRIDE itself. Kept explicitly: the
 * Android Settings app. See docs/design/launcher-fgs.md §2.
 */
object AppList {
    const val SETTINGS = "com.android.settings"

    fun keep(pkg: String, self: String): Boolean = pkg == SETTINGS ||
        !(pkg == "android" || pkg.startsWith("com.android.") ||
            pkg.startsWith("com.google.android.") ||
            pkg.startsWith("com.ifit.") || pkg == self)

    fun <T> sorted(rows: List<T>, label: (T) -> String): List<T> =
        rows.sortedBy { label(it).lowercase() }

    /**
     * The hidden list after one switch in Settings → Apps (owner addition
     * 2027-01-01). Hiding twice keeps one entry; showing an app that was not
     * hidden changes nothing.
     */
    fun toggleHidden(list: List<String>, pkg: String, hidden: Boolean): List<String> =
        if (hidden) (list + pkg).distinct() else list.filter { it != pkg }
}
