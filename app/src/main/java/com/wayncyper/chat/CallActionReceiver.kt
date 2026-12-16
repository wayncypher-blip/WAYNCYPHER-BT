package com.wayncyper.chat

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.RemoteInput

/** Handles notification Accept / Decline call buttons and inline notification Reply actions. */
class CallActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Prefs.init(context)
        ChatManager.init(context)
        when (intent.action) {
            ACTION_ACCEPT -> {
                CallManager.accept()
                context.startActivity(
                    Intent(context, MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                )
            }
            ACTION_DECLINE -> CallManager.decline()
            ACTION_REPLY -> {
                val peerId = intent.getStringExtra("peer_id") ?: return
                val reply = RemoteInput.getResultsFromIntent(intent)
                    ?.getCharSequence(Notifier.KEY_TEXT_REPLY)
                    ?.toString()
                    ?.trim()
                if (!reply.isNullOrEmpty()) {
                    ChatManager.sendReplyFromNotification(peerId, reply)
                    Notifier.clearPeerMessage(context, peerId)
                }
            }
        }
    }

    companion object {
        const val ACTION_ACCEPT = "com.wayncyper.chat.CALL_ACCEPT"
        const val ACTION_DECLINE = "com.wayncyper.chat.CALL_DECLINE"
        const val ACTION_REPLY = "com.wayncyper.chat.MSG_REPLY"
    }
}
