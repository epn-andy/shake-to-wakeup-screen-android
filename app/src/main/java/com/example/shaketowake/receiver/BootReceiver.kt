package com.example.shaketowake.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.shaketowake.prefs.AppPreferences
import com.example.shaketowake.service.ShakeWakeService

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) {
            return
        }

        val settings = AppPreferences.getInstance(context).getSettings()
        if (settings.serviceEnabled && settings.startOnBoot) {
            ShakeWakeService.start(context)
        }
    }
}
