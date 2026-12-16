package com.wayncyper.chat

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat
import java.io.File

object Notifier {
    const val KEY_TEXT_REPLY = "key_text_reply"
    private const val CH_MSG = "messages"
    private const val CH_MSG_QUIET = "messages_quiet"
    private const val CH_ONLINE = "friend_online"
    private const val CH_SVC = "service"
    private const val CH_CALL = "calls"
    private const val CALL_ID = 7777
    private val ids = mutableSetOf<Int>()

    fun init(c: Context) {
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CH_MSG, "Messages (Sound & Vibrate)", NotificationManager.IMPORTANCE_HIGH).apply { enableVibration(true) }
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_MSG_QUIET, "Messages (Silent)", NotificationManager.IMPORTANCE_LOW).apply {
                setSound(null, null)
                enableVibration(false)
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_ONLINE, "Friend Online Alerts", NotificationManager.IMPORTANCE_DEFAULT)
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_SVC, "Active Calls & Background", NotificationManager.IMPORTANCE_MIN).apply {
                setShowBadge(false)
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_CALL, "Incoming calls", NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(null, null as AudioAttributes?)
                enableVibration(true)
            }
        )
    }

    fun canFullScreen(c: Context): Boolean =
        Build.VERSION.SDK_INT < 34 || c.getSystemService(NotificationManager::class.java).canUseFullScreenIntent()

    private fun openApp(c: Context, peerId: String? = null): PendingIntent {
        val i = Intent(c, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        if (!peerId.isNullOrEmpty()) i.putExtra("peer_id", peerId)
        val req = peerId?.hashCode() ?: 0
        return PendingIntent.getActivity(c, req, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    fun serviceNotification(c: Context, inCall: Boolean = false): Notification =
        NotificationCompat.Builder(c, CH_SVC)
            .setSmallIcon(if (inCall) android.R.drawable.sym_action_call else android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle(if (inCall) "WAYNCYPER call in progress" else "WAYNCYPER is running")
            .setContentText(if (inCall) "Tap to return to the call" else "Online & ready for nearby phones")
            .setOngoing(true)
            .setContentIntent(openApp(c))
            .build()

    private fun allowed(c: Context) = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(c, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /** Heads-up message notification with inline Direct Reply (RemoteInput) & privacy settings. */
    @SuppressLint("MissingPermission")
    fun message(c: Context, peerId: String, name: String, text: String, photo: File?) {
        if (!Prefs.notifMessages || !allowed(c)) return
        val shownText = if (Prefs.notifPreview) text else "New encrypted message"
        val remoteInput = RemoteInput.Builder(KEY_TEXT_REPLY).setLabel("Reply to $name").build()
        val replyIntent = Intent(c, CallActionReceiver::class.java)
            .setAction(CallActionReceiver.ACTION_REPLY)
            .putExtra("peer_id", peerId)
        val replyFlags = if (Build.VERSION.SDK_INT >= 31) {
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        } else PendingIntent.FLAG_UPDATE_CURRENT
        val replyPi = PendingIntent.getBroadcast(c, peerId.hashCode() + 500, replyIntent, replyFlags)
        val replyAction = NotificationCompat.Action.Builder(
            android.R.drawable.ic_menu_send, "Reply", replyPi
        ).addRemoteInput(remoteInput).setAllowGeneratedReplies(true).build()

        val ch = if (Prefs.notifSound || Prefs.notifVibrate) CH_MSG else CH_MSG_QUIET
        var defaults = 0
        if (Prefs.notifSound) defaults = defaults or NotificationCompat.DEFAULT_SOUND
        if (Prefs.notifVibrate) defaults = defaults or NotificationCompat.DEFAULT_VIBRATE

        val b = NotificationCompat.Builder(c, ch)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle(name)
            .setContentText(shownText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(shownText))
            .setPriority(if (Prefs.notifSound || Prefs.notifVibrate) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setDefaults(defaults)
            .setAutoCancel(true)
            .addAction(replyAction)
            .setContentIntent(openApp(c, peerId))
        if (!Prefs.notifSound) b.setSilent(true)
        photo?.let { f -> decodeScaled(f.path, 128)?.let { b.setLargeIcon(it) } }
        val id = peerId.hashCode()
        ids.add(id)
        NotificationManagerCompat.from(c).notify(id, b.build())
    }

    @SuppressLint("MissingPermission")
    fun friendOnline(c: Context, peerId: String, name: String, transport: String) {
        if (!Prefs.notifFriendOnline || !allowed(c)) return
        val b = NotificationCompat.Builder(c, CH_ONLINE)
            .setSmallIcon(android.R.drawable.presence_online)
            .setContentTitle("$name is now online")
            .setContentText("Connected nearby via $transport — tap to chat")
            .setAutoCancel(true)
            .setTimeoutAfter(12000)
            .setContentIntent(openApp(c, peerId))
        val nid = ("online_" + peerId).hashCode()
        ids.add(nid)
        NotificationManagerCompat.from(c).notify(nid, b.build())
    }

    @SuppressLint("MissingPermission")
    fun testNotification(c: Context) {
        if (!allowed(c)) return
        val b = NotificationCompat.Builder(c, if (Prefs.notifSound || Prefs.notifVibrate) CH_MSG else CH_MSG_QUIET)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle("WAYNCYPER Push Test")
            .setContentText("Notifications are working with your current sound & vibration settings.")
            .setAutoCancel(true)
            .setContentIntent(openApp(c))
        if (!Prefs.notifSound) b.setSilent(true)
        NotificationManagerCompat.from(c).notify(9090, b.build())
    }

    fun clearPeerMessage(c: Context, peerId: String) {
        val id = peerId.hashCode()
        ids.remove(id)
        NotificationManagerCompat.from(c).cancel(id)
    }

    /** Incoming-call popup with Accept / Decline actions and optional full-screen intent. */
    @SuppressLint("MissingPermission")
    fun incomingCall(c: Context, name: String, video: Boolean, photo: File?) {
        if (!Prefs.notifCalls || !allowed(c)) return
        val pi = openApp(c)
        val acceptPi = PendingIntent.getBroadcast(
            c, 101, Intent(c, CallActionReceiver::class.java).setAction(CallActionReceiver.ACTION_ACCEPT),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val declinePi = PendingIntent.getBroadcast(
            c, 102, Intent(c, CallActionReceiver::class.java).setAction(CallActionReceiver.ACTION_DECLINE),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val b = NotificationCompat.Builder(c, CH_CALL)
            .setSmallIcon(android.R.drawable.sym_action_call)
            .setContentTitle(name.ifBlank { "Incoming caller" })
            .setContentText(if (video) "Incoming video call" else "Incoming voice call")
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setOngoing(true)
            .setTimeoutAfter(45000)
            .setContentIntent(pi)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Decline", declinePi)
            .addAction(android.R.drawable.ic_menu_call, "Accept", acceptPi)
        if (canFullScreen(c)) b.setFullScreenIntent(pi, true)
        photo?.let { f -> decodeScaled(f.path, 128)?.let { b.setLargeIcon(it) } }
        NotificationManagerCompat.from(c).notify(CALL_ID, b.build())
    }

    fun clearCall(c: Context) { NotificationManagerCompat.from(c).cancel(CALL_ID) }

    fun clearMessages(c: Context) {
        val nm = NotificationManagerCompat.from(c)
        ids.forEach { nm.cancel(it) }
        ids.clear()
    }
}
