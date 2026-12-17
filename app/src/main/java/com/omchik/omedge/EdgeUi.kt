package com.omchik.omedge

import android.content.*
import android.media.RingtoneManager
import android.os.*
import androidx.compose.animation.*
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import kotlinx.coroutines.delay
import java.math.BigDecimal
import java.math.MathContext
import androidx.compose.foundation.ExperimentalFoundationApi
import java.time.LocalDate
import java.time.ZoneId
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

val Accent = Color(0xFFB7C5FF)
val Tile = Color(0xFF2B303A)
private var lastPage = "Home"

private val tools = listOf("Calendar" to "📅", "Calculator" to "🧮", "Weather" to "🌤️", "Markets" to "📈", "Sports" to "🏆")

private fun Modifier.glass(radius: Dp): Modifier {
    val shape = RoundedCornerShape(radius)
    return clip(shape)
        .background(Color(0x99181818))
        .border(0.5.dp, Color(0x26FFFFFF), shape)
}

private fun Modifier.tap(onTap: () -> Unit) = composed {
    clickable(remember { MutableInteractionSource() }, null, onClick = onTap)
}

@Composable
fun EdgePanel(onClose: () -> Unit) {
    var page by remember { mutableStateOf(lastPage) }
    fun go(p: String) { page = p; lastPage = p }
    val shown = remember { MutableTransitionState(false).apply { targetState = true } }
    val width = when (page) { "Home" -> 68.dp; "Calculator" -> 164.dp; "Calendar", "Weather" -> 184.dp; "Markets" -> 214.dp; "Sports" -> 240.dp; else -> 224.dp }
    MaterialTheme(colorScheme = darkColorScheme(primary = Accent)) {
        CompositionLocalProvider(LocalContentColor provides Color.White) {
            Box(Modifier.fillMaxSize().background(Color(0x33000000)).tap(onClose).systemBarsPadding()) {
                if (page != "Home") Column(Modifier.align(Alignment.CenterStart).padding(start = 20.dp).widthIn(max = 110.dp)) {
                    if (page == "Calendar") {
                        Text(selectedDay.format(DateTimeFormatter.ofPattern("d MMM, EEE")), fontSize = 13.sp)
                        Button({ selectedDay = LocalDate.now() }) { Text("Today") }
                    }
                }
                AnimatedVisibility(shown, Modifier.align(Alignment.CenterEnd), enter = slideInHorizontally { it }) {
                    Column(
                        Modifier.padding(end = 3.dp).width(width).animateContentSize()
                            .then(if (page == "Home") Modifier.heightIn(max = 520.dp) else Modifier.fillMaxHeight(.94f))
                            .glass(28.dp).tap {}.padding(8.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        if (page != "Home") Text("‹", Modifier.align(Alignment.Start).tap { go("Home") }.padding(horizontal = 10.dp), fontSize = 24.sp)
                        when (page) {
                            "Calendar" -> CalendarPage()
                            "Weather" -> WeatherPage()
                            "Markets" -> MarketsPage()
                            "Sports" -> SportsPage()
                            "Calculator" -> CalculatorPage()
                            "Add apps" -> PickerPage()
                            else -> Rail(::go, onClose)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun Key(label: String, modifier: Modifier, hot: Boolean = false, onClick: () -> Unit) {
    Box(modifier.clip(CircleShape).background(if (hot) Color(0x66FFFFFF) else Color(0x1AFFFFFF)).clickable(onClick = onClick), Alignment.Center) {
        Text(label, color = Color.White, fontSize = 16.sp, textAlign = TextAlign.Center, maxLines = 2)
    }
}

private fun chosen(c: Context): Set<String> =
    prefs(c).getStringSet("apps", setOf("com.google.android.gm", "com.whatsapp"))!!.toSet()

@Composable
private fun AppIcon(c: Context, pkg: String) {
    val icon = remember(pkg) { runCatching { c.packageManager.getApplicationIcon(pkg).toBitmap(96, 96).asImageBitmap() }.getOrNull() }
    if (icon != null) Image(icon, pkg, Modifier.size(40.dp))
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Rail(go: (String) -> Unit, onClose: () -> Unit) {
    val c = LocalContext.current
    var apps by remember { mutableStateOf(chosen(c)) }
    var editing by remember { mutableStateOf(false) }
    apps.sorted().forEach { pkg ->
        val launch = remember(pkg) { c.packageManager.getLaunchIntentForPackage(pkg) }
        if (launch != null) Box(Modifier.size(48.dp), Alignment.Center) {
            Box(Modifier.combinedClickable(onLongClick = { editing = true }, onClick = {
                if (editing) editing = false
                else { c.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); onClose() }
            })) { AppIcon(c, pkg) }
            if (editing) Box(Modifier.align(Alignment.TopEnd).size(20.dp).clip(CircleShape).background(Color(0xFFE5484D))
                .clickable {
                    apps = apps - pkg
                    prefs(c).edit().putStringSet("apps", apps).apply()
                }, Alignment.Center) { Text("−", fontSize = 14.sp, lineHeight = 14.sp) }
        }
    }
    Box(Modifier.width(32.dp).height(1.dp).background(Color(0x40FFFFFF)))
    tools.forEach { (name, icon) -> Key(icon, Modifier.size(44.dp)) { go(name) } }
    Key("+", Modifier.size(44.dp), true) { go("Add apps") }
}

@Composable
private fun PickerPage() {
    val c = LocalContext.current
    var picked by remember { mutableStateOf(chosen(c)) }
    val apps = remember {
        val pm = c.packageManager
        pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
            .distinctBy { it.first }.sortedBy { it.second.lowercase() }
    }
    apps.forEach { (pkg, name) ->
        Row(Modifier.fillMaxWidth().clickable {
            picked = if (pkg in picked) picked - pkg else picked + pkg
            prefs(c).edit().putStringSet("apps", picked).apply()
        }.padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            AppIcon(c, pkg)
            Text(name, Modifier.weight(1f).padding(horizontal = 8.dp), fontSize = 13.sp, maxLines = 1)
            Text(if (pkg in picked) "✓" else "", color = Accent)
        }
    }
}

private var expr = mutableStateOf("")
private var scientific = mutableStateOf(false)
private var degrees = mutableStateOf(true)
private val openFunction = Regex("(asin|acos|atan|sin|cos|tan|ln|log|√)\\($")

@Composable
private fun CalculatorPage() {
    var e by expr
    var sci by scientific
    var deg by degrees
    var inv by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().height(96.dp), Arrangement.Bottom, Alignment.End) {
        Text(e.ifEmpty { "0" }, fontSize = 24.sp, textAlign = TextAlign.End, maxLines = 2)
        Text(evaluate(e, deg)?.let { "= $it" } ?: " ", color = Color.Gray, fontSize = 13.sp, maxLines = 1)
    }
    fun press(k: String) {
        val last = e.takeLastWhile { it.isDigit() || it == '.' }
        val closable = e.lastOrNull()?.let { it.isDigit() || it in ")%!πe" } == true
        fun value(s: String) { e += if (closable) "×$s" else s }
        when (k) {
            "C" -> e = ""
            "⌫" -> e = openFunction.find(e)?.let { e.removeRange(it.range).toString() } ?: e.dropLast(1)
            "=" -> evaluate(e, deg)?.let { e = it }
            "." -> if ('.' !in last) e += if (last.isEmpty()) "0." else "."
            "±" -> e = when {
                e.endsWith(")") && e.substringAfterLast("(−", "x").dropLast(1).toBigDecimalOrNull() != null ->
                    e.substringBeforeLast("(−") + e.substringAfterLast("(−").dropLast(1)
                last.isNotEmpty() -> e.dropLast(last.length) + "(−$last)"
                else -> e
            }
            "( )" -> e += if (closable && e.count { it == '(' } > e.count { it == ')' }) ")" else if (closable) "×(" else "("
            "%", "x!" -> if (closable) e += if (k == "%") "%" else "!"
            "x²" -> if (closable) e += "^2"
            "xʸ" -> if (closable) e += "^"
            "1/x" -> if (closable) e += "^(−1)"
            "10ˣ" -> value("10^")
            "π", "e" -> value(k)
            "sin", "cos", "tan", "asin", "acos", "atan", "ln", "log", "√" -> value("$k(")
            "+", "−", "×", "÷" -> if (e.isNotEmpty() && !e.endsWith("(")) e = e.trimEnd('+', '−', '×', '÷', '.') + k
            else -> e += if (e.lastOrNull()?.let { it in ")%!πe" } == true) "×$k" else k
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Key("C", Modifier.weight(1f).height(36.dp)) { press("C") }
        Key("⌫", Modifier.weight(1f).height(36.dp)) { press("⌫") }
        Key("fx", Modifier.weight(1f).height(36.dp), sci) { sci = !sci }
    }
    if (sci) {
        val trig = if (inv) "asin,acos,atan" else "sin,cos,tan"
        listOf("inv,${if (deg) "DEG" else "RAD"},x!", trig, "ln,log,√", "x²,xʸ,1/x", "π,e,10ˣ").forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.split(",").forEach { k ->
                    Key(k, Modifier.weight(1f).height(32.dp), k == "inv" && inv) {
                        when (k) { "inv" -> inv = !inv; "DEG", "RAD" -> deg = !deg; else -> press(k) }
                    }
                }
            }
        }
    }
    listOf("7,8,9", "4,5,6", "1,2,3", "±,0,.", "+,−,×", "( ),%,÷").forEach { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            row.split(",").forEach { k -> Key(k, Modifier.weight(1f).aspectRatio(1f)) { press(k) } }
        }
    }
    Key("=", Modifier.fillMaxWidth().height(40.dp), true) { press("=") }
}

/** Precedence, powers, functions, brackets. 100+10% = 110. Open brackets close themselves. */
fun evaluate(input: String, deg: Boolean = true): String? = runCatching {
    val t = Regex("\\d+\\.?\\d*(E[+-]?\\d+)?|asin|acos|atan|sin|cos|tan|ln|log|\\S").findAll(input).map { it.value }.toList()
    val mc = MathContext.DECIMAL64
    var i = 0
    fun next() = t.getOrNull(i)
    fun num(d: Double) = if (kotlin.math.abs(d) < 1e-12) BigDecimal.ZERO else BigDecimal(d).round(MathContext(12))
    fun sum(): BigDecimal {
        fun atom(): BigDecimal {
            val s = t[i++]
            fun angle(): Double { val x = atom().toDouble(); return if (deg) Math.toRadians(x) else x }
            fun back(r: Double) = num(if (deg) Math.toDegrees(r) else r)
            return when (s) {
                "(" -> sum().also { if (next() == ")") i++ }
                "π" -> num(Math.PI)
                "e" -> num(Math.E)
                "√" -> num(kotlin.math.sqrt(atom().toDouble()))
                "ln" -> num(kotlin.math.ln(atom().toDouble()))
                "log" -> num(kotlin.math.log10(atom().toDouble()))
                "sin" -> num(kotlin.math.sin(angle()))
                "cos" -> num(kotlin.math.cos(angle()))
                "tan" -> { val a = angle(); require(kotlin.math.abs(kotlin.math.cos(a)) > 1e-12); num(kotlin.math.tan(a)) }
                "asin" -> back(kotlin.math.asin(atom().toDouble()))
                "acos" -> back(kotlin.math.acos(atom().toDouble()))
                "atan" -> back(kotlin.math.atan(atom().toDouble()))
                else -> BigDecimal(s)
            }
        }
        fun factor(): Pair<BigDecimal, Boolean> {
            if (next() == "−" || next() == "-") { i++; val f = factor(); return f.first.negate() to f.second }
            var v = atom()
            while (next() == "!") {
                i++
                val n = v.intValueExact()
                require(n in 0..170)
                v = (2..n).fold(BigDecimal.ONE) { a, b -> a.multiply(BigDecimal(b), mc) }
            }
            if (next() == "^") { i++; v = num(Math.pow(v.toDouble(), factor().first.toDouble())) }
            val pct = next() == "%"
            if (pct) { i++; v = v.movePointLeft(2) }
            return v to pct
        }
        fun term(): Pair<BigDecimal, Boolean> {
            var (v, pct) = factor()
            while (next() == "×" || next() == "÷") {
                val op = t[i++]
                val n = factor().first
                v = if (op == "×") v.multiply(n, mc) else v.divide(n, mc)
                pct = false
            }
            return v to pct
        }
        var total = term().first
        while (next() == "+" || next() == "−") {
            val op = t[i++]
            var (v, pct) = term()
            if (pct) v = total.multiply(v, mc)
            total = if (op == "+") total.add(v, mc) else total.subtract(v, mc)
        }
        return total
    }
    val r = sum().stripTrailingZeros()
    require(i == t.size)
    val s = if (r.abs() >= BigDecimal("1E15")) r.toString() else r.toPlainString()
    if (s.startsWith("-")) "−" + s.drop(1) else s
}.getOrNull()

private fun prefs(c: Context) = c.getSharedPreferences("edge", Context.MODE_PRIVATE)

