package com.wayncyper.chat

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import androidx.compose.runtime.*
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.security.KeyPair
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

data class StorageStats(
    val sentBytes: Long = 0L,
    val receivedBytes: Long = 0L,
    val avatarsBytes: Long = 0L,
    val dbBytes: Long = 0L
) {
    val totalBytes: Long get() = sentBytes + receivedBytes + avatarsBytes + dbBytes
}

/**
 * Single source of truth:
 * - Zero-PIN automatic ECDH+AES-GCM connections & live online presence across Wi-Fi/hotspot and Bluetooth
 * - Notification Direct Reply, reactions, replies, camera captures, offline outbox & storage cleanup
 */
object ChatManager {
    private lateinit var app: Context
    private lateinit var db: Db
    private var ready = false
    lateinit var myId: String

    val messages = mutableStateListOf<ChatMsg>()
    val recents = mutableStateListOf<Peer>()
    val groupMembers = mutableStateListOf<Peer>()
    val onlinePeers = mutableStateMapOf<String, String>() // peerId -> "Wi‑Fi" / "Bluetooth"
    val progress = mutableStateMapOf<String, Float>()
    var connected by mutableStateOf(false)
    var encryptedLink by mutableStateOf(false)
    var linkKind by mutableStateOf("")
    var viewPeer by mutableStateOf<Peer?>(null)
    var peerTyping by mutableStateOf(false)
    var statusText by mutableStateOf("Starting…")
    var myName by mutableStateOf("")
    var photoTick by mutableIntStateOf(0)
    var memberCount by mutableIntStateOf(0)
    @Volatile var visible = false
    val isWifi: Boolean get() = linkKind.isNotEmpty() && linkKind != "Bluetooth" && linkKind != "Group"
    val isGroupConv: Boolean get() = viewPeer?.id?.startsWith("g:") == true
    val isHub: Boolean get() = group != null

    @Volatile private var link: Link? = null
    @Volatile private var peerId = ""
    @Volatile private var peerNameRaw = ""
    @Volatile private var manual = false
    @Volatile private var reconnecting = false
    @Volatile private var group: GroupInfo? = null
    private val members = ConcurrentHashMap<String, Member>()
    private val lastAutoTry = ConcurrentHashMap<String, Long>()
    private val lastOnlineNotif = ConcurrentHashMap<String, Long>()
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private val fileIo = Executors.newSingleThreadExecutor()
    private val clearTyping = Runnable { peerTyping = false }
    private var lastTyping = 0L

    private class GroupInfo(val id: String, val name: String)
    private class Member(val id: String, val name: String, val link: Link)
    private class Inc(val out: OutputStream, val dest: File, val size: Long, val ph: ChatMsg) {
        var got = 0L
        var lastPct = -1
    }

    private fun groupConv() = peerId.startsWith("g:")
    fun activePeerId(): String = peerId.ifEmpty { viewPeer?.id ?: "" }
    fun activePeerName(): String = peerNameRaw.ifEmpty { viewPeer?.name ?: "" }
    fun isPeerOnline(id: String): Boolean = Prefs.showOnlineStatus && (onlinePeers.containsKey(id) || (connected && peerId == id))

    fun init(c: Context) {
        if (ready) return
        ready = true
        app = c.applicationContext
        Prefs.init(app)
        db = Db(app)
        Notifier.init(app)
        CallManager.init(app)
        AiManager.init(app)
        val p = app.getSharedPreferences("wayncyper", 0)
        myId = p.getString("id", null) ?: UUID.randomUUID().toString().also { p.edit().putString("id", it).apply() }
        myName = p.getString("name", null) ?: Build.MODEL
        refreshRecents()
    }

    fun setName(n: String) {
        myName = n.trim().ifEmpty { Build.MODEL }
        app.getSharedPreferences("wayncyper", 0).edit().putString("name", myName).apply()
    }

    fun status(s: String) { main.post { statusText = s } }
    fun profilePhoto(): File? = File(app.filesDir, "profile.jpg").takeIf { it.exists() }
    fun peerPhoto(id: String): File? = File(app.filesDir, "peers/$id.jpg").takeIf { it.exists() }

    fun markPeerOnline(id: String, name: String, addr: String, transport: String) {
        val wasOffline = !onlinePeers.containsKey(id)
        val now = System.currentTimeMillis()
        onlinePeers[id] = transport
        if (wasOffline && !visible && Prefs.notifFriendOnline) {
            val prevNotif = lastOnlineNotif[id] ?: 0L
            if (now - prevNotif > 90_000L && recents.any { it.id == id }) {
                lastOnlineNotif[id] = now
                Notifier.friendOnline(app, id, name, transport)
            }
        }
        io.execute { db.upsertPeer(id, name, addr, now); refreshRecents() }
    }

    fun unmarkPeerOnline(id: String) {
        if (!connected || peerId != id) {
            onlinePeers.remove(id)
            io.execute { db.updateLastSeen(id, System.currentTimeMillis()); refreshRecents() }
        }
    }

    fun canAutoProbe(key: String): Boolean {
        val now = System.currentTimeMillis()
        val prev = lastAutoTry[key] ?: 0L
        if (now - prev < 15_000L) return false
        lastAutoTry[key] = now
        return true
    }

    fun autoConnectIfIdle(addr: String, remoteId: String) {
        if (manual || connected || group != null || !Prefs.autoConnectNearby) return
        if (myId >= remoteId) return // deterministic tie-breaker so only one phone initiates
        if (!canAutoProbe(addr)) return
        Thread { connectBlocking(app, addr) }.start()
    }

    fun startListening(c: Context) {
        BtTransport.listen(c)
        WifiTransport.host(c)
        WifiTransport.discover(c)
        BtTransport.probePairedIfIdle(c)
        status(if (connected) statusText else "Online · visible to nearby WAYNCYPER phones")
    }

    fun refreshNearby(c: Context) {
        startListening(c)
        ChatService.ensureStarted(c, "SYNC_PERMS")
        runCatching { BtTransport.scan(c) }
    }

    fun stopListening() { BtTransport.stop(); WifiTransport.stop() }

    fun quit(c: Context) {
        manual = true
        CallManager.end()
        endGroup()
        link?.close()
        stopListening()
        c.stopService(Intent(c, ChatService::class.java))
        (c as? Activity)?.finishAndRemoveTask()
    }

    fun connectAddr(c: Context, addr: String) {
        manual = false
        status("Connecting…")
        Thread { connectBlocking(c.applicationContext, addr) }.start()
    }

    private fun connectBlocking(c: Context, addr: String): Boolean = when {
        addr.startsWith("bt:") -> BtTransport.connectBlocking(c, addr.removePrefix("bt:"))
        addr.startsWith("wifi:") -> WifiTransport.connectBlocking(addr.removePrefix("wifi:"))
        else -> false
    }

    fun attach(l: Link) {
        status("Connected via ${l.label}, securing link…")
        Thread {
            val inc = HashMap<String, Inc>()
            var kp: KeyPair? = null
            try {
                val hello = JSONObject().put("t", "hello").put("id", myId).put("name", myName)
                if (Prefs.encryptTraffic) {
                    kp = Link.generateEcdhPair()
                    hello.put("pub", Link.pubBase64(kp))
                }
                group?.let { g -> if (!l.outgoing) hello.put("grp", JSONObject().put("id", g.id).put("name", g.name)) }
                l.send(hello)
                while (true) handle(l, l.readHeader(), inc, kp)
            } catch (_: Exception) {
            } finally {
                inc.values.forEach { runCatching { it.out.close(); it.dest.delete() } }
                val gone = removeMember(l)
                val wasActive = synchronized(this) { if (link === l) { link = null; true } else false }
                main.post {
                    if (wasActive) {
                        connected = false; encryptedLink = false; peerTyping = false
                        statusText = "Disconnected"
                        if (l.remoteId.isNotEmpty() && WifiTransport.onlinePeers.none { it.id == l.remoteId }) {
                            onlinePeers.remove(l.remoteId)
                        }
                        if (l.remoteId.isNotEmpty()) {
                            io.execute { db.updateLastSeen(l.remoteId, System.currentTimeMillis()); refreshRecents() }
                        }
                    }
                    messages.removeAll { !it.mine && it.type != "text" && it.type != "sys" && it.path == null }
                    refreshRecents()
                }
                l.close()
                if (gone != null && group != null) { sys("👋 ${gone.name} left"); refreshGroupStatus() }
                if (wasActive) CallManager.onLinkLost()
                if (wasActive && !manual && Prefs.autoReconnect) reconnect(l.addr)
            }
        }.start()
    }

    private fun reconnect(addr: String) {
        if (reconnecting) return
        reconnecting = true
        Thread {
            try {
                for (i in 1..8) {
                    if (manual || link != null || !Prefs.autoReconnect) break
                    status("Reconnecting… ($i/8)")
                    if (connectBlocking(app, addr)) break
                    Thread.sleep(4000)
                }
            } finally {
                reconnecting = false
                if (link == null) status("Disconnected")
            }
        }.start()
    }

    fun disconnect() { manual = true; link?.close() }

    private fun handle(l: Link, h: JSONObject, inc: HashMap<String, Inc>, kp: KeyPair?) {
        val t = h.getString("t")
        val payload = if (h.has("n")) l.readBytes(h.getInt("n")) else null
        val mem = members.values.firstOrNull { it.link === l }
        if (t != "hello" && link !== l && mem == null) throw IOException("inactive link")

        if (mem != null && (t == "text" || t == "file" || t == "voice" || t == "fd" || t == "react")) {
            h.put("fi", mem.id).put("fn", mem.name)
            forward(l, h, payload)
        }
        when (t) {
            "hello" -> {
                if (kp != null && Prefs.encryptTraffic && h.has("pub")) {
                    l.enableEncryption(Link.deriveAesKey(kp, h.getString("pub")))
                }
                val id = h.getString("id")
                val name = h.optString("name", "Peer")
                l.remoteId = id
                l.remoteName = name
                val grp = h.optJSONObject("grp")
                if (group != null && !l.outgoing) { joinMember(l, id, name); return }
                if (grp != null && l.outgoing) {
                    synchronized(this) { val cur = link; if (cur != null && cur !== l) cur.close(); link = l }
                    manual = false
                    val gid = "g:" + grp.getString("id")
                    val gname = grp.optString("name", "Group")
                    peerId = gid; peerNameRaw = gname
                    db.upsertPeer(gid, gname, l.addr)
                    db.clearUnread(gid)
                    val hist = db.load(gid)
                    val peers = db.peers()
                    main.post {
                        connected = true; encryptedLink = l.encrypted; peerTyping = false; linkKind = l.label
                        onlinePeers[gid] = l.label
                        statusText = "In group “$gname”"
                        viewPeer = peers.firstOrNull { it.id == gid } ?: Peer(gid, gname, l.addr, 0, "")
                        messages.clear(); messages.addAll(hist)
                        recents.clear(); recents.addAll(peers)
                    }
                    flushUnsent(gid)
                    return
                }
                val winner = l.outgoing == (myId < id)
                synchronized(this) {
                    val cur = link
                    if (cur != null && cur !== l) {
                        if (!winner && System.currentTimeMillis() - cur.created < 5000) { l.close(); return }
                        link = l
                        cur.close()
                    } else link = l
                }
                manual = false
                peerId = id; peerNameRaw = name
                db.upsertPeer(id, name, l.addr)
                db.clearUnread(id)
                val hist = db.load(id)
                val peers = db.peers()
                main.post {
                    connected = true; encryptedLink = l.encrypted; peerTyping = false; linkKind = l.label
                    onlinePeers[id] = l.label
                    statusText = "Online via ${l.label}"
                    // Keep the user on ConnectScreen unless they opened a chat, OR update viewPeer if same peer
                    if (viewPeer == null || viewPeer?.id == id) {
                        viewPeer = peers.firstOrNull { it.id == id } ?: Peer(id, name, l.addr, 0, "")
                        messages.clear(); messages.addAll(hist)
                    }
                    recents.clear(); recents.addAll(peers)
                    markSeen()
                }
                io.execute { profilePhoto()?.let { sendRaw(JSONObject().put("t", "photo"), it.readBytes()) } }
                flushUnsent(id)
            }
            "photo" -> {
                val data = payload ?: return
                if (data.size > 512 * 1024) throw IOException("photo too big")
                val ownerId = l.remoteId.ifEmpty { peerId }
                val tmp = File(app.filesDir, "peers/$ownerId.tmp")
                tmp.parentFile?.mkdirs()
                tmp.writeBytes(data)
                tmp.renameTo(File(app.filesDir, "peers/$ownerId.jpg"))
                main.post { photoTick++ }
            }
            "typing" -> if (!groupConv() && Prefs.typingIndicators) main.post {
                peerTyping = true
                main.removeCallbacks(clearTyping)
                main.postDelayed(clearTyping, 3000)
            }
            "ack" -> {
                val id = h.getString("id"); val s = h.getInt("s")
                db.setStatus(id, s)
                main.post { update(id) { if (s > it.status) it.copy(status = s) else it } }
            }
            "react" -> {
                val id = h.getString("id")
                val emoji = h.getString("e")
                val from = h.optString("from", l.remoteId.ifEmpty { "peer" })
                val updated = mergeReaction(db.getReactions(id), from, emoji)
                db.setReactions(id, updated)
                main.post { update(id) { it.copy(reactions = updated) } }
            }
            "text" -> {
                val grpConv = groupConv()
                val m = ChatMsg(
                    h.getString("id"), false, "text", h.getString("text"),
                    ts = h.optLong("ts", System.currentTimeMillis()),
                    status = if (grpConv) 3 else 2,
                    from = h.optString("fn"),
                    replyTo = h.optString("rt"),
                    replyText = h.optString("rx")
                )
                db.save(peerId, m)
                if (!visible || viewPeer?.id != peerId) db.incUnread(peerId)
                if (!grpConv) io.execute { sendAck(m.id, 2) }
                main.post {
                    peerTyping = false
                    if (viewPeer?.id == peerId) messages.add(m)
                    markSeen()
                    announce(m)
                    refreshRecents()
                }
            }
            "sys" -> {
                val m = ChatMsg(h.getString("id"), false, "sys", h.getString("text"), status = 3)
                db.save(peerId, m)
                main.post { if (viewPeer?.id == peerId) messages.add(m) }
            }
            "file", "voice" -> {
                val id = h.getString("id")
                val size = h.getLong("size")
                val name = File(h.optString("fname", "file")).name
                val dest = File(app.filesDir, "received/${id}_$name")
                dest.parentFile?.mkdirs()
                val ph = ChatMsg(
                    id, false, t, fname = name, size = size,
                    ts = h.optLong("ts", System.currentTimeMillis()),
                    status = if (groupConv()) 3 else 2,
                    durMs = h.optLong("dur"),
                    from = h.optString("fn")
                )
                main.post { if (viewPeer?.id == peerId) messages.add(ph); progress[id] = 0f }
                val st = Inc(dest.outputStream().buffered(), dest, size, ph)
                if (size <= 0L) { st.out.close(); finishIncoming(st) } else inc[id] = st
            }
            "fd" -> {
                val id = h.getString("id")
                val st = inc[id] ?: return
                val data = payload ?: return
                st.out.write(data)
                st.got += data.size
                val pct = (st.got * 100 / st.size).toInt()
                if (pct != st.lastPct) { st.lastPct = pct; main.post { progress[id] = pct / 100f } }
                if (st.got >= st.size) { st.out.close(); inc.remove(id); finishIncoming(st) }
            }
            "call" -> CallManager.onSignal(h)
            "ca" -> payload?.let { CallManager.onAudio(it) }
            "cv" -> payload?.let { CallManager.onVideo(it) }
        }
    }

    private fun mergeReaction(raw: String, who: String, emoji: String): String {
        val j = runCatching { if (raw.isEmpty()) JSONObject() else JSONObject(raw) }.getOrElse { JSONObject() }
        if (emoji.isEmpty() || j.optString(who) == emoji) j.remove(who) else j.put(who, emoji)
        return if (j.length() == 0) "" else j.toString()
    }

    private fun finishIncoming(st: Inc) {
        val m = st.ph.copy(path = st.dest.path, size = st.dest.length())
        db.save(peerId, m)
        if (!visible || viewPeer?.id != peerId) db.incUnread(peerId)
        if (Prefs.autoSaveMedia && m.type == "file" && m.path != null) {
            saveToDevice(app, m.path, m.fname)
        }
        if (!groupConv()) io.execute { sendAck(m.id, 2) }
        main.post { progress.remove(m.id); update(m.id) { m }; peerTyping = false; markSeen(); announce(m); refreshRecents() }
    }

    private fun sendAck(id: String, s: Int) = sendRaw(JSONObject().put("t", "ack").put("id", id).put("s", s))

    private fun preview(m: ChatMsg) = when (m.type) {
        "text" -> m.text.take(200)
        "voice" -> "🎤 Voice note"
        else -> (if (kindOf(m.fname) == Kind.IMAGE) "📷 " else "📎 ") + m.fname
    }

    private fun announce(m: ChatMsg) {
        if (!visible || viewPeer?.id != peerId) {
            val who = if (m.from.isNotEmpty()) "${m.from}: " else ""
            Notifier.message(app, peerId, peerNameRaw, who + preview(m), peerPhoto(peerId))
        }
    }

    fun clearNotifications() = Notifier.clearMessages(app)

    fun markSeen() {
        val vp = viewPeer ?: return
        if (!visible || !connected || !Prefs.readReceipts) return
        io.execute { db.clearUnread(vp.id); refreshRecents() }
        for (i in messages.indices) {
            val m = messages[i]
            if (!m.mine && m.status < 3 && (m.type == "text" || m.path != null)) {
                messages[i] = m.copy(status = 3)
                if (!groupConv()) io.execute { db.setStatus(m.id, 3); sendAck(m.id, 3) }
            }
        }
    }

    fun logCall(text: String, mine: Boolean) {
        val pid = activePeerId()
        if (pid.isEmpty()) return
        val m = ChatMsg(UUID.randomUUID().toString(), mine, "text", text, status = 3)
        io.execute { db.save(pid, m) }
        main.post { if (viewPeer?.id == pid) messages.add(m) }
    }

    // ---------- groups ----------
    fun startGroup(name: String) {
        openGroupAsHub(GroupInfo(UUID.randomUUID().toString().take(12), name.trim().ifEmpty { "$myName's group" }))
    }

    fun resumeGroup(p: Peer) { openGroupAsHub(GroupInfo(p.id.removePrefix("g:"), p.name)) }

    private fun openGroupAsHub(g: GroupInfo) {
        if (connected) return
        group = g
        peerId = "g:${g.id}"; peerNameRaw = g.name; manual = true
        val pid = peerId
        io.execute {
            db.upsertPeer(pid, g.name, "hub")
            db.clearUnread(pid)
            val hist = db.load(pid)
            val peers = db.peers()
            main.post {
                connected = true; encryptedLink = Prefs.encryptTraffic; linkKind = "Group"; memberCount = 0
                groupMembers.clear()
                statusText = "Group “${g.name}” · 0 member(s)"
                viewPeer = Peer(pid, g.name, "hub", 0, "")
                messages.clear(); messages.addAll(hist)
                recents.clear(); recents.addAll(peers)
            }
        }
    }

    fun endGroup() {
        if (group == null) return
        group = null
        members.values.toList().forEach { it.link.close() }
        members.clear()
        main.post {
            connected = false; encryptedLink = false; memberCount = 0; linkKind = ""
            groupMembers.clear()
            statusText = "Group closed"
        }
    }

    fun kickMember(id: String) {
        val m = members.remove(id) ?: return
        m.link.close()
        sys("🚫 ${m.name} removed")
        refreshGroupStatus()
    }

    private fun joinMember(l: Link, id: String, name: String) {
        if (group == null) return
        members.put(id, Member(id, name, l))?.link?.takeIf { it !== l }?.close()
        sys("👋 $name joined")
        refreshGroupStatus()
    }

    private fun removeMember(l: Link): Member? {
        val e = members.entries.firstOrNull { it.value.link === l } ?: return null
        members.remove(e.key)
        return e.value
    }

    private fun refreshGroupStatus() {
        val g = group ?: return
        val list = members.values.map { Peer(it.id, it.name, it.link.addr, 0, it.link.label) }
        val n = list.size
        main.post {
            memberCount = n
            groupMembers.clear()
            groupMembers.addAll(list)
            statusText = "Group “${g.name}” · $n member(s)"
        }
    }

    private fun sys(text: String) {
        val pid = peerId
        val m = ChatMsg(UUID.randomUUID().toString(), false, "sys", text, status = 3)
        db.save(pid, m)
        main.post { if (viewPeer?.id == pid) messages.add(m) }
        val h = JSONObject().put("t", "sys").put("id", m.id).put("text", text)
        members.values.toList().forEach { runCatching { it.link.send(h) } }
    }

    private fun forward(from: Link, h: JSONObject, payload: ByteArray?) {
        members.values.toList().filter { it.link !== from }.forEach { m ->
            try { m.link.send(h, payload) } catch (_: Exception) { m.link.close() }
        }
    }

    // ---------- sending, notification reply & offline queue ----------
    fun onTyping() {
        if (groupConv() || !Prefs.typingIndicators || !connected) return
        val n = System.currentTimeMillis()
        if (n - lastTyping > 2000) {
            lastTyping = n
            io.execute { sendRaw(JSONObject().put("t", "typing")) }
        }
    }

    private fun deliver(h: JSONObject, payload: ByteArray? = null, len: Int = payload?.size ?: 0): Boolean {
        if (group != null) {
            h.put("fi", myId).put("fn", myName)
            members.values.toList().forEach { m ->
                try { m.link.send(h, payload, len) } catch (_: Exception) { m.link.close() }
            }
            return true
        }
        val l = link ?: return false
        return try { l.send(h, payload, len); true } catch (_: Exception) { l.close(); false }
    }

    fun sendText(t: String, replyTo: String = "", replyText: String = "") {
        val pid = activePeerId()
        if (pid.isEmpty()) return
        val m = ChatMsg(UUID.randomUUID().toString(), true, "text", t, replyTo = replyTo, replyText = replyText)
        messages.add(m)
        io.execute {
            db.save(pid, m)
            if (connected) {
                val h = JSONObject().put("t", "text").put("id", m.id).put("text", t).put("ts", m.ts)
                if (replyTo.isNotEmpty()) h.put("rt", replyTo).put("rx", replyText)
                if (deliver(h)) {
                    db.setStatus(m.id, 1)
                    main.post { update(m.id) { if (it.status < 1) it.copy(status = 1) else it } }
                }
            }
            refreshRecents()
        }
    }

    /** Called directly by CallActionReceiver when user replies from the Android notification bar. */
    fun sendReplyFromNotification(targetPeerId: String, text: String) {
        val m = ChatMsg(UUID.randomUUID().toString(), true, "text", text)
        io.execute {
            db.clearUnread(targetPeerId)
            db.save(targetPeerId, m)
            if (viewPeer?.id == targetPeerId) main.post { messages.add(m) }
            if (connected && peerId == targetPeerId) {
                val h = JSONObject().put("t", "text").put("id", m.id).put("text", text).put("ts", m.ts)
                if (deliver(h)) {
                    db.setStatus(m.id, 1)
                    main.post { update(m.id) { if (it.status < 1) it.copy(status = 1) else it } }
                }
            }
            refreshRecents()
        }
    }

    fun sendReaction(msgId: String, emoji: String) {
        io.execute {
            val updated = mergeReaction(db.getReactions(msgId), myId, emoji)
            db.setReactions(msgId, updated)
            main.post { update(msgId) { it.copy(reactions = updated) } }
            if (connected) {
                deliver(JSONObject().put("t", "react").put("id", msgId).put("e", emoji).put("from", myId))
            }
        }
    }

    fun sendUri(uri: Uri) {
        val pid = activePeerId()
        if (pid.isEmpty()) return
        fileIo.execute {
            val cr = app.contentResolver
            var name = "file"
            cr.query(uri, null, null, null, null)?.use {
                if (it.moveToFirst()) {
                    val i = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (i >= 0) name = it.getString(i) ?: name
                }
            }
            name = File(name).name
            val f = File(app.filesDir, "sent/${UUID.randomUUID()}_$name")
            f.parentFile?.mkdirs()
            val input = cr.openInputStream(uri) ?: return@execute
            input.use { i -> f.outputStream().use { o -> i.copyTo(o) } }
            val m = ChatMsg(UUID.randomUUID().toString(), true, "file", path = f.path, fname = name, size = f.length())
            main.post { messages.add(m) }
            db.save(pid, m)
            if (connected) sendFileMsg(m, f)
            refreshRecents()
        }
    }

    fun sendCapturedFile(f: File) {
        val pid = activePeerId()
        if (pid.isEmpty() || !f.exists() || f.length() <= 0L) return
        fileIo.execute {
            val m = ChatMsg(UUID.randomUUID().toString(), true, "file", path = f.path, fname = f.name, size = f.length())
            main.post { messages.add(m) }
            db.save(pid, m)
            if (connected) sendFileMsg(m, f)
            refreshRecents()
        }
    }

    fun sendVoice(f: File, durMs: Long) {
        val pid = activePeerId()
        if (pid.isEmpty()) return
        fileIo.execute {
            val m = ChatMsg(UUID.randomUUID().toString(), true, "voice", path = f.path, fname = f.name, size = f.length(), durMs = durMs)
            main.post { messages.add(m) }
            db.save(pid, m)
            if (connected) sendFileMsg(m, f)
            refreshRecents()
        }
    }

    fun retryMessage(id: String) {
        val m = messages.firstOrNull { it.id == id } ?: return
        if (!connected) { status("Connect to resend queued messages"); return }
        if (m.type == "text") {
            io.execute {
                val h = JSONObject().put("t", "text").put("id", m.id).put("text", m.text).put("ts", m.ts)
                if (m.replyTo.isNotEmpty()) h.put("rt", m.replyTo).put("rx", m.replyText)
                if (deliver(h)) {
                    db.setStatus(m.id, 1)
                    main.post { update(m.id) { if (it.status < 1) it.copy(status = 1) else it } }
                }
            }
        } else if (m.path != null) {
            fileIo.execute {
                val f = File(m.path)
                if (f.exists()) sendFileMsg(m, f)
            }
        }
    }

    private fun flushUnsent(pid: String) {
        io.execute {
            val queued = db.loadUnsent(pid)
            for (m in queued) {
                if (!connected) break
                if (m.type == "text") {
                    val h = JSONObject().put("t", "text").put("id", m.id).put("text", m.text).put("ts", m.ts)
                    if (m.replyTo.isNotEmpty()) h.put("rt", m.replyTo).put("rx", m.replyText)
                    if (deliver(h)) {
                        db.setStatus(m.id, 1)
                        main.post { update(m.id) { if (it.status < 1) it.copy(status = 1) else it } }
                    }
                } else if (m.path != null) {
                    val f = File(m.path)
                    if (f.exists()) fileIo.execute { sendFileMsg(m, f) }
                }
            }
        }
    }

    private fun sendFileMsg(m: ChatMsg, f: File) {
        main.post { progress[m.id] = 0f }
        try {
            val head = JSONObject().put("t", m.type).put("id", m.id).put("fname", m.fname)
                .put("size", f.length()).put("dur", m.durMs).put("ts", m.ts)
            if (!deliver(head)) { main.post { progress.remove(m.id) }; return }
            val total = f.length().coerceAtLeast(1)
            var sent = 0L
            var last = -1
            f.inputStream().use { i ->
                val buf = ByteArray(16384)
                while (true) {
                    while (CallManager.active) Thread.sleep(200)
                    val r = i.read(buf)
                    if (r < 0) break
                    if (!deliver(JSONObject().put("t", "fd").put("id", m.id), buf, r)) {
                        main.post { progress.remove(m.id) }
                        return
                    }
                    sent += r
                    val pct = (sent * 100 / total).toInt()
                    if (pct != last) { last = pct; main.post { progress[m.id] = pct / 100f } }
                }
            }
            db.setStatus(m.id, 1)
            main.post { progress.remove(m.id); update(m.id) { if (it.status < 1) it.copy(status = 1) else it } }
        } catch (_: Exception) {
            main.post { progress.remove(m.id) }
        }
    }

    private fun sendRaw(h: JSONObject, payload: ByteArray? = null) {
        try { link?.send(h, payload) } catch (_: Exception) { link?.close() }
    }

    fun sendNow(h: JSONObject, payload: ByteArray? = null) = sendRaw(h, payload)
    fun sendAsync(h: JSONObject) { io.execute { sendRaw(h) } }

    private fun update(id: String, f: (ChatMsg) -> ChatMsg) {
        val i = messages.indexOfFirst { it.id == id }
        if (i >= 0) messages[i] = f(messages[i])
    }

    fun setProfilePhoto(uri: Uri) {
        io.execute {
            try {
                val tmp = File(app.cacheDir, "profile_src")
                app.contentResolver.openInputStream(uri)?.use { i -> tmp.outputStream().use { i.copyTo(it) } } ?: return@execute
                val bmp = decodeScaled(tmp.path, 512) ?: return@execute
                val s = minOf(bmp.width, bmp.height)
                val sq = Bitmap.createBitmap(bmp, (bmp.width - s) / 2, (bmp.height - s) / 2, s, s)
                val out = Bitmap.createScaledBitmap(sq, 256, 256, true)
                File(app.filesDir, "profile.jpg").outputStream().use { out.compress(Bitmap.CompressFormat.JPEG, 80, it) }
                tmp.delete()
                main.post { photoTick++ }
                if (!groupConv()) profilePhoto()?.let { sendRaw(JSONObject().put("t", "photo"), it.readBytes()) }
            } catch (_: Exception) { }
        }
    }

    // ---------- chats & storage ----------
    fun refreshRecents() {
        io.execute { val l = db.peers(); main.post { recents.clear(); recents.addAll(l) } }
    }

    fun openChat(p: Peer) {
        manual = true
        viewPeer = p
        if (!connected || peerId != p.id) {
            peerId = p.id
            peerNameRaw = p.name
        }
        io.execute {
            db.clearUnread(p.id)
            val h = db.load(p.id)
            main.post {
                if (viewPeer?.id == p.id) { messages.clear(); messages.addAll(h) }
                refreshRecents()
            }
        }
        // If this peer is currently online over Wi-Fi/BT and we aren't connected to them yet, connect now
        if (!connected && p.addr != null && p.addr != "hub") {
            connectAddr(app, p.addr)
        }
    }

    fun openChatById(id: String) {
        io.execute {
            val p = db.peers().firstOrNull { it.id == id } ?: return@execute
            main.post { openChat(p) }
        }
    }

    fun closeChat() { manual = false; viewPeer = null; messages.clear(); refreshRecents() }

    fun deleteMessage(id: String) {
        messages.removeAll { it.id == id }
        io.execute {
            val p = db.deleteMessage(id)
            if (p != null) runCatching { File(p).delete() }
            refreshRecents()
        }
    }

    fun deletePeer(id: String) {
        io.execute {
            db.getMessagePathsForPeer(id).forEach { runCatching { File(it).delete() } }
            db.deletePeer(id)
            File(app.filesDir, "peers/$id.jpg").delete()
            refreshRecents()
        }
    }

    fun clearChat() {
        val p = viewPeer?.id ?: peerId
        messages.clear()
        io.execute {
            db.getMessagePathsForPeer(p).forEach { runCatching { File(it).delete() } }
            db.clear(p)
            refreshRecents()
        }
    }

    fun storageStats(): StorageStats = StorageStats(
        sentBytes = dirSize(File(app.filesDir, "sent")),
        receivedBytes = dirSize(File(app.filesDir, "received")),
        avatarsBytes = dirSize(File(app.filesDir, "peers")) + (profilePhoto()?.length() ?: 0L),
        dbBytes = app.getDatabasePath("wayncyper.db").takeIf { it.exists() }?.length() ?: 0L
    )

    fun pruneOrphanedMedia(onDone: (Int) -> Unit = {}) {
        io.execute {
            val kept = db.getAllMessagePaths()
            var removed = 0
            listOf(File(app.filesDir, "sent"), File(app.filesDir, "received")).forEach { dir ->
                dir.listFiles()?.forEach { f ->
                    if (f.path !in kept && f.delete()) removed++
                }
            }
            main.post { onDone(removed) }
        }
    }

    fun clearAllMediaAndChats(onDone: () -> Unit = {}) {
        messages.clear()
        io.execute {
            File(app.filesDir, "sent").deleteRecursively()
            File(app.filesDir, "received").deleteRecursively()
            db.clearAllMessages()
            refreshRecents()
            main.post { onDone() }
        }
    }
}
