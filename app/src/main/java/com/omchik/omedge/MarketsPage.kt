package com.omchik.omedge

import android.content.Context
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.*
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlinx.coroutines.*
import org.json.JSONObject

private data class Quote(val price: Double, val change: Double?, val points: List<Float>)

private fun fetch(url: String): JSONObject {
    val link = URL(url).openConnection() as HttpURLConnection
    link.setRequestProperty("User-Agent", "Mozilla/5.0")
    link.connectTimeout = 8000
    link.readTimeout = 8000
    return try { JSONObject(link.inputStream.bufferedReader().readText()) } finally { link.disconnect() }
}

private fun quote(symbol: String): Quote? = runCatching {
    val result = fetch("https://query1.finance.yahoo.com/v8/finance/chart/" + URLEncoder.encode(symbol, "UTF-8") + "?range=1d&interval=15m")
        .getJSONObject("chart").getJSONArray("result").getJSONObject(0)
    val meta = result.getJSONObject("meta")
    val price = meta.getDouble("regularMarketPrice")
    val previous = meta.optDouble("chartPreviousClose")
    val closes = result.getJSONObject("indicators").getJSONArray("quote").getJSONObject(0).optJSONArray("close")
    val points = if (closes == null) emptyList() else
        (0 until closes.length()).filter { !closes.isNull(it) }.map { closes.getDouble(it).toFloat() }
    Quote(price, if (previous > 0) (price / previous - 1) * 100 else null, points)
}.getOrNull()

/** Symbol and label pairs, in the order added. */
private const val DEFAULTS = "BZ=F~Brent\nTTF=F~TTF gas\nHO=F~Heating oil\nINR=X~USD/INR\n^NSEI~Nifty 50"

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MarketsPage() {
    val c = LocalContext.current
    val prefs = remember { c.getSharedPreferences("edge", Context.MODE_PRIVATE) }
    val scope = rememberCoroutineScope()
    var saved by remember { mutableStateOf(prefs.getString("tickers", DEFAULTS)!!) }
    val list = saved.lines().filter { it.isNotBlank() }.map { it.substringBefore('~') to it.substringAfter('~') }
    var quotes by remember { mutableStateOf(mapOf<String, Quote>()) }
    var status by remember { mutableStateOf("Updating…") }
    var editing by remember { mutableStateOf(false) }
    var typed by remember { mutableStateOf("") }
    var hits by remember { mutableStateOf(listOf<Pair<String, String>>()) }
    fun save(new: List<Pair<String, String>>) {
        saved = new.joinToString("\n") { "${it.first}~${it.second}" }
        prefs.edit().putString("tickers", saved).apply()
    }

    LaunchedEffect(saved) {
        while (true) {
            val fresh = withContext(Dispatchers.IO) {
                list.map { (s, _) -> async { s to quote(s) } }.awaitAll()
            }
            quotes = quotes + fresh.mapNotNull { (s, q) -> q?.let { s to it } }
            status = if (fresh.any { it.second == null }) "Some quotes failed to load" else ""
            delay(60_000)
        }
    }

    list.forEach { (symbol, name) ->
        val q = quotes[symbol]
        val color = if ((q?.change ?: 0.0) >= 0) Color(0xFF5FD08A) else Color(0xFFFF7B72)
        Row(Modifier.fillMaxWidth().combinedClickable(onClick = { editing = false }, onLongClick = { editing = true }).padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(name, Modifier.weight(1f), fontSize = 12.sp, maxLines = 2)
            Canvas(Modifier.size(36.dp, 18.dp)) {
                val p = q?.points.orEmpty()
                if (p.size > 1) {
                    val low = p.minOf { it }
                    val span = (p.maxOf { it } - low).takeIf { it > 0 } ?: 1f
                    val path = Path()
                    p.forEachIndexed { i, v ->
                        val x = size.width * i / (p.size - 1)
                        val y = size.height * (1 - (v - low) / span)
                        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                    }
                    drawPath(path, color, style = Stroke(1.5.dp.toPx()))
                }
            }
            Column(Modifier.width(72.dp), horizontalAlignment = Alignment.End) {
                Text(q?.let { "%,.2f".format(it.price) } ?: "—", fontSize = 12.sp)
                Text(q?.change?.let { "%+.2f%%".format(it) } ?: "", fontSize = 11.sp, color = color)
            }
            if (editing) Text("  −", Modifier.clickable { save(list.filter { it.first != symbol }) }, Color(0xFFFF7B72), 20.sp)
        }
        HorizontalDivider()
    }
    if (status.isNotEmpty()) Text(status, color = Color.Gray, fontSize = 11.sp)
    OutlinedTextField(typed, { typed = it }, Modifier.fillMaxWidth(), placeholder = { Text("Add ticker") }, singleLine = true)
    Button({
        scope.launch {
            status = "Searching…"
            hits = withContext(Dispatchers.IO) {
                runCatching {
                    val found = fetch("https://query2.finance.yahoo.com/v1/finance/search?quotesCount=6&newsCount=0&q=" +
                        URLEncoder.encode(typed.trim(), "UTF-8")).getJSONArray("quotes")
                    (0 until found.length()).map { found.getJSONObject(it) }
                        .map { it.getString("symbol") to it.optString("shortname", it.getString("symbol")) }
                }.getOrDefault(emptyList())
            }
            status = if (hits.isEmpty()) "Nothing found, or offline" else ""
        }
    }, enabled = typed.isNotBlank()) { Text("Search") }
    hits.forEach { (symbol, name) ->
        Text("+ $name ($symbol)", Modifier.fillMaxWidth().clickable {
            if (list.none { it.first == symbol }) save(list + (symbol to name.replace("~", " ").replace("\n", " ")))
            hits = emptyList()
            typed = ""
        }.padding(vertical = 6.dp), fontSize = 12.sp)
    }
    Text("Yahoo Finance · may be delayed", color = Color.Gray, fontSize = 9.sp)
}
