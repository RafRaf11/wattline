package de.rafael.chargeprobe

import android.app.Activity
import android.app.UiModeManager
import android.content.Context
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// The look all of these apps share: the same colours and the same settings page. This file is
// the same in every Compose app; the apps with plain views have it as Page.kt.

private val Dark = darkColorScheme(
    primary = Color(0xFF4FD1C5), onPrimary = Color(0xFF0B1626), primaryContainer = Color(0xFF1B3F50), onPrimaryContainer = Color(0xFFB9F1EB),
    secondary = Color(0xFFFFC542), onSecondary = Color(0xFF0B1626), secondaryContainer = Color(0xFF1B3F50), onSecondaryContainer = Color(0xFFE6EDF5),
    tertiary = Color(0xFFFFC542), onTertiary = Color(0xFF0B1626), tertiaryContainer = Color(0xFF4A3A10), onTertiaryContainer = Color(0xFFFFE3A3),
    background = Color(0xFF0B1626), onBackground = Color(0xFFE6EDF5), surface = Color(0xFF0B1626), onSurface = Color(0xFFE6EDF5),
    surfaceVariant = Color(0xFF1B3358), onSurfaceVariant = Color(0xFF9DB0C8), surfaceTint = Color(0xFF0B1626),
    surfaceContainerLowest = Color(0xFF08101C), surfaceContainerLow = Color(0xFF14233A), surfaceContainer = Color(0xFF14233A), surfaceContainerHigh = Color(0xFF1B3358), surfaceContainerHighest = Color(0xFF14233A),
    outline = Color(0xFF5B7396), outlineVariant = Color(0xFF27405F), error = Color(0xFFFF8A8A), onError = Color(0xFF0B1626),
)
private val Light = lightColorScheme(
    primary = Color(0xFF0F7F74), onPrimary = Color.White, primaryContainer = Color(0xFFD5F0EC), onPrimaryContainer = Color(0xFF07423C),
    secondary = Color(0xFF8A5F00), onSecondary = Color.White, secondaryContainer = Color(0xFFD5F0EC), onSecondaryContainer = Color(0xFF0B1626),
    tertiary = Color(0xFF8A5F00), onTertiary = Color.White, tertiaryContainer = Color(0xFFFFEBC2), onTertiaryContainer = Color(0xFF3D2A00),
    background = Color(0xFFF2F5F9), onBackground = Color(0xFF0B1626), surface = Color(0xFFF2F5F9), onSurface = Color(0xFF0B1626),
    surfaceVariant = Color(0xFFE3EAF3), onSurfaceVariant = Color(0xFF51617A), surfaceTint = Color(0xFFF2F5F9),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color.White, surfaceContainer = Color.White, surfaceContainerHigh = Color(0xFFE3EAF3), surfaceContainerHighest = Color.White,
    outline = Color(0xFF8494AB), outlineVariant = Color(0xFFD5DDE8), error = Color(0xFFB3261E), onError = Color.White,
)

/** Light, dark or like the phone. From Android 12 the system keeps it too, so its bars and the start screen follow. */
object Look {
    const val PHONE = UiModeManager.MODE_NIGHT_AUTO
    const val LIGHT = UiModeManager.MODE_NIGHT_NO
    const val DARK = UiModeManager.MODE_NIGHT_YES
    var mode by mutableIntStateOf(PHONE)
        private set

    private fun prefs(c: Context) = c.getSharedPreferences("look", Context.MODE_PRIVATE)

    /** "ui"/"theme" is where some apps kept the choice before. */
    fun load(c: Context) { mode = prefs(c).getInt("mode", c.getSharedPreferences("ui", Context.MODE_PRIVATE).getInt("theme", PHONE)) }

    fun choose(c: Context, m: Int) {
        prefs(c).edit().putInt("mode", m).apply()
        mode = m
        if (Build.VERSION.SDK_INT >= 31) c.getSystemService(UiModeManager::class.java).setApplicationNightMode(m)
    }

    val dark: Boolean @Composable get() = when (mode) { LIGHT -> false; DARK -> true; else -> isSystemInDarkTheme() }
}

@Composable
fun NightlineTheme(typography: Typography = MaterialTheme.typography, content: @Composable () -> Unit) {
    val dark = Look.dark
    val view = LocalView.current
    SideEffect {
        (view.context as? Activity)?.window?.let { w ->
            androidx.core.view.WindowCompat.getInsetsController(w, view).run { isAppearanceLightStatusBars = !dark; isAppearanceLightNavigationBars = !dark }
        }
    }
    MaterialTheme(colorScheme = if (dark) Dark else Light, typography = typography, content = content)
}

/** Bar and settings are the same size in every app, however dense the app itself is. */
@Composable
private fun Even(content: @Composable () -> Unit) {
    val c = LocalConfiguration.current
    CompositionLocalProvider(LocalDensity provides Density(c.densityDpi / 160f * .94f, c.fontScale), content = content)
}

/** The top of every main screen: the name, what else there is, and the settings at the very right. */
@Composable
fun AppBar(title: String, settings: () -> Unit, modifier: Modifier = Modifier, actions: @Composable RowScope.() -> Unit = {}) = Even {
    Row(Modifier.background(MaterialTheme.colorScheme.background).then(modifier).fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f).semantics { heading() }, MaterialTheme.colorScheme.onBackground, fontSize = 22.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        actions()
        IconButton(settings) { Icon(painterResource(R.drawable.ic_settings), tr("Settings", "Einstellungen"), tint = MaterialTheme.colorScheme.onBackground) }
    }
}

// ---- the settings page ----

/** Language and appearance come first in every app, then its own groups, the version last. */
@Composable
fun SettingsPage(name: String, close: () -> Unit, modifier: Modifier = Modifier, onLanguage: () -> Unit = {}, groups: @Composable ColumnScope.() -> Unit = {}) = Even {
    val context = LocalContext.current
    BackHandler(onBack = close)
    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) { Column(Modifier.background(MaterialTheme.colorScheme.background).then(modifier).fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(close) { Icon(painterResource(R.drawable.ic_back), tr("Back", "Zurück"), tint = MaterialTheme.colorScheme.onBackground) }
            Text(tr("Settings", "Einstellungen"), Modifier.semantics { heading() }, MaterialTheme.colorScheme.onBackground, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).widthIn(max = 640.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingsGroup(tr("General", "Allgemein")) {
                Choice(tr("Language", "Sprache"), listOf("" to tr("Automatic", "Automatisch"), "de" to "Deutsch", "en" to "English"), Lang.choice) { Lang.choose(context, it); onLanguage() }
                Choice(tr("Appearance", "Darstellung"), listOf(Look.PHONE to tr("Automatic", "Automatisch"), Look.LIGHT to tr("Light", "Hell"), Look.DARK to tr("Dark", "Dunkel")), Look.mode) { Look.choose(context, it) }
            }
            groups()
            val version = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName }
            Text("$name $version", Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 32.dp), MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, textAlign = TextAlign.Center)
        }
    } }
}

@Composable
fun SettingsGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    Text(title, Modifier.padding(start = 4.dp, top = 10.dp).semantics { heading() }, MaterialTheme.colorScheme.primary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(vertical = 6.dp), content = content)
}

/** One of a few: all of them side by side. */
@Composable
fun <T> Choice(title: String, options: List<Pair<T, String>>, current: T, text: String? = null, choose: (T) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(title, color = MaterialTheme.colorScheme.onSurface, fontSize = 16.sp)
        if (text != null) Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, lineHeight = 18.sp)
        // More than five go in two rows.
        val across = if (options.size <= 5) options.size else (options.size + 1) / 2
        Column(Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(3.dp).selectableGroup()) {
            for (line in options.chunked(across)) Row(Modifier.height(IntrinsicSize.Min)) {
                for ((value, label) in line) {
                    val on = value == current
                    Box(
                        Modifier.weight(1f).fillMaxHeight().heightIn(min = 40.dp).clip(RoundedCornerShape(10.dp)).background(if (on) MaterialTheme.colorScheme.primary else Color.Transparent)
                            .selectable(on, role = Role.RadioButton) { choose(value) }.padding(horizontal = 4.dp, vertical = 6.dp),
                        Alignment.Center,
                    ) { Text(label, color = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface, fontSize = 14.sp, lineHeight = 17.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal, textAlign = TextAlign.Center) }
                }
                repeat(across - line.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
fun SwitchRow(title: String, text: String?, on: Boolean, enabled: Boolean = true, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(on, enabled = enabled, role = Role.Switch, onValueChange = change).padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        val fade = if (enabled) 1f else .45f
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, color = MaterialTheme.colorScheme.onSurface.copy(alpha = fade), fontSize = 16.sp)
            if (text != null) Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = fade), fontSize = 13.sp, lineHeight = 18.sp)
        }
        Switch(on, null, enabled = enabled)
    }
}
