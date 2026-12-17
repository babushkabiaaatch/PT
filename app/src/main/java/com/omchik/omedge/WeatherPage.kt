package com.omchik.omedge

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.*
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

private fun get(url: String): JSONObject {
    val link = URL(url).openConnection() as HttpURLConnection
    link.connectTimeout = 8000
    link.readTimeout = 8000
    return try { JSONObject(link.inputStream.bufferedReader().readText()) } finally { link.disconnect() }
}

private fun look(code: Int) = when (code) {
    0 -> "☀️" to "Clear"
    1, 2 -> "🌤️" to "Partly cloudy"
    3 -> "☁️" to "Cloudy"
    45, 48 -> "🌫️" to "Fog"
    in 51..67, in 80..82 -> "🌧️" to "Rain"
    in 71..77, 85, 86 -> "❄️" to "Snow"
    in 95..99 -> "⛈️" to "Storm"
    else -> "🌡️" to "Unknown"
}

private fun forecast(lat: String, lon: String) = get(
    "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon&timezone=auto&forecast_days=5" +
        "&current=temperature_2m,apparent_temperature,relative_humidity_2m,weather_code" +
        "&hourly=temperature_2m,precipitation_probability" +
        "&daily=weather_code,temperature_2m_max,temperature_2m_min")

@Composable
fun WeatherPage() {
    val c = LocalContext.current
    val prefs = remember { c.getSharedPreferences("edge", Context.MODE_PRIVATE) }
    val scope = rememberCoroutineScope()
    var city by remember { mutableStateOf(prefs.getString("city", "Mumbai")!!) }
    var data by remember { mutableStateOf(runCatching { JSONObject(prefs.getString("weather", "")!!) }.getOrNull()) }
    var status by remember { mutableStateOf("") }
    var typed by remember { mutableStateOf("") }

    LaunchedEffect(city) {
        status = "Updating…"
        val fresh = withContext(Dispatchers.IO) {
            runCatching { forecast(prefs.getString("lat", "19.07")!!, prefs.getString("lon", "72.88")!!) }.getOrNull()
        }
        if (fresh != null) { data = fresh; prefs.edit().putString("weather", fresh.toString()).apply() }
        status = if (fresh == null) "Offline, showing last update" else ""
    }

    Text(city, fontSize = 15.sp)
    data?.let { json ->
        runCatching {
            val now = json.getJSONObject("current")
            val (icon, word) = look(now.getInt("weather_code"))
            val temp = now.getDouble("temperature_2m").roundToInt()
            val feels = now.getDouble("apparent_temperature").roundToInt()
            val humidity = now.getInt("relative_humidity_2m")
            val hourly = json.getJSONObject("hourly")
            val times = hourly.getJSONArray("time")
            val temps = hourly.getJSONArray("temperature_2m")
            val rain = hourly.getJSONArray("precipitation_probability")
            val start = (0 until times.length()).firstOrNull { times.getString(it) >= now.getString("time").take(13) } ?: 0
            val hours = (start until minOf(start + 6, times.length())).map {
                Triple(LocalDateTime.parse(times.getString(it)).format(DateTimeFormatter.ofPattern("HH:00")),
                    "${temps.getDouble(it).roundToInt()}°", "${rain.optInt(it)}%")
            }
            val daily = json.getJSONObject("daily")
            val days = (0 until daily.getJSONArray("time").length()).map {
                Triple(LocalDate.parse(daily.getJSONArray("time").getString(it)).format(DateTimeFormatter.ofPattern("EEE")),
                    look(daily.getJSONArray("weather_code").getInt(it)).first,
                    "${daily.getJSONArray("temperature_2m_max").getDouble(it).roundToInt()}° / ${daily.getJSONArray("temperature_2m_min").getDouble(it).roundToInt()}°")
            }
            listOf("$icon $temp°", word, "Feels $feels° · Humidity $humidity%", hours, days)
        }.getOrNull()?.let { parts ->
            Text(parts[0] as String, fontSize = 36.sp)
            Text(parts[1] as String)
            Text(parts[2] as String, color = Color.Gray, fontSize = 11.sp)
            HorizontalDivider()
            (parts[3] as List<*>).forEach { Line(it as Triple<*, *, *>) }
            HorizontalDivider()
            (parts[4] as List<*>).forEach { Line(it as Triple<*, *, *>) }
        }
    }
    if (status.isNotEmpty()) Text(status, color = Color.Gray, fontSize = 11.sp)
    OutlinedTextField(typed, { typed = it }, Modifier.fillMaxWidth(), placeholder = { Text("Change city") }, singleLine = true)
    Button({
        scope.launch {
            status = "Searching…"
            val hit = withContext(Dispatchers.IO) {
                runCatching {
                    get("https://geocoding-api.open-meteo.com/v1/search?count=1&name=" + URLEncoder.encode(typed.trim(), "UTF-8"))
                        .getJSONArray("results").getJSONObject(0)
                }.getOrNull()
            }
            if (hit == null) status = "City not found, or offline"
            else {
                prefs.edit().putString("lat", hit.getDouble("latitude").toString())
                    .putString("lon", hit.getDouble("longitude").toString())
                    .putString("city", hit.getString("name")).remove("weather").apply()
                data = null
                typed = ""
                city = hit.getString("name")
            }
        }
    }, enabled = typed.isNotBlank()) { Text("Set") }
    Text("Data: Open-Meteo.com", color = Color.Gray, fontSize = 9.sp)
}

@Composable
private fun Line(row: Triple<*, *, *>) {
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
        Text("${row.first}", fontSize = 12.sp)
        Text("${row.second}", fontSize = 12.sp)
        Text("${row.third}", fontSize = 12.sp, color = Accent)
    }
}
