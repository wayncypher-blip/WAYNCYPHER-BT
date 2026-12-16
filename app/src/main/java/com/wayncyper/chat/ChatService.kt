package com.wayncyper.chat

import android.Manifest
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.content.ContextCompat

/**
 * Runs WAYNCYPER silently in the background (without posting a persistent "WAYNCYPER is running"
 * status-bar notification when idle), and promotes cleanly to a foreground service during active calls.
 */
class ChatService : Service() {
    private var isForegroundNow = false

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Prefs.init(this)
        ChatManager.init(this)
        ChatManager.startListening(this)
    }

    private fun hasPerm(p: String) =
        ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    private fun foreground(inCall: Boolean, video: Boolean) {
        runCatching {
            var type = 0
            val canBt = if (Build.VERSION.SDK_INT >= 31) hasPerm(Manifest.permission.BLUETOOTH_CONNECT) else true
            if (canBt) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            if (inCall && Build.VERSION.SDK_INT >= 30 && hasPerm(Manifest.permission.RECORD_AUDIO)) {
                type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            }
            if (inCall && video && Build.VERSION.SDK_INT >= 30 && hasPerm(Manifest.permission.CAMERA)) {
                type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
            }
            if (type != 0) startForeground(1, Notifier.serviceNotification(this, inCall), type)
            else startForeground(1, Notifier.serviceNotification(this, inCall))
            isForegroundNow = true
        }
    }

    private fun stopForegroundSilent() {
        if (isForegroundNow) {
            runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
            isForegroundNow = false
        }
    }

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        val asFgs = i?.getBooleanExtra("as_fgs", false) == true
        when (i?.action) {
            "CALL_ON" -> foreground(inCall = true, video = false)
            "CALL_VIDEO_ON" -> foreground(inCall = true, video = true)
            "CALL_OFF" -> {
                if (Prefs.silentBackground) {
                    if (asFgs) foreground(inCall = false, video = false)
                    stopForegroundSilent()
                } else {
                    foreground(inCall = false, video = false)
                }
            }
            else -> {
                ChatManager.startListening(this)
                if (CallManager.active) {
                    foreground(inCall = true, video = CallManager.video)
                } else if (!Prefs.silentBackground || asFgs) {
                    foreground(inCall = false, video = false)
                    if (Prefs.silentBackground) stopForegroundSilent()
                } else {
                    stopForegroundSilent()
                }
            }
        }
        return if (Prefs.backgroundService) START_STICKY else START_NOT_STICKY
    }

    override fun onDestroy() {
        stopForegroundSilent()
        ChatManager.stopListening()
        super.onDestroy()
    }

    companion object {
        fun isBatteryUnrestricted(c: Context): Boolean =
            c.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(c.packageName) == true

        fun ensureStarted(c: Context, action: String? = null) {
            if (!Prefs.backgroundService && action == null) return
            val hasBt = Build.VERSION.SDK_INT < 31 ||
                ContextCompat.checkSelfPermission(c, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
            if (!hasBt && action == null) return

            val needFgs = !Prefs.silentBackground || action == "CALL_ON" || action == "CALL_VIDEO_ON"
            val i = Intent(c, ChatService::class.java).apply {
                if (action != null) this.action = action
            }
            if (needFgs) {
                i.putExtra("as_fgs", true)
                runCatching { ContextCompat.startForegroundService(c, i) }
            } else {
                runCatching { c.startService(i) }
            }
        }
    }
}
