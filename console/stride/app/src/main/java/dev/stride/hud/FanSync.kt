package dev.stride.hud

/**
 * Fork (ernie/stride), EV7: the fan level on a FitPro 2 board (owner
 * 2027-01-01, "if I manually start the fan using the buttons on the treadmill
 * it's out of sync").
 *
 * The board's FAN_STATE (0 off, 1-3, confirmed on the console 2027-01-01) is
 * the truth. The treadmill's own fan keys (KEY_COOKED 50 up, 51 down) change
 * the fan on the board, which reports the new level; the app follows it, so
 * the FAN tile shows it and the next tap steps from it. Pure: JVM-tested
 * (FanSyncTest).
 */
object FanSync {
    /** The tile's AUTO. FitPro 2 has no value for it, so it is never sent there. */
    const val AUTO = 4

    /**
     * The level to hold after the board reported [reported] (null: it has not).
     * While our own write is still settling the app keeps [current], the same
     * rule speed follows; otherwise the board wins, AUTO included: a tile on
     * AUTO shows the number the board is actually running.
     */
    fun fromBoard(reported: Int?, current: Int, settling: Boolean): Int =
        if (reported == null || settling) current else reported.coerceIn(0, 3)

    /**
     * The next level for a tap on FAN. FitPro 1 cycles OFF, 1, 2, 3, AUTO. On
     * FitPro 2 AUTO is skipped: it is not sent, so the next board report would
     * put the tile back on 3 and a tap would land on AUTO again, and the fan
     * could never be turned off by tapping.
     */
    fun next(current: Int, fitPro2: Boolean): Int =
        if (fitPro2) (current.coerceIn(0, 3) + 1) % 4 else (current + 1) % 5
}
