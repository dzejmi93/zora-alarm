package rs.zora.alarm

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import kotlin.math.roundToInt

/** Radio stanice: radio-browser.info, prognoza: open-meteo.com. Oba su besplatna i bez ključa. */
object Net {
    private val RB_HOSTS = listOf("de1", "de2", "fi1", "at1", "nl1")

    private fun get(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 8000
        c.readTimeout = 10000
        c.setRequestProperty("User-Agent", "Daybreak/1.2")
        try {
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    suspend fun stations(query: String?): List<Station>? = withContext(Dispatchers.IO) {
        val path = if (query.isNullOrBlank())
            "json/stations/bycountrycodeexact/RS?order=votes&reverse=true&limit=1000&hidebroken=true"
        else
            "json/stations/byname/" + URLEncoder.encode(query.trim(), "UTF-8") +
                "?order=votes&reverse=true&limit=50&hidebroken=true"
        for (h in RB_HOSTS) {
            try {
                val a = JSONArray(get("https://$h.api.radio-browser.info/$path"))
                val out = ArrayList<Station>()
                for (i in 0 until a.length()) {
                    val o = a.getJSONObject(i)
                    val url = o.optString("url_resolved").ifBlank { o.optString("url") }
                    val name = o.optString("name").trim()
                    if (url.startsWith("http") && name.isNotEmpty()) {
                        out.add(Station(name, url, o.optString("tags").split(",").take(2).joinToString(", ")))
                    }
                }
                return@withContext out.distinctBy { it.name.lowercase(Locale.ROOT) }
            } catch (e: Exception) {
                // probaj sledeći server
            }
        }
        null
    }

    suspend fun weather(ctx: Context): Weather? = withContext(Dispatchers.IO) {
        try {
            val (city, lat, lon) = Store.city(ctx)
            val url = String.format(
                Locale.US,
                "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f" +
                    "&current=temperature_2m,weather_code,wind_speed_10m" +
                    "&daily=weather_code,temperature_2m_max,temperature_2m_min&timezone=auto&forecast_days=6",
                lat, lon
            )
            val raw = get(url)
            val now = System.currentTimeMillis()
            val w = parseWeather(raw, city, now)
            if (w != null) {
                Store.putString(ctx, "wx", raw)
                Store.putLong(ctx, "wxAt", now)
            }
            w
        } catch (e: Exception) {
            null
        }
    }

    fun parseWeather(raw: String, city: String, at: Long): Weather? = try {
        val o = JSONObject(raw)
        val c = o.getJSONObject("current")
        val d = o.getJSONObject("daily")
        val t = d.getJSONArray("time")
        val code = d.getJSONArray("weather_code")
        val mx = d.getJSONArray("temperature_2m_max")
        val mn = d.getJSONArray("temperature_2m_min")
        Weather(
            city = city,
            temp = c.getDouble("temperature_2m").roundToInt(),
            code = c.getInt("weather_code"),
            wind = c.getDouble("wind_speed_10m").roundToInt(),
            days = List(t.length()) {
                Day(t.getString(it), code.getInt(it), mx.getDouble(it).roundToInt(), mn.getDouble(it).roundToInt())
            },
            at = at,
        )
    } catch (e: Exception) {
        null
    }

    suspend fun geocode(name: String): Triple<String, Double, Double>? = withContext(Dispatchers.IO) {
        try {
            val raw = get(
                "https://geocoding-api.open-meteo.com/v1/search?count=1&language=sr&name=" +
                    URLEncoder.encode(name.trim(), "UTF-8")
            )
            val r = JSONObject(raw).optJSONArray("results") ?: return@withContext null
            if (r.length() == 0) return@withContext null
            val o = r.getJSONObject(0)
            Triple(o.optString("name", name), o.getDouble("latitude"), o.getDouble("longitude"))
        } catch (e: Exception) {
            null
        }
    }
}

fun wxText(code: Int): String = when (code) {
    0 -> "Vedro"
    1, 2 -> "Delimično oblačno"
    3 -> "Oblačno"
    45, 48 -> "Magla"
    51, 53, 55, 56, 57 -> "Sitna kiša"
    61, 63, 65, 66, 67 -> "Kiša"
    71, 73, 75, 77 -> "Sneg"
    80, 81, 82 -> "Pljuskovi"
    85, 86 -> "Snežni pljuskovi"
    95, 96, 99 -> "Grmljavina"
    else -> "—"
}

/** 0 sunce, 1 oblak, 2 kiša, 3 sneg, 4 magla, 5 grmljavina */
fun wxKind(code: Int): Int = when (code) {
    0, 1 -> 0
    2, 3 -> 1
    45, 48 -> 4
    in 51..67, 80, 81, 82 -> 2
    in 71..77, 85, 86 -> 3
    95, 96, 99 -> 5
    else -> 1
}
