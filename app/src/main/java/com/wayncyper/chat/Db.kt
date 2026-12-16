package com.wayncyper.chat

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

class Db(ctx: Context) : SQLiteOpenHelper(ctx, "wayncyper.db", null, 6) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE msgs(id TEXT PRIMARY KEY, peer TEXT, mine INTEGER, type TEXT, text TEXT, " +
                "path TEXT, fname TEXT, size INTEGER, ts INTEGER, status INTEGER, dur INTEGER, sender TEXT, " +
                "reply_to TEXT, reply_text TEXT, reactions TEXT)"
        )
        createPeers(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, o: Int, n: Int) {
        if (o < 2) createPeers(db)
        if (o < 3) db.execSQL("ALTER TABLE msgs ADD COLUMN sender TEXT")
        if (o < 4) {
            runCatching { db.execSQL("ALTER TABLE msgs ADD COLUMN reply_to TEXT") }
            runCatching { db.execSQL("ALTER TABLE msgs ADD COLUMN reply_text TEXT") }
            runCatching { db.execSQL("ALTER TABLE peers ADD COLUMN unread INTEGER DEFAULT 0") }
        }
        if (o < 5) {
            runCatching { db.execSQL("ALTER TABLE msgs ADD COLUMN reactions TEXT") }
        }
        if (o < 6) {
            runCatching { db.execSQL("ALTER TABLE peers ADD COLUMN last_seen INTEGER DEFAULT 0") }
        }
    }

    private fun createPeers(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS peers(id TEXT PRIMARY KEY, name TEXT, addr TEXT, seen INTEGER, unread INTEGER DEFAULT 0, last_seen INTEGER DEFAULT 0)")
    }

    @Synchronized
    fun save(peer: String, m: ChatMsg) {
        val v = ContentValues().apply {
            put("id", m.id); put("peer", peer); put("mine", if (m.mine) 1 else 0)
            put("type", m.type); put("text", m.text); put("path", m.path)
            put("fname", m.fname); put("size", m.size); put("ts", m.ts)
            put("status", m.status); put("dur", m.durMs); put("sender", m.from)
            put("reply_to", m.replyTo); put("reply_text", m.replyText); put("reactions", m.reactions)
        }
        writableDatabase.insertWithOnConflict("msgs", null, v, SQLiteDatabase.CONFLICT_REPLACE)
    }

    @Synchronized
    fun setStatus(id: String, s: Int) {
        writableDatabase.execSQL("UPDATE msgs SET status=? WHERE id=? AND status<?", arrayOf<Any>(s, id, s))
    }

    @Synchronized
    fun setReactions(id: String, reactions: String) {
        writableDatabase.execSQL("UPDATE msgs SET reactions=? WHERE id=?", arrayOf<Any>(reactions, id))
    }

    @Synchronized
    fun getReactions(id: String): String {
        readableDatabase.rawQuery("SELECT reactions FROM msgs WHERE id=?", arrayOf(id)).use { c ->
            if (c.moveToFirst()) return c.getString(0) ?: ""
        }
        return ""
    }

    @Synchronized
    fun load(peer: String): List<ChatMsg> {
        val out = ArrayList<ChatMsg>()
        readableDatabase.rawQuery(
            "SELECT id,mine,type,text,path,fname,size,ts,status,dur,sender,reply_to,reply_text,reactions FROM msgs WHERE peer=? ORDER BY ts",
            arrayOf(peer)
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    ChatMsg(
                        c.getString(0), c.getInt(1) == 1, c.getString(2), c.getString(3) ?: "",
                        c.getString(4), c.getString(5) ?: "", c.getLong(6), c.getLong(7), c.getInt(8), c.getLong(9),
                        c.getString(10) ?: "", c.getString(11) ?: "", c.getString(12) ?: "", c.getString(13) ?: ""
                    )
                )
            }
        }
        return out
    }

    @Synchronized
    fun loadUnsent(peer: String): List<ChatMsg> {
        val out = ArrayList<ChatMsg>()
        readableDatabase.rawQuery(
            "SELECT id,mine,type,text,path,fname,size,ts,status,dur,sender,reply_to,reply_text,reactions FROM msgs WHERE peer=? AND mine=1 AND status=0 ORDER BY ts",
            arrayOf(peer)
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    ChatMsg(
                        c.getString(0), true, c.getString(2), c.getString(3) ?: "",
                        c.getString(4), c.getString(5) ?: "", c.getLong(6), c.getLong(7), c.getInt(8), c.getLong(9),
                        c.getString(10) ?: "", c.getString(11) ?: "", c.getString(12) ?: "", c.getString(13) ?: ""
                    )
                )
            }
        }
        return out
    }

    @Synchronized
    fun deleteMessage(id: String): String? {
        var path: String? = null
        readableDatabase.rawQuery("SELECT path FROM msgs WHERE id=?", arrayOf(id)).use { c ->
            if (c.moveToFirst()) path = c.getString(0)
        }
        writableDatabase.execSQL("DELETE FROM msgs WHERE id=?", arrayOf<Any>(id))
        return path
    }

    @Synchronized
    fun getMessagePathsForPeer(peer: String): List<String> {
        val out = ArrayList<String>()
        readableDatabase.rawQuery("SELECT path FROM msgs WHERE peer=? AND path IS NOT NULL", arrayOf(peer)).use { c ->
            while (c.moveToNext()) c.getString(0)?.let { out.add(it) }
        }
        return out
    }

    @Synchronized
    fun getAllMessagePaths(): Set<String> {
        val out = HashSet<String>()
        readableDatabase.rawQuery("SELECT path FROM msgs WHERE path IS NOT NULL", null).use { c ->
            while (c.moveToNext()) c.getString(0)?.let { out.add(it) }
        }
        return out
    }

    @Synchronized
    fun clear(peer: String) {
        writableDatabase.execSQL("DELETE FROM msgs WHERE peer=?", arrayOf<Any>(peer))
        writableDatabase.execSQL("UPDATE peers SET unread=0 WHERE id=?", arrayOf<Any>(peer))
    }

    @Synchronized
    fun clearAllMessages() {
        writableDatabase.execSQL("DELETE FROM msgs")
        writableDatabase.execSQL("UPDATE peers SET unread=0")
    }

    @Synchronized
    fun upsertPeer(id: String, name: String, addr: String?, lastSeen: Long = System.currentTimeMillis()) {
        val db = writableDatabase
        val v = ContentValues().apply {
            put("name", name); put("seen", System.currentTimeMillis())
            if (lastSeen > 0L) put("last_seen", lastSeen)
            if (addr != null) put("addr", addr)
        }
        if (db.update("peers", v, "id=?", arrayOf(id)) == 0) {
            v.put("id", id); v.put("unread", 0)
            if (!v.containsKey("last_seen")) v.put("last_seen", 0L)
            db.insert("peers", null, v)
        }
    }

    @Synchronized
    fun updateLastSeen(id: String, ts: Long) {
        writableDatabase.execSQL("UPDATE peers SET last_seen=? WHERE id=?", arrayOf<Any>(ts, id))
    }

    @Synchronized
    fun incUnread(id: String) {
        writableDatabase.execSQL("UPDATE peers SET unread=COALESCE(unread,0)+1 WHERE id=?", arrayOf<Any>(id))
    }

    @Synchronized
    fun clearUnread(id: String) {
        writableDatabase.execSQL("UPDATE peers SET unread=0 WHERE id=?", arrayOf<Any>(id))
    }

    @Synchronized
    fun deletePeer(id: String) {
        writableDatabase.execSQL("DELETE FROM msgs WHERE peer=?", arrayOf<Any>(id))
        writableDatabase.execSQL("DELETE FROM peers WHERE id=?", arrayOf<Any>(id))
    }

    @Synchronized
    fun peers(): List<Peer> {
        val out = ArrayList<Peer>()
        readableDatabase.rawQuery(
            "SELECT p.id,p.name,p.addr,p.seen,COALESCE(p.unread,0),COALESCE(p.last_seen,0)," +
                "(SELECT ts FROM msgs WHERE peer=p.id ORDER BY ts DESC LIMIT 1)," +
                "(SELECT type FROM msgs WHERE peer=p.id ORDER BY ts DESC LIMIT 1)," +
                "(SELECT text FROM msgs WHERE peer=p.id ORDER BY ts DESC LIMIT 1)," +
                "(SELECT fname FROM msgs WHERE peer=p.id ORDER BY ts DESC LIMIT 1) FROM peers p", null
        ).use { c ->
            while (c.moveToNext()) {
                val ts = if (c.isNull(6)) c.getLong(3) else c.getLong(6)
                val prev = when (c.getString(7)) {
                    "text" -> c.getString(8) ?: ""
                    "voice" -> "🎤 Voice note"
                    "sys" -> c.getString(8) ?: ""
                    "file" -> "📎 " + (c.getString(9) ?: "")
                    else -> ""
                }
                val lastSeen = c.getLong(5).let { if (it > 0L) it else c.getLong(3) }
                out.add(Peer(c.getString(0), c.getString(1) ?: "Peer", c.getString(2), ts, prev, c.getInt(4), lastSeen))
            }
        }
        return out.sortedByDescending { it.lastTs }
    }
}
