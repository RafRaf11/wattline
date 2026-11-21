package de.rafael.chargeprobe

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * The one sampler and the one store, shared by the screen and the service.
 *
 * Whichever of the two is running drives the clock: the activity samples while
 * it is in front, and hands over to the service when that is started, so a
 * charge is never recorded twice or measured by two sources at once.
 */
object Probe {

    private var sampler: Sampler? = null

    var store: ChargeStore? = null
        private set

    /** The latest reading, observable from composition. */
    var reading by mutableStateOf<Reading?>(null)
        private set

    /** True while the foreground service holds the clock. */
    var serviceRunning by mutableStateOf(false)

    fun ensure(context: Context) {
        val app = context.applicationContext
        if (sampler == null) sampler = Sampler(app)
        if (store == null) store = ChargeStore(app)
    }

    fun sampleOnce(context: Context) {
        ensure(context)
        val r = sampler!!.read()
        store!!.observe(r)
        reading = r
    }
}
