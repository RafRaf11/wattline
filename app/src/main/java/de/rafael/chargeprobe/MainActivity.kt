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
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.EditText
import android.widget.Toast
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

/**
 * A read-out of everything this phone will tell an ordinary app about charging.
 *
 * Two halves:
 *  - the public API: battery voltage and current, which multiply to the power
 *    going INTO THE BATTERY - not what the charger is delivering;
 *  - every extra riding along on ACTION_BATTERY_CHANGED, printed verbatim.
 *    That second half is the experiment: Samsung's own BatteryService logs
 *    fields called online, charge_type and hv_charger, and if they survive
 *    into the broadcast extras then PD-vs-PPS is readable with no permission,
 *    no Shizuku and no root.
 */
class MainActivity : android.app.Activity() {

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var headline: TextView
    private lateinit var body: TextView
    private var lastReport: String = ""
    private lateinit var samplesFile: File
    private lateinit var record: Button

    private val tick = object : Runnable {
        override fun run() {
            refresh()
            handler.postDelayed(this, 1000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val pad = (16 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }

        headline = TextView(this).apply {
            textSize = 30f
            setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
            gravity = Gravity.CENTER
        }
        root.addView(headline, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        val copy = Button(this).apply {
            text = "Copy everything"
            setOnClickListener {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("ChargeProbe", lastReport))
                Toast.makeText(this@MainActivity, "Copied", Toast.LENGTH_SHORT).show()
            }
        }
        root.addView(copy, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        samplesFile = File(filesDir, "samples.jsonl")

        record = Button(this).apply {
            setOnClickListener { askForLabel() }
        }
        root.addView(record, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        val copySamples = Button(this).apply {
            text = "Copy recorded samples"
            setOnClickListener {
                val text = if (samplesFile.exists()) samplesFile.readText() else ""
                if (text.isBlank()) {
                    Toast.makeText(this@MainActivity, "Nothing recorded yet", Toast.LENGTH_SHORT).show()
                } else {
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("ChargeProbe samples", text))
                    Toast.makeText(this@MainActivity, "Copied ${countSamples()} samples", Toast.LENGTH_SHORT).show()
                }
            }
        }
        root.addView(copySamples, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        body = TextView(this).apply {
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
        }
        val scroll = ScrollView(this).apply { addView(body) }
        root.addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        handler.post(tick)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(tick)
    }

    private fun refresh() {
        val bm = getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val sticky: Intent? = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))

        // --- the public, documented path -------------------------------------
        val microAmps = bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
        val microAmpsAvg = bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_AVERAGE)
        val milliVolts = sticky?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1) ?: -1

        // Vendors disagree about the sign and about the unit: some report mA
        // here rather than uA. Anything under 100000 is treated as mA.
        val amps = normaliseToAmps(microAmps)
        val volts = if (milliVolts > 0) milliVolts / 1000.0 else 0.0
        val watts = abs(amps) * volts

        headline.text = String.format("%.2f W%n%.0f mA  %.3f V", watts, amps * 1000, volts)
        headline.setTextColor(if (amps > 0.05) Color.parseColor("#4caf50") else Color.LTGRAY)

        val sb = StringBuilder()
        sb.append("PUBLIC API\n")
        sb.append(line("current_now", "$microAmps (raw)"))
        sb.append(line("current_avg", "$microAmpsAvg (raw)"))
        sb.append(line("voltage", "$milliVolts mV"))
        sb.append(line("charge_counter", bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER).toString()))
        sb.append(line("capacity", bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).toString()))
        val energy = bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_ENERGY_COUNTER)
        sb.append(line("energy_counter", if (energy == Long.MIN_VALUE) "unsupported" else energy.toString()))
        sb.append(line("status", statusName(sticky?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1)))
        sb.append(line("plugged", plugName(sticky?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0)))
        sb.append(line("temperature", "${(sticky?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10.0} C"))

        // --- the interesting half: every extra, whatever the vendor called it --
        sb.append("\nALL BROADCAST EXTRAS\n")
        val extras = sticky?.extras
        if (extras == null) {
            sb.append("  (no sticky battery broadcast)\n")
        } else {
            for (key in extras.keySet().sorted()) {
                @Suppress("DEPRECATION")
                val value = extras.get(key)
                val type = value?.javaClass?.simpleName ?: "null"
                sb.append(line(key, "$value   [$type]"))
            }
        }

        sb.append("\nVENDOR FIELDS WE ARE HUNTING\n")
        for (key in listOf("online", "charge_type", "hv_charger", "current_avg",
                           "max_charging_current", "max_charging_voltage",
                           "charger_type", "misc_event", "current_event")) {
            val present = extras != null && extras.containsKey(key)
            @Suppress("DEPRECATION")
            val value = if (present) extras!!.get(key).toString() else "-- absent --"
            sb.append(line(key, value))
        }

        record.text = "Record sample  (${countSamples()} saved)"
        lastReport = "${headline.text}\n\n$sb"
        body.text = sb
    }

    private fun line(name: String, value: String) = String.format("  %-22s %s%n", name, value)

    private fun normaliseToAmps(raw: Long): Double =
        if (abs(raw) in 1..99_999) raw / 1000.0 else raw / 1_000_000.0

    private fun statusName(v: Int) = when (v) {
        BatteryManager.BATTERY_STATUS_CHARGING -> "charging ($v)"
        BatteryManager.BATTERY_STATUS_DISCHARGING -> "discharging ($v)"
        BatteryManager.BATTERY_STATUS_FULL -> "full ($v)"
        BatteryManager.BATTERY_STATUS_NOT_CHARGING -> "not charging ($v)"
        else -> "unknown ($v)"
    }

    private fun plugName(v: Int) = when (v) {
        BatteryManager.BATTERY_PLUGGED_AC -> "AC ($v)"
        BatteryManager.BATTERY_PLUGGED_USB -> "USB ($v)"
        BatteryManager.BATTERY_PLUGGED_WIRELESS -> "wireless ($v)"
        0 -> "unplugged (0)"
        else -> "other ($v)"
    }

    // --- calibration -----------------------------------------------------
    //
    // The sec_battery cable-type enum behind "online" is not documented and
    // shifts between kernels, so it is mapped by observation rather than
    // guessed: plug a charger in, read what One UI calls it on the lock
    // screen, and store that label beside every field the phone reported at
    // the same instant. Enough of those and the mapping falls out.

    private val labels = arrayOf(
        "Superschnelles Laden (PPS, 25 W)",
        "Schnelles Laden (PD/AFC)",
        "Lädt (normal)",
        "Kabelloses Laden",
        "Unplugged / other",
    )

    private fun askForLabel() {
        val note = EditText(this).apply { hint = "charger + cable (e.g. Samsung EP-TA800 + stock cable)" }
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
        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())

        val json = JSONObject()
        json.put("at", stamp)
        json.put("label", label)
        json.put("note", note)
        json.put("current_now_raw", bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW))
        json.put("current_avg_raw", bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_AVERAGE))
        json.put("capacity", bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY))

        val extras = JSONObject()
        sticky?.extras?.let { bundle ->
            for (key in bundle.keySet().sorted()) {
                @Suppress("DEPRECATION")
                extras.put(key, bundle.get(key).toString())
            }
        }
        json.put("extras", extras)

        samplesFile.appendText(json.toString() + "\n")
        Toast.makeText(this, "Saved: $label", Toast.LENGTH_SHORT).show()
        refresh()
    }

    private fun countSamples(): Int =
        if (samplesFile.exists()) samplesFile.readLines().count { it.isNotBlank() } else 0
}
