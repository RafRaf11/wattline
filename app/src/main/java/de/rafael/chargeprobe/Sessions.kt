package de.rafael.chargeprobe

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** One point on a session's curve. Kept small - these are stored verbatim. */
data class Point(
    val t: Long,
    val watts: Double,
    val tempC: Double,
    val level: Int,
    /** The raw mode fields, carried per point: a charge can change contract
     *  part-way through, and a curve without them cannot be read back. */
    val online: Int = -1,
    val chargeType: Int = -1,
    val chargerType: Int = -1,
    val hvCharger: Boolean = false,
)

/**
 * One charge, from plugging in to pulling the cable out.
 *
 * A session is only worth keeping if it lasted long enough to show anything,
 * so [ChargeStore.finish] throws away anything shorter than a minute - plugging
 * in to check something should not fill the history.
 */
data class Session(
    val startedAt: Long,
    var endedAt: Long,
    val startLevel: Int,
    var endLevel: Int,
    var peakWatts: Double,
    var mode: ChargeMode,
    val points: MutableList<Point> = mutableListOf(),
) {
    val minutes: Long get() = (endedAt - startedAt) / 60_000

    /** Mean of the stored points, ignoring the idle tail once the phone is
     *  full and drawing nothing. */
    fun averageWatts(): Double {
        val charging = points.filter { it.watts > 0.05 }
        return if (charging.isEmpty()) 0.0 else charging.sumOf { it.watts } / charging.size
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("startedAt", startedAt)
        put("endedAt", endedAt)
        put("startLevel", startLevel)
        put("endLevel", endLevel)
        put("peakWatts", peakWatts)
        put("mode", mode.name)
        put("points", JSONArray().apply {
            points.forEach { p ->
                put(JSONObject().apply {
                    put("t", p.t); put("w", p.watts); put("c", p.tempC); put("l", p.level)
                    put("o", p.online); put("ct", p.chargeType)
                    put("gt", p.chargerType); put("hv", p.hvCharger)
                })
            }
        })
    }

    companion object {
        fun fromJson(o: JSONObject): Session {
            val s = Session(
                startedAt = o.getLong("startedAt"),
                endedAt = o.getLong("endedAt"),
                startLevel = o.getInt("startLevel"),
                endLevel = o.getInt("endLevel"),
                peakWatts = o.getDouble("peakWatts"),
                mode = runCatching { ChargeMode.valueOf(o.getString("mode")) }
                    .getOrDefault(ChargeMode.UNKNOWN),
            )
            val arr = o.optJSONArray("points") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val p = arr.getJSONObject(i)
                s.points.add(Point(
                    p.getLong("t"), p.getDouble("w"), p.getDouble("c"), p.getInt("l"),
                    p.optInt("o", -1), p.optInt("ct", -1), p.optInt("gt", -1),
                    p.optBoolean("hv", false),
                ))
            }
            // A session stored before its cable type was known: work it out
            // again from the raw fields carried on every point.
            if (s.mode == ChargeMode.UNKNOWN && s.points.isNotEmpty()) {
                s.mode = s.points.map { ChargeMode.of(it.online, it.hvCharger) }
                    .maxBy { it.ordinal }
            }
            return s
        }
    }
}

/**
 * Keeps the charge in progress and the ones before it.
 *
 * The live curve is sampled every second for the chart but only written to the
 * stored session every ten, which is plenty for a taper curve and keeps a full
 * overnight charge to a few hundred points.
 */
class ChargeStore(context: Context) {

    private val dir = File(context.filesDir, "sessions").apply { mkdirs() }

    var current: Session? = null
        private set

    /** The live curve, at full resolution, for the chart on screen. */
    val live = ArrayDeque<Point>()

    private var lastStored = 0L

    fun observe(r: Reading) {
        val charging = r.mode != ChargeMode.NONE && !r.settling

        if (!charging) {
            finish()
            live.clear()
            return
        }

        val session = current ?: Session(
            startedAt = r.at, endedAt = r.at,
            startLevel = r.level, endLevel = r.level,
            peakWatts = 0.0, mode = r.mode,
        ).also { current = it; lastStored = 0L }

        val point = Point(
            r.at, r.watts, r.tempC, r.level,
            r.online, r.chargeType, r.chargerType, r.hvCharger,
        )
        live.addLast(point)
        while (live.size > 2400) live.removeFirst()     // 40 minutes at 1 Hz

        session.endedAt = r.at
        session.endLevel = r.level
        if (r.watts > session.peakWatts) session.peakWatts = r.watts
        // The mode shown is the best one reached: a charge that starts on PPS
        // and tapers is still a PPS charge.
        if (r.mode.ordinal > session.mode.ordinal) session.mode = r.mode

        if (r.at - lastStored >= 10_000) {
            session.points.add(point)
            lastStored = r.at
        }
    }

    private fun finish() {
        val session = current ?: return
        current = null
        if (session.endedAt - session.startedAt < 60_000) return
        File(dir, "${session.startedAt}.json").writeText(session.toJson().toString())
    }

    fun history(): List<Session> = dir.listFiles()
        ?.filter { it.name.endsWith(".json") }
        ?.mapNotNull { f -> runCatching { Session.fromJson(JSONObject(f.readText())) }.getOrNull() }
        ?.sortedByDescending { it.startedAt }
        ?: emptyList()

    /**
     * Everything recorded, including the mode fields - a curve without them
     * cannot be told apart from another charger\'s.
     */
    fun asCsv(): String = buildString {
        append("session_start,at,level,watts,temp_C,mode,online,charge_type,charger_type,hv_charger\n")
        (history() + listOfNotNull(current)).forEach { s ->
            s.points.forEach { p ->
                append("${stamp(s.startedAt)},${stamp(p.t)},${p.level},")
                append(String.format(Locale.US, "%.2f,%.1f,", p.watts, p.tempC))
                append("${ChargeMode.of(p.online, p.hvCharger).name},${p.online},")
                append("${p.chargeType},${p.chargerType},${p.hvCharger}\n")
            }
        }
    }

    companion object {
        fun stamp(t: Long): String =
            SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(t))
        fun clock(t: Long): String =
            SimpleDateFormat("EEE HH:mm", Locale.getDefault()).format(Date(t))
    }
}
