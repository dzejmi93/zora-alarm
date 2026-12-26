package rs.zora.alarm

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

/** Jedan alarm. days: ponedeljak..nedelja; ako je sve false, alarm zvoni jednom. */
data class Alarm(
    val id: Int,
    val hour: Int,
    val minute: Int,
    val label: String = "",
    val days: List<Boolean> = List(7) { false },
    val enabled: Boolean = true,
    val stationName: String? = null,
    val stationUrl: String? = null,
    val snooze: Boolean = true,
    /** 0 = odmah glasno, 1 = brzo (~8 s), 2 = postepeno (~1 min) */
    val rampMode: Int = 1,
    val vibrate: Boolean = true,
    /** Ugrađeni zvuk ako radio ne proradi za 1 min – podrazumevano ISKLJUČENO. */
    val fallback: Boolean = false,
) {
    fun repeats(): Boolean = days.any { it }

    fun nextTrigger(now: Long = System.currentTimeMillis()): Long? {
        if (!enabled) return null
        val c = Calendar.getInstance()
        c.timeInMillis = now
        c.set(Calendar.HOUR_OF_DAY, hour)
        c.set(Calendar.MINUTE, minute)
        c.set(Calendar.SECOND, 0)
        c.set(Calendar.MILLISECOND, 0)
        for (i in 0..7) {
            if (c.timeInMillis > now) {
                val wd = (c.get(Calendar.DAY_OF_WEEK) + 5) % 7
                if (!repeats() || days[wd]) return c.timeInMillis
            }
            c.add(Calendar.DAY_OF_YEAR, 1)
        }
        return null
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id); put("h", hour); put("m", minute); put("label", label)
        put("days", JSONArray().apply { days.forEach { put(it) } })
        put("on", enabled); put("sn", stationName ?: ""); put("su", stationUrl ?: "")
        put("snooze", snooze); put("rampMode", rampMode); put("vib", vibrate); put("fb", fallback)
    }

    companion object {
        fun fromJson(o: JSONObject): Alarm {
            val d = o.getJSONArray("days")
            return Alarm(
                id = o.getInt("id"), hour = o.getInt("h"), minute = o.getInt("m"),
                label = o.optString("label"),
                days = List(7) { d.optBoolean(it) },
                enabled = o.optBoolean("on", true),
                stationName = o.optString("sn").ifEmpty { null },
                stationUrl = o.optString("su").ifEmpty { null },
                snooze = o.optBoolean("snooze", true),
                rampMode = if (o.has("rampMode")) o.optInt("rampMode", 1) else if (o.optBoolean("ramp", true)) 2 else 0,
                vibrate = o.optBoolean("vib", true),
                fallback = o.optBoolean("fb", false),
            )
        }
    }
}

data class Station(val name: String, val url: String, val tags: String = "") {
    fun toJson(): JSONObject = JSONObject().put("n", name).put("u", url).put("t", tags)

    companion object {
        fun fromJson(o: JSONObject) = Station(o.optString("n"), o.optString("u"), o.optString("t"))
    }
}

data class Day(val date: String, val code: Int, val max: Int, val min: Int)
data class Weather(val city: String, val temp: Int, val code: Int, val wind: Int, val days: List<Day>, val at: Long)

/** Sve se čuva lokalno u SharedPreferences – bez baze i bez servera. */
object Store {
    private fun p(ctx: Context) = ctx.getSharedPreferences("zora", Context.MODE_PRIVATE)

    fun getLong(ctx: Context, k: String, d: Long = 0L) = p(ctx).getLong(k, d)
    fun putLong(ctx: Context, k: String, v: Long) = p(ctx).edit().putLong(k, v).apply()
    fun getString(ctx: Context, k: String): String? = p(ctx).getString(k, null)
    fun putString(ctx: Context, k: String, v: String) = p(ctx).edit().putString(k, v).apply()

    fun alarms(ctx: Context): List<Alarm> = try {
        val a = JSONArray(p(ctx).getString("alarms", "[]"))
        List(a.length()) { Alarm.fromJson(a.getJSONObject(it)) }.sortedBy { it.hour * 60 + it.minute }
    } catch (e: Exception) {
        emptyList()
    }

    private fun saveAlarms(ctx: Context, list: List<Alarm>) {
        val a = JSONArray()
        list.forEach { a.put(it.toJson()) }
        p(ctx).edit().putString("alarms", a.toString()).apply()
    }

    fun get(ctx: Context, id: Int): Alarm? = alarms(ctx).firstOrNull { it.id == id }
    fun upsert(ctx: Context, a: Alarm) = saveAlarms(ctx, alarms(ctx).filter { it.id != a.id } + a)
    fun delete(ctx: Context, id: Int) = saveAlarms(ctx, alarms(ctx).filter { it.id != id })

    fun timerEnd(ctx: Context) = getLong(ctx, "timerEnd")
    fun setTimerEnd(ctx: Context, t: Long) = putLong(ctx, "timerEnd", t)

    fun favorites(ctx: Context): List<Station> = try {
        val a = JSONArray(p(ctx).getString("favs", "[]"))
        List(a.length()) { Station.fromJson(a.getJSONObject(it)) }
    } catch (e: Exception) {
        emptyList()
    }

    fun toggleFavorite(ctx: Context, s: Station): List<Station> {
        val cur = favorites(ctx)
        val next = if (cur.any { it.url == s.url }) cur.filter { it.url != s.url } else cur + s
        val a = JSONArray()
        next.forEach { a.put(it.toJson()) }
        p(ctx).edit().putString("favs", a.toString()).apply()
        return next
    }

    fun lastStation(ctx: Context): Station? =
        getString(ctx, "last")?.let { try { Station.fromJson(JSONObject(it)) } catch (e: Exception) { null } }

    fun setLastStation(ctx: Context, s: Station) = putString(ctx, "last", s.toJson().toString())

    fun city(ctx: Context): Triple<String, Double, Double> {
        val p = p(ctx)
        return Triple(
            p.getString("city", "Beograd") ?: "Beograd",
            p.getFloat("lat", 44.8125f).toDouble(),
            p.getFloat("lon", 20.4612f).toDouble(),
        )
    }

    fun setCity(ctx: Context, name: String, lat: Double, lon: Double) {
        p(ctx).edit().putString("city", name).putFloat("lat", lat.toFloat()).putFloat("lon", lon.toFloat())
            .remove("wx").putLong("wxAt", 0L).apply()
    }

    fun cachedWeather(ctx: Context): Weather? {
        val raw = getString(ctx, "wx") ?: return null
        return Net.parseWeather(raw, city(ctx).first, getLong(ctx, "wxAt"))
    }
}
