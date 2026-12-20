package com.example.automate

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * Starts the Trinity service after the phone boots and after the app is reinstalled or
 * updated. A paused service stays paused. (A first install has no broadcast; the service
 * starts when the app is first opened, see DashboardActivity.)
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED ||
            intent.action == Intent.ACTION_MY_PACKAGE_REPLACED
        ) {
            Log.i("BootReceiver", "${intent.action} — starting Trinity service")
            ServiceControl.ensureStarted(context)
        }
    }
}
