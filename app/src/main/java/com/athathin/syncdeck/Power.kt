package com.athathin.syncdeck

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import com.athathin.syncdeck.data.Battery

/** The phone's battery, as the PC shows it. */
object Power {
    /**
     * Charging means plugged in. BatteryManager.isCharging says so only once the level has been rising for a while, which on a
     * computer's USB port can take very long, and the battery's own status pauses whenever it gets warm.
     */
    fun battery(context: Context): Battery? {
        val now = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return null
        return read(now.getIntExtra(BatteryManager.EXTRA_LEVEL, -1), now.getIntExtra(BatteryManager.EXTRA_SCALE, 100),
                    now.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0))
    }

    fun read(level: Int, scale: Int, plugged: Int): Battery? =
        if (level < 0 || scale <= 0) null else Battery((level * 100 / scale).coerceIn(0, 100), plugged != 0)
}
