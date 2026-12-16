package com.wayncyper.chat

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Restores silent background service after device boot or app update. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            Prefs.init(context)
            ChatManager.init(context)
            if (Prefs.backgroundService) {
                ChatService.ensureStarted(context)
            }
        }
    }
}
