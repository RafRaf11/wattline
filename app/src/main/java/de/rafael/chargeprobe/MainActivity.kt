package de.rafael.chargeprobe

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.Typeface
import android.os.BatteryManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

/**
 * What the phone will tell an ordinary app about charging.
 *
 * The headline is the honest number: power into the battery, which is not what
 * the charger delivers - this phone never populates max_charging_voltage, so
 * the VBUS side is unavailable at any privilege short of root.
 *
 * The mode comes from "online", Samsung's sec_battery cable-type enum, which
 * rides along in the ACTION_BATTERY_CHANGED extras and needs no permission.
 * The values below were measured against five chargers; see README.md.
 */
class MainActivity : android.app.Activity() {

    private val handler = Handler(Looper.getMainLooper())

    private lateinit var verdict: TextView
    private lateinit var headline: TextView
    private lateinit var detail: TextView
    private lateinit var body: TextView
    private lateinit var record: Button
    private lateinit var logging: Button

    private lateinit var samplesFile: File
    private lateinit var logFile: File

    private var lastReport = ""
    private var isLogging = false

    /** Recent current readings, for a median. A weak charger makes single
     *  samples swing negative when the modem wakes, which is noise, not a
     *  discharge. */
    private val recent = ArrayDeque<Double>()

    /** When "online" last changed, so the second after plug-in - which reports
     *  an intermediate state - can be shown as what it is. */
    private var lastOnline = Int.MIN_VALUE
    private var onlineChangedAt = 0L

    private val tick = object : Runnable {
        override fun run() {
            refresh()
            handler.postDelayed(this, 1000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        samplesFile = File(filesDir, "samples.jsonl")
        logFile = File(filesDir, "charge_log.csv")

        val pad = (16 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }

        verdict = TextView(this).apply {
            textSize = 20f
            setTypeface(Typeface.DEFAULT_BOLD)
            gravity = Gravity.CENTER
        }
        headline = TextView(this).apply {
            textSize = 44f
            setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
            gravity = Gravity.CENTER
        }
        detail = TextView(this).apply {
            textSize = 14f
            typeface = Typeface.MONOSPACE
            gravity = Gravity.CENTER
        }
        root.addView(verdict, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        root.addView(headline, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        root.addView(detail, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val half = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)

        record = Button(this).apply { setOnClickListener { askForLabel() } }
        logging = Button(this).apply { setOnClickListener { toggleLogging() } }
        row.addView(record, half)
        row.addView(logging, half)
        root.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val copyNow = Button(this).apply {
            text = "Copy readout"
            setOnClickListener { copy("ChargeProbe", lastReport, "Copied") }
        }
        val copyFiles = Button(this).apply {
            text = "Copy log + samples"
            setOnClickListener {
                val text = buildString {
                    if (samplesFile.exists()) { append("--- samples.jsonl\n"); append(samplesFile.readText()) }
                    if (logFile.exists()) { append("\n--- charge_log.csv\n"); append(logFile.readText()) }
                }
                if (text.isBlank()) toast("Nothing recorded yet") else copy("ChargeProbe files", text, "Copied")
            }
        }
        row2.addView(copyNow, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        row2.addView(copyFiles, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        root.addView(row2, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        body = TextView(this).apply {
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
        }
        root.addView(ScrollView(this).apply { addView(body) },
            LinearLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        setContentView(root)
    }

    override fun onResume() { super.onResume(); handler.post(tick) }
    override fun onPause() { super.onPause(); handler.removeCallbacks(tick) }

    // --- the reading ------------------------------------------------------

    private fun refresh() {
        val bm = getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val sticky = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val extras = sticky?.extras

        val online = extras?.getInt("online", -1) ?: -1
        val hvCharger = extras?.getBoolean("hv_charger", false) ?: false
        val chargerType = extras?.getInt("charger_type", -1) ?: -1
        val chargeType = extras?.getInt("charge_type", -1) ?: -1
        val milliVolts = sticky?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1) ?: -1
        val tempTenths = sticky?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
        val level = sticky?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1

        if (online != lastOnline) {
            lastOnline = online
            onlineChangedAt = System.currentTimeMillis()
            recent.clear()          // the old charger's numbers mean nothing now
        }
        val settling = System.currentTimeMillis() - onlineChangedAt < 2000L

        val amps = normaliseToAmps(bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW))
        val ampsAvg = normaliseToAmps(bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_AVERAGE))
        recent.addLast(amps)
        while (recent.size > 5) recent.removeFirst()
        val smoothed = median(recent)

        val volts = if (milliVolts > 0) milliVolts / 1000.0 else 0.0
        val watts = smoothed * volts

        val mode = modeOf(online, hvCharger)
        verdict.text = if (settling) "negotiating…" else mode.first
        verdict.setTextColor(if (settling) Color.GRAY else mode.second)

        headline.text = if (settling) "--" else String.format(Locale.US, "%.1f W", watts)
        headline.setTextColor(if (watts > 0.1) mode.second else Color.LTGRAY)

        detail.text = String.format(
            Locale.US,
            "%.0f mA  %.3f V  %.1f C  %d%%%nonline %d  charger_type %d  hv %s",
            smoothed * 1000, volts, tempTenths / 10.0, level,
            online, chargerType, hvCharger
        )

        val sb = StringBuilder()
        sb.append("MEASURED\n")
        sb.append(line("power (median)", String.format(Locale.US, "%.2f W", watts)))
        sb.append(line("current now", String.format(Locale.US, "%.0f mA", amps * 1000)))
        sb.append(line("current avg", String.format(Locale.US, "%.0f mA", ampsAvg * 1000)))
        sb.append(line("voltage", "$milliVolts mV"))
        sb.append(line("temperature", "${tempTenths / 10.0} C"))
        sb.append(line("level", "$level %"))
        sb.append("\nMODE\n")
        sb.append(line("online", "$online  (${mode.first})"))
        sb.append(line("charge_type", chargeType.toString()))
        sb.append(line("charger_type", chargerType.toString()))
        sb.append(line("hv_charger", hvCharger.toString()))
        sb.append(line("max_charging_current", (extras?.getInt("max_charging_current", -1) ?: -1).toString()))
        sb.append(line("max_charging_voltage", (extras?.getInt("max_charging_voltage", -1) ?: -1).toString()))

        sb.append("\nALL BROADCAST EXTRAS\n")
        if (extras == null) sb.append("  (no sticky battery broadcast)\n")
        else for (key in extras.keySet().sorted()) {
            @Suppress("DEPRECATION") val value = extras.get(key)
            sb.append(line(key, "$value   [${value?.javaClass?.simpleName ?: "null"}]"))
        }

        record.text = "Record (${countLines(samplesFile)})"
        logging.text = if (isLogging) "Stop log (${countLines(logFile)})" else "Start log"
        lastReport = "${verdict.text}\n${headline.text}\n${detail.text}\n\n$sb"
        body.text = sb

        if (isLogging && !settling) appendLog(level, milliVolts, amps, ampsAvg, watts, tempTenths,
            online, chargeType, chargerType, hvCharger)
    }

    /**
     * The sec_battery cable type, as measured on an S23 against five chargers.
     * It describes the contract in force, not what the charger can do: a 25 W
     * PPS charger reports 19 when fast charging is switched off in One UI.
     */
    private fun modeOf(online: Int, hv: Boolean): Pair<String, Int> = when (online) {
        1 -> "not charging" to Color.LTGRAY
        3 -> "5 V — slow" to Color.parseColor("#ef6c00")
        6 -> "9 V high-voltage (AFC)" to Color.parseColor("#1976d2")
        19 -> "USB-PD — fast" to Color.parseColor("#1976d2")
        38 -> "USB-PD PPS — super fast" to Color.parseColor("#2e7d32")
        -1 -> "unknown" to Color.GRAY
        else -> (if (hv) "negotiated, online $online" else "5 V?, online $online") to Color.GRAY
    }

    // --- logging ----------------------------------------------------------

    private fun toggleLogging() {
        isLogging = !isLogging
        if (isLogging && !logFile.exists()) {
            logFile.writeText("at,level,voltage_mV,current_now_mA,current_avg_mA,watts,temp_C," +
                "online,charge_type,charger_type,hv_charger\n")
        }
        toast(if (isLogging) "Logging to charge_log.csv" else "Logging stopped")
        refresh()
    }

    private fun appendLog(level: Int, mV: Int, amps: Double, avg: Double, watts: Double,
                          tempTenths: Int, online: Int, chargeType: Int, chargerType: Int, hv: Boolean) {
        logFile.appendText(String.format(
            Locale.US, "%s,%d,%d,%.0f,%.0f,%.2f,%.1f,%d,%d,%d,%b%n",
            stamp(), level, mV, amps * 1000, avg * 1000, watts, tempTenths / 10.0,
            online, chargeType, chargerType, hv))
    }

    // --- calibration ------------------------------------------------------

    private val labels = arrayOf(
        "Superschnelles Laden (PPS)",
        "Schnelles Laden (PD/AFC)",
        "Lädt (normal)",
        "Kabelloses Laden",
        "Unplugged / other",
    )

    private fun askForLabel() {
        val note = EditText(this).apply { hint = "charger + cable" }
        AlertDialog.Builder(this)
            .setTitle("What does the phone call this?")
            .setView(note)
            .setItems(labels) { _, which -> saveSample(labels[which], note.text.toString()) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun saveSample(label: String, note: String) {
        val bm = getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val sticky = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val json = JSONObject()
        json.put("at", stamp())
        json.put("label", label)
        json.put("note", note)
        json.put("current_now_raw", bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW))
        json.put("current_avg_raw", bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_AVERAGE))
        json.put("capacity", bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY))
        val extras = JSONObject()
        sticky?.extras?.let { b ->
            for (key in b.keySet().sorted()) {
                @Suppress("DEPRECATION") extras.put(key, b.get(key).toString())
            }
        }
        json.put("extras", extras)
        samplesFile.appendText(json.toString() + "\n")
        toast("Saved: $label")
        refresh()
    }

    // --- odds and ends ----------------------------------------------------

    private fun stamp() = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())

    private fun line(name: String, value: String) = String.format("  %-22s %s%n", name, value)

    private fun median(values: Collection<Double>): Double {
        if (values.isEmpty()) return 0.0
        val sorted = values.sorted()
        return sorted[sorted.size / 2]
    }

    /** Vendors disagree: some report microamps, some milliamps. */
    private fun normaliseToAmps(raw: Long): Double =
        if (abs(raw) in 1..99_999) raw / 1000.0 else raw / 1_000_000.0

    private fun countLines(f: File) = if (f.exists()) f.readLines().count { it.isNotBlank() } else 0

    private fun copy(label: String, text: String, done: String) {
        (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
            .setPrimaryClip(ClipData.newPlainText(label, text))
        toast(done)
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
}
