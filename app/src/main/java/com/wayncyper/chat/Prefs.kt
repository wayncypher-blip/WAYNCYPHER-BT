package com.wayncyper.chat

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Persistent user preferences exposed as Compose state for immediate UI updates. */
object Prefs {
    private lateinit var sp: SharedPreferences
    private var ready = false

    var encryptTraffic by mutableStateOf(true)
    var appLockEnabled by mutableStateOf(false)
    var appLockPin by mutableStateOf("")
    var appLockBiometric by mutableStateOf(true)
    var readReceipts by mutableStateOf(true)
    var typingIndicators by mutableStateOf(true)
    var autoSaveMedia by mutableStateOf(false)
    var autoConnectNearby by mutableStateOf(true)
    var backgroundService by mutableStateOf(true)
    var silentBackground by mutableStateOf(true)
    var autoReconnect by mutableStateOf(true)
    var speakerDefault by mutableStateOf(false)
    var videoQuality by mutableIntStateOf(1) // 0 = Data Saver, 1 = Standard, 2 = Sharp
    var fontScale by mutableFloatStateOf(1.0f)
    var fontFamily by mutableStateOf("sans") // "sans", "serif", "mono", "rounded"
    var compactBubbles by mutableStateOf(false)
    var showOnlineStatus by mutableStateOf(true)
    var showLastSeen by mutableStateOf(true)
    var notifMessages by mutableStateOf(true)
    var notifSound by mutableStateOf(true)
    var notifVibrate by mutableStateOf(true)
    var notifPreview by mutableStateOf(true)
    var notifFriendOnline by mutableStateOf(true)
    var notifCalls by mutableStateOf(true)
    var ai2ModelId by mutableStateOf("smollm2_135m_q4")

    fun init(c: Context) {
        if (ready) return
        ready = true
        sp = c.applicationContext.getSharedPreferences("wayncyper", 0)
        encryptTraffic = sp.getBoolean("encrypt_traffic", true)
        appLockEnabled = sp.getBoolean("applock_enabled", false)
        appLockPin = sp.getString("applock_pin", "") ?: ""
        appLockBiometric = sp.getBoolean("applock_bio", true)
        readReceipts = sp.getBoolean("read_receipts", true)
        typingIndicators = sp.getBoolean("typing_indicators", true)
        autoSaveMedia = sp.getBoolean("auto_save_media", false)
        autoConnectNearby = sp.getBoolean("auto_connect_nearby", true)
        backgroundService = sp.getBoolean("background_service", true)
        silentBackground = sp.getBoolean("silent_background", true)
        autoReconnect = sp.getBoolean("auto_reconnect", true)
        speakerDefault = sp.getBoolean("speaker_default", false)
        videoQuality = sp.getInt("video_quality", 1).coerceIn(0, 2)
        fontScale = sp.getFloat("font_scale", 1.0f).coerceIn(0.85f, 1.25f)
        fontFamily = sp.getString("font_family", "sans") ?: "sans"
        compactBubbles = sp.getBoolean("compact_bubbles", false)
        showOnlineStatus = sp.getBoolean("show_online_status", true)
        showLastSeen = sp.getBoolean("show_last_seen", true)
        notifMessages = sp.getBoolean("notif_messages", true)
        notifSound = sp.getBoolean("notif_sound", true)
        notifVibrate = sp.getBoolean("notif_vibrate", true)
        notifPreview = sp.getBoolean("notif_preview", true)
        notifFriendOnline = sp.getBoolean("notif_friend_online", true)
        notifCalls = sp.getBoolean("notif_calls", true)
        ai2ModelId = sp.getString("ai2_model_id", "smollm2_135m_q4") ?: "smollm2_135m_q4"
    }

    fun updateEncrypt(v: Boolean) { encryptTraffic = v; sp.edit().putBoolean("encrypt_traffic", v).apply() }
    fun updateAppLock(enabled: Boolean, pin: String = appLockPin) {
        appLockPin = pin.trim()
        appLockEnabled = enabled && appLockPin.length >= 4
        sp.edit().putBoolean("applock_enabled", appLockEnabled).putString("applock_pin", appLockPin).apply()
    }
    fun updateAppLockBiometric(v: Boolean) { appLockBiometric = v; sp.edit().putBoolean("applock_bio", v).apply() }
    fun updateReadReceipts(v: Boolean) { readReceipts = v; sp.edit().putBoolean("read_receipts", v).apply() }
    fun updateTyping(v: Boolean) { typingIndicators = v; sp.edit().putBoolean("typing_indicators", v).apply() }
    fun updateAutoSave(v: Boolean) { autoSaveMedia = v; sp.edit().putBoolean("auto_save_media", v).apply() }
    fun updateAutoConnect(v: Boolean) { autoConnectNearby = v; sp.edit().putBoolean("auto_connect_nearby", v).apply() }
    fun updateBackgroundService(v: Boolean) { backgroundService = v; sp.edit().putBoolean("background_service", v).apply() }
    fun updateSilentBackground(v: Boolean) { silentBackground = v; sp.edit().putBoolean("silent_background", v).apply() }
    fun updateAutoReconnect(v: Boolean) { autoReconnect = v; sp.edit().putBoolean("auto_reconnect", v).apply() }
    fun updateSpeakerDefault(v: Boolean) { speakerDefault = v; sp.edit().putBoolean("speaker_default", v).apply() }
    fun updateVideoQuality(v: Int) { videoQuality = v.coerceIn(0, 2); sp.edit().putInt("video_quality", videoQuality).apply() }
    fun updateFontScale(v: Float) { fontScale = v.coerceIn(0.85f, 1.25f); sp.edit().putFloat("font_scale", fontScale).apply() }
    fun updateFontFamily(v: String) { fontFamily = v; sp.edit().putString("font_family", v).apply() }
    fun updateCompactBubbles(v: Boolean) { compactBubbles = v; sp.edit().putBoolean("compact_bubbles", v).apply() }
    fun updateShowOnlineStatus(v: Boolean) { showOnlineStatus = v; sp.edit().putBoolean("show_online_status", v).apply() }
    fun updateShowLastSeen(v: Boolean) { showLastSeen = v; sp.edit().putBoolean("show_last_seen", v).apply() }
    fun updateNotifMessages(v: Boolean) { notifMessages = v; sp.edit().putBoolean("notif_messages", v).apply() }
    fun updateNotifSound(v: Boolean) { notifSound = v; sp.edit().putBoolean("notif_sound", v).apply() }
    fun updateNotifVibrate(v: Boolean) { notifVibrate = v; sp.edit().putBoolean("notif_vibrate", v).apply() }
    fun updateNotifPreview(v: Boolean) { notifPreview = v; sp.edit().putBoolean("notif_preview", v).apply() }
    fun updateNotifFriendOnline(v: Boolean) { notifFriendOnline = v; sp.edit().putBoolean("notif_friend_online", v).apply() }
    fun updateNotifCalls(v: Boolean) { notifCalls = v; sp.edit().putBoolean("notif_calls", v).apply() }
    fun updateAi2ModelId(v: String) { ai2ModelId = v; sp.edit().putString("ai2_model_id", v).apply() }
}
