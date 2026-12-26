package de.rafael.chargeprobe

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Goes on measuring after the phone was restarted or the app updated, if it was measuring before. */
class RestartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val known = intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED
        if (known && ChargeService.wanted(context)) ChargeService.start(context)
    }
}
