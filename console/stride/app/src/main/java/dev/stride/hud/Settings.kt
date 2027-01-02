package dev.stride.hud

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/**
 * Everything about *this* installation, rather than about treadmills.
 *
 * The console shipped with a household baked into it. Not as configuration
 * anyone had chosen to inline, but as the ordinary residue of building
 * something for one house: four names in an HTML array, a broker in
 * `local.properties`, kilometres everywhere, and — the one that actually
 * changed behaviour — a live coach gated on `walker == "Sam"`, so a second
 * person in the same house silently got a different product.
 *
 * Three rules this file exists to hold:
 *
 * * **A default must be a working treadmill.** Nothing here is required. With
 *   no broker set and no people added, the deck still runs, still counts, still
 *   coaches from its built-in lines. Home Assistant is an addition, never a
 *   dependency — so a fresh install is usable before it is configured.
 *
 * * **Preferences are not permissions.** Anything the *board* reports —
 *   incline range, speed range — is read from the machine and is not in here.
 *   Storing a max incline someone typed would be storing a way to ask the deck
 *   for something it cannot do.
 *
 * * **Per-person things belong to the person.** Coaching and publishing are
 *   properties of a walker, not of the console, which is the whole fix for the
 *   name comparison.
 *
 * Stored in SharedPreferences because it is a handful of scalars and one small
 * list, read at start-up and on every settings save. A database would be a
 * database to maintain.
 *
 * Modified in the fork ernie/stride (Apache-2.0 §4b): `hidden_apps`, the apps
 * kept off the Apps panel, `hud_corner`, the floating HUD's corner, and (EV8)
 * `speaker_live`, the speaker keep-alive (SpeakerKeepAlive), and (EV9)
 * `programs_on` and `program_banner_every` for training programs and the
 * walker's `max_kph`, and (EV10) `program_progress` and `program_history`,
 * each walker's place and sessions in each program, kept through a settings
 * reset, and a setter for `max_kph`, and (EV14) `route_library_url`, where
 * BROWSE finds the route library, and `route_view`, the map or the hills
 * while walking a route with a map,
 * marked "Fork (ernie/stride)".
 */
class Settings(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE)

    companion object {
        // --- people ---
        const val PEOPLE = "people"
        const val DEFAULT_WALKER = "default_walker"
        const val ALLOW_GUEST = "allow_guest"

        /** Sentinel for "do not assume, ask on the welcome screen". */
        const val ASK = ""

        // --- units ---
        const val UNITS = "units"           // "km" | "mi"

        // --- home assistant ---
        const val HA_ENABLED = "ha_enabled"
        const val MQTT_HOST = "mqtt_host"
        const val MQTT_PORT = "mqtt_port"
        const val MQTT_USER = "mqtt_user"
        const val MQTT_PASS = "mqtt_pass"
        const val MQTT_TLS = "mqtt_tls"
        const val MQTT_PREFIX = "mqtt_prefix"

        // --- deck ---
        const val WARMUP_MIN = "warmup_min"
        const val COOLDOWN_MIN = "cooldown_min"
        const val RED_BUTTON = "red_button"       // "cooldown" | "stop"
        const val STOP_FEEL = "stop_feel"         // "quick" | "gentle" | "very_gentle"
        val COOLDOWN_CHOICES = listOf(2, 3, 5)
        const val WARMUP_KPH = "warmup_kph"
        const val INCLINE_RATE = "incline_rate"   // "gentle" | "normal" | "quick"
        const val OPEN_LAP_MIN = "open_lap_min"

        // --- coach ---
        const val COACH_ON = "coach_on"
        const val COACH_TALK = "coach_talk"       // "sparing" | "normal" | "chatty"
        const val COACH_VOICE = "coach_voice"
        const val COACH_REMOTE = "coach_remote"
        const val COACH_MILESTONES = "coach_milestones"

        // --- heart rate ---
        const val HR_SOURCE = "hr_source"         // "auto" | "strap" | "grips"
        const val HR_ADDR = "hr_addr"
        const val HR_NAME = "hr_name"

        // --- display ---
        const val SLEEP_MIN = "sleep_min"
        const val CLOCK_24 = "clock_24"
        const val BRIGHTNESS = "brightness"       // "dim" | "normal" | "bright"
        const val KEEP_AWAKE = "keep_awake"
        const val PHONE_LINK = "phone_link"

        // --- apps panel (Fork (ernie/stride)) ---
        /** Package names kept off the Apps panel, stored as a JSON array string. */
        const val HIDDEN_APPS = "hidden_apps"

        // --- workout HUD (Fork (ernie/stride), EV4) ---
        /** Corner of the floating HUD: "top-left" | "top-right" | "bottom-left" | "bottom-right". */
        const val HUD_CORNER = "hud_corner"

        // --- speaker keep-alive (Fork (ernie/stride), EV8) ---
        /** Play silence while the display is off in a workout, so the amp does not hiss. */
        const val SPEAKER_LIVE = "speaker_live"

        // --- training programs (Fork (ernie/stride), EV9) ---
        /** The kill switch: off, no program can be listed or started. */
        const val PROGRAMS_ON = "programs_on"
        /** The warning banner before every program session. Read by the page. */
        const val PROGRAM_BANNER_EVERY = "program_banner_every"
        /** EV10: where each walker is in each program. See ProgramProgress. */
        const val PROGRAM_PROGRESS = "program_progress"
        /** EV10: each walker's program sessions, for the summary screen. See ProgramHistory. */
        const val PROGRAM_HISTORY = "program_history"

        // --- route library (Fork (ernie/stride), EV14) ---
        /** The library's index.json. Blank means [Library.DEFAULT_URL]. */
        const val ROUTE_LIBRARY_URL = "route_library_url"
        /** "map" or "hills": what the middle of the screen shows on a route that has a map. */
        const val ROUTE_VIEW = "route_view"

        /**
         * How fast a guided walk may move the deck, as three named presets
         * rather than two millisecond fields.
         *
         * `INCLINE_STEP` and `INCLINE_EVERY_MS` are a safety-shaped pair: they
         * are the reason the biggest jump in any template takes half a minute
         * to arrive rather than landing under someone mid-stride. Exposed as
         * raw numbers, somebody eventually sets five percent every five hundred
         * milliseconds. Named presets keep the reasoning attached.
         */
        val INCLINE_RATES = mapOf(
            "gentle" to Pair(0.5, 4000L),
            "normal" to Pair(1.0, 3000L),
            "quick" to Pair(1.0, 1500L),
        )
    }

    // --- people ---------------------------------------------------------------

    /**
     * One walker.
     *
     * @param coached  may the live coach speak to them
     * @param publish  do their walks leave the console for Home Assistant
     *
     * Both default true for someone added deliberately, and both are the
     * replacement for the name comparison. Coaching is a preference; publishing
     * is closer to consent, and it is the reason a household member can use the
     * treadmill without appearing on somebody else's dashboard.
     */
    data class Person(
        val id: String,
        val name: String,
        val coached: Boolean,
        val publish: Boolean,
        /** `person.jane_doe`, or empty for somebody who exists only here. */
        val haPerson: String = "",
        /**
         * Years, or 0 for "has not said" — which is the default and stays the
         * default. It buys one thing: heart-rate zones, via the usual
         * 220-minus-age. That formula is crude enough (±10-12 bpm between two
         * people of the same age) that the coach talks in its terms rather than
         * quoting it, and a walker who leaves this alone still gets effort
         * coaching measured against their own session average instead. Nobody
         * has to tell a treadmill their age to be coached by it.
         *
         * Per person, not per console: there is a person registry here because
         * more than one person walks on this machine, and one shared age would
         * be wrong for all but one of them.
         */
        val age: Int = 0,
        /**
         * Kilograms, or 0 for unknown. Arrives from Stride Companion, out of
         * Apple Health, and is never asked for on the console.
         */
        val weightKg: Double = 0.0,
        /** Fork (ernie/stride), EV9: this walker's top speed in a program, km/h, or 0 for not set. */
        val maxKph: Double = 0.0,
    ) {
        fun json(): JSONObject = JSONObject()
            .put("id", id).put("name", name)
            .put("coached", coached).put("publish", publish)
            .put("ha_person", haPerson)
            .put("age", age)
            .put("weight_kg", weightKg)
            .put("max_kph", maxKph)   // Fork (ernie/stride), EV9

        /**
         * Maximum heart rate, or 0 if unknown.
         *
         * Clamped to an age this formula means anything for. Below about 13 and
         * above about 100 it is extrapolation, and a zone floor built on it
         * would be a number the console had made up.
         */
        val maxPulse: Int get() = if (age in 13..100) 220 - age else 0
    }

    /**
     * A stable identity, fixed when somebody is added and never derived again.
     *
     * The id used to *be* the name — `slug(who)` at publish time — which meant
     * a rename silently orphaned every reading taken under the old spelling.
     * "Kez" becoming "Sam" started a second person's history and left the
     * first one frozen in Home Assistant looking like somebody who had stopped
     * walking.
     *
     * The name is now a label. The id is the thing, and it is deliberately
     * still the slug *at creation*, so existing devices — `stride_person_sam`
     * and `stride_person_alex`, with real history behind them — keep working
     * untouched rather than needing a migration.
     */
    private fun freshId(name: String, taken: Set<String>): String {
        val base = name.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_')
            .ifBlank { "walker" }
        if (base !in taken) return base
        var n = 2
        while ("${base}_$n" in taken) n++
        return "${base}_$n"
    }

    fun addPerson(name: String, haPerson: String = ""): Person? {
        val clean = name.trim().take(20)
        if (clean.isBlank()) return null
        val list = people().toMutableList()
        if (list.any { it.name.equals(clean, ignoreCase = true) }) return null
        val p = Person(
            id = freshId(clean, list.map { it.id }.toSet()),
            name = clean,
            coached = true,
            // Somebody who is not in Home Assistant has nothing there to be
            // recorded against, so it starts off. It can be turned on — it
            // simply creates a device with no matching person, which is a
            // reasonable thing to want for a housemate with no HA account.
            publish = haPerson.isNotEmpty(),
            haPerson = haPerson,
        )
        list += p
        savePeople(list)
        return p
    }

    /**
     * Empty by default, and deliberately so.
     *
     * A console that ships with four strangers' names on the welcome screen is
     * worse than one that asks. When the list is empty the UI offers a single
     * guest walk and a way to add somebody.
     */
    fun people(): List<Person> {
        val raw = prefs.getString(PEOPLE, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                val name = o.getString("name")
                Person(
                    // Older entries predate stable ids; fall back to the slug
                    // they were already being published under.
                    id = o.optString("id").ifBlank {
                        name.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_')
                    },
                    name = name,
                    coached = o.optBoolean("coached", true),
                    publish = o.optBoolean("publish", true),
                    haPerson = o.optString("ha_person"),
                    // Absent for everyone who existed before zones did, which
                    // is the same as declining to say — see Person.age.
                    age = o.optInt("age", 0),
                    weightKg = o.optDouble("weight_kg", 0.0).takeIf { !it.isNaN() } ?: 0.0,
                    // Fork (ernie/stride), EV9: absent for everyone so far, which is "not set".
                    maxKph = o.optDouble("max_kph", 0.0).takeIf { !it.isNaN() && it > 0.0 } ?: 0.0,
                )
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun savePeople(list: List<Person>) {
        prefs.edit().putString(
            PEOPLE, JSONArray().apply { list.forEach { put(it.json()) } }.toString()
        ).apply()
        // A default that no longer names anybody would silently start every
        // walk as a guest. Drop it and let the welcome screen ask instead.
        if (list.none { it.name == defaultWalker() }) {
            prefs.edit().putString(DEFAULT_WALKER, ASK).apply()
        }
    }

    fun person(name: String): Person? = people().firstOrNull { it.name == name }
    fun personById(id: String): Person? = people().firstOrNull { it.id == id }

    /**
     * May the coach speak to this walker, and may their walk be published.
     *
     * **Unknown walkers get neither.** A guest is someone who has not agreed to
     * anything, so their walk stays on the console. That is the opposite of the
     * old behaviour, where an unrecognised name simply meant "not Sam" and
     * fell through to no coaching but full publishing.
     */
    fun coachedFor(name: String): Boolean = person(name)?.coached ?: false
    fun publishFor(name: String): Boolean = person(name)?.publish ?: false

    fun defaultWalker(): String = prefs.getString(DEFAULT_WALKER, ASK) ?: ASK
    fun allowGuest(): Boolean = prefs.getBoolean(ALLOW_GUEST, true)

    // --- units ----------------------------------------------------------------

    fun units(): String = prefs.getString(UNITS, "km") ?: "km"
    fun metric(): Boolean = units() == "km"

    // --- home assistant -------------------------------------------------------

    /**
     * Off until somebody sets a broker.
     *
     * The old build compiled credentials in from `local.properties`, so a clone
     * without those keys produced an app that could not connect — which the
     * comment there called "the right way to fail", and was, for one house. For
     * anyone else it is an app that ships someone else's password or does not
     * work. Runtime configuration is the only version of this that can be
     * released.
     */
    fun haEnabled(): Boolean = prefs.getBoolean(HA_ENABLED, false) && mqttHost().isNotBlank()

    fun mqttHost(): String = prefs.getString(MQTT_HOST, "") ?: ""
    fun mqttPort(): Int = prefs.getInt(MQTT_PORT, 1883)
    fun mqttUser(): String = prefs.getString(MQTT_USER, "") ?: ""
    fun mqttPass(): String = prefs.getString(MQTT_PASS, "") ?: ""
    fun mqttTls(): Boolean = prefs.getBoolean(MQTT_TLS, false)
    fun mqttPrefix(): String = (prefs.getString(MQTT_PREFIX, "stride") ?: "stride")
        .trim().trim('/').ifBlank { "stride" }

    fun brokerUri(): String =
        "${if (mqttTls()) "ssl" else "tcp"}://${mqttHost()}:${mqttPort()}"

    /**
     * First run only: adopt whatever was compiled in, then never look again.
     *
     * Moving the broker from `BuildConfig` to settings would otherwise take a
     * working console offline the moment it was updated — Home Assistant would
     * simply stop hearing from a treadmill that had been publishing happily for
     * a week, with nothing on screen to say why. That is a bad way to ship an
     * improvement.
     *
     * So `local.properties` becomes a *seed* rather than the source. A dev
     * build carries it in and this copies it to settings once, where it can
     * then be edited on the console like everything else. A public build has no
     * such keys, so `secret()` yields empty strings, nothing is seeded, and
     * Home Assistant stays off until somebody fills it in — which is the
     * behaviour that made the compiled-in version defensible in the first
     * place, now without shipping anyone's password.
     *
     * Keyed on a marker rather than on the fields being blank, so clearing the
     * broker on purpose is not undone at the next start-up.
     */
    fun seedFromBuildConfig() {
        if (prefs.getBoolean("seeded", false)) return
        prefs.edit().putBoolean("seeded", true).apply()

        val uri = BuildConfig.MQTT_BROKER
        if (uri.isBlank()) return

        // "tcp://host:1883" — the shape build.gradle.kts writes.
        val bare = uri.substringAfter("://")
        val host = bare.substringBefore(":")
        val port = bare.substringAfter(":", "1883").toIntOrNull() ?: 1883
        if (host.isBlank()) return

        prefs.edit()
            .putString(MQTT_HOST, host)
            .putInt(MQTT_PORT, port)
            .putString(MQTT_USER, BuildConfig.MQTT_USER)
            .putString(MQTT_PASS, BuildConfig.MQTT_PASS)
            .putBoolean(MQTT_TLS, uri.startsWith("ssl"))
            .putBoolean(HA_ENABLED, true)
            .apply()
    }

    // --- deck -----------------------------------------------------------------

    fun warmupMs(): Long = prefs.getInt(WARMUP_MIN, 2) * 60_000L
    fun cooldownMs(): Long = cooldownMin() * 60_000L

    /** Any length could be stored before this was a choice of three. */
    private fun cooldownMin(): Int = prefs.getInt(COOLDOWN_MIN, 2)
        .let { m -> COOLDOWN_CHOICES.minByOrNull { Math.abs(it - m) } ?: 2 }

    /** What the red button does mid-workout. Once cooling down it is always STOP. */
    fun redButton(): String =
        if (prefs.getString(RED_BUTTON, "cooldown") == "stop") "stop" else "cooldown"

    /** How PAUSE and STOP bring the belt to rest. See MainActivity.beginStop. */
    fun stopFeel(): String = when (val f = prefs.getString(STOP_FEEL, "quick")) {
        "gentle", "very_gentle" -> f
        else -> "quick"
    }

    fun warmupKph(): Double = prefs.getFloat(WARMUP_KPH, 2.0f).toDouble()
    fun openLapMin(): Int = prefs.getInt(OPEN_LAP_MIN, 20)

    fun inclineStep(): Double =
        INCLINE_RATES[prefs.getString(INCLINE_RATE, "normal")]?.first ?: 1.0

    fun inclineEveryMs(): Long =
        INCLINE_RATES[prefs.getString(INCLINE_RATE, "normal")]?.second ?: 3000L

    // --- coach ----------------------------------------------------------------

    fun coachOn(): Boolean = prefs.getBoolean(COACH_ON, true)
    fun coachTalk(): String = prefs.getString(COACH_TALK, "normal") ?: "normal"
    fun coachRemote(): Boolean = prefs.getBoolean(COACH_REMOTE, true)
    fun coachMilestones(): Boolean = prefs.getBoolean(COACH_MILESTONES, true)
    fun coachVoice(): String = prefs.getString(COACH_VOICE, "Supportive Friend")
        ?: "Supportive Friend"

    /** Multiplies every gap in [Coach]. Sparing talks about half as often. */
    fun coachGapScale(): Double = when (prefs.getString(COACH_TALK, "normal")) {
        "sparing" -> 2.0
        "chatty" -> 0.6
        else -> 1.0
    }

    // --- heart rate -----------------------------------------------------------

    fun hrSource(): String = prefs.getString(HR_SOURCE, "auto") ?: "auto"
    fun hrAddr(): String = prefs.getString(HR_ADDR, "") ?: ""
    fun hrName(): String = prefs.getString(HR_NAME, "") ?: ""

    fun saveStrap(addr: String, name: String) {
        prefs.edit().putString(HR_ADDR, addr).putString(HR_NAME, name).apply()
    }

    fun forgetStrap() {
        prefs.edit().remove(HR_ADDR).remove(HR_NAME).apply()
    }

    // --- display --------------------------------------------------------------

    fun sleepMs(): Long = prefs.getInt(SLEEP_MIN, 5) * 60_000L
    fun clock24(): Boolean = prefs.getBoolean(CLOCK_24, true)
    fun keepAwake(): Boolean = prefs.getBoolean(KEEP_AWAKE, true)

    /** Off until somebody turns it on: the iPhone app it is for is not out yet. */
    fun phoneLink(): Boolean = prefs.getBoolean(PHONE_LINK, false)
    fun phoneLinkChosen(): Boolean = prefs.contains(PHONE_LINK)

    fun brightness(): Float = when (prefs.getString(BRIGHTNESS, "normal")) {
        "dim" -> 0.35f
        "bright" -> 1.0f
        else -> 0.7f
    }

    // --- apps panel (Fork (ernie/stride)) --------------------------------------

    /** Written through [set] like any string setting; unreadable means none hidden. */
    fun hiddenApps(): List<String> = runCatching {
        val a = JSONArray(prefs.getString(HIDDEN_APPS, "[]") ?: "[]")
        (0 until a.length()).map { a.getString(it) }
    }.getOrDefault(emptyList())

    // --- workout HUD (Fork (ernie/stride), EV4) ----------------------------------

    /** Written by Settings → Display → Card position and by the HUD's drag snap. */
    fun hudCorner(): String = HudCorner.parse(prefs.getString(HUD_CORNER, HudCorner.DEFAULT))

    // --- speaker keep-alive (Fork (ernie/stride), EV8) ---------------------------

    /** Settings → Display; on unless turned off. Read on every snapshot. */
    fun speakerLive(): Boolean = prefs.getBoolean(SPEAKER_LIVE, true)

    // --- training programs (Fork (ernie/stride), EV9) -----------------------------

    /** On unless turned off. Checked wherever a program is listed or started. */
    fun programsOn(): Boolean = prefs.getBoolean(PROGRAMS_ON, true)
    /** On unless turned off. No native behaviour: the page decides when the banner shows. */
    fun programBannerEvery(): Boolean = prefs.getBoolean(PROGRAM_BANNER_EVERY, true)

    /** EV10: a walker's place in one program and level, or null. A blank id (Guest) is always null. */
    fun programProgress(walkerId: String, programId: String, levelId: String): ProgramProgress.Spot? =
        ProgramProgress.read(prefs.getString(PROGRAM_PROGRESS, null), walkerId, programId, levelId)

    /**
     * EV10: change a walker's place in one program and level. Read, changed and
     * written in one step, because the finish arrives on the poll thread and a
     * skip on the page's. A blank id (Guest) writes nothing.
     */
    @Synchronized fun updateProgramProgress(walkerId: String, programId: String, levelId: String,
                                            change: (ProgramProgress.Spot?) -> ProgramProgress.Spot): ProgramProgress.Spot? {
        if (walkerId.isBlank()) return null
        val all = prefs.getString(PROGRAM_PROGRESS, null)
        val s = change(ProgramProgress.read(all, walkerId, programId, levelId))
        prefs.edit().putString(PROGRAM_PROGRESS, ProgramProgress.write(all, walkerId, programId, levelId, s)).apply()
        return s
    }

    /** EV10: a walker's sessions in one program and level, newest first. Empty for a Guest. */
    fun programHistory(walkerId: String, programId: String, levelId: String): List<ProgramHistory.Run> =
        ProgramHistory.read(prefs.getString(PROGRAM_HISTORY, null), walkerId, programId, levelId)

    /** EV10: keep one finished session. A blank id (Guest) writes nothing. */
    @Synchronized fun addProgramRun(walkerId: String, programId: String, levelId: String, r: ProgramHistory.Run) {
        if (walkerId.isBlank()) return
        val all = prefs.getString(PROGRAM_HISTORY, null)
        prefs.edit().putString(PROGRAM_HISTORY, ProgramHistory.add(all, walkerId, programId, levelId, r)).apply()
    }

    /** EV10: RESTART PROGRAM: this walker's place and sessions in one program and level, gone. */
    @Synchronized fun resetProgram(walkerId: String, programId: String, levelId: String) {
        if (walkerId.isBlank()) return
        prefs.edit()
            .putString(PROGRAM_PROGRESS, ProgramProgress.clear(prefs.getString(PROGRAM_PROGRESS, null), walkerId, programId, levelId))
            .putString(PROGRAM_HISTORY, ProgramHistory.drop(prefs.getString(PROGRAM_HISTORY, null), walkerId, programId, levelId))
            .apply()
    }

    /** EV10: a walker's top speed in a program, km/h; 0 clears it. Nobody by that name, nothing changes. */
    fun setMaxKph(name: String, kph: Double) {
        savePeople(people().map { if (it.name == name) it.copy(maxKph = kph.coerceAtLeast(0.0)) else it })
    }

    // --- route library (Fork (ernie/stride), EV14) -------------------------------

    /** Where BROWSE looks. A cleared box goes back to the owner's address rather than to nothing. */
    fun routeLibraryUrl(): String =
        prefs.getString(ROUTE_LIBRARY_URL, "")?.trim()?.takeIf { it.isNotEmpty() } ?: Library.DEFAULT_URL

    /** The map unless somebody chose the hills. Slopes-only routes show their hills whatever this says. */
    fun routeView(): String = if (prefs.getString(ROUTE_VIEW, "map") == "hills") "hills" else "map"

    // --- the whole thing, for the settings screen ------------------------------

    /**
     * One object the settings UI renders from, so the screen cannot drift from
     * the store by holding its own idea of a default.
     */
    fun json(): JSONObject = JSONObject()
        .put("people", JSONArray().apply { people().forEach { put(it.json()) } })
        .put(DEFAULT_WALKER, defaultWalker())
        .put(ALLOW_GUEST, allowGuest())
        .put(UNITS, units())
        .put(HA_ENABLED, prefs.getBoolean(HA_ENABLED, false))
        .put(MQTT_HOST, mqttHost())
        .put(MQTT_PORT, mqttPort())
        .put(MQTT_USER, mqttUser())
        // Deliberately not the password.
        //
        // This object is handed to the settings page, and anything that can
        // read the page can read it — which on a debug build is anyone with
        // the DevTools socket. The screen only ever needed to know *whether*
        // a password is stored, so that is all it gets. The key is absent
        // rather than empty on purpose: a reader that wants the password now
        // gets `undefined` and fails loudly, where "" would quietly read as
        // "no password set". See field() in stride-settings.js for the other
        // half — an untouched box does not clear what it cannot see.
        .put("mqtt_pass_set", mqttPass().isNotEmpty())
        .put(MQTT_TLS, mqttTls())
        .put(MQTT_PREFIX, mqttPrefix())
        .put(WARMUP_MIN, prefs.getInt(WARMUP_MIN, 2))
        .put(COOLDOWN_MIN, cooldownMin())
        .put(RED_BUTTON, redButton())
        .put(STOP_FEEL, stopFeel())
        .put(WARMUP_KPH, prefs.getFloat(WARMUP_KPH, 2.0f).toDouble())
        .put(INCLINE_RATE, prefs.getString(INCLINE_RATE, "normal"))
        .put(OPEN_LAP_MIN, openLapMin())
        .put(COACH_ON, coachOn())
        .put(COACH_TALK, prefs.getString(COACH_TALK, "normal"))
        .put(COACH_VOICE, coachVoice())
        .put(COACH_REMOTE, coachRemote())
        .put(COACH_MILESTONES, coachMilestones())
        .put(HR_SOURCE, hrSource())
        .put(HR_ADDR, hrAddr())
        .put(HR_NAME, hrName())
        .put(SLEEP_MIN, prefs.getInt(SLEEP_MIN, 5))
        .put(CLOCK_24, clock24())
        .put(BRIGHTNESS, prefs.getString(BRIGHTNESS, "normal"))
        .put(KEEP_AWAKE, keepAwake())
        .put(PHONE_LINK, phoneLink())
        .put(HIDDEN_APPS, JSONArray(hiddenApps()))   // Fork (ernie/stride)
        .put(HUD_CORNER, hudCorner())                // Fork (ernie/stride)
        .put(SPEAKER_LIVE, speakerLive())            // Fork (ernie/stride), EV8
        .put(PROGRAMS_ON, programsOn())              // Fork (ernie/stride), EV9
        .put(PROGRAM_BANNER_EVERY, programBannerEvery())   // Fork (ernie/stride), EV9
        .put(ROUTE_LIBRARY_URL, routeLibraryUrl())   // Fork (ernie/stride), EV14
        .put(ROUTE_VIEW, routeView())                // Fork (ernie/stride), EV14

    /**
     * Save one value, typed by what the key expects rather than by what
     * JavaScript happened to send. A WebView bridge hands everything over as a
     * string, and `getInt` on a key written as a String throws at read time —
     * a long way from the settings screen that caused it.
     */
    fun set(key: String, value: String) {
        val e = prefs.edit()
        when (key) {
            ALLOW_GUEST, HA_ENABLED, MQTT_TLS, COACH_ON, COACH_REMOTE,
            COACH_MILESTONES, CLOCK_24, KEEP_AWAKE, PHONE_LINK,
            SPEAKER_LIVE,     // Fork (ernie/stride), EV8
            PROGRAMS_ON, PROGRAM_BANNER_EVERY ->   // Fork (ernie/stride), EV9
                e.putBoolean(key, value == "true" || value == "1")

            MQTT_PORT, WARMUP_MIN, COOLDOWN_MIN, OPEN_LAP_MIN, SLEEP_MIN ->
                e.putInt(key, value.toIntOrNull() ?: 0)

            WARMUP_KPH ->
                e.putFloat(key, value.toFloatOrNull() ?: 2.0f)

            else -> e.putString(key, value)
        }
        e.apply()
    }

    /** Settings only. People, totals and history are not touched. */
    fun resetSettings() {
        val keep = prefs.getString(PEOPLE, null)
        val ui = prefs.getString(MainActivity.PREF_UI, MainActivity.DEFAULT_UI)
        // Fork (ernie/stride), EV10: progress belongs with the people, not the settings.
        val progress = prefs.getString(PROGRAM_PROGRESS, null)
        val runs = prefs.getString(PROGRAM_HISTORY, null)
        prefs.edit().clear()
            .putString(PEOPLE, keep)
            .putString(MainActivity.PREF_UI, ui)
            .putString(PROGRAM_PROGRESS, progress)
            .putString(PROGRAM_HISTORY, runs)
            .apply()
    }
}
