package com.warped.data.agentic

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext

/**
 * Keyless structured weather tool backed by Open-Meteo (Geocoding + Forecast API).
 * Uses an isolated OkHttp client (zero LLM Authorization headers) with cooperative cancellation.
 */
@Singleton
class OpenMeteoWeatherClient @Inject constructor() {

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .callTimeout(20, TimeUnit.SECONDS)
        .build()

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    suspend fun fetchWeather(locationRaw: String): String = withContext(Dispatchers.IO) {
        val location = locationRaw.trim()
        if (location.isEmpty()) return@withContext "Provide a city or location name."

        val encoded = URLEncoder.encode(location, "UTF-8")
        val geoUrl = "https://geocoding-api.open-meteo.com/v1/search?name=$encoded&count=1&language=en&format=json"
        val geoBody = httpGet(geoUrl)
            ?: return@withContext "Could not reach weather geocoding service."
        val place = parseFirstLocation(geoBody)
            ?: return@withContext "Could not find location '$location'."

        val forecastUrl = "https://api.open-meteo.com/v1/forecast" +
            "?latitude=${place.lat}&longitude=${place.lon}" +
            "&current=temperature_2m,apparent_temperature,relative_humidity_2m,wind_speed_10m,weather_code" +
            "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max" +
            "&forecast_days=3&timezone=auto"
        val forecastBody = httpGet(forecastUrl)
            ?: return@withContext "Could not fetch forecast for ${place.label}."

        formatWeatherReport(place.label, forecastBody)
            ?: "Weather data for ${place.label} was unreadable."
    }

    private suspend fun httpGet(url: String): String? {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "Warped-Android/1.0")
            .get()
            .build()
        val call = client.newCall(req)
        val handle = coroutineContext[Job]?.invokeOnCompletion { if (it != null) call.cancel() }
        return try {
            call.execute().use { resp ->
                if (!resp.isSuccessful) null
                else resp.body?.source()?.use { src ->
                    src.request(MAX_BODY_BYTES)
                    src.buffer.clone().readUtf8(minOf(src.buffer.size, MAX_BODY_BYTES))
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } finally {
            handle?.dispose()
        }
    }

    internal data class GeoPlace(val label: String, val lat: Double, val lon: Double)

    internal fun parseFirstLocation(geoJson: String): GeoPlace? = runCatching {
        val root = json.parseToJsonElement(geoJson).jsonObject
        val first = root["results"]?.jsonArray?.firstOrNull()?.jsonObject ?: return null
        val name = first["name"]?.jsonPrimitive?.contentOrNull?.trim() ?: return null
        val admin = first["admin1"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val country = first["country"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val lat = first["latitude"]?.jsonPrimitive?.doubleOrNull ?: return null
        val lon = first["longitude"]?.jsonPrimitive?.doubleOrNull ?: return null
        val label = listOf(name, admin, country).filter { it.isNotBlank() }.distinct().joinToString(", ")
        GeoPlace(label, lat, lon)
    }.getOrNull()

    internal fun formatWeatherReport(placeLabel: String, forecastJson: String): String? = runCatching {
        val root = json.parseToJsonElement(forecastJson).jsonObject
        val current = root["current"]?.jsonObject ?: return null
        val temp = current["temperature_2m"]?.jsonPrimitive?.doubleOrNull
        val feels = current["apparent_temperature"]?.jsonPrimitive?.doubleOrNull
        val humidity = current["relative_humidity_2m"]?.jsonPrimitive?.intOrNull
        val wind = current["wind_speed_10m"]?.jsonPrimitive?.doubleOrNull
        val wmo = current["weather_code"]?.jsonPrimitive?.intOrNull ?: -1

        val sb = StringBuilder()
        sb.appendLine("Weather for $placeLabel:")
        sb.append("Now: ${wmoDescription(wmo)}")
        if (temp != null) sb.append(", %.1f°C".format(Locale.US, temp))
        if (feels != null) sb.append(" (feels like %.1f°C)".format(Locale.US, feels))
        if (humidity != null) sb.append(", humidity $humidity%")
        if (wind != null) sb.append(", wind %.1f km/h".format(Locale.US, wind))
        sb.appendLine()

        val daily = root["daily"]?.jsonObject
        val dates = daily?.get("time")?.jsonArray
        val highs = daily?.get("temperature_2m_max")?.jsonArray
        val lows = daily?.get("temperature_2m_min")?.jsonArray
        val codes = daily?.get("weather_code")?.jsonArray
        val rain = daily?.get("precipitation_probability_max")?.jsonArray
        if (dates != null && dates.isNotEmpty()) {
            sb.appendLine("3-day forecast:")
            for (i in 0 until dates.size.coerceAtMost(3)) {
                val d = dates[i].jsonPrimitive.contentOrNull ?: continue
                val hi = highs?.getOrNull(i)?.jsonPrimitive?.doubleOrNull
                val lo = lows?.getOrNull(i)?.jsonPrimitive?.doubleOrNull
                val c = codes?.getOrNull(i)?.jsonPrimitive?.intOrNull ?: -1
                val r = rain?.getOrNull(i)?.jsonPrimitive?.intOrNull
                sb.append("- $d: ${wmoDescription(c)}")
                if (lo != null && hi != null) sb.append(", %.0f°C..%.0f°C".format(Locale.US, lo, hi))
                if (r != null) sb.append(", rain $r%")
                sb.appendLine()
            }
        }
        sb.toString().trim()
    }.getOrNull()

    internal fun wmoDescription(code: Int): String = when (code) {
        0 -> "Clear sky"
        1, 2, 3 -> "Partly cloudy"
        45, 48 -> "Fog"
        51, 53, 55 -> "Drizzle"
        61, 63, 65 -> "Rain"
        66, 67 -> "Freezing rain"
        71, 73, 75, 77 -> "Snow"
        80, 81, 82 -> "Rain showers"
        85, 86 -> "Snow showers"
        95, 96, 99 -> "Thunderstorm"
        else -> "Conditions unavailable"
    }

    private companion object {
        const val MAX_BODY_BYTES = 256L * 1024L
    }
}
