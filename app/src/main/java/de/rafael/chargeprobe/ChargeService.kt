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
            stopSelf()
            return START_NOT_STICKY
        }

        createChannel()
        startInForeground(notification("Starting…", "measuring the charge"))
        Probe.serviceRunning = true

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
            String.format(Locale.US, "%+.1f W · on battery", r.watts)
        } else {
            String.format(Locale.US, "%+.1f W · %s", r.watts, r.mode.label)
        }
        val text = String.format(
            Locale.US, "%d%% · %+.0f mA · %.2f V · %.1f °C",
            r.level, r.amps * 1000, r.volts, r.tempC
        )
        manager().notify(NOTIFICATION_ID, notification(title, text, wattIcon(r.watts)))
    }

    /**
     * The watts, drawn into the status-bar icon itself.
     *
     * A status bar icon is about 24dp: two characters are legible, three are
     * marginal, four are not. So this rounds to whole watts and keeps the
     * minus sign when discharging, which is the most information that will
     * survive at that size. The decimals are in the notification below it.
     */
    private fun wattIcon(watts: Double): Icon {
        // Below 10 W a decimal still fits and matters - the difference between
        // 2 W and 9 W is the difference between a dead charger and a slow one.
        val label = if (kotlin.math.abs(watts) < 9.95) String.format(Locale.US, "%.1f", watts)
                    else Math.round(watts).toInt().toString()
        val size = 96
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textSize = when (label.length) {
                1 -> 86f
                2 -> 72f
                3 -> 54f
                else -> 42f
            }
        }
        val metrics = paint.fontMetrics
        canvas.drawText(label, size / 2f, size / 2f - (metrics.ascent + metrics.descent) / 2, paint)
        return Icon.createWithBitmap(bitmap)
    }

    private fun notification(title: String, text: String, icon: Icon? = null): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, ChargeService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Builder(this, CHANNEL)
            .apply { if (icon != null) setSmallIcon(icon) else setSmallIcon(R.drawable.ic_bolt) }
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .build()
    }

    private fun manager() = getSystemService(NotificationManager::class.java)

    private fun createChannel() {
        val channel = NotificationChannel(
            CHANNEL, "Charge measurement", NotificationManager.IMPORTANCE_LOW,
        ).apply { description = "The ongoing readout while a charge is measured." }
        manager().createNotificationChannel(channel)
    }

    companion object {
        private const val CHANNEL = "charge"
        private const val NOTIFICATION_ID = 1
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
}
