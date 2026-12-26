package de.rafael.chargeprobe

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.Icon
import android.os.Build
import android.os.IBinder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Keeps measuring with the screen off.
 *
 * Without this the process is a cached one, and Android's freezer stops it a
 * few seconds after the home screen appears - which is exactly when a long
 * charge is worth recording. A foreground service with an ongoing notification
 * is the only way to be left alone, and the notification pays for itself by
 * showing the live wattage without opening anything.
 */
class ChargeService : Service() {

    private val scope = CoroutineScope(Dispatchers.Main)
    private var loop: Job? = null
    private var lastShown = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            remember(this, false)
            stopSelf()
            return START_NOT_STICKY
        }

        renameChannel(this)
        startInForeground(notification(tr("Starting…", "Startet …"), tr("measuring the charge", "misst den Ladevorgang")))
        Probe.serviceRunning = true
        remember(this, true)

        if (loop == null) {
            loop = scope.launch {
                while (true) {
                    Probe.sampleOnce(this@ChargeService)
                    val now = System.currentTimeMillis()
                    // The reading is taken every second; the notification is
                    // rewritten every five, because redrawing it faster costs
                    // more than it tells anyone.
                    if (now - lastShown >= 5000) {
                        lastShown = now
                        Probe.reading?.let { r -> update(r) }
                    }
                    delay(1000)
                }
            }
        }
        // START_STICKY: if the system does kill us for memory, come back and
        // carry on rather than leaving a charge half-measured in silence.
        return START_STICKY
    }

    override fun onDestroy() {
        loop?.cancel()
        loop = null
        scope.cancel()
        Probe.serviceRunning = false
        super.onDestroy()
    }

    private fun startInForeground(n: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, n)
        }
    }

    private fun update(r: Reading) {
        val title = if (r.mode == ChargeMode.NONE) {
            String.format(Lang.locale, tr("%+.1f W · on battery", "%+.1f W · Akkubetrieb"), r.watts)
        } else {
            String.format(Lang.locale, "%+.1f W · %s", r.watts, r.mode.label)
        }
        val text = String.format(
            Lang.locale, "%d%% · %+.0f mA · %.2f V · %.1f °C",
            r.level, r.amps * 1000, r.volts, r.tempC
        )
        val short = String.format(Lang.locale, "%.1f W", r.watts)
        // Where the chip is available it prints the figure at the status bar's
        // own text size, so the icon goes back to being a symbol: the number
        // drawn into a 24dp box would only repeat it, smaller.
        // Android 16+ shows the watts in a status bar chip (as on the S23); older
        // versions (the Tab S6) get the number drawn as the status bar icon instead.
        // Only when the system really grants the chip (One UI ports and the S23 don't, even
        // with the permission) does the icon go back to a symbol; otherwise draw the watts.
        // One UI (S23, Tab S6 port) promotes the notification to a live card but never draws
        // the status bar chip, so on Samsung the watts are always the icon. Elsewhere only a
        // really promoted notification (one with a chip) goes back to the symbol.
        // One UI 9 (S23) draws its own chip with the watts, so keep the plain symbol there.
        val chip = Build.VERSION.SDK_INT >= 36 && (oneUi() >= 90000 ||
            !Build.MANUFACTURER.equals("samsung", true) &&
            manager().activeNotifications.any {
                it.id == NOTIFICATION_ID && it.notification.flags and Notification.FLAG_PROMOTED_ONGOING != 0
            })
        val icon = if (chip) null else wattIcon(r.watts)
        // The bolt means power is coming in. On battery it would be a small
        // lie in the corner of the screen, so it becomes a plain battery.
        val symbol = if (r.mode == ChargeMode.NONE) R.drawable.ic_battery else R.drawable.ic_bolt
        manager().notify(NOTIFICATION_ID, notification(title, text, icon, short, symbol))
    }

    /**
     * The watts, drawn into the status-bar icon itself.
     *
     * The bitmap is as wide as the text needs and exactly as tall as the
     * glyphs, not square: a square canvas has to shrink "-1.6" to fit its
     * width, which is why the first attempt came out half the height of the
     * clock. The status bar scales the icon to its own height, so filling the
     * bitmap vertically is what makes the digits match the clock beside them.
     */
    private fun wattIcon(watts: Double): Icon {
        // Below 10 W a decimal still fits and matters - the difference between
        // 2 W and 9 W is the difference between a dead charger and a slow one.
        val label = if (kotlin.math.abs(watts) < 9.95) String.format(Lang.locale, "%.1f", watts)
                    else Math.round(watts).toInt().toString()

        return Icon.createWithBitmap(wattBitmap(label))
    }

    private fun notification(
        title: String,
        text: String,
        icon: Icon? = null,
        shortText: String = "",
        symbol: Int = R.drawable.ic_bolt,
    ): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, ChargeService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Builder(this, CHANNEL)
            .apply { if (icon != null) setSmallIcon(icon) else setSmallIcon(symbol) }
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(open)
            .setColor(0xFF4FD1C5.toInt())
            .setShowWhen(false)
            // One UI lists an app under Live notifications only if its content may show on the lock screen.
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .apply {
                // Android 16 and later can promote an ongoing notification to a
                // status bar chip, which draws real text at the bar's own size -
                // far more legible than a number squeezed into a 24dp icon box.
                if (Build.VERSION.SDK_INT >= 36) {
                    setRequestPromotedOngoing(true)
                    setShortCriticalText(shortText)
                }
            }
            .addAction(Notification.Action.Builder(null, tr("Stop", "Stopp"), stop).build())
            .build()
    }

    private fun manager() = getSystemService(NotificationManager::class.java)

    companion object {
        /** Also after a change of language: the system shows the channel's name. */
        fun renameChannel(c: Context) {
            val channel = NotificationChannel(
                CHANNEL, tr("Charge measurement", "Lademessung"), NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = tr("The ongoing readout while a charge is measured.", "Die laufende Anzeige, während ein Ladevorgang gemessen wird.")
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            c.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }

        private const val CHANNEL = "charge"
        private const val NOTIFICATION_ID = 1
        /** Whether a measurement is meant to run: only Stop ends it, a restart of the phone does not. */
        private fun prefs(c: Context) = c.getSharedPreferences("service", Context.MODE_PRIVATE)
        private fun remember(c: Context, on: Boolean) = prefs(c).edit().putBoolean("on", on).apply()
        fun wanted(c: Context) = prefs(c).getBoolean("on", false)

        const val ACTION_STOP = "de.rafael.chargeprobe.STOP"

        fun start(context: Context) {
            context.startForegroundService(Intent(context, ChargeService::class.java))
        }

        fun stop(context: Context) {
            context.startService(
                Intent(context, ChargeService::class.java).setAction(ACTION_STOP)
            )
        }
    }

    /** One UI version as 90000 = 9.0, 0 if not Samsung. */
    private fun oneUi(): Int = runCatching {
        Class.forName("android.os.SystemProperties").getMethod("get", String::class.java)
            .invoke(null, "ro.build.version.oneui") as String
    }.getOrNull()?.toIntOrNull() ?: 0
}

/** [label] in white, filling the bitmap from edge to edge. Nothing may stick out: a comma hangs below the digits. */
internal fun wattBitmap(label: String): Bitmap {
    val height = 96f
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.LEFT
        // Narrow digits: the system shrinks a wide icon to fit, which makes it lower too.
        typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
        textSize = height
    }
    // Scale so the glyphs themselves - not the font's line box, which
    // carries room for accents and descenders - fill the height.
    val bounds = android.graphics.Rect()
    paint.getTextBounds(label, 0, label.length, bounds)
    paint.textSize = height * (height - 2) / bounds.height()

    paint.getTextBounds(label, 0, label.length, bounds)
    val width = (bounds.width() + height * 0.18f).toInt().coerceAtLeast(1)

    val bitmap = Bitmap.createBitmap(width, height.toInt(), Bitmap.Config.ARGB_8888)
    Canvas(bitmap).drawText(label, (width - bounds.width()) / 2f - bounds.left, (height - bounds.height()) / 2f - bounds.top, paint)
    return bitmap
}
