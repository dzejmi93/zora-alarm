@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class, androidx.compose.foundation.ExperimentalFoundationApi::class)

package rs.zora.alarm

import android.Manifest
import android.app.Activity
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.BatteryManager
import android.os.PowerManager
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.ui.draw.scale
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import kotlin.math.abs
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.selection.toggleable
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

private val DN = listOf("ponedeljak", "utorak", "sreda", "četvrtak", "petak", "subota", "nedelja")
private val DS = listOf("P", "U", "S", "Č", "P", "S", "N")
private val MES = listOf("januar", "februar", "mart", "april", "maj", "jun", "jul", "avgust", "septembar", "oktobar", "novembar", "decembar")
private val SD = listOf("Ned", "Pon", "Uto", "Sre", "Čet", "Pet", "Sub")
private const val HOUR = 3_600_000L

/** Otvara aplikaciju za prognozu na telefonu (Samsung Vreme na S23), a ako je nema – prognozu u pregledaču. */
private fun openWeatherApp(ctx: Context, city: String) {
    val pkgs = listOf(
        "com.sec.android.daemonapp", "com.google.android.apps.weather", "com.miui.weather2",
        "com.oneplus.weather", "com.huawei.android.totemweather", "com.accuweather.android",
    )
    for (p in pkgs) {
        val i = ctx.packageManager.getLaunchIntentForPackage(p) ?: continue
        try { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return } catch (e: Exception) { }
    }
    try {
        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode("vremenska prognoza $city"))))
    } catch (e: Exception) { }
}

/** Beogradske stanice – adresa strima se traži uživo preko radio-browser.info kad ih izabereš. */
private val BG_STATIONS = listOf(
    "Naxi Radio" to "Pop i hitovi", "Hit FM" to "Najveći hitovi", "Radio Nostalgija" to "Domaći i strani evergrin",
    "Play Radio" to "Pop i dens", "TDI Radio" to "Hitovi i dens", "Radio S1" to "Domaća muzika",
    "Radio S2" to "Domaći pop", "Radio S3" to "Narodna muzika", "Radio Beograd 1" to "Informativni",
    "Radio Beograd 2" to "Kultura i klasika", "Radio Beograd 202" to "Muzika i razgovor",
    "Radio Studio B" to "Gradske vesti i muzika", "Radio Laguna" to "Pop i rok",
    "Radio Index" to "Studentski, rok i alternativa", "Radio Novosti" to "Vesti i muzika",
)

fun hm(h: Int, m: Int): String = String.format(Locale.ROOT, "%02d:%02d", h, m)

private fun daysText(a: Alarm): String {
    val d = a.days
    return when {
        d.none { it } -> "Jednom"
        d.all { it } -> "Svaki dan"
        d == listOf(true, true, true, true, true, false, false) -> "Radnim danima"
        d == listOf(false, false, false, false, false, true, true) -> "Vikendom"
        else -> d.indices.filter { d[it] }.joinToString(", ") { DN[it].take(3) }
    }
}

private fun untilText(t: Long, now: Long): String {
    val mins = ((t - now + 59_999) / 60_000).toInt()
    val h = mins / 60
    val m = mins % 60
    return "Za " + (if (h > 0) "$h h " else "") + "$m min"
}

private fun nextAlarm(alarms: List<Alarm>, now: Long): Long? = alarms.mapNotNull { it.nextTrigger(now) }.minOrNull()

/** Osvežava vreme jednom u minuti, i to samo dok je ekran aktivan – štedi bateriju. */
@Composable
private fun rememberMinuteClock(): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val scope = rememberCoroutineScope()
    LifecycleResumeEffect(Unit) {
        now = System.currentTimeMillis()
        val job = scope.launch {
            while (true) {
                delay(60_000L - System.currentTimeMillis() % 60_000L + 50L)
                now = System.currentTimeMillis()
            }
        }
        onPauseOrDispose { job.cancel() }
    }
    return now
}

// ---------------------------------------------------------------- App

@Composable
fun App() {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var night by rememberSaveable { mutableStateOf(false) }
    if (night) {
        NightScreen { night = false }
    } else {
        Scaffold(
            containerColor = ZBg,
            bottomBar = {
                NavigationBar(containerColor = ZBg, tonalElevation = 0.dp) {
                    listOf("Budilnik", "Radio", "Tajmer").forEachIndexed { i, t ->
                        NavigationBarItem(
                            selected = tab == i,
                            onClick = { tab = i },
                            icon = { TabIcon(i, if (tab == i) ZIce else ZMute) },
                            label = { Text(t, fontSize = 12.sp) },
                            colors = NavigationBarItemDefaults.colors(
                                indicatorColor = ZCard2,
                                selectedTextColor = ZInk, unselectedTextColor = ZMute,
                            ),
                        )
                    }
                }
            },
        ) { pad ->
            Box(Modifier.padding(pad).fillMaxSize()) {
                when (tab) {
                    0 -> HomeScreen(onNight = { night = true }, onRadio = { tab = 1 })
                    1 -> RadioScreen()
                    else -> TimerScreen()
                }
            }
        }
    }
}

@Composable
private fun TabIcon(i: Int, c: Color) {
    Canvas(Modifier.size(24.dp)) {
        val u = size.width / 24f
        val st = Stroke(1.5f * u, cap = StrokeCap.Round)
        when (i) {
            0 -> {
                drawCircle(c, 7 * u, Offset(12 * u, 13 * u), style = st)
                drawLine(c, Offset(12 * u, 10 * u), Offset(12 * u, 13 * u), 1.5f * u, StrokeCap.Round)
                drawLine(c, Offset(12 * u, 13 * u), Offset(14 * u, 15 * u), 1.5f * u, StrokeCap.Round)
                drawLine(c, Offset(5 * u, 4 * u), Offset(2.5f * u, 6.5f * u), 1.5f * u, StrokeCap.Round)
                drawLine(c, Offset(19 * u, 4 * u), Offset(21.5f * u, 6.5f * u), 1.5f * u, StrokeCap.Round)
            }
            1 -> {
                drawRoundRect(c, Offset(3 * u, 9 * u), Size(18 * u, 11 * u), androidx.compose.ui.geometry.CornerRadius(2 * u), style = st)
                drawLine(c, Offset(7 * u, 9 * u), Offset(17 * u, 4 * u), 1.5f * u, StrokeCap.Round)
                drawCircle(c, 2.5f * u, Offset(15 * u, 14.5f * u), style = st)
                drawLine(c, Offset(6 * u, 13 * u), Offset(10 * u, 13 * u), 1.5f * u, StrokeCap.Round)
                drawLine(c, Offset(6 * u, 16 * u), Offset(10 * u, 16 * u), 1.5f * u, StrokeCap.Round)
            }
            else -> {
                drawLine(c, Offset(7 * u, 3 * u), Offset(17 * u, 3 * u), 1.5f * u, StrokeCap.Round)
                drawLine(c, Offset(7 * u, 21 * u), Offset(17 * u, 21 * u), 1.5f * u, StrokeCap.Round)
                drawLine(c, Offset(8 * u, 3 * u), Offset(16 * u, 21 * u), 1.5f * u, StrokeCap.Round)
                drawLine(c, Offset(16 * u, 3 * u), Offset(8 * u, 21 * u), 1.5f * u, StrokeCap.Round)
            }
        }
    }
}

// ---------------------------------------------------------------- Dozvole

@Composable
private fun PermissionBanners() {
    val ctx = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) { tick++; onPauseOrDispose { } }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { tick++ }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    key(tick) {
        val pkg = Uri.parse("package:" + ctx.packageName)
        val am = ctx.getSystemService(AlarmManager::class.java)
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            Banner("Dozvoli obaveštenja – bez njih alarm ne može da se prikaže") {
                ctx.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName))
            }
        }
        if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) {
            Banner("Dozvoli tačne alarme da bi budilnik zvonio u minut") {
                ctx.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, pkg))
            }
        }
        val pm = ctx.getSystemService(PowerManager::class.java)
        if (!pm.isIgnoringBatteryOptimizations(ctx.packageName)) {
            Banner("Isključi štednju baterije za Daybreak – inače telefon u snu može da blokira internet radiju") {
                try {
                    ctx.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkg))
                } catch (e: Exception) {
                    ctx.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                }
            }
        }
        if (Build.VERSION.SDK_INT >= 34 && !nm.canUseFullScreenIntent()) {
            Banner("Dozvoli prikaz alarma preko zaključanog ekrana") {
                ctx.startActivity(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, pkg))
            }
        }
    }
}

@Composable
private fun Banner(text: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(bottom = 10.dp).clip(RoundedCornerShape(18.dp))
            .background(ZCard2).clickable { onClick() }.padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, color = ZInk, fontSize = 14.sp, modifier = Modifier.weight(1f))
        Text("Podesi", color = ZIce, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    }
}

// ---------------------------------------------------------------- Početni ekran

@Composable
private fun HomeScreen(onNight: () -> Unit, onRadio: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val now = rememberMinuteClock()
    var alarms by remember { mutableStateOf(Store.alarms(ctx)) }
    var wx by remember { mutableStateOf(Store.cachedWeather(ctx)) }
    var editing by remember { mutableStateOf<Alarm?>(null) }
    var showEditor by remember { mutableStateOf(false) }
    var showCity by remember { mutableStateOf(false) }
    val radio by RadioService.state.collectAsState()
    val list = rememberLazyListState()

    LifecycleResumeEffect(Unit) {
        alarms = Store.alarms(ctx)
        val w = wx
        if (w == null || System.currentTimeMillis() - w.at > 3 * HOUR) {
            scope.launch { Net.weather(ctx)?.let { wx = it } }
        }
        onPauseOrDispose { }
    }

    val cal = Calendar.getInstance().apply { timeInMillis = now }
    val next = nextAlarm(alarms, now)

    LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(18.dp, 8.dp, 18.dp, 24.dp)) {
        item { PermissionBanners() }
        item {
            Column(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    hm(cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE)),
                    fontSize = 96.sp, fontWeight = FontWeight.Thin, color = ZInk, letterSpacing = (-2).sp,
                )
                Text(
                    DN[(cal.get(Calendar.DAY_OF_WEEK) + 5) % 7].replaceFirstChar { it.uppercase() } +
                        ", ${cal.get(Calendar.DAY_OF_MONTH)}. ${MES[cal.get(Calendar.MONTH)]}",
                    color = ZMute, fontWeight = FontWeight.Light,
                )
            }
        }
        item { WeatherCard(wx, onOpen = { openWeatherApp(ctx, wx?.city ?: Store.city(ctx).first) }) { showCity = true } }
        item {
            Column(Modifier.padding(vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    QuickBtn("Sledeći alarm", if (next == null) "Nema" else untilText(next, now), Modifier.weight(1f)) {
                        scope.launch { list.animateScrollToItem(4) }
                    }
                    QuickBtn("Radio", if (radio.playing) radio.station?.name ?: "Svira" else "Uključi", Modifier.weight(1f), onRadio)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    QuickBtn("Radio za spavanje", "Gasi se za 30 min", Modifier.weight(1f)) {
                        val s = radio.station ?: Store.lastStation(ctx)
                        if (s != null) RadioService.play(ctx, s, 30) else onRadio()
                    }
                    QuickBtn("Noćni ekran", "Zatamni", Modifier.weight(1f), onNight)
                }
            }
        }
        item {
            Row(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Alarmi", fontSize = 24.sp, fontWeight = FontWeight.Light, modifier = Modifier.weight(1f))
                Box(
                    Modifier.size(46.dp).clip(CircleShape).border(1.5.dp, ZAcc, CircleShape)
                        .clickable { editing = null; showEditor = true },
                    contentAlignment = Alignment.Center,
                ) { Text("+", color = ZAcc, fontSize = 26.sp, fontWeight = FontWeight.ExtraLight) }
            }
        }
        if (alarms.isEmpty()) {
            item { Text("Nema alarma. Dodaj prvi sa +", color = ZMute, modifier = Modifier.padding(vertical = 30.dp)) }
        }
        items(alarms, key = { it.id }) { a ->
            AlarmRow(
                a,
                onToggle = { on ->
                    val n = a.copy(enabled = on)
                    Store.upsert(ctx, n)
                    Scheduler.schedule(ctx, n)
                    alarms = Store.alarms(ctx)
                },
                onClick = { editing = a; showEditor = true },
            )
        }
    }

    if (showEditor) {
        AlarmEditor(
            initial = editing,
            onDismiss = { showEditor = false },
            onSave = { a ->
                Store.upsert(ctx, a)
                Scheduler.schedule(ctx, a)
                alarms = Store.alarms(ctx)
                showEditor = false
            },
            onDelete = { a ->
                Scheduler.cancel(ctx, a.id)
                Store.delete(ctx, a.id)
                alarms = Store.alarms(ctx)
                showEditor = false
            },
        )
    }
    if (showCity) {
        CityDialog(onDismiss = { showCity = false }) {
            showCity = false
            wx = null
            scope.launch { Net.weather(ctx)?.let { wx = it } }
        }
    }
}

@Composable
private fun QuickBtn(title: String, value: String, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.clip(RoundedCornerShape(20.dp)).border(1.dp, ZLine, RoundedCornerShape(20.dp))
            .clickable { onClick() }.padding(14.dp).heightIn(min = 46.dp),
    ) {
        Text(title, color = ZMute, fontSize = 12.sp)
        Text(value, color = ZInk, fontWeight = FontWeight.Light, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun WeatherCard(w: Weather?, onOpen: () -> Unit, onCity: () -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).border(1.dp, ZLine, RoundedCornerShape(24.dp)).clickable { onOpen() }.padding(18.dp)) {
        if (w == null) {
            Text("Prognoza će se pojaviti kad se telefon poveže na internet.", color = ZMute, fontSize = 14.sp)
            Text("Promeni grad", color = ZIce, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp).clickable { onCity() })
            return@Column
        }
        val today = w.days.firstOrNull()
        Row(verticalAlignment = Alignment.CenterVertically) {
            WxIcon(w.code, 52.dp)
            Spacer(Modifier.width(14.dp))
            Column {
                Text("${w.temp}°", fontSize = 44.sp, fontWeight = FontWeight.Thin, lineHeight = 46.sp)
                Text("${wxText(w.code)} · ${w.city}", color = ZMute, fontSize = 13.sp)
                if (today != null) Text("Max ${today.max}° · Min ${today.min}° · vetar ${w.wind} km/h", color = ZMute, fontSize = 13.sp)
            }
        }
        HorizontalDivider(Modifier.padding(vertical = 12.dp), thickness = 1.dp, color = ZLine)
        Row(Modifier.fillMaxWidth()) {
            val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
            w.days.drop(1).take(5).forEach { d ->
                val dow = try {
                    Calendar.getInstance().apply { time = fmt.parse(d.date)!! }.get(Calendar.DAY_OF_WEEK) - 1
                } catch (e: Exception) { 0 }
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(SD[dow], fontSize = 13.sp)
                    WxIcon(d.code, 26.dp)
                    Text("${d.max}°", fontSize = 13.sp)
                    Text("${d.min}°", fontSize = 13.sp, color = ZMute)
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 10.dp)) {
            Text("Dodirni za detaljnu prognozu", color = ZMute, fontSize = 12.sp, modifier = Modifier.weight(1f))
            Text("Promeni grad", color = ZIce, fontSize = 12.sp, modifier = Modifier.clickable { onCity() })
        }
    }
}

@Composable
private fun CityDialog(onDismiss: () -> Unit, onDone: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var q by remember { mutableStateOf(Store.city(ctx).first) }
    var err by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = ZCard,
        title = { Text("Grad za prognozu", fontWeight = FontWeight.Light) },
        text = {
            Column {
                OutlinedTextField(q, { q = it }, singleLine = true, label = { Text("Grad") })
                if (err != null) Text(err!!, color = Color(0xFFFF8A80), fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && q.isNotBlank(), onClick = {
                busy = true
                scope.launch {
                    val g = Net.geocode(q)
                    busy = false
                    if (g == null) err = "Grad nije pronađen ili nema interneta"
                    else { Store.setCity(ctx, g.first, g.second, g.third); onDone() }
                }
            }) { Text(if (busy) "Tražim…" else "Sačuvaj") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Otkaži") } },
    )
}

// ---------------------------------------------------------------- Alarmi

@Composable
private fun AlarmRow(a: Alarm, onToggle: (Boolean) -> Unit, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable { onClick() }.padding(vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                hm(a.hour, a.minute), fontSize = 46.sp, fontWeight = FontWeight.Thin,
                color = animateColorAsState(if (a.enabled) ZInk else ZMute, tween(500, easing = FastOutSlowInEasing), label = "at").value, letterSpacing = (-1).sp,
            )
            Spacer(Modifier.width(10.dp))
            Text(a.label.ifBlank { "Alarm" }, color = ZMute, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            ZSwitch(a.enabled, onToggle)
        }
        Text(
            daysText(a) + (a.stationName?.let { " · radio: $it" } ?: ""),
            color = ZMute, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
    HorizontalDivider(thickness = 0.5.dp, color = ZLine)
}

@Composable
private fun AlarmEditor(initial: Alarm?, onDismiss: () -> Unit, onSave: (Alarm) -> Unit, onDelete: (Alarm) -> Unit) {
    val ctx = LocalContext.current
    val base = remember {
        initial ?: Calendar.getInstance().let {
            Alarm(id = (System.currentTimeMillis() / 1000 % 1_000_000).toInt(), hour = it.get(Calendar.HOUR_OF_DAY), minute = it.get(Calendar.MINUTE))
        }
    }
    var hour by remember { mutableIntStateOf(base.hour) }
    var minute by remember { mutableIntStateOf(base.minute) }
    var fallback by remember { mutableStateOf(base.fallback) }
    var label by remember { mutableStateOf(base.label) }
    var days by remember { mutableStateOf(base.days) }
    var snooze by remember { mutableStateOf(base.snooze) }
    var ramp by remember { mutableIntStateOf(base.rampMode) }
    var vib by remember { mutableStateOf(base.vibrate) }
    var station by remember {
        mutableStateOf(
            if (initial == null) Store.lastStation(ctx)
            else base.stationUrl?.let { Station(base.stationName ?: "Radio", it) }
        )
    }
    var pick by remember { mutableStateOf(false) }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = ZBg) {
            Column(Modifier.systemBarsPadding().verticalScroll(rememberScrollState()).padding(18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onDismiss) { Text("Otkaži", color = ZMute) }
                    Text(
                        if (initial == null) "Novi alarm" else "Uredi alarm",
                        modifier = Modifier.weight(1f), fontWeight = FontWeight.Light, fontSize = 18.sp,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                    TextButton(onClick = {
                        onSave(
                            base.copy(
                                hour = hour, minute = minute, label = label.trim(), days = days,
                                enabled = true, snooze = snooze, rampMode = ramp, vibrate = vib, fallback = fallback,
                                stationName = station?.name, stationUrl = station?.url,
                            )
                        )
                    }) { Text("Sačuvaj", color = ZAcc, fontWeight = FontWeight.Medium) }
                }
                TimeWheels(hour, minute, onHour = { hour = it }, onMinute = { minute = it })
                val preview = base.copy(hour = hour, minute = minute, days = days, enabled = true).nextTrigger()
                if (preview != null) {
                    Text(
                        "Zvoni " + untilText(preview, System.currentTimeMillis()).replaceFirstChar { it.lowercase() },
                        color = ZMute, fontSize = 13.sp, modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                }
                Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    DS.forEachIndexed { i, d ->
                        val on = days[i]
                        val bg by animateColorAsState(if (on) ZAcc else ZCard2, tween(500, easing = FastOutSlowInEasing), label = "dbg")
                        val fg by animateColorAsState(if (on) ZOnAcc else ZInk, tween(500, easing = FastOutSlowInEasing), label = "dfg")
                        val sc by animateFloatAsState(if (on) 1.06f else 1f, spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessVeryLow), label = "dsc")
                        Box(
                            Modifier.size(40.dp).scale(sc).clip(CircleShape).background(bg)
                                .clickable { days = days.toMutableList().also { it[i] = !it[i] } },
                            contentAlignment = Alignment.Center,
                        ) { Text(d, color = fg, fontSize = 14.sp) }
                    }
                }
                Text(daysText(base.copy(days = days)), color = ZMute, fontSize = 13.sp, modifier = Modifier.padding(bottom = 10.dp))
                OutlinedTextField(
                    label, { label = it.take(30) }, singleLine = true,
                    label = { Text("Naziv") }, modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(10.dp))
                SettingRow("Zvuk", station?.name ?: "Ugrađeni alarm") { pick = true }
                ToggleRow("Odlaganje ${Scheduler.SNOOZE_MIN} min", snooze) { snooze = it }
                Text("Pojačavanje zvuka", modifier = Modifier.padding(top = 12.dp, bottom = 6.dp))
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).border(1.dp, ZLine, RoundedCornerShape(22.dp)).padding(3.dp),
                ) {
                    listOf("Odmah glasno", "Brzo", "Postepeno").forEachIndexed { i, t ->
                        SegItem(t, ramp == i, Modifier.weight(1f)) { ramp = i }
                    }
                }
                Text(
                    listOf("Krene odmah punom jačinom.", "Krene tiše i za oko 8 sekundi dođe do pune jačine.", "Lagano se pojačava oko jedan minut.")[ramp],
                    color = ZMute, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp, bottom = 8.dp),
                )
                HorizontalDivider(thickness = 0.5.dp, color = ZLine)
                ToggleRow("Vibracija", vib) { vib = it }
                if (station != null) {
                    ToggleRow("Rezervni zvuk telefona", fallback) { fallback = it }
                    Text(
                        if (fallback) "Ako radio ne proradi za 1 minut, pušta se ugrađeni zvuk telefona."
                        else "Pušta se samo radio. Ako strim zakaže, aplikacija ga uporno ponovo povezuje (i preko rezervnih adresa stanice) dok ne proradi.",
                        color = ZMute, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp),
                    )
                }
                OutlinedButton(
                    onClick = {
                        AlarmService.test(
                            ctx,
                            base.copy(
                                hour = hour, minute = minute, label = label.trim(), snooze = false, rampMode = ramp,
                                vibrate = vib, fallback = fallback, stationName = station?.name, stationUrl = station?.url,
                            ),
                        )
                    },
                    modifier = Modifier.fillMaxWidth().padding(top = 14.dp).height(52.dp),
                    shape = RoundedCornerShape(26.dp),
                ) { Text("Probaj alarm sada", color = ZInk, fontWeight = FontWeight.Light) }
                if (initial != null) {
                    TextButton(onClick = { onDelete(initial) }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
                        Text("Obriši alarm", color = Color(0xFFFF8A80))
                    }
                }
            }
        }
    }
    if (pick) {
        StationPicker(onDismiss = { pick = false }) { s -> station = s; pick = false }
    }
}

@Composable
private fun SettingRow(title: String, value: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable { onClick() }.padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, modifier = Modifier.weight(1f))
        Text(value, color = ZIce, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 200.dp))
    }
    HorizontalDivider(thickness = 0.5.dp, color = ZLine)
}

@Composable
private fun ToggleRow(title: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, modifier = Modifier.weight(1f))
        ZSwitch(value, onChange)
    }
    HorizontalDivider(thickness = 0.5.dp, color = ZLine)
}

// ---------------------------------------------------------------- Radio

@Composable
private fun StationBrowser(
    modifier: Modifier = Modifier,
    header: (@Composable () -> Unit)? = null,
    selectedUrl: String?,
    onPick: (Station) -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var favs by remember { mutableStateOf(Store.favorites(ctx)) }
    var results by remember { mutableStateOf<List<Station>>(emptyList()) }
    var q by remember { mutableStateOf("") }
    var searched by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }
    fun load(query: String) {
        loading = true; err = null; searched = query
        scope.launch {
            val r = Net.stations(query)
            loading = false
            if (r == null) err = "Nema interneta ili servis za stanice ne odgovara" else results = r
        }
    }
    LaunchedEffect(Unit) { load("") }

    LazyColumn(modifier, contentPadding = PaddingValues(18.dp, 8.dp, 18.dp, 24.dp)) {
        if (header != null) item { header() }
        item {
            OutlinedTextField(
                q, { q = it }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                placeholder = { Text("Traži stanicu, npr. Naxi") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { load(q) }),
                trailingIcon = { TextButton(onClick = { load(q) }) { Text("Traži") } },
            )
        }
        if (searched.isBlank()) {
            item { SectionTitle("Beograd") }
            items(BG_STATIONS) { (name, genre) ->
                val hit = (favs + results).firstOrNull { it.name.equals(name, ignoreCase = true) }
                StationRow(Station(name, hit?.url ?: "", genre), hit != null && favs.any { it.url == hit.url }, hit != null && hit.url == selectedUrl, {
                    if (hit != null) onPick(hit.copy(tags = genre)) else {
                        loading = true; err = null
                        scope.launch {
                            val r = Net.stations(name)
                            loading = false
                            val s = r?.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: r?.firstOrNull()
                            if (s == null) err = "Stanica „$name“ trenutno nije dostupna" else onPick(s.copy(name = name, tags = genre))
                        }
                    }
                }) {
                    scope.launch {
                        val s = hit ?: Net.stations(name)?.firstOrNull()?.copy(name = name, tags = genre)
                        if (s != null) favs = Store.toggleFavorite(ctx, s)
                    }
                }
            }
        }
        if (favs.isNotEmpty()) {
            item { SectionTitle("Omiljene") }
            items(favs) { s -> StationRow(s, true, s.url == selectedUrl, { onPick(s) }) { favs = Store.toggleFavorite(ctx, s) } }
        }
        item { SectionTitle(if (searched.isBlank()) "Sve stanice iz Srbije" + (if (results.isNotEmpty()) " (${results.size})" else "") else "Rezultati") }
        if (loading) item { CircularProgressIndicator(Modifier.padding(16.dp), color = ZAcc, strokeWidth = 2.dp) }
        if (err != null) item { Text(err!!, color = ZMute, modifier = Modifier.padding(vertical = 12.dp)) }
        if (!loading && err == null && results.isEmpty()) item { Text("Nema rezultata", color = ZMute, modifier = Modifier.padding(vertical = 12.dp)) }
        items(results.filter { r -> favs.none { it.url == r.url } && (searched.isNotBlank() || BG_STATIONS.none { it.first.equals(r.name, ignoreCase = true) }) }) { s ->
            StationRow(s, false, s.url == selectedUrl, { onPick(s) }) { favs = Store.toggleFavorite(ctx, s) }
        }
    }
}

@Composable
private fun SectionTitle(t: String) {
    Text(t, color = ZMute, fontSize = 13.sp, modifier = Modifier.padding(top = 14.dp, bottom = 4.dp))
}

@Composable
private fun StationRow(s: Station, fav: Boolean, selected: Boolean, onClick: () -> Unit, onFav: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onClick() }.padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(s.name, color = if (selected) ZIce else ZInk, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (s.tags.isNotBlank()) Text(s.tags, color = ZMute, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Box(Modifier.size(44.dp).clickable { onFav() }, contentAlignment = Alignment.Center) {
            Text(if (fav) "★" else "☆", color = if (fav) ZAcc else ZMute, fontSize = 22.sp)
        }
    }
    HorizontalDivider(thickness = 0.5.dp, color = ZLine)
}

@Composable
private fun RadioScreen() {
    val ctx = LocalContext.current
    val st by RadioService.state.collectAsState()
    val last = remember { Store.lastStation(ctx) }
    val current = st.station ?: last
    StationBrowser(
        modifier = Modifier.fillMaxSize(),
        selectedUrl = current?.url,
        onPick = { RadioService.play(ctx, it) },
        header = {
            Column {
                Text("Radio", fontSize = 30.sp, fontWeight = FontWeight.Light, modifier = Modifier.padding(vertical = 8.dp))
                NowPlaying(st, current)
            }
        },
    )
}

@Composable
private fun NowPlaying(st: RadioState, current: Station?) {
    val ctx = LocalContext.current
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).border(1.dp, ZLine, RoundedCornerShape(28.dp)).padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val status = when {
            st.error != null -> st.error ?: ""
            st.buffering -> "Povezujem…"
            st.playing && st.sleepAt > 0 -> "Uživo · gasi se u " + Calendar.getInstance().apply { timeInMillis = st.sleepAt }
                .let { hm(it.get(Calendar.HOUR_OF_DAY), it.get(Calendar.MINUTE)) }
            st.playing -> "Uživo"
            current == null -> "Izaberi stanicu ispod"
            else -> "Pauzirano"
        }
        Text(status, color = ZMute, fontSize = 13.sp)
        Text(current?.name ?: "—", fontSize = 24.sp, fontWeight = FontWeight.Light, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Equalizer(st.playing, Modifier.padding(vertical = 14.dp))
        Box(
            Modifier.size(68.dp).clip(CircleShape).background(ZAcc).clickable(enabled = current != null) {
                if (st.playing || st.buffering) RadioService.stop(ctx) else current?.let { RadioService.play(ctx, it) }
            },
            contentAlignment = Alignment.Center,
        ) { PlayGlyph(st.playing || st.buffering) }
        Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(15, 30, 60).forEach { m ->
                Box(
                    Modifier.clip(RoundedCornerShape(22.dp)).border(1.dp, ZLine, RoundedCornerShape(22.dp))
                        .clickable(enabled = current != null) { current?.let { RadioService.play(ctx, it, m) } }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                ) { Text("Ugasi za $m min", fontSize = 13.sp) }
            }
        }
    }
}

@Composable
private fun PlayGlyph(playing: Boolean) {
    Canvas(Modifier.size(26.dp)) {
        val w = size.width
        if (playing) {
            drawRoundRect(ZOnAcc, Offset(w * 0.2f, w * 0.12f), Size(w * 0.2f, w * 0.76f), androidx.compose.ui.geometry.CornerRadius(3f))
            drawRoundRect(ZOnAcc, Offset(w * 0.6f, w * 0.12f), Size(w * 0.2f, w * 0.76f), androidx.compose.ui.geometry.CornerRadius(3f))
        } else {
            val p = androidx.compose.ui.graphics.Path().apply {
                moveTo(w * 0.28f, w * 0.12f); lineTo(w * 0.88f, w * 0.5f); lineTo(w * 0.28f, w * 0.88f); close()
            }
            drawPath(p, ZOnAcc)
        }
    }
}

@Composable
private fun Equalizer(on: Boolean, modifier: Modifier) {
    Row(modifier.height(52.dp), horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.Bottom) {
        if (on) {
            val tr = rememberInfiniteTransition(label = "eq")
            for (i in 0 until 13) {
                val h by tr.animateFloat(8f, 50f, infiniteRepeatable(tween(700 + (i * 137) % 500), RepeatMode.Reverse), label = "b$i")
                Box(Modifier.width(5.dp).height(h.dp).clip(RoundedCornerShape(3.dp)).background(ZAcc))
            }
        } else {
            for (i in 0 until 13) Box(Modifier.width(5.dp).height(8.dp).clip(RoundedCornerShape(3.dp)).background(ZCard2))
        }
    }
}

@Composable
private fun StationPicker(onDismiss: () -> Unit, onPick: (Station?) -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = ZBg) {
            StationBrowser(
                modifier = Modifier.fillMaxSize().systemBarsPadding(),
                selectedUrl = null,
                onPick = { onPick(it) },
                header = {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Zvuk alarma", fontSize = 22.sp, fontWeight = FontWeight.Light, modifier = Modifier.weight(1f))
                            TextButton(onClick = onDismiss) { Text("Zatvori") }
                        }
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(ZCard)
                                .clickable { onPick(null) }.padding(16.dp),
                        ) { Text("Ugrađeni zvuk alarma (radi i bez interneta)") }
                        SectionTitle("Ili me budi radio stanica:")
                    }
                },
            )
        }
    }
}

// ---------------------------------------------------------------- Tajmer i štoperica

@Composable
private fun TimerScreen() {
    var mode by rememberSaveable { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp)) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).border(1.dp, ZLine, RoundedCornerShape(22.dp)).padding(3.dp),
        ) {
            listOf("Tajmer", "Štoperica").forEachIndexed { i, t ->
                SegItem(t, mode == i, Modifier.weight(1f)) { mode = i }
            }
        }
        Spacer(Modifier.height(16.dp))
        if (mode == 0) TimerPane() else StopwatchPane()
    }
}

@Composable
private fun Ring(fraction: Float, color: Color, size: Dp = 260.dp, content: @Composable () -> Unit) {
    Box(Modifier.fillMaxWidth().padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.size(size), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val sw = 4.dp.toPx()
                drawCircle(ZCard2, this.size.minDimension / 2 - sw / 2, style = Stroke(sw))
                drawArc(
                    color, -90f, 360f * fraction.coerceIn(0f, 1f), false,
                    topLeft = Offset(sw / 2, sw / 2), size = Size(this.size.width - sw, this.size.height - sw),
                    style = Stroke(sw, cap = StrokeCap.Round),
                )
            }
            content()
        }
    }
}

private fun fmtS(ms: Long): String {
    val s = ((ms + 999) / 1000).toInt()
    val h = s / 3600
    return (if (h > 0) "$h:" else "") + String.format(Locale.ROOT, "%02d:%02d", (s / 60) % 60, s % 60)
}

private fun fmtMs(ms: Long): String =
    String.format(Locale.ROOT, "%02d:%02d,%02d", ms / 60000, (ms / 1000) % 60, (ms / 10) % 100)

@Composable
private fun RoundBtn(text: String, primary: Boolean, enabled: Boolean = true, modifier: Modifier = Modifier, onClick: () -> Unit) {
    if (primary) {
        Button(onClick, modifier.height(52.dp), enabled = enabled, shape = RoundedCornerShape(26.dp),
            colors = ButtonDefaults.buttonColors(containerColor = ZAcc, contentColor = ZOnAcc)) { Text(text) }
    } else {
        OutlinedButton(onClick, modifier.height(52.dp), enabled = enabled, shape = RoundedCornerShape(26.dp)) {
            Text(text, color = if (enabled) ZInk else ZMute, fontWeight = FontWeight.Light)
        }
    }
}

@Composable
private fun TimerPane() {
    val ctx = LocalContext.current
    var total by remember { mutableLongStateOf(Store.getLong(ctx, "tmTotal", 300_000L)) }
    var end by remember { mutableLongStateOf(Store.timerEnd(ctx)) }
    var paused by remember { mutableLongStateOf(Store.getLong(ctx, "tmPaused", 0L)) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LifecycleResumeEffect(Unit) { end = Store.timerEnd(ctx); now = System.currentTimeMillis(); onPauseOrDispose { } }
    LaunchedEffect(end) {
        while (end > System.currentTimeMillis()) { now = System.currentTimeMillis(); delay(250) }
        now = System.currentTimeMillis()
        if (end != 0L) end = 0L
    }
    val running = end > now
    val left = when { running -> end - now; paused > 0 -> paused; else -> total }

    Ring(left.toFloat() / total.coerceAtLeast(1L), ZIce) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(fmtS(left), fontSize = 50.sp, fontWeight = FontWeight.Thin)
            Text(
                when {
                    running -> "završava u " + Calendar.getInstance().apply { timeInMillis = end }
                        .let { hm(it.get(Calendar.HOUR_OF_DAY), it.get(Calendar.MINUTE)) }
                    paused > 0 -> "pauzirano"
                    else -> "spremno"
                },
                color = ZMute, fontSize = 13.sp,
            )
        }
    }
    if (!running && paused == 0L) {
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(1, 3, 5, 10, 15, 30, 60).forEach { m ->
                val sel = total == m * 60_000L
                Box(
                    Modifier.clip(RoundedCornerShape(22.dp)).background(animateColorAsState(if (sel) ZCard2 else Color.Transparent, tween(500, easing = FastOutSlowInEasing), label = "chip").value)
                        .border(1.dp, ZLine, RoundedCornerShape(22.dp))
                        .clickable { total = m * 60_000L; Store.putLong(ctx, "tmTotal", total) }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                ) { Text(if (m == 60) "1 h" else "$m min", fontSize = 14.sp) }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally)) {
        RoundBtn("Otkaži", false, enabled = running || paused > 0, modifier = Modifier.width(130.dp)) {
            Scheduler.cancelTimer(ctx); end = 0L; paused = 0L; Store.putLong(ctx, "tmPaused", 0L)
        }
        RoundBtn(if (running) "Pauza" else if (paused > 0) "Nastavi" else "Start", true, modifier = Modifier.width(130.dp)) {
            val t = System.currentTimeMillis()
            if (running) {
                paused = end - t; Scheduler.cancelTimer(ctx); end = 0L
            } else {
                val e = t + left
                Scheduler.startTimer(ctx, e); end = e; now = t; paused = 0L
            }
            Store.putLong(ctx, "tmPaused", paused)
        }
    }
    Text(
        "Tajmer zvoni i kad zatvoriš aplikaciju.",
        color = ZMute, fontSize = 13.sp, modifier = Modifier.fillMaxWidth().padding(top = 18.dp),
        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
    )
}

@Composable
private fun StopwatchPane() {
    val ctx = LocalContext.current
    var start by remember { mutableLongStateOf(Store.getLong(ctx, "swStart", 0L)) }
    var acc by remember { mutableLongStateOf(Store.getLong(ctx, "swAcc", 0L)) }
    val laps = remember { mutableStateListOf<Long>() }
    var tick by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(start) { while (start > 0L) { tick = SystemClock.elapsedRealtime(); delay(33) } }
    val t = acc + if (start > 0L) (tick - start).coerceAtLeast(0L) else 0L
    fun persist() { Store.putLong(ctx, "swStart", start); Store.putLong(ctx, "swAcc", acc) }

    Ring((t % 60_000L) / 60_000f, ZAcc) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(fmtMs(t), fontSize = 46.sp, fontWeight = FontWeight.Thin)
            Text("krug ${laps.size + 1}", color = ZMute, fontSize = 13.sp)
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally)) {
        RoundBtn(if (start > 0L) "Krug" else "Resetuj", false, enabled = t > 0L, modifier = Modifier.width(130.dp)) {
            if (start > 0L) laps.add(0, t) else { acc = 0L; laps.clear(); persist() }
        }
        RoundBtn(if (start > 0L) "Pauza" else if (t > 0L) "Nastavi" else "Start", true, modifier = Modifier.width(130.dp)) {
            val n = SystemClock.elapsedRealtime()
            if (start > 0L) { acc += n - start; start = 0L } else { start = n; tick = n }
            persist()
        }
    }
    Spacer(Modifier.height(12.dp))
    laps.forEachIndexed { i, lt ->
        val prev = laps.getOrNull(i + 1) ?: 0L
        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp, horizontal = 4.dp)) {
            Text("Krug ${laps.size - i}", color = ZMute, modifier = Modifier.weight(1f))
            Text(fmtMs(lt - prev))
        }
        HorizontalDivider(thickness = 0.5.dp, color = ZLine)
    }
}

// ---------------------------------------------------------------- Noćni ekran

@Composable
private fun NightScreen(onExit: () -> Unit) {
    val ctx = LocalContext.current
    val now = rememberMinuteClock()
    val alarms = remember { Store.alarms(ctx) }
    DisposableEffect(Unit) {
        val w = (ctx as? Activity)?.window
        val old = w?.attributes?.screenBrightness ?: -1f
        val charging = (ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) > 0
        w?.let {
            val a = it.attributes
            a.screenBrightness = 0.02f
            it.attributes = a
            if (charging) it.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            w?.let {
                val a = it.attributes
                a.screenBrightness = old
                it.attributes = a
                it.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
    }
    BackHandler { onExit() }
    val cal = Calendar.getInstance().apply { timeInMillis = now }
    val next = nextAlarm(alarms, now)
    Box(
        Modifier.fillMaxSize().background(Color.Black)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onExit() },
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(hm(cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE)), fontSize = 110.sp, fontWeight = FontWeight.Thin, color = Color(0xFF2F6AA3))
            Text(if (next == null) "Nema uključenih alarma" else "Alarm: " + untilText(next, now).lowercase(), color = Color(0xFF1D4166))
            Text("Dodirni za izlaz", color = Color(0xFF13304D), fontSize = 12.sp, modifier = Modifier.padding(top = 30.dp))
        }
    }
}

@Composable
private fun SegItem(text: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val bg by animateColorAsState(if (selected) ZCard2 else Color.Transparent, tween(500, easing = FastOutSlowInEasing), label = "segbg")
    val fg by animateColorAsState(if (selected) ZInk else ZMute, tween(500, easing = FastOutSlowInEasing), label = "segfg")
    val sc by animateFloatAsState(if (selected) 1f else 0.96f, spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessVeryLow), label = "segsc")
    Box(
        modifier.height(42.dp).scale(sc).clip(RoundedCornerShape(19.dp)).background(bg).clickable { onClick() },
        contentAlignment = Alignment.Center,
    ) { Text(text, color = fg, fontSize = 14.sp) }
}

/** Prekidač sa sporom, mekom animacijom (oko 1 s). */
@Composable
private fun ZSwitch(checked: Boolean, onChange: (Boolean) -> Unit) {
    val spec = tween<Float>(600, easing = FastOutSlowInEasing)
    val x by animateDpAsState(if (checked) 22.dp else 0.dp, tween(600, easing = FastOutSlowInEasing), label = "swx")
    val track by animateColorAsState(if (checked) ZAcc else ZCard2, tween(600, easing = FastOutSlowInEasing), label = "swt")
    val thumb by animateColorAsState(if (checked) Color.White else ZMute, tween(600, easing = FastOutSlowInEasing), label = "swh")
    val sc by animateFloatAsState(if (checked) 1f else 0.85f, spec, label = "sws")
    Box(
        Modifier.padding(4.dp).size(50.dp, 28.dp).clip(RoundedCornerShape(14.dp)).background(track)
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
            .padding(3.dp),
    ) {
        Box(Modifier.offset(x = x).size(22.dp).scale(sc).clip(CircleShape).background(thumb))
    }
}

// ---------------------------------------------------------------- Točkići za vreme

private val WHEEL_ITEM = 52.dp
private const val WHEEL_VISIBLE = 5

@Composable
private fun TimeWheels(hour: Int, minute: Int, onHour: (Int) -> Unit, onMinute: (Int) -> Unit) {
    Box(Modifier.fillMaxWidth().height(WHEEL_ITEM * WHEEL_VISIBLE).padding(vertical = 4.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.fillMaxWidth().height(WHEEL_ITEM).clip(RoundedCornerShape(16.dp)).background(ZCard))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            Wheel(24, hour, onHour, Modifier.width(96.dp))
            Text(":", fontSize = 34.sp, fontWeight = FontWeight.Light, color = ZInk, modifier = Modifier.padding(horizontal = 6.dp))
            Wheel(60, minute, onMinute, Modifier.width(96.dp))
        }
    }
}

/** Beskonačni točkić: vrti se prstom, staje tačno na broj, uz laganu vibraciju na svakom broju. */
@Composable
private fun Wheel(count: Int, initial: Int, onChange: (Int) -> Unit, modifier: Modifier) {
    val total = count * 400
    val start = remember { total / 2 - (total / 2) % count + initial }
    val state = rememberLazyListState(initialFirstVisibleItemIndex = start - WHEEL_VISIBLE / 2)
    val fling = rememberSnapFlingBehavior(lazyListState = state)
    val haptic = LocalHapticFeedback.current
    val centerIndex by remember {
        derivedStateOf {
            val li = state.layoutInfo
            val c = (li.viewportStartOffset + li.viewportEndOffset) / 2
            li.visibleItemsInfo.minByOrNull { abs(it.offset + it.size / 2 - c) }?.index ?: start
        }
    }
    var first by remember { mutableStateOf(true) }
    LaunchedEffect(centerIndex) {
        onChange(centerIndex % count)
        if (!first) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        first = false
    }
    LazyColumn(
        modifier.height(WHEEL_ITEM * WHEEL_VISIBLE),
        state = state,
        flingBehavior = fling,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        items(total) { i ->
            Box(
                Modifier.height(WHEEL_ITEM).fillMaxWidth().graphicsLayer {
                    val li = state.layoutInfo
                    val info = li.visibleItemsInfo.firstOrNull { it.index == i }
                    if (info != null) {
                        val c = (li.viewportStartOffset + li.viewportEndOffset) / 2f
                        val d = (info.offset + info.size / 2f - c) / info.size
                        val n = (abs(d) / 2.5f).coerceIn(0f, 1f)
                        alpha = 1f - 0.8f * n
                        scaleX = 1f - 0.22f * n
                        scaleY = 1f - 0.22f * n
                        rotationX = -d * 16f
                    }
                },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    String.format(Locale.ROOT, "%02d", i % count),
                    fontSize = 34.sp, fontWeight = FontWeight.Light,
                    color = if (i == centerIndex) ZInk else ZMute,
                )
            }
        }
    }
}
