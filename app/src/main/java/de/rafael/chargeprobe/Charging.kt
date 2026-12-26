package de.rafael.chargeprobe

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import kotlin.math.abs

/** One moment of charging, as the phone describes it. */
data class Reading(
    val at: Long,
    val amps: Double,
    val ampsAvg: Double,
    val volts: Double,
    val tempC: Double,
    val level: Int,
    val online: Int,
    val chargeType: Int,
    val chargerType: Int,
    val hvCharger: Boolean,
    val maxChargingCurrent: Int,
    val maxChargingVoltage: Int,
    val settling: Boolean,
    val extras: List<Pair<String, String>>,
    /** How long ago the broadcast extras last changed. They come from the
     *  sticky ACTION_BATTERY_CHANGED, which the system re-sends only when it
     *  judges something material to have changed - minutes apart when idle -
     *  so a still block is normal and worth saying out loud. */
    val extrasAgeMs: Long,
) {
    val watts: Double get() = amps * volts
    val mode: ChargeMode get() = ChargeMode.of(online, hvCharger)
}

/**
 * Samsung's sec_battery cable type, measured on an SM-S911B against five
 * chargers. It describes the contract in force, not the charger's capability:
 * a 25 W PPS charger reports PD when fast charging is switched off in One UI.
 *
 * Unknown values are reported as unknown rather than guessed - the enum is not
 * documented and shifts between kernels, so another phone may well differ.
 */
enum class ChargeMode(private val en: String, private val de: String, private val enDetail: String, private val deDetail: String) {
    NONE("Not charging", "Lädt nicht", "nothing drawing power", "es fließt kein Strom"),
    SLOW_5V("5 V", "5 V", "slow - a plain supply, no negotiation", "langsam: einfaches Netzteil, ohne Absprache"),
    HV_9V("9 V high-voltage", "9 V", "Samsung AFC", "Samsung AFC"),
    PD("USB-PD", "USB-PD", "fast - a fixed PD contract, no PPS", "schnell: feste PD-Stufe, kein PPS"),
    PPS("USB-PD PPS", "USB-PD PPS", "super fast - direct charging", "superschnell: direktes Laden"),
    WIRELESS("Wireless", "Kabellos", "Qi pad - no PD or AFC flags, about 8-11 W battery-side", "Qi-Pad: ohne PD oder AFC, etwa 8–11 W am Akku"),
    UNKNOWN("Unrecognised", "Unbekannt", "this value was not in the measured set", "dieser Wert war nicht unter den gemessenen");

    val label: String get() = tr(en, de)
    val detail: String get() = tr(enDetail, deDetail)

    companion object {
        fun of(online: Int, hv: Boolean): ChargeMode = when (online) {
            1 -> NONE
            3 -> SLOW_5V
            6 -> HV_9V
            19 -> PD
            38 -> PPS
            100 -> WIRELESS
            else -> UNKNOWN
        }
    }
}

/**
 * Reads the battery, smoothing what needs smoothing.
 *
 * Two corrections matter. The fuel gauge reports *net* current, so on a weak
 * charger a single sample goes negative when the modem wakes - hence a median
 * over the last few. And for a moment after plug-in the phone reports an
 * intermediate cable type, so a change of mode is held as "settling" rather
 * than shown.
 */
class Sampler(private val context: Context) {

    private val recent = ArrayDeque<Double>()
    private var lastOnline = Int.MIN_VALUE
    private var onlineChangedAt = 0L
    private var lastExtras: List<Pair<String, String>> = emptyList()
    private var extrasChangedAt = 0L

    fun read(): Reading {
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val sticky = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val extras = sticky?.extras

        val online = extras?.getInt("online", -1) ?: -1
        val now = System.currentTimeMillis()
        if (online != lastOnline) {
            lastOnline = online
            onlineChangedAt = now
            recent.clear()
        }

        val raw = normalise(bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW))
        recent.addLast(raw)
        while (recent.size > 5) recent.removeFirst()

        val mV = sticky?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1) ?: -1
        val dump = extras?.keySet()?.sorted()?.map { key ->
            @Suppress("DEPRECATION")
            key to (extras.get(key)?.toString() ?: "null")
        } ?: emptyList()

        if (dump != lastExtras) {
            lastExtras = dump
            extrasChangedAt = now
        }

        return Reading(
            at = now,
            amps = median(recent),
            ampsAvg = normalise(bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_AVERAGE)),
            volts = if (mV > 0) mV / 1000.0 else 0.0,
            tempC = (sticky?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10.0,
            level = sticky?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1,
            online = online,
            chargeType = extras?.getInt("charge_type", -1) ?: -1,
            chargerType = extras?.getInt("charger_type", -1) ?: -1,
            hvCharger = extras?.getBoolean("hv_charger", false) ?: false,
            maxChargingCurrent = extras?.getInt("max_charging_current", -1) ?: -1,
            maxChargingVoltage = extras?.getInt("max_charging_voltage", -1) ?: -1,
            settling = now - onlineChangedAt < 2000L,
            extras = dump,
            extrasAgeMs = now - extrasChangedAt,
        )
    }

    private fun median(values: Collection<Double>): Double {
        if (values.isEmpty()) return 0.0
        val sorted = values.sorted()
        return sorted[sorted.size / 2]
    }

    /** Vendors disagree: some report microamps, some milliamps. Long.MIN_VALUE says there is no figure. */
    private fun normalise(raw: Long): Double =
        if (raw == Long.MIN_VALUE) 0.0 else if (abs(raw) in 1..99_999) raw / 1000.0 else raw / 1_000_000.0
}
