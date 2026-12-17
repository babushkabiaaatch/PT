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
import java.time.*
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject

private val IST = ZoneId.of("Asia/Kolkata")

private data class Match(val round: String, val a: String, val b: String, val scoreA: String, val scoreB: String, val state: Int, val start: ZonedDateTime?)
/** state: 0 live, 1 upcoming, 2 finished. */
private data class Event(val id: String, val name: String, val from: LocalDate, val to: LocalDate, val matches: List<Match> = emptyList())

private fun body(url: String, client: String? = null): String {
    val link = URL(url).openConnection() as HttpURLConnection
    link.setRequestProperty("User-Agent", "Mozilla/5.0")
    if (client != null) link.setRequestProperty("X-Requested-By", client)
    link.connectTimeout = 8000
    link.readTimeout = 10000
    return try { link.inputStream.bufferedReader().readText() } finally { link.disconnect() }
}

private fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }
private fun time(s: String): ZonedDateTime? = runCatching { OffsetDateTime.parse(s).atZoneSameInstant(IST) }.getOrNull()
private fun day(s: String): LocalDate? = time(s)?.toLocalDate() ?: runCatching { LocalDate.parse(s.take(10)) }.getOrNull()

private fun tennis(tour: String): List<Event> {
    val root = JSONObject(body("https://site.api.espn.com/apis/site/v2/sports/tennis/$tour/scoreboard"))
    val current = root.optJSONArray("events").objects().map { e ->
        val matches = e.optJSONArray("groupings").objects().flatMap { g ->
            val draw = g.optJSONObject("grouping")?.optString("displayName").orEmpty()
            // Combined events sit in both feeds, so keep each tour to its own draws.
            if (draw.contains(if (tour == "atp") "Women" else "Men's")) emptyList()
            else g.optJSONArray("competitions").objects().map { m ->
                val sides = m.optJSONArray("competitors").objects()
                fun name(i: Int) = sides.getOrNull(i)?.let {
                    (it.optJSONObject("athlete") ?: it.optJSONObject("roster"))?.optString("displayName")
                }?.ifBlank { null } ?: "TBD"
                fun sets(i: Int) = sides.getOrNull(i)?.optJSONArray("linescores").objects().joinToString(" ") { it.optInt("value").toString() }
                val state = when (m.optJSONObject("status")?.optJSONObject("type")?.optString("state")) { "in" -> 0; "post" -> 2; else -> 1 }
                val round = m.optJSONObject("round")?.optString("displayName").orEmpty()
                Match("$draw · $round", name(0), name(1), sets(0), sets(1), state, time(m.optString("date")))
            }
        }
        Event(e.optString("id"), e.optString("name"), day(e.optString("date")) ?: LocalDate.now(), day(e.optString("endDate")) ?: LocalDate.now(), matches)
    }
    val later = root.optJSONArray("leagues").objects().firstOrNull()?.optJSONArray("calendar").objects().mapNotNull {
        val from = day(it.optString("startDate")) ?: return@mapNotNull null
        Event("", it.optString("label"), from, day(it.optString("endDate")) ?: from)
    }.filter { it.from > LocalDate.now() }.sortedBy { it.from }.take(6)
    return current + later
}

private fun season() = LocalDate.now().let { if (it.monthValue >= 6) it.year else it.year - 1 }

private fun snookerEvents(client: String): List<Event> =
    JSONArray(body("https://api.snooker.org/?t=5&s=${season()}&tr=main", client)).objects().mapNotNull {
        val from = day(it.optString("StartDate")) ?: return@mapNotNull null
        Event(it.optString("ID"), it.optString("Name"), from, day(it.optString("EndDate")) ?: from)
    }.sortedBy { it.from }

private fun snookerMatches(c: Context, client: String, event: String): List<Match> {
    val prefs = c.getSharedPreferences("sports", Context.MODE_PRIVATE)
    var players = prefs.getString("players${season()}", null)
    if (players == null) {
        players = body("https://api.snooker.org/?t=10&st=p&s=${season()}", client)
        prefs.edit().putString("players${season()}", players).apply()
    }
    val names = JSONArray(players).objects().associate { it.optInt("ID") to "${it.optString("FirstName")} ${it.optString("LastName")}".trim() }
    return JSONArray(body("https://api.snooker.org/?t=6&e=$event", client)).objects().map {
        val state = if (it.optString("EndDate").length > 9) 2 else if (it.optString("StartDate").length > 9) 0 else 1
        Match("Round ${it.optInt("Round")}", names[it.optInt("Player1ID")] ?: "TBD", names[it.optInt("Player2ID")] ?: "TBD",
            if (state == 1) "" else it.optInt("Score1").toString(), if (state == 1) "" else it.optInt("Score2").toString(),
            state, time(it.optString("ScheduledDate")))
    }
}

@Composable
fun SportsPage() {
    val c = LocalContext.current
    val prefs = remember { c.getSharedPreferences("sports", Context.MODE_PRIVATE) }
    var tab by remember { mutableStateOf(prefs.getString("tab", "ATP")!!) }
    var client by remember { mutableStateOf(prefs.getString("client", "")!!) }
    var typed by remember { mutableStateOf("") }
    var events by remember { mutableStateOf(listOf<Event>()) }
    var open by remember { mutableStateOf("") }
    var matches by remember { mutableStateOf(listOf<Match>()) }
    var status by remember { mutableStateOf("") }
    val today = LocalDate.now(IST)

    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf("ATP", "WTA", "🎱").forEach { t ->
            Key(t, Modifier.weight(1f).height(36.dp), t == tab) {
                tab = t; events = emptyList(); open = ""; prefs.edit().putString("tab", t).apply()
            }
        }
    }
    val snooker = tab == "🎱"
    if (snooker && client.isBlank()) {
        Text("Paste the X-Requested-By value from snooker.org", fontSize = 12.sp)
        OutlinedTextField(typed, { typed = it }, Modifier.fillMaxWidth(), singleLine = true)
        Button({ client = typed.trim(); prefs.edit().putString("client", client).apply() }, enabled = typed.isNotBlank()) { Text("Save") }
        return
    }

    LaunchedEffect(tab, client) {
        while (true) {
            status = if (events.isEmpty()) "Loading…" else status
            val result = withContext(Dispatchers.IO) { runCatching { if (snooker) snookerEvents(client) else tennis(tab.lowercase()) } }
            result.onSuccess { events = it; status = if (it.isEmpty()) "No events in the feed" else "" }
                .onFailure { status = "Couldn't load. Check your connection" + if (snooker) " or snooker.org value." else "." }
            delay(if (snooker) 600_000 else 60_000)
        }
    }
    LaunchedEffect(open) {
        matches = emptyList()
        while (snooker && open.isNotEmpty()) {
            withContext(Dispatchers.IO) { runCatching { snookerMatches(c, client, open) } }
                .onSuccess { matches = it }.onFailure { status = "Couldn't load matches" }
            delay(60_000)
        }
    }

    val live = events.filter { today in it.from..it.to }
    val soon = events.filter { it.from > today }.take(6)
    val done = events.filter { it.to < today }.takeLast(6).reversed()
    listOf("LIVE NOW" to live, "UPCOMING" to soon, "COMPLETED" to done).forEach { (title, group) ->
        if (group.isNotEmpty()) Text(title, color = Accent, fontSize = 11.sp)
        group.forEach { e ->
            val key = e.id.ifEmpty { e.name }
            Column(Modifier.fillMaxWidth().clickable { open = if (open == key) "" else key }) {
                Text(e.name, fontSize = 14.sp)
                val dates = DateTimeFormatter.ofPattern("d MMM")
                Text("${e.from.format(dates)} – ${e.to.format(dates)}", color = Color.Gray, fontSize = 10.sp)
            }
            if (open == key) {
                val shown = (if (snooker) matches else e.matches)
                    .sortedWith(compareBy<Match> { if (it.state == 0) 0 else if (it.start?.toLocalDate() == today) 1 else it.state + 1 }
                        .thenBy { if (it.state == 2) -(it.start?.toEpochSecond() ?: 0) else it.start?.toEpochSecond() ?: 0 })
                if (shown.isEmpty()) Text("No matches yet", color = Color.Gray, fontSize = 11.sp)
                shown.take(30).forEach { MatchRow(it) }
            }
            HorizontalDivider()
        }
    }
    if (status.isNotEmpty()) Text(status, color = Color.Gray, fontSize = 11.sp)
    Text(if (snooker) "Data: snooker.org" else "Data: ESPN · times in IST", color = Color.Gray, fontSize = 9.sp)
}

@Composable
private fun MatchRow(m: Match) {
    Column(Modifier.fillMaxWidth().padding(start = 6.dp)) {
        val label = when (m.state) { 0 -> "LIVE"; 2 -> "Finished"; else -> m.start?.format(DateTimeFormatter.ofPattern("EEE d MMM, HH:mm")) ?: "TBC" }
        Text("$label · ${m.round}", color = if (m.state == 0) Color(0xFF5FD08A) else Color.Gray, fontSize = 10.sp)
        listOf(m.a to m.scoreA, m.b to m.scoreB).forEach { (name, score) ->
            Row { Text(name, Modifier.weight(1f), fontSize = 12.sp, maxLines = 1); Text(score, fontSize = 12.sp) }
        }
    }
}
