package de.rafael.chargeprobe

import android.app.UiModeManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.ActivityInfo
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.util.Locale

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Phones stay upright; tablets (600 dp and wider) turn with the device.
        if (resources.configuration.smallestScreenWidthDp < 600)
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        themeMode = getSharedPreferences("ui", Context.MODE_PRIVATE)
            .getInt("theme", UiModeManager.MODE_NIGHT_AUTO)
        setContent { ChargeProbeTheme { App() } }
    }
}

/** Light / dark / like the phone, kept in prefs "ui"/"theme". From Android 12 the platform keeps it
 *  too (setApplicationNightMode), so the system bars follow and the activity restarts in it. */
private var themeMode by mutableIntStateOf(UiModeManager.MODE_NIGHT_AUTO)

private fun setTheme(context: Context, mode: Int) {
    themeMode = mode
    context.getSharedPreferences("ui", Context.MODE_PRIVATE).edit().putInt("theme", mode).apply()
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
        context.getSystemService(UiModeManager::class.java).setApplicationNightMode(mode)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SettingsScreen() {
    val context = LocalContext.current
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp).widthIn(max = 640.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(tr("Language", "Sprache"), style = MaterialTheme.typography.titleMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("" to tr("Like the phone", "Wie das Handy"), "de" to "Deutsch", "en" to "English").forEach { (tag, label) ->
                FilterChip(Lang.choice == tag, { Lang.choose(context, tag); ChargeService.renameChannel(context) }, { Text(label) })
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(tr("Appearance", "Darstellung"), style = MaterialTheme.typography.titleMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(UiModeManager.MODE_NIGHT_AUTO to tr("Like the phone", "Wie das Handy"), UiModeManager.MODE_NIGHT_NO to tr("Light", "Hell"), UiModeManager.MODE_NIGHT_YES to tr("Dark", "Dunkel")).forEach { (mode, label) ->
                FilterChip(themeMode == mode, { setTheme(context, mode) }, { Text(label) })
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(tr("Measuring", "Messung"), style = MaterialTheme.typography.titleMedium)
        BackgroundSwitch()
    }
}

@Composable
private fun ChargeProbeTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val dark = when (themeMode) {
        UiModeManager.MODE_NIGHT_YES -> true
        UiModeManager.MODE_NIGHT_NO -> false
        else -> isSystemInDarkTheme()
    }
    val view = androidx.compose.ui.platform.LocalView.current
    SideEffect {
        (view.context as? android.app.Activity)?.window?.let { w ->
            androidx.core.view.WindowCompat.getInsetsController(w, view).run { isAppearanceLightStatusBars = !dark; isAppearanceLightNavigationBars = !dark }
        }
    }
    val scheme = when {
        // The phone's own wallpaper colours, where the platform offers them.
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> darkColorScheme()
        else -> lightColorScheme()
    }
    CompactScale { MaterialTheme(colorScheme = scheme, typography = compactTypography(), content = content) }
}

@Composable
private fun isSystemInDarkTheme(): Boolean =
    androidx.compose.foundation.isSystemInDarkTheme()

/** Each mode gets its own colour, used by the ring, the chip and the chart. */
@Composable
private fun colorFor(mode: ChargeMode): Color = when (mode) {
    ChargeMode.PPS -> Color(0xFF2E7D32)
    ChargeMode.PD, ChargeMode.HV_9V -> Color(0xFF1565C0)
    ChargeMode.SLOW_5V -> Color(0xFFEF6C00)
    ChargeMode.WIRELESS -> Color(0xFF6A1B9A)
    ChargeMode.UNKNOWN -> MaterialTheme.colorScheme.tertiary
    ChargeMode.NONE -> MaterialTheme.colorScheme.outline
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun App() {
    val context = LocalContext.current
    Probe.ensure(context)
    val store = Probe.store!!
    val reading = Probe.reading

    var showHistory by remember { mutableStateOf(false) }
    // Saved, because a change of light and dark starts the screen anew.
    var settings by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    androidx.activity.compose.BackHandler(settings || showHistory) { if (settings) settings = false else showHistory = false }
    // Against state of charge by default: it is the axis that makes a taper
    // comparable between two chargers, which is the whole point of the curve.
    var socAxis by remember { mutableStateOf(true) }
    var tick by remember { mutableIntStateOf(0) }

    LaunchedEffect(Unit) {
        while (true) {
            // The service owns the clock while it runs, so the screen does not
            // sample in parallel and record the same charge twice.
            if (!Probe.serviceRunning) Probe.sampleOnce(context)
            tick++
            delay(1000)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (settings) tr("Settings", "Einstellungen") else if (showHistory) tr("Past charges", "Frühere Ladevorgänge") else "Wattline") },
                actions = {
                    if (settings) TextButton({ settings = false }) { Text(tr("Done", "Fertig")) }
                    else {
                        TextButton(onClick = { showHistory = !showHistory }) { Text(if (showHistory) tr("Live", "Live") else tr("History", "Verlauf")) }
                        IconButton({ settings = true }) {
                            Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_settings), tr("Settings", "Einstellungen"))
                        }
                    }
                },
            )
        }
    ) { padding ->
        Box(Modifier.padding(padding)) {
            if (settings) SettingsScreen()
            else if (showHistory) HistoryScreen(store, tick, socAxis) { socAxis = it }
            else reading?.let { LiveScreen(it, store, tick, socAxis) { socAxis = it } }
        }
    }
}

// --- live ---------------------------------------------------------------

@Composable
private fun LiveScreen(
    r: Reading,
    store: ChargeStore,
    tick: Int,
    socAxis: Boolean,
    onAxisChange: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val colour = colorFor(r.mode)
    var showRaw by remember { mutableStateOf(false) }

    // Tablet rule: use the whole screen. Wide (landscape tablet): figures left, a
    // full-height curve right. Tall tablet: one column with a much taller curve.
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 840.dp
        val tablet = maxWidth >= 600.dp
        val chartH = when {
            wide -> (maxHeight * 0.55f).coerceAtLeast(170.dp)
            maxWidth >= 600.dp -> (maxHeight * 0.4f).coerceAtLeast(170.dp)
            else -> 170.dp
        }
        val figures: @Composable ColumnScope.() -> Unit = {
            Spacer(Modifier.height(8.dp))
            WattRing(watts = r.watts, colour = colour, settling = r.settling)
            Spacer(Modifier.height(12.dp))
            ModeChip(r, colour)
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                Stat("${r.level} %", tr("battery", "Akku"))
                Stat(String.format(Lang.locale, "%+.0f mA", r.amps * 1000), tr("current", "Strom"))
                Stat(String.format(Lang.locale, "%.2f V", r.volts), tr("voltage", "Spannung"))
                Stat(String.format(Lang.locale, "%.1f °C", r.tempC), tr("temp", "Temperatur"))
            }
        }
        val curve: @Composable ColumnScope.() -> Unit = {
            Spacer(Modifier.height(20.dp))
            AxisToggle(socAxis, onAxisChange)
            Spacer(Modifier.height(8.dp))
            key(tick) {
                val live = store.live.toList()
                if (socAxis) SocChart(points = live, lineColor = colour, height = chartH)
                else WattChart(points = live, lineColor = colour, height = chartH)
            }
            Spacer(Modifier.height(8.dp))
            store.current?.let { s ->
                Text(
                    tr("This charge", "Dieser Ladevorgang") + ": ${s.minutes} min, ${s.startLevel}% → ${s.endLevel}%, " +
                        String.format(Lang.locale, tr("peak %.1f W, avg %.1f W", "Spitze %.1f W, Mittel %.1f W"), s.peakWatts, s.averageWatts()),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        val tools: @Composable ColumnScope.() -> Unit = {
            Spacer(Modifier.height(12.dp))
            BackgroundSwitch()
            Spacer(Modifier.height(8.dp))
            FlowRowButtons {
                OutlinedButton(onClick = { copy(context, "Wattline", report(r)) }) { Text(tr("Copy readout", "Werte kopieren")) }
                OutlinedButton(onClick = {
                    val csv = store.asCsv()
                    if (csv.lines().size <= 2) toast(context, tr("No curve recorded yet", "Noch keine Kurve aufgezeichnet"))
                    else copy(context, "Wattline CSV", csv)
                }) { Text(tr("Copy CSV", "CSV kopieren")) }
                OutlinedButton(onClick = {
                    // Everything at once, for pasting into a conversation: the live
                    // readout with every broadcast extra, then all stored curves.
                    copy(context, "Wattline debug", report(r) + "\n" + store.asCsv())
                }) { Text(tr("Copy all", "Alles kopieren")) }
            }
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = { showRaw = !showRaw }) {
                Text(if (showRaw) tr("Hide raw fields", "Rohwerte ausblenden") else tr("Raw fields", "Rohwerte"))
            }
            if (showRaw) RawFields(r)
            Spacer(Modifier.height(24.dp))
        }
        if (wide) {
            Row(Modifier.fillMaxSize().padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                Column(
                    Modifier.weight(0.38f).fillMaxHeight().verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) { figures(); Spacer(Modifier.height(12.dp)); BatteryCard(r); tools() }
                Column(
                    Modifier.weight(0.62f).fillMaxHeight().verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) { curve(); Spacer(Modifier.height(12.dp)); RecentCharges(store, tick, 4) }
            }
        } else {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                figures()
                if (tablet) { Spacer(Modifier.height(12.dp)); BatteryCard(r) }
                curve()
                if (tablet) { Spacer(Modifier.height(12.dp)); RecentCharges(store, tick, 3) }
                tools()
            }
        }
    }
}

/** Tablets: what the battery itself says - time to full or empty, capacity, health. */
@Composable
private fun BatteryCard(r: Reading) {
    val context = LocalContext.current
    val bm = remember { context.getSystemService(android.os.BatteryManager::class.java) }
    val sticky = remember(r.at / 10_000) {
        context.registerReceiver(null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))
    }
    val counter = bm?.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER) ?: 0 // µAh
    val nowMah = counter / 1000.0
    val fullMah = if (r.level > 0 && counter > 0) nowMah * 100 / r.level else 0.0
    val ma = r.amps * 1000
    val eta = when {
        fullMah <= 0 || kotlin.math.abs(ma) < 30 -> "–"
        ma > 0 -> tr("full in ", "voll in ") + hm((fullMah - nowMah) / ma)
        else -> tr("empty in ", "leer in ") + hm(nowMah / -ma)
    }
    val health = when (sticky?.getIntExtra(android.os.BatteryManager.EXTRA_HEALTH, 0)) {
        2 -> tr("good", "gut"); 3 -> tr("overheat", "überhitzt"); 4 -> tr("dead", "defekt"); 5 -> tr("over voltage", "Überspannung"); 7 -> tr("cold", "kalt"); else -> tr("unknown", "unbekannt")
    }
    val cycles = sticky?.getIntExtra("android.os.extra.CYCLE_COUNT", -1)?.takeIf { it >= 0 }
        ?: r.extras.firstOrNull { it.first.contains("cycle", true) }?.second
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp)) {
            Text(tr("Battery", "Akku"), style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                Stat(eta, tr("at this rate", "bei diesem Tempo"))
                Stat(if (fullMah > 0) String.format(Lang.locale, "%.0f mAh", nowMah) else "–", tr("in the battery", "im Akku"))
                Stat(if (fullMah > 0) String.format(Lang.locale, "%.0f mAh", fullMah) else "–", tr("full (est.)", "voll (geschätzt)"))
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                Stat(health, tr("health", "Zustand"))
                Stat(sticky?.getStringExtra(android.os.BatteryManager.EXTRA_TECHNOLOGY) ?: "–", tr("type", "Art"))
                Stat(cycles?.toString() ?: "–", tr("cycles", "Zyklen"))
            }
        }
    }
}

private fun hm(hours: Double): String {
    val m = (hours * 60).toLong().coerceAtLeast(0)
    return if (m >= 60) "${m / 60} h ${m % 60} min" else "$m min"
}

/** Tablets: the last few charges in one line each, under the live curve. */
@Composable
private fun RecentCharges(store: ChargeStore, tick: Int, count: Int) {
    val sessions = remember(tick / 10) { store.history().take(count) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp)) {
            Text(tr("Recent charges", "Letzte Ladevorgänge"), style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(6.dp))
            if (sessions.isEmpty()) Text(
                tr("None yet: a charge is kept once it has run for a minute.", "Noch keine: Ein Ladevorgang wird gespeichert, wenn er eine Minute gelaufen ist."),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            sessions.forEach { s ->
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(ChargeStore.clock(s.startedAt), Modifier.weight(1.2f), style = MaterialTheme.typography.bodyMedium)
                    Text(s.mode.label, Modifier.weight(1f), color = colorFor(s.mode), style = MaterialTheme.typography.labelLarge)
                    Text("${s.startLevel}% → ${s.endLevel}%", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Text("${s.minutes} min", Modifier.weight(0.7f), style = MaterialTheme.typography.bodyMedium)
                    Text(String.format(Lang.locale, tr("peak %.1f W", "Spitze %.1f W"), s.peakWatts), Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

/** The headline: an arc that fills towards 25 W, this phone's ceiling. */
@Composable
private fun WattRing(watts: Double, colour: Color, settling: Boolean) {
    val track = MaterialTheme.colorScheme.surfaceVariant
    Box(contentAlignment = Alignment.Center, modifier = Modifier.size(210.dp)) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = 18.dp.toPx()
            val inset = stroke / 2
            val arcSize = Size(size.width - stroke, size.height - stroke)
            drawArc(
                color = track, startAngle = 135f, sweepAngle = 270f, useCenter = false,
                topLeft = Offset(inset, inset), size = arcSize,
                style = Stroke(width = stroke, cap = StrokeCap.Round),
            )
            val fraction = (watts / 25.0).coerceIn(0.0, 1.0).toFloat()
            if (fraction > 0f) drawArc(
                color = colour, startAngle = 135f, sweepAngle = 270f * fraction, useCenter = false,
                topLeft = Offset(inset, inset), size = arcSize,
                style = Stroke(width = stroke, cap = StrokeCap.Round),
            )
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                // An explicit sign both ways: "+13.8" charging, "-3.1" draining,
                // so the direction reads at a glance and not only from the minus.
                if (settling) "—" else String.format(Lang.locale, "%+.1f", watts),
                fontSize = 58.sp,
                fontWeight = FontWeight.Light,
                color = MaterialTheme.colorScheme.onSurface,
            )
            // The number keeps its sign, which makes one caption true both ways:
            // -3.1 watts into the battery is 3.1 watts coming out of it.
            Text(
                tr("watts into the battery", "Watt in den Akku"),
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ModeChip(r: Reading, colour: Color) {
    val label = if (r.settling) tr("negotiating…", "wird ausgehandelt …") else r.mode.label
    val detail = if (r.settling) tr("the contract is still being agreed", "Handy und Ladegerät einigen sich noch")
                 else if (r.mode == ChargeMode.UNKNOWN) "online ${r.online} - " + tr("not in the measured set", "nicht unter den gemessenen")
                 else r.mode.detail
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Surface(
            color = colour.copy(alpha = 0.15f),
            contentColor = colour,
            shape = MaterialTheme.shapes.large,
        ) {
            Text(
                label,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(detail, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Which axis the curve is drawn against. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AxisToggle(socAxis: Boolean, onChange: (Boolean) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(
            selected = socAxis,
            onClick = { onChange(true) },
            label = { Text(tr("Charge %", "Ladestand %")) },
        )
        FilterChip(
            selected = !socAxis,
            onClick = { onChange(false) },
            label = { Text(tr("Time", "Zeit")) },
        )
    }
}

/**
 * Starts and stops the foreground service.
 *
 * Without it the process is cached and Android freezes it within seconds of
 * the home screen appearing, so a charge measured overnight simply stops being
 * measured. Notifications permission is asked for first, because the service
 * cannot run without a notification to show.
 */
@Composable
private fun BackgroundSwitch() {
    val context = LocalContext.current
    var pending by remember { mutableStateOf(false) }

    val ask = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            ChargeService.start(context)
        } else {
            toast(context, tr("Without notifications the service cannot stay running", "Ohne Benachrichtigungen kann die Messung nicht weiterlaufen"))
        }
        pending = false
    }

    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.padding(start = 14.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(tr("Measure with the screen off", "Bei ausgeschaltetem Bildschirm messen"),
                    style = MaterialTheme.typography.bodyLarge)
                Text(
                    if (Probe.serviceRunning) tr("Running - the notification shows the watts", "Läuft, die Benachrichtigung zeigt die Watt")
                    else tr("Otherwise the phone freezes the app once you leave it", "Sonst hält das Handy die App an, sobald du sie verlässt"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = Probe.serviceRunning,
                enabled = !pending,
                onCheckedChange = { on ->
                    if (!on) {
                        ChargeService.stop(context)
                    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        pending = true
                        ask.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        ChargeService.start(context)
                    }
                },
            )
        }
    }
}

/** The action buttons, wrapping rather than running off a narrow screen. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FlowRowButtons(content: @Composable () -> Unit) {
    androidx.compose.foundation.layout.FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) { content() }
}

@Composable
private fun Stat(value: String, label: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = MaterialTheme.typography.titleMedium)
        Text(label, style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun RawFields(r: Reading) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(12.dp)) {
            val seconds = r.extrasAgeMs / 1000
            Text(
                tr("From the sticky battery broadcast, last changed ", "Aus der Akku-Meldung des Systems, zuletzt geändert ") +
                    (if (seconds < 1) tr("just now", "gerade eben") else tr("${seconds}s ago", "vor ${seconds} s")) +
                    tr(". The system re-sends it only when something material " +
                    "changes - minutes apart when idle - so these sit still " +
                    "while the gauge above keeps moving.",
                    ". Das System sendet sie nur neu, wenn sich etwas Wesentliches ändert, " +
                    "im Leerlauf nur alle paar Minuten. Deshalb stehen diese Werte still, während sich die Anzeige oben weiter bewegt."),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                tr("max_charging_current and _voltage are 0 on this phone, so the " +
                    "charger side cannot be measured - only what reaches the battery.",
                    "max_charging_current und _voltage sind auf diesem Handy 0. Die Seite des Ladegeräts " +
                    "lässt sich also nicht messen, nur was im Akku ankommt."),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            r.extras.forEach { (k, v) ->
                Text("$k = $v", fontFamily = FontFamily.Monospace, fontSize = 11.sp)
            }
        }
    }
}

// --- history -------------------------------------------------------------

@Composable
private fun HistoryScreen(
    store: ChargeStore,
    tick: Int,
    socAxis: Boolean,
    onAxisChange: (Boolean) -> Unit,
) {
    val sessions = remember(tick / 10) { store.history() }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
    ) {
        if (sessions.isNotEmpty()) {
            AxisToggle(socAxis, onAxisChange)
            Spacer(Modifier.height(12.dp))
        }
        if (sessions.isEmpty()) {
            Text(
                tr("Nothing yet. A charge is kept once it has run for a minute, " +
                    "so plugging in to check something does not fill this list.",
                    "Noch nichts. Ein Ladevorgang wird gespeichert, wenn er eine Minute gelaufen ist. " +
                    "Kurzes Einstecken füllt die Liste also nicht."),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        // Tablets: several cards side by side so the screen is used.
        val cols = (LocalConfiguration.current.screenWidthDp / 420).coerceIn(1, 3)
        sessions.chunked(cols).forEach { row -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
          row.forEach { s ->
            val colour = colorFor(s.mode)
            Card(Modifier.weight(1f).padding(bottom = 12.dp)) {
                Column(Modifier.padding(14.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(ChargeStore.clock(s.startedAt),
                            style = MaterialTheme.typography.titleMedium)
                        Text(s.mode.label, color = colour,
                            style = MaterialTheme.typography.labelLarge)
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        "${s.startLevel}% → ${s.endLevel}% · ${s.minutes} min · " +
                            String.format(Lang.locale, tr("peak %.1f W · avg %.1f W", "Spitze %.1f W · Mittel %.1f W"),
                                s.peakWatts, s.averageWatts()),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    if (socAxis) SocChart(points = s.points, lineColor = colour)
                    else WattChart(points = s.points, lineColor = colour)
                }
            }
          }
          repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
        } }
    }
}

// --- odds and ends -------------------------------------------------------

private fun report(r: Reading): String = buildString {
    append(String.format(Locale.US, "%.2f W  %.0f mA  %.3f V  %.1f C  %d%%%n",
        r.watts, r.amps * 1000, r.volts, r.tempC, r.level))
    append("${r.mode.label} (${r.mode.detail})\n\n")
    r.extras.forEach { (k, v) -> append("$k = $v\n") }
}

private fun copy(context: Context, label: String, text: String) {
    (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
        .setPrimaryClip(ClipData.newPlainText(label, text))
    toast(context, tr("Copied", "Kopiert"))
}

private fun toast(context: Context, message: String) =
    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
