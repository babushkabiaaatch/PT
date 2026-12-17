package com.omchik.omedge

import android.content.Context
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject

private val Baize = Color(0xFF22A45D)
private val Night = Color(0xF20B111C)
private val Card = Color(0xFF172131)
private val Muted = Color(0xFF93A0B4)

private class Data(val event: JSONObject, val matches: List<JSONObject>, val players: Map<Int, JSONObject>,
                   val rounds: Map<Int, String>, val ranks: List<JSONObject>)

// snooker.org limits request rates, so answers are reused between panel openings.
private val cache = mutableMapOf<String, Pair<Long, String>>()

private fun get(key: String, query: String, maxAgeSec: Long): List<JSONObject> {
    val now = System.currentTimeMillis()
    val text = cache[query]?.takeIf { now - it.first < maxAgeSec * 1000 }?.second ?: run {
        val link = URL("https://api.snooker.org/?$query").openConnection() as HttpURLConnection
        link.setRequestProperty("X-Requested-By", key)
        link.connectTimeout = 8000
        link.readTimeout = 8000
        try {
            check(link.responseCode == 200) { "snooker.org answered ${link.responseCode}" }
            link.inputStream.bufferedReader().readText().also { cache[query] = now to it }
        } finally { link.disconnect() }
    }
    val a = JSONArray(text)
    return (0 until a.length()).map { a.getJSONObject(it) }
}

private fun load(key: String): Data {
    val season = get(key, "t=20", 86400).first().getInt("CurrentSeason")
    val today = LocalDate.now().toString()
    val events = get(key, "t=5&s=$season&tr=main", 21600)
    val event = events.filter { it.optString("StartDate") <= today && it.optString("EndDate") >= today }
        .maxByOrNull { it.optString("StartDate") }
        ?: events.filter { it.optString("StartDate") > today }.minByOrNull { it.optString("StartDate") }
        ?: events.maxByOrNull { it.optString("EndDate") } ?: error("No tournaments listed")
    val id = event.getInt("ID")
    return Data(event,
        get(key, "t=6&e=$id", 45),
        get(key, "t=10&st=p&s=$season", 86400).associateBy { it.getInt("ID") },
        get(key, "t=12&e=$id", 86400).associate { it.getInt("Round") to it.optString("RoundName") },
        get(key, "rt=MoneyRankings&s=$season", 21600).sortedBy { it.getInt("Position") }.take(32))
}

private fun flag(country: String): String {
    fun home(code: String) = "🏴" + code.map { String(Character.toChars(0xE0000 + it.code)) }.joinToString("") + String(Character.toChars(0xE007F))
    return when (country) {
        "England" -> home("gbeng"); "Scotland" -> home("gbsct"); "Wales" -> home("gbwls")
        "Northern Ireland" -> "🇬🇧"; "China" -> "🇨🇳"; "Hong Kong" -> "🇭🇰"; "Thailand" -> "🇹🇭"
        "Iran" -> "🇮🇷"; "Belgium" -> "🇧🇪"; "Australia" -> "🇦🇺"; "Ireland" -> "🇮🇪"; "India" -> "🇮🇳"
        "Pakistan" -> "🇵🇰"; "Malaysia" -> "🇲🇾"; "Switzerland" -> "🇨🇭"; "Poland" -> "🇵🇱"
        else -> "🏳️"
    }
}

private fun Data.name(id: Int) = players[id]?.let {
    val first = it.optString("FirstName"); val last = it.optString("LastName")
    flag(it.optString("Nationality")) + " " + if (it.optBoolean("SurnameFirst")) "$last $first" else "$first $last"
} ?: "To be decided"

private fun JSONObject.started() = optString("StartDate").let { it.isNotEmpty() && it != "null" }
private fun JSONObject.live() = started() && optInt("WinnerID") == 0

@Composable
private fun Block(onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Card)
        .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(10.dp), content = content)
}

@Composable
private fun MatchCard(d: Data, m: JSONObject, onClick: () -> Unit) = Block(onClick) {
    listOf("1", "2").forEach { n ->
        Row {
            Text(d.name(m.optInt("Player${n}ID")), Modifier.weight(1f), fontSize = 13.sp, maxLines = 1)
            Text(if (m.started()) m.optString("Score$n") else "–", fontWeight = FontWeight.Bold, fontSize = 14.sp)
        }
    }
    val time = runCatching {
        java.time.Instant.parse(m.optString("ScheduledDate")).atZone(java.time.ZoneId.systemDefault())
            .format(java.time.format.DateTimeFormatter.ofPattern("d MMM, HH:mm"))
    }.getOrDefault("")
    val state = if (m.live()) "● Live" else if (m.started()) "Finished" else time
    Text(state, fontSize = 10.sp, color = if (m.live()) Color(0xFFFF5A5F) else Muted)
}

@Composable
private fun MatchPage(d: Data, m: JSONObject) {
    Text(d.rounds[m.optInt("Round")] ?: "", color = Muted, fontSize = 11.sp)
    MatchCard(d, m) {}
    val frames = m.optString("FrameScores").split(";").map { it.trim() }.filter { it.isNotEmpty() && it != "null" }
    if (frames.isEmpty()) Text("No frame scores for this match yet.", color = Muted, fontSize = 12.sp)
    else Block {
        frames.forEachIndexed { i, f ->
            Row(Modifier.padding(vertical = 3.dp)) {
                Text("Frame ${i + 1}", Modifier.weight(1f), color = Muted, fontSize = 12.sp)
                Text(f, fontSize = 12.sp)
            }
        }
    }
}

/** The official tour website, shown inside the panel. Needs no access name. */
@Composable
private fun WebScores(modifier: Modifier) {
    androidx.compose.ui.viewinterop.AndroidView(factory = { context ->
        android.webkit.WebView(context).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            // Keeps links inside the panel.
            webViewClient = android.webkit.WebViewClient()
            loadUrl("https://www.wst.tv/")
        }
    }, modifier = modifier.clip(RoundedCornerShape(14.dp)), onRelease = { it.destroy() })
}

@Composable
fun SnookerPanel(onClose: () -> Unit) {
    val c = LocalContext.current
    val prefs = remember { c.getSharedPreferences("edge", Context.MODE_PRIVATE) }
    var key by remember { mutableStateOf(prefs.getString("snookerKey", "")!!) }
    var typed by remember { mutableStateOf(key) }
    var data by remember { mutableStateOf<Data?>(null) }
    var error by remember { mutableStateOf("") }
    var tab by remember { mutableStateOf(if (key.isEmpty()) "Web" else "Home") }
    var open by remember { mutableStateOf<Int?>(null) }
    var round by remember { mutableStateOf<Int?>(null) }
    var attempt by remember { mutableStateOf(0) }

    LaunchedEffect(key, attempt) {
        while (key.isNotEmpty()) {
            runCatching { withContext(Dispatchers.IO) { load(key) } }
                .onSuccess { data = it; error = "" }
                .onFailure { error = "Couldn’t load scores: ${it.message}" }
            delay(60_000)
        }
    }

    MaterialTheme(colorScheme = darkColorScheme(primary = Baize, onPrimary = Color.White)) {
        CompositionLocalProvider(LocalContentColor provides Color.White) {
            Box(Modifier.fillMaxSize().background(Color(0x55000000)).clickable(onClick = onClose).systemBarsPadding()) {
                Column(Modifier.align(Alignment.CenterEnd).width(300.dp).fillMaxHeight(.96f)
                    .clip(RoundedCornerShape(topStart = 26.dp, bottomStart = 26.dp)).background(Night)
                    .clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) {}
                    .padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("🎱 Snooker Centre", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                        listOf("Web", "Home", "Live", "Draw", "Rankings").forEach { t ->
                            Text(t, Modifier.clip(RoundedCornerShape(20.dp)).background(if (t == tab) Baize else Card)
                                .clickable { tab = t; open = null }.padding(horizontal = 11.dp, vertical = 6.dp), fontSize = 12.sp)
                        }
                    }
                    if (tab == "Web") WebScores(Modifier.weight(1f).fillMaxWidth())
                    else androidx.compose.runtime.key(tab, open) {
                        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            val d = data
                            val match = d?.matches?.firstOrNull { it.optInt("ID") == open }
                            if (error.isNotEmpty()) {
                                Text(error, color = Color(0xFFFF8A80), fontSize = 12.sp)
                                Button({ attempt++ }) { Text("Try again") }
                            }
                            if (d == null) {
                                if (key.isNotEmpty() && error.isEmpty()) Text("Loading scores…", color = Muted)
                                else {
                                    Text("Enter your snooker.org access name. Email webmaster@snooker.org to get one.", fontSize = 13.sp)
                                    OutlinedTextField(typed, { typed = it }, singleLine = true)
                                    Button({ key = typed.trim(); prefs.edit().putString("snookerKey", key).apply(); attempt++ }) { Text("Save") }
                                }
                            } else if (match != null) {
                                Text("‹ Back", Modifier.clickable { open = null }, color = Muted)
                                MatchPage(d, match)
                            } else when (tab) {
                                "Home" -> {
                                    Block({ tab = "Draw" }) {
                                        Text(d.event.optString("Name"), fontSize = 18.sp, fontWeight = FontWeight.Bold)
                                        Text("${d.event.optString("StartDate")} to ${d.event.optString("EndDate")}", color = Muted, fontSize = 11.sp)
                                    }
                                    val next = d.matches.filter { !it.started() && it.optInt("WinnerID") == 0 && it.optInt("Player1ID") in d.players }
                                        .sortedBy { it.optString("ScheduledDate") }.take(5)
                                    Text("Next matches", fontWeight = FontWeight.Bold)
                                    if (next.isEmpty()) Text("None scheduled yet.", color = Muted, fontSize = 12.sp)
                                    next.forEach { m -> MatchCard(d, m) { open = m.optInt("ID") } }
                                }
                                "Live" -> {
                                    val live = d.matches.filter { it.live() }
                                    if (live.isEmpty()) Text("No match is being played right now.", color = Muted, fontSize = 13.sp)
                                    live.forEach { m -> MatchCard(d, m) { open = m.optInt("ID") } }
                                }
                                "Draw" -> {
                                    val all = d.matches.map { it.optInt("Round") }.distinct().sorted()
                                    val picked = round ?: d.matches.filter { it.optInt("WinnerID") == 0 }.minOfOrNull { it.optInt("Round") } ?: all.lastOrNull()
                                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        all.forEach { r ->
                                            Text(d.rounds[r] ?: "Round $r", Modifier.clip(RoundedCornerShape(20.dp)).background(if (r == picked) Baize else Card)
                                                .clickable { round = r }.padding(horizontal = 10.dp, vertical = 5.dp), fontSize = 11.sp)
                                        }
                                    }
                                    d.matches.filter { it.optInt("Round") == picked }.sortedBy { it.optInt("Number") }
                                        .forEach { m -> MatchCard(d, m) { open = m.optInt("ID") } }
                                }
                                else -> d.ranks.forEach { r ->
                                    Row {
                                        Text("${r.optInt("Position")}", Modifier.width(28.dp), color = Muted, fontSize = 13.sp)
                                        Text(d.name(r.optInt("PlayerID")), Modifier.weight(1f), fontSize = 13.sp, maxLines = 1)
                                        Text("£%,d".format(r.optLong("Sum")), fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                    }
                    Text(if (tab == "Web") "Website: wst.tv" else "Data: snooker.org", color = Muted, fontSize = 9.sp)
                }
            }
        }
    }
}
