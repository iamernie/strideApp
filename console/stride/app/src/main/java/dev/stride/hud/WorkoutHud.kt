package dev.stride.hud

import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale

/*
 * Fork (ernie/stride): the floating workout HUD.
 *
 * While a workout runs behind another app (Moonfin and the like, opened from
 * the Apps panel), a small card floats over that app with speed, incline,
 * distance and heart rate, a RETURN button and a collapse button. Collapsed,
 * it is one round button showing the speed. See docs/design/launcher-fgs.md §6.
 *
 * EV4 (owner 2027-01-01): a fixed 330 dp card so every label reads in full, a
 * HEART column shaped like the others, a chevron for the collapse, and a
 * corner (Settings → Display → Card position, or drag and snap).
 *
 * A plain android.widget view tree added through WindowManager as a
 * TYPE_APPLICATION_OVERLAY window (SYSTEM_ALERT_WINDOW, already granted on the
 * console for BootReceiver). No AndroidX, as the rest of the app.
 *
 * Display rules (docs/FORK.md): the window exists only while STRIDE is not in
 * front (armed in MainActivity.onStop, removed in onResume and onDestroy), it
 * sends no key events, and it never touches MainActivity's window, brightness
 * or keep-screen-on flag.
 */

/** Text for the HUD, from the same Snapshot the page renders. Pure: JVM-tested. */
object HudFormat {
    /** stride-core.js MI_PER_KM. */
    const val MI_PER_KM = 0.621371
    /** stride-core.js M_PER_MI. */
    const val M_PER_MI = 1609.344
    const val PAUSED = "PAUSED"
    /** The collapsed button's face while paused: "PAUSED" does not fit 56 dp. */
    const val PAUSED_SHORT = "II"
    /** No reading, as the theme pages show it (clay.html, vista.html: bpm || '—'). */
    const val NONE = "—"

    /** Snapshot.speed (the setpoint, km/h), one decimal, in the chosen unit. */
    fun speed(kph: Double, mi: Boolean): String =
        "%.1f".format(Locale.US, if (mi) kph * MI_PER_KM else kph)

    fun speedUnit(mi: Boolean): String = if (mi) "mph" else "km/h"

    /** PAUSED in place of the speed on a paused workout (owner 2027-01-01). */
    fun speedOrPaused(kph: Double, mi: Boolean, session: Int): String =
        if (session == Session.PAUSED) PAUSED else speed(kph, mi)

    /** The collapsed button's face. */
    fun bubble(kph: Double, mi: Boolean, session: Int): String =
        if (session == Session.PAUSED) PAUSED_SHORT else speed(kph, mi)

    fun incline(grade: Double): String = "%.1f".format(Locale.US, grade)

    /** Metres to km or mi, two decimals, the rule of km() in stride-core.js. */
    fun distance(m: Double, mi: Boolean): String {
        val v = m.coerceAtLeast(0.0)
        return "%.2f".format(Locale.US, if (mi) v / M_PER_MI else v / 1000.0)
    }

    fun unit(mi: Boolean): String = if (mi) "mi" else "km"

    /** Zero is "no reading", never "no pulse" (MainActivity.pulseNow). */
    fun pulse(bpm: Int): String = if (bpm > 0) bpm.toString() else NONE

    /**
     * Fork (ernie/stride), EV5: a column's minimum width, px: its widest text
     * (measured in its own size), rounded up, plus 1 px either side for
     * antialiasing, plus the column's padding each side, and never under
     * [floorPx] (44 dp).
     */
    fun columnMinWidth(textWidthsPx: List<Float>, paddingPx: Int, floorPx: Int): Int {
        val widest = kotlin.math.ceil(textWidthsPx.maxOrNull() ?: 0f).toInt()
        return maxOf(widest + 2 + 2 * paddingPx, floorPx)
    }
}

/** When the HUD shows and what the collapse does. Pure: JVM-tested. */
object HudState {
    /**
     * A workout in the HUD's sense: the belt live (warm-up, running, cool-down)
     * or paused. Summary and welcome (home, idle) are not (owner 2027-01-01:
     * the HUD stays over a paused workout, with PAUSED and RETURN).
     */
    fun isWorkout(session: Int): Boolean =
        Session.isMoving(session) || session == Session.PAUSED

    /** Shown while armed (STRIDE behind), allowed to draw, and in a workout. */
    fun visible(armed: Boolean, session: Int, canDraw: Boolean): Boolean =
        armed && canDraw && isWorkout(session)

    fun toggle(collapsed: Boolean): Boolean = !collapsed
}

/**
 * Which screen corner the HUD sits in (owner 2027-01-01, EV4). One stored
 * value, the setting `hud_corner` (Settings.HUD_CORNER): Settings → Display →
 * Card position writes it, and so does a drag's snap. Pure: JVM-tested.
 */
object HudCorner {
    const val TOP_LEFT = "top-left"
    const val TOP_RIGHT = "top-right"
    const val BOTTOM_LEFT = "bottom-left"
    const val BOTTOM_RIGHT = "bottom-right"
    const val DEFAULT = TOP_RIGHT
    val ALL = listOf(TOP_LEFT, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_RIGHT)

    /** Anything unknown (an old store, a typo) is the default. */
    fun parse(s: String?): String = if (s != null && s in ALL) s else DEFAULT

    fun isRight(corner: String): Boolean = parse(corner).endsWith("right")
    fun isBottom(corner: String): Boolean = parse(corner).startsWith("bottom")

    /** The corner whose quarter of the screen holds the window's centre. */
    fun nearest(centreX: Float, centreY: Float, screenW: Float, screenH: Float): String {
        val right = centreX >= screenW / 2f
        val bottom = centreY >= screenH / 2f
        return when {
            bottom && right -> BOTTOM_RIGHT
            bottom -> BOTTOM_LEFT
            right -> TOP_RIGHT
            else -> TOP_LEFT
        }
    }

    /** A press is a drag once it has gone more than [slop] px either way. */
    fun isDrag(dx: Float, dy: Float, slop: Float): Boolean =
        kotlin.math.abs(dx) > slop || kotlin.math.abs(dy) > slop

    /** The collapse glyph points at the screen edge the card folds toward. */
    fun chevron(corner: String): String = if (isRight(corner)) "›" else "‹"
}

/** One theme's colours for the native card, ARGB, opaque; radius in dp. */
data class HudPalette(
    val card: Int, val text: Int, val dim: Int,
    val accent: Int, val border: Int, val radiusDp: Int,
)

/**
 * The seven theme pages' palettes, copied from each page's own :root
 * variables (the native view cannot read the page's CSS). Keep in step with
 * the pages. Key = the UI name MainActivity.chosenUi() answers.
 *
 *   theme     card                 text    dim          accent    border         radius (rule)
 *   clay      --card   #f7f3e9     --ink   --dim        --coral   --line         30 (.sum .card)
 *   cluster   --panel  #141719     --ink   --dim        --accent  --line         10 (.sum .grid .cell)
 *   daylight  --card   #f7f1e4     --ink   --dim        --accent  --rule         10 (.card)
 *   ember     --panel  rgba(19,17,16,.84) -> #131110
 *                                  --ink   --dim        --accent  --line          3 (.card)
 *   original  --bg-1   #0a1533     --ink   --ink-dim    --accent  --track-line   14 (.card)
 *   pacer     --panel  #211b2e     --ink   --dim        --accent  --line         14 (.tele .cell)
 *   vista     --glass  rgba(20,19,48,.86) -> #141330
 *                                  --ink   --dim        --amber   --line         20 (.panel)
 *
 * Page px are taken as dp (the pages are laid out at 1280x800). The card's own
 * alpha is dropped: every card is drawn at [CARD_ALPHA] (about 0.88), text at
 * full alpha. Unknown name: [NEUTRAL], the colourless card of the plan (the
 * Apps and board panels' #100f0e / #d6d1cb / #a39c93 / #4d4841).
 */
object HudTheme {
    /** 0.88 * 255, rounded. */
    const val CARD_ALPHA = 0xE0

    private fun rgb(hex: Int): Int = hex or (0xFF shl 24)

    val NEUTRAL = HudPalette(rgb(0x100F0E), rgb(0xD6D1CB), rgb(0xA39C93),
        rgb(0xD6D1CB), rgb(0x4D4841), 16)

    val TABLE: Map<String, HudPalette> = mapOf(
        "clay" to HudPalette(rgb(0xF7F3E9), rgb(0x1D2F3A), rgb(0x51636B),
            rgb(0xC9443F), rgb(0xD5CDBB), 30),
        "cluster" to HudPalette(rgb(0x141719), rgb(0xEEF3F5), rgb(0x8B969B),
            rgb(0x6FD0E0), rgb(0x23282B), 10),
        "daylight" to HudPalette(rgb(0xF7F1E4), rgb(0x22304A), rgb(0x5D6678),
            rgb(0x3F7350), rgb(0xD9CFBA), 10),
        "ember" to HudPalette(rgb(0x131110), rgb(0xF4EFE6), rgb(0xA89D8F),
            rgb(0xE0A458), rgb(0x38312B), 3),
        "original" to HudPalette(rgb(0x0A1533), rgb(0xEAF0FF), rgb(0x7F92C4),
            rgb(0x39E0FF), rgb(0x1E3068), 14),
        "pacer" to HudPalette(rgb(0x211B2E), rgb(0xF7F4FF), rgb(0x8F82A8),
            rgb(0xC6F24E), rgb(0x2F2743), 14),
        "vista" to HudPalette(rgb(0x141330), rgb(0xFFF6E6), rgb(0xB9B3D6),
            rgb(0xF6A552), rgb(0x47437A), 20),
    )

    fun of(name: String?): HudPalette = TABLE[name] ?: NEUTRAL

    /** The card colour at [CARD_ALPHA]. */
    fun cardColor(p: HudPalette): Int = (p.card and 0x00FFFFFF) or (CARD_ALPHA shl 24)
}

/**
 * The overlay window. Main thread only: [arm] from onStop, [disarm] from
 * onResume and onDestroy, the tick on the main looper.
 */
class WorkoutHud(
    private val ctx: Context,
    private val snap: () -> Snapshot?,
    private val session: () -> Int,
    private val miles: () -> Boolean,
    private val theme: () -> String,
    /** The stored corner (Settings.hudCorner), read on every show and tick. */
    private val corner: () -> String = { HudCorner.DEFAULT },
    /** Store a corner through the settings path (a drag's snap). */
    private val saveCorner: (String) -> Unit = {},
) {
    private val wm by lazy { ctx.getSystemService(WindowManager::class.java) }
    private val prefs by lazy { ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }
    private val handler = Handler(Looper.getMainLooper())
    private val tickRunnable = Runnable { tick() }
    private val dp = ctx.resources.displayMetrics.density

    private var armed = false
    /** addView failed once: no retry until the next arm, so no log every second. */
    private var broken = false
    private var deniedLogged = false
    private var collapsed = false
    private var palette = HudTheme.NEUTRAL

    private var root: FrameLayout? = null
    private var card: View? = null
    private var bubble: TextView? = null
    private var speedV: TextView? = null
    private var speedU: TextView? = null
    private var inclineV: TextView? = null
    private var distV: TextView? = null
    private var distU: TextView? = null
    private var hrV: TextView? = null
    private var chevronV: TextView? = null
    private var lp: WindowManager.LayoutParams? = null
    /** The corner the window is laid out in now. */
    private var placed = HudCorner.DEFAULT
    /** A drag is in progress: the tick leaves the position alone. */
    private var dragging = false
    /** The speed value is at PAUSED_SP (true) or VALUE_SP (false); null before the first render. */
    private var speedSmall: Boolean? = null

    /** STRIDE went behind another app with a workout on. */
    fun arm() {
        if (armed) return
        armed = true
        broken = false
        deniedLogged = false
        palette = runCatching { HudTheme.of(theme()) }.getOrDefault(HudTheme.NEUTRAL)
        collapsed = prefs.getBoolean(KEY_COLLAPSED, false)
        handler.removeCallbacks(tickRunnable)
        handler.post(tickRunnable)
    }

    /** STRIDE is back in front, or going away: no window, no tick. */
    fun disarm() {
        armed = false
        handler.removeCallbacks(tickRunnable)
        detach()
    }

    private fun tick() {
        if (!armed) return
        try {
            val s = session()
            if (!HudState.isWorkout(s)) { disarm(); return }
            if (HudState.visible(armed, s, canDraw()) && !broken) {
                attach()
                // A corner changed in Settings (or anywhere else) applies now.
                val want = HudCorner.parse(corner())
                if (root != null && !dragging && want != placed) place(want)
                render(s)
            } else {
                detach()
            }
        } catch (t: Throwable) {
            // Never take the activity (and the belt's owner) down for a HUD.
            Log.w(MainActivity.TAG, "hud: tick failed, hud off until next arm", t)
            broken = true
            detach()
        }
        if (armed) handler.postDelayed(tickRunnable, TICK_MS)
    }

    private fun canDraw(): Boolean {
        val ok = Build.VERSION.SDK_INT < 23 || android.provider.Settings.canDrawOverlays(ctx)
        if (!ok && !deniedLogged) {
            deniedLogged = true
            Log.w(MainActivity.TAG, "hud: no overlay permission, not shown")
        }
        return ok
    }

    @Suppress("DEPRECATION")
    private fun attach() {
        if (root != null) return
        placed = HudCorner.parse(corner())
        val v = build()
        val type = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                   else WindowManager.LayoutParams.TYPE_PHONE
        val p = WindowManager.LayoutParams(
            if (collapsed) px(DOT_DP) else px(CARD_DP),
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            // Only the card's own bounds take touches; everything else goes to
            // the app underneath, and keys and the remote stay with it.
            // EV4: no FLAG_LAYOUT_NO_LIMITS, so the window manager itself keeps
            // the window on screen and clear of the system bars while dragged.
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply {
            title = "STRIDE HUD"
            // The default on API 30+, stated: lay out inside the status and
            // navigation bars, never under them.
            if (Build.VERSION.SDK_INT >= 30) fitInsetsTypes = android.view.WindowInsets.Type.systemBars()
        }
        cornerParams(p, placed)
        runCatching {
            wm.addView(v, p)
            root = v
            lp = p
            Log.i(MainActivity.TAG, "hud: shown at $placed")
        }.onFailure {
            broken = true
            clearViews()
            Log.w(MainActivity.TAG, "hud: addView refused", it)
        }
    }

    /**
     * Gravity and offsets for a corner: [SIDE_DP] from the side edge (as
     * before EV4), [EDGE_DP] from the top or bottom, a fixed safe margin so
     * the card never sits against the status or navigation bar.
     */
    private fun cornerParams(p: WindowManager.LayoutParams, c: String) {
        p.gravity = (if (HudCorner.isBottom(c)) Gravity.BOTTOM else Gravity.TOP) or
            (if (HudCorner.isRight(c)) Gravity.RIGHT else Gravity.LEFT)
        p.x = px(SIDE_DP)
        p.y = px(EDGE_DP)
    }

    /** Move the shown window to a corner. */
    private fun place(c: String) {
        val v = root ?: return
        val p = lp ?: return
        placed = c
        cornerParams(p, c)
        runCatching { wm.updateViewLayout(v, p) }
            .onFailure { Log.w(MainActivity.TAG, "hud: move failed", it) }
        chevronV?.text = HudCorner.chevron(c)
    }

    /** Resize the window for the card or the dot. */
    private fun resize() {
        val v = root ?: return
        val p = lp ?: return
        p.width = if (collapsed) px(DOT_DP) else px(CARD_DP)
        runCatching { wm.updateViewLayout(v, p) }
            .onFailure { Log.w(MainActivity.TAG, "hud: resize failed", it) }
    }

    /**
     * Drag on the card's background and on the dot (owner 2027-01-01, EV4).
     *
     * Not on RETURN or the collapse button: those are clickable children and
     * consume their own touches, so the card never sees them. A press that
     * stays within [DRAG_SLOP_PX] moves nothing; on the dot it stays a tap. A
     * drag moves the window by the finger's delta, in the current corner's
     * own axes (x grows leftward from a right corner, y upward from a bottom
     * one), clamped to the screen, and on lift snaps to the nearest corner and
     * stores it through the settings path, the same value Settings → Display →
     * Card position writes.
     */
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private fun dragListener() = object : View.OnTouchListener {
        private var downX = 0f
        private var downY = 0f
        private var startX = 0
        private var startY = 0
        private var moving = false

        override fun onTouch(v: View, e: android.view.MotionEvent): Boolean {
            val p = lp ?: return false
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY
                    startX = p.x; startY = p.y
                    moving = false
                    // The card's background is not clickable, so it must claim
                    // the press to see the rest; the dot claims it itself.
                    return !v.isClickable
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (!moving && HudCorner.isDrag(dx, dy, DRAG_SLOP_PX)) {
                        moving = true
                        dragging = true
                        // The dot's pending tap is cancelled: a drag is not a tap.
                        if (v.isClickable) {
                            val cancel = android.view.MotionEvent.obtain(e)
                            cancel.action = android.view.MotionEvent.ACTION_CANCEL
                            v.onTouchEvent(cancel)
                            cancel.recycle()
                        }
                    }
                    if (!moving) return !v.isClickable
                    val sx = if (HudCorner.isRight(placed)) -dx else dx
                    val sy = if (HudCorner.isBottom(placed)) -dy else dy
                    val dm = screen()
                    val w = (root?.width ?: 0).coerceAtLeast(1)
                    val h = (root?.height ?: 0).coerceAtLeast(1)
                    // Kept on screen and at least EDGE_DP from the top and bottom;
                    // the window manager also keeps it inside the system bars.
                    val minY = px(EDGE_DP)
                    p.x = (startX + sx.toInt()).coerceIn(0, (dm.widthPixels - w).coerceAtLeast(0))
                    p.y = (startY + sy.toInt()).coerceIn(minY, (dm.heightPixels - h - minY).coerceAtLeast(minY))
                    root?.let { r -> runCatching { wm.updateViewLayout(r, p) } }
                    return true
                }
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                    if (!moving) return !v.isClickable
                    moving = false
                    dragging = false
                    snapToCorner()
                    return true
                }
            }
            return !v.isClickable
        }
    }

    /** Lift after a drag: the corner nearest the window's centre, stored. */
    private fun snapToCorner() {
        val r = root ?: return
        val at = IntArray(2)
        r.getLocationOnScreen(at)
        val dm = screen()
        val c = HudCorner.nearest(at[0] + r.width / 2f, at[1] + r.height / 2f,
            dm.widthPixels.toFloat(), dm.heightPixels.toFloat())
        place(c)
        runCatching { saveCorner(c) }
            .onFailure { Log.w(MainActivity.TAG, "hud: corner not saved", it) }
        Log.i(MainActivity.TAG, "hud: snapped to $c")
    }

    @Suppress("DEPRECATION")
    private fun screen(): android.util.DisplayMetrics {
        val dm = android.util.DisplayMetrics()
        wm.defaultDisplay.getRealMetrics(dm)
        return dm
    }

    private fun detach() {
        val v = root ?: return
        runCatching { wm.removeView(v) }
            .onFailure { Log.w(MainActivity.TAG, "hud: removeView failed", it) }
        clearViews()
        Log.i(MainActivity.TAG, "hud: hidden")
    }

    private fun clearViews() {
        root = null; card = null; bubble = null
        speedV = null; speedU = null; inclineV = null; distV = null; distU = null; hrV = null
        chevronV = null; lp = null; dragging = false; speedSmall = null
    }

    private fun render(s: Int) {
        val sn = snap()
        val mi = miles()
        val kph = sn?.speed ?: 0.0
        speedV?.let {
            it.put(HudFormat.speedOrPaused(kph, mi, s))
            // PAUSED is a word, not a number: at the value size it would not fit
            // its column (EV4), so it drops to PAUSED_SP; numbers stay VALUE_SP.
            val small = s == Session.PAUSED
            if (speedSmall != small) {
                speedSmall = small
                it.textSize = if (small) PAUSED_SP else VALUE_SP
            }
        }
        speedU?.let {
            it.put(HudFormat.speedUnit(mi))
            val vis = if (s == Session.PAUSED) View.GONE else View.VISIBLE
            if (it.visibility != vis) it.visibility = vis
        }
        inclineV?.put(sn?.let { HudFormat.incline(it.incline) } ?: HudFormat.NONE)
        distV?.put(sn?.let { HudFormat.distance(it.distance, mi) } ?: HudFormat.NONE)
        distU?.put(HudFormat.unit(mi))
        hrV?.put(HudFormat.pulse(sn?.pulse ?: 0))
        bubble?.put(HudFormat.bubble(kph, mi, s))
    }

    /** Set text only when it changed. */
    private fun TextView.put(s: String) {
        if (tag != s) { tag = s; text = s }
    }

    private fun setCollapsed(c: Boolean) {
        collapsed = c
        prefs.edit().putBoolean(KEY_COLLAPSED, c).apply()
        card?.visibility = if (c) View.GONE else View.VISIBLE
        bubble?.visibility = if (c) View.VISIBLE else View.GONE
        resize()
    }

    private fun returnToStride() {
        val i = Intent(ctx, MainActivity::class.java).addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or
                Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        runCatching { ctx.startActivity(i) }
            .onFailure { Log.w(MainActivity.TAG, "hud: return refused", it) }
        // No detach here: onResume disarms. A refused start keeps the HUD up.
    }

    // --- views ---------------------------------------------------------------

    private fun px(v: Int) = (v * dp).toInt()

    private fun rounded(fill: Int, radiusDp: Int, stroke: Int) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = radiusDp * dp
        setStroke(px(1).coerceAtLeast(1), stroke)
    }

    private fun text(t: String, size: Float, color: Int, bold: Boolean = false) =
        TextView(ctx).apply {
            text = t
            textSize = size
            setTextColor(color)
            includeFontPadding = false
            if (bold) typeface = Typeface.DEFAULT_BOLD
        }

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private fun build(): FrameLayout {
        val p = palette
        val fill = HudTheme.cardColor(p)
        val frame = FrameLayout(ctx)

        // EV4: the window is CARD_DP wide (set in attach/resize) and the card
        // fills it. Before, a WRAP_CONTENT window was measured at the
        // platform's preferred dialog width first, and the labels wrapped
        // mid-word ("SPEE", "INCLI") in a 264 px card.
        val body = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(fill, p.radiusDp, p.border)
            setPadding(px(14), px(12), px(14), px(12))
            setOnTouchListener(dragListener())
        }
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }

        fun one(t: TextView) = t.apply { maxLines = 1; setSingleLine(true) }
        fun cell(label: String, unit: String): Triple<LinearLayout, TextView, TextView> {
            val v = one(text("", VALUE_SP, p.text, bold = true))
            val u = one(text(unit, SMALL_SP, p.dim))
            val c = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(px(4), 0, px(4), 0)
                addView(one(text(label, SMALL_SP, p.dim).apply { letterSpacing = 0.05f }))
                addView(v, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = px(4) })
                addView(u)
            }
            return Triple(c, v, u)
        }
        val sp = cell("SPEED", "km/h"); speedV = sp.second; speedU = sp.third
        val inc = cell("INCLINE", "%"); inclineV = inc.second
        val dist = cell("DISTANCE", "km"); distV = dist.second; distU = dist.third
        // Same shape as the others (EV4): a dash until a strap reads, unit always bpm.
        val hr = cell("HEART", "bpm"); hrV = hr.second
        // EV5: "bpm" was cut on its left on the console. The column is never
        // narrower than its widest small text, measured in that text size.
        val unitPaint = hr.third.paint
        val labelPaint = (hr.first.getChildAt(0) as TextView).paint
        hr.first.minimumWidth = HudFormat.columnMinWidth(
            listOf(unitPaint.measureText("bpm"), labelPaint.measureText("HEART")),
            px(4), px(44))
        hr.third.minWidth = kotlin.math.ceil(unitPaint.measureText("bpm")).toInt() + 2
        // Each column its content's width plus an equal share of what is left.
        listOf(sp, inc, dist, hr).forEach {
            row.addView(it.first, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        body.addView(row, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        // EV5: RETURN's right cap was clipped on the console. RETURN now takes
        // exactly the width left after a 12 dp gap and the fixed 56 dp chevron
        // circle; the pill is its own background, so it is never wider than
        // the view, and the label sits inside its padding on one line.
        val buttons = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        buttons.addView(one(text("RETURN", 16f, p.accent, bold = true)).apply {
            gravity = Gravity.CENTER
            letterSpacing = 0.2f
            minWidth = 0
            minimumWidth = 0
            setPadding(px(12), 0, px(12), 0)
            background = rounded(0, p.radiusDp.coerceAtMost(28), p.accent)
            isClickable = true
            setOnClickListener { returnToStride() }
        }, LinearLayout.LayoutParams(0, px(56), 1f).apply { marginEnd = px(12) })
        // EV4: a chevron toward the screen edge, not a minus ("remove").
        // EV5: a fixed-size circle.
        val fold = text(HudCorner.chevron(placed), 30f, p.text, bold = true).apply {
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setStroke(px(1).coerceAtLeast(1), p.border)
            }
            isClickable = true
            contentDescription = "Collapse"
            setOnClickListener { setCollapsed(HudState.toggle(collapsed)) }
        }
        chevronV = fold
        buttons.addView(fold, LinearLayout.LayoutParams(px(56), px(56)))
        body.addView(buttons, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = px(12) })

        val dot = text("", 16f, p.text, bold = true).apply {
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(fill)
                setStroke(px(2), p.accent)
            }
            isClickable = true
            setOnClickListener { setCollapsed(HudState.toggle(collapsed)) }
            // A tap expands; a press that travels past the slop drags instead.
            setOnTouchListener(dragListener())
        }

        frame.addView(body, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.END))
        frame.addView(dot, FrameLayout.LayoutParams(px(56), px(56), Gravity.TOP or Gravity.END))
        card = body
        bubble = dot
        body.visibility = if (collapsed) View.GONE else View.VISIBLE
        dot.visibility = if (collapsed) View.VISIBLE else View.GONE
        return frame
    }

    companion object {
        private const val PREFS = "stride_hud"
        private const val KEY_COLLAPSED = "collapsed"
        private const val TICK_MS = 1000L
        /** Expanded card width (EV4; was WRAP_CONTENT, measured 264 px). */
        const val CARD_DP = 330
        /** Collapsed dot. */
        const val DOT_DP = 56
        /** From the left or right screen edge, as before EV4. */
        const val SIDE_DP = 16
        /** From the top or bottom: a safe margin clear of the system bars. */
        const val EDGE_DP = 24
        /** Movement before a press becomes a drag, px (owner: 12 px). */
        const val DRAG_SLOP_PX = 12f
        const val VALUE_SP = 28f
        const val PAUSED_SP = 20f
        /** Labels and units (EV4: 12 sp, was 11 and 12). */
        const val SMALL_SP = 12f
    }
}
