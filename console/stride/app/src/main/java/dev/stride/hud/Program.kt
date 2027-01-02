package dev.stride.hud

import org.json.JSONArray
import org.json.JSONObject

/**
 * Fork (ernie/stride), EV9: a training program, the kind that sets the belt
 * speed and the incline by itself (owner 2027-01-01).
 *
 * One format for the built-ins (assets/programs/builtin.json) and, later, for
 * programs made on the console, so there is one parser to trust. Everything is
 * in km/h and percent; the page converts for display.
 *
 * A program has levels, and each level names its paces and grades, so the same
 * weeks run faster or steeper on a harder level. Weeks hold sessions, sessions
 * hold steps. A step is either an object or the shorthand
 * `[kind, seconds, pace, grade?, hr?]`; `{repeat, steps}` repeats a block;
 * `days: n` repeats one session n times and `sessions` gives each day its own;
 * `wrap.before` and `wrap.after` go round every session.
 *
 * Pure: no Android, so it is tested on the JVM (ProgramTest). A malformed
 * program is a [Parsed.Bad] with a reason, never an exception: it comes from a
 * file, and a file can be wrong.
 */
data class Program(
    val id: String,
    val name: String,
    val version: Int,
    /** The program's own top speed, km/h, or 0 when it sets none. */
    val maxKph: Double,
    /** The slowest pace heart-rate control may use, by name. Stored now, used in a later pass. */
    val hrFloorPace: String,
    val levels: List<Level>,
    val before: List<Node>,
    val after: List<Node>,
    val weeks: List<Week>,
) {
    enum class Kind(val key: String, val word: String) {
        WARMUP("warmup", "Warm-up"), WORK("work", "Work"),
        REST("rest", "Rest"), COOLDOWN("cooldown", "Cool-down");

        companion object {
            fun of(key: String): Kind? = values().firstOrNull { it.key == key }
        }
    }

    data class Level(
        val id: String,
        val name: String,
        val paces: Map<String, Double>,
        val grades: Map<String, Double>,
        /** 0 when the level sets no top speed of its own. */
        val maxKph: Double,
        /** EV12: the heart-rate zone, fractions of HRmax. A level that names none gets the standard band. */
        val zoneLo: Double = Program.DEFAULT_ZONE_LO,
        val zoneHi: Double = Program.DEFAULT_ZONE_HI,
    )

    /** A speed or a grade as written: a name to look up per level, or a number. */
    data class Ref(val name: String?, val value: Double) {
        fun resolve(table: Map<String, Double>): Double? = if (name == null) value else table[name]
    }

    sealed class Node
    data class Spec(
        val kind: Kind,
        val label: String,
        /** Exactly one of [sec] and [metres] is above zero. */
        val sec: Double,
        val metres: Double,
        val pace: Ref,
        val grade: Ref,
        /** Fraction of HRmax, or null. Stored only: EV12 control uses the level's zone (owner's decision). */
        val hr: Pair<Double, Double>?,
    ) : Node()
    data class Repeat(val times: Int, val nodes: List<Node>) : Node()

    /** One week; [sessions] has one list per day, already expanded from `days`. */
    data class Week(val week: Int, val sessions: List<List<Node>>)

    /** A step ready to run: every name looked up, every repeat unrolled. */
    data class Step(
        val kind: Kind,
        val label: String,
        val sec: Double,
        val metres: Double,
        val kph: Double,
        val grade: Double,
        val hrLo: Double = 0.0,
        val hrHi: Double = 0.0,
    ) {
        val byDistance: Boolean get() = metres > 0.0
    }

    fun level(id: String): Level? = levels.firstOrNull { it.id == id }
    fun week(n: Int): Week? = weeks.firstOrNull { it.week == n }

    /** The steps of one session, wrap included, or null if there is no such session. */
    fun session(levelId: String, week: Int, day: Int): List<Step>? {
        val lv = level(levelId) ?: return null
        val nodes = week(week)?.sessions?.getOrNull(day - 1) ?: return null
        return expand(before + nodes + after, lv)
    }

    private fun expand(nodes: List<Node>, lv: Level): List<Step>? {
        val out = ArrayList<Step>()
        fun walk(list: List<Node>): Boolean {
            for (n in list) when (n) {
                is Repeat -> repeat(n.times) { if (!walk(n.nodes)) return false }
                is Spec -> {
                    val kph = n.pace.resolve(lv.paces) ?: return false
                    val grade = n.grade.resolve(lv.grades) ?: return false
                    out.add(Step(n.kind, n.label, n.sec, n.metres, kph, grade,
                        n.hr?.first ?: 0.0, n.hr?.second ?: 0.0))
                }
            }
            return true
        }
        return if (walk(nodes)) out else null
    }

    sealed class Parsed {
        data class Ok(val program: Program) : Parsed()
        data class Bad(val why: String) : Parsed()
    }

    /** A file of programs: the ones that parsed, and a reason for each that did not. */
    data class Loaded(val programs: List<Program>, val errors: List<String>)

    companion object {
        /** Sanity bounds for the parser. The board's own range is checked where the board is known. */
        const val MAX_SANE_KPH = 25.0
        const val MIN_SANE_GRADE = -6.0
        const val MAX_SANE_GRADE = 15.0
        const val MAX_REPEAT = 100
        /** EV12: the standard (beginner) band, for a level that names no zone. */
        const val DEFAULT_ZONE_LO = 0.55
        const val DEFAULT_ZONE_HI = 0.65

        private class Malformed(msg: String) : Exception(msg)

        private fun bad(msg: String): Nothing = throw Malformed(msg)

        fun parse(text: String): Parsed = try {
            Parsed.Ok(program(JSONObject(text)))
        } catch (e: Malformed) {
            Parsed.Bad(e.message ?: "bad program")
        } catch (e: Exception) {
            // JSONException, a wrong type, anything: a program file is data.
            Parsed.Bad(e.message ?: e.javaClass.simpleName)
        }

        /** A JSON array of programs, as builtin.json is. One bad entry does not lose the rest. */
        fun parseAll(text: String): Loaded {
            val arr = try { JSONArray(text) } catch (e: Exception) {
                return Loaded(emptyList(), listOf("not a list of programs: ${e.message}"))
            }
            val ok = ArrayList<Program>()
            val errors = ArrayList<String>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i)
                if (o == null) { errors.add("#$i: not an object"); continue }
                when (val p = parse(o.toString())) {
                    is Parsed.Ok ->
                        if (ok.any { it.id == p.program.id }) errors.add("#$i: duplicate id ${p.program.id}")
                        else ok.add(p.program)
                    is Parsed.Bad -> errors.add("#$i: ${p.why}")
                }
            }
            return Loaded(ok, errors)
        }

        private fun program(o: JSONObject): Program {
            val id = text(o, "id")
            val where = "program $id"
            val levels = list(o, "levels", where).mapIndexed { i, v -> level(v, "$where level #$i") }
            if (levels.isEmpty()) bad("$where: no levels")
            if (levels.map { it.id }.toSet().size != levels.size) bad("$where: two levels share an id")
            val maxKph = o.optDouble("maxKph", 0.0).let { if (it.isNaN()) 0.0 else it }
            if (maxKph < 0.0 || maxKph > MAX_SANE_KPH) bad("$where: maxKph $maxKph")

            val wrap = o.optJSONObject("wrap")
            val before = wrap?.let { nodes(it.optJSONArray("before") ?: JSONArray(), "$where wrap.before") } ?: emptyList()
            val after = wrap?.let { nodes(it.optJSONArray("after") ?: JSONArray(), "$where wrap.after") } ?: emptyList()

            val weeks = list(o, "weeks", where).map { week(it, where) }
            if (weeks.isEmpty()) bad("$where: no weeks")
            if (weeks.map { it.week }.toSet().size != weeks.size) bad("$where: a week number is used twice")

            val floor = o.optString("hrFloorPace", "")
            val p = Program(id, text(o, "name"), o.optInt("version", 1), maxKph, floor,
                levels, before, after, weeks)
            check(p)
            return p
        }

        /**
         * Every name resolves on every level, every speed stays under the
         * program's and the level's caps, and nothing expands to nothing.
         * Done once at load, so a session that starts is a session that runs.
         */
        private fun check(p: Program) {
            for (lv in p.levels) {
                if (p.hrFloorPace.isNotEmpty() && p.hrFloorPace !in lv.paces)
                    bad("program ${p.id}: hrFloorPace ${p.hrFloorPace} is not a pace on level ${lv.id}")
                for (w in p.weeks) w.sessions.forEachIndexed { d, _ ->
                    val where = "program ${p.id} level ${lv.id} week ${w.week} day ${d + 1}"
                    val steps = p.session(lv.id, w.week, d + 1)
                        ?: bad("$where: a pace or grade name is not on this level")
                    if (steps.isEmpty()) bad("$where: no steps")
                    for (s in steps) {
                        if (s.kph <= 0.0 || s.kph > MAX_SANE_KPH) bad("$where: speed ${s.kph}")
                        if (s.grade < MIN_SANE_GRADE || s.grade > MAX_SANE_GRADE) bad("$where: grade ${s.grade}")
                        if (p.maxKph > 0.0 && s.kph > p.maxKph) bad("$where: ${s.kph} is above the program's maxKph")
                        if (lv.maxKph > 0.0 && s.kph > lv.maxKph) bad("$where: ${s.kph} is above the level's maxKph")
                    }
                }
            }
        }

        private fun level(v: Any?, where: String): Level {
            val o = v as? JSONObject ?: bad("$where: not an object")
            val paces = numbers(o.optJSONObject("paces") ?: bad("$where: no paces"), "$where paces")
            val grades = numbers(o.optJSONObject("grades") ?: JSONObject(), "$where grades")
            val max = o.optDouble("maxKph", 0.0).let { if (it.isNaN()) 0.0 else it }
            if (max < 0.0 || max > MAX_SANE_KPH) bad("$where: maxKph $max")
            // EV12: both or neither; a zone given by halves is a typo, not a choice.
            val hasLo = o.has("zone_lo")
            if (hasLo != o.has("zone_hi")) bad("$where: zone_lo and zone_hi go together")
            val lo = if (hasLo) o.optDouble("zone_lo", Double.NaN) else DEFAULT_ZONE_LO
            val hi = if (hasLo) o.optDouble("zone_hi", Double.NaN) else DEFAULT_ZONE_HI
            if (!(lo > 0.0 && lo < hi && hi <= 1.0)) bad("$where: zone [$lo, $hi]")
            return Level(text(o, "id"), text(o, "name"), paces, grades, max, lo, hi)
        }

        private fun week(v: Any?, where: String): Week {
            val o = v as? JSONObject ?: bad("$where: a week is not an object")
            if (!o.has("week")) bad("$where: a week has no number")
            val n = o.getInt("week")
            val at = "$where week $n"
            val sessions: List<List<Node>> = when {
                o.has("sessions") -> list(o, "sessions", at).mapIndexed { i, s ->
                    nodes(s as? JSONArray ?: bad("$at day ${i + 1}: not a list of steps"), "$at day ${i + 1}")
                }
                o.has("steps") -> {
                    val days = o.optInt("days", 1)
                    if (days < 1 || days > 7) bad("$at: days $days")
                    val one = nodes(o.getJSONArray("steps"), at)
                    List(days) { one }
                }
                else -> bad("$at: neither steps nor sessions")
            }
            if (sessions.isEmpty()) bad("$at: no sessions")
            return Week(n, sessions)
        }

        private fun nodes(arr: JSONArray, where: String): List<Node> =
            (0 until arr.length()).map { node(arr.get(it), "$where step #$it") }

        private fun node(v: Any?, where: String): Node = when (v) {
            is JSONArray -> shorthand(v, where)
            is JSONObject -> if (v.has("repeat")) {
                val n = v.getInt("repeat")
                if (n < 1 || n > MAX_REPEAT) bad("$where: repeat $n")
                val inner = nodes(v.optJSONArray("steps") ?: bad("$where: repeat without steps"), where)
                if (inner.isEmpty()) bad("$where: repeat of nothing")
                Repeat(n, inner)
            } else spec(v, where)
            else -> bad("$where: not a step")
        }

        /** `[kind, seconds, pace, grade?, hr?]` */
        private fun shorthand(a: JSONArray, where: String): Spec {
            if (a.length() < 3 || a.length() > 5) bad("$where: shorthand needs 3 to 5 items")
            val kind = kind(a.get(0), where)
            val sec = a.get(1) as? Number ?: bad("$where: seconds is not a number")
            val grade = if (a.length() > 3) ref(a.get(3), where) else Ref(null, 0.0)
            val hr = if (a.length() > 4) hr(a.get(4), where) else null
            return spec(kind, "", sec.toDouble(), 0.0, ref(a.get(2), where), grade, hr, where)
        }

        /** `{kind, label?, sec | m, pace | kph, grade?, hr?}` */
        private fun spec(o: JSONObject, where: String): Spec {
            val kind = kind(o.opt("kind"), where)
            val pace = when {
                o.has("pace") -> ref(o.get("pace"), where)
                o.has("kph") -> Ref(null, (o.get("kph") as? Number ?: bad("$where: kph is not a number")).toDouble())
                else -> bad("$where: no pace")
            }
            val grade = if (o.has("grade")) ref(o.get("grade"), where) else Ref(null, 0.0)
            val hr = if (o.has("hr")) hr(o.get("hr"), where) else null
            return spec(kind, o.optString("label", ""), o.optDouble("sec", 0.0), o.optDouble("m", 0.0),
                pace, grade, hr, where)
        }

        private fun spec(kind: Kind, label: String, sec: Double, m: Double, pace: Ref, grade: Ref,
                         hr: Pair<Double, Double>?, where: String): Spec {
            val s = if (sec.isNaN()) 0.0 else sec
            val d = if (m.isNaN()) 0.0 else m
            // A step lasts a time or a distance, never both and never neither.
            if ((s > 0.0) == (d > 0.0)) bad("$where: needs either sec or m above zero")
            if (s < 0.0 || d < 0.0) bad("$where: negative length")
            return Spec(kind, label.ifBlank { kind.word }, s, d, pace, grade, hr)
        }

        private fun kind(v: Any?, where: String): Kind =
            Kind.of(v as? String ?: bad("$where: no kind")) ?: bad("$where: unknown kind $v")

        private fun ref(v: Any?, where: String): Ref = when (v) {
            is String -> Ref(v, 0.0)
            is Number -> Ref(null, v.toDouble())
            else -> bad("$where: $v is neither a name nor a number")
        }

        private fun hr(v: Any?, where: String): Pair<Double, Double> {
            val a = v as? JSONArray ?: bad("$where: hr is not [lo, hi]")
            if (a.length() != 2) bad("$where: hr is not [lo, hi]")
            val lo = (a.get(0) as? Number ?: bad("$where: hr lo")).toDouble()
            val hi = (a.get(1) as? Number ?: bad("$where: hr hi")).toDouble()
            if (!(lo > 0.0 && lo < hi && hi <= 1.0)) bad("$where: hr [$lo, $hi]")
            return lo to hi
        }

        private fun numbers(o: JSONObject, where: String): Map<String, Double> =
            o.keys().asSequence().associateWith {
                (o.get(it) as? Number ?: bad("$where: $it is not a number")).toDouble()
            }

        private fun text(o: JSONObject, key: String): String =
            (o.opt(key) as? String)?.takeIf { it.isNotBlank() } ?: bad("missing $key")

        private fun list(o: JSONObject, key: String, where: String): List<Any?> {
            val a = o.optJSONArray(key) ?: bad("$where: no $key")
            return (0 until a.length()).map { a.get(it) }
        }
    }
}
