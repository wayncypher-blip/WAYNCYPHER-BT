package com.wayncyper.chat

data class ChatMsg(
    val id: String,
    val mine: Boolean,
    val type: String,                       // "text", "file", "voice", "sys"
    val text: String = "",
    val path: String? = null,
    val fname: String = "",
    val size: Long = 0L,
    val ts: Long = System.currentTimeMillis(),
    val status: Int = 0,                    // 0 queued/sending, 1 sent, 2 delivered, 3 seen
    val durMs: Long = 0L,
    val from: String = "",                  // non-empty for incoming group messages
    val replyTo: String = "",
    val replyText: String = "",
    val reactions: String = ""              // JSON map {"peerId":"👍"}
)

data class Peer(
    val id: String,
    val name: String,
    val addr: String?,
    val lastTs: Long,
    val preview: String,
    val unread: Int = 0,
    val lastSeen: Long = 0L
)

data class OnlinePeer(
    val id: String,
    val name: String,
    val addr: String,
    val transport: String,                  // "Wi‑Fi" or "Bluetooth"
    val lastSeen: Long = System.currentTimeMillis()
)

enum class CallState { IDLE, OUTGOING, INCOMING, ACTIVE }
