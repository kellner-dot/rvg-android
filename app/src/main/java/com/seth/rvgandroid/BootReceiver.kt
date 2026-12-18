package com.seth.rvgandroid

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Restart the agent after device boot + reschedule the self-updater's daily check.
 *  1.3.9: also on MY_PACKAGE_REPLACED (our own self-update just landed —
 *  a package-replace is one of the events after which the system can drop
 *  the accessibility listing; starting the service starts the binding
 *  watchdog, which restores a stripped listing under keep-enabled) and
 *  QUICKBOOT_POWERON (Motorola/HTC fast-boot path). */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            "android.intent.action.QUICKBOOT_POWERON" -> {
                RvgService.start(context)
                UpdateManager.scheduleDaily(context)
            }
        }
    }
}
