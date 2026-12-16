package com.wayncyper.chat

import android.util.Base64
import org.json.JSONObject
import java.io.*
import java.nio.ByteBuffer
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * One live connection (Bluetooth or Wi-Fi).
 * Automatic ECDH P-256 + AES-256-GCM encryption enabled immediately after "hello" with no PIN prompt.
 */
class Link(
    inp: InputStream,
    out: OutputStream,
    private val closer: Closeable,
    val label: String,
    val addr: String,
    val outgoing: Boolean
) {
    val created = System.currentTimeMillis()
    @Volatile var remoteId: String = ""
    @Volatile var remoteName: String = ""
    @Volatile var encrypted: Boolean = false
        private set

    private val din = DataInputStream(BufferedInputStream(inp, 32768))
    private val dout = DataOutputStream(BufferedOutputStream(out, 32768))
    private val lock = Any()
    private val rng = SecureRandom()

    @Volatile private var aesKey: SecretKeySpec? = null
    private var pendingPayload: ByteArray? = null

    fun enableEncryption(key: SecretKeySpec) {
        synchronized(lock) {
            aesKey = key
            encrypted = true
        }
    }

    fun send(h: JSONObject, payload: ByteArray? = null, len: Int = payload?.size ?: 0) = synchronized(lock) {
        if (payload != null) h.put("n", len)
        val hb = h.toString().toByteArray(Charsets.UTF_8)
        val key = aesKey
        if (key == null) {
            dout.writeInt(hb.size)
            dout.write(hb)
            if (payload != null) dout.write(payload, 0, len)
        } else {
            val plain = ByteBuffer.allocate(4 + hb.size + len).apply {
                putInt(hb.size)
                put(hb)
                if (payload != null && len > 0) put(payload, 0, len)
            }.array()
            val iv = ByteArray(12).also { rng.nextBytes(it) }
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
            val enc = c.doFinal(plain)
            dout.writeInt(12 + enc.size)
            dout.write(iv)
            dout.write(enc)
        }
        dout.flush()
    }

    fun readHeader(): JSONObject {
        val key = aesKey
        if (key == null) {
            pendingPayload = null
            val n = din.readInt()
            if (n !in 1..65536) throw IOException("bad frame")
            val b = ByteArray(n)
            din.readFully(b)
            return JSONObject(String(b, Charsets.UTF_8))
        } else {
            val total = din.readInt()
            if (total !in 28..2_097_152) throw IOException("bad encrypted frame")
            val iv = ByteArray(12)
            din.readFully(iv)
            val enc = ByteArray(total - 12)
            din.readFully(enc)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            val plain = c.doFinal(enc)
            if (plain.size < 4) throw IOException("short decrypted frame")
            val bb = ByteBuffer.wrap(plain)
            val hLen = bb.getInt()
            if (hLen !in 1..65536 || 4 + hLen > plain.size) throw IOException("bad decrypted header")
            val hb = ByteArray(hLen)
            bb.get(hb)
            val pLen = plain.size - 4 - hLen
            pendingPayload = if (pLen > 0) ByteArray(pLen).also { bb.get(it) } else null
            return JSONObject(String(hb, Charsets.UTF_8))
        }
    }

    fun readBytes(n: Int): ByteArray {
        val cached = pendingPayload
        if (cached != null) {
            pendingPayload = null
            if (cached.size != n) throw IOException("payload size mismatch")
            return cached
        }
        if (n !in 0..1_048_576) throw IOException("bad payload")
        val b = ByteArray(n)
        din.readFully(b)
        return b
    }

    fun close() { runCatching { closer.close() } }

    companion object {
        fun generateEcdhPair(): KeyPair =
            KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()

        fun pubBase64(kp: KeyPair): String =
            Base64.encodeToString(kp.public.encoded, Base64.NO_WRAP)

        fun deriveAesKey(kp: KeyPair, remotePubB64: String): SecretKeySpec {
            val raw = Base64.decode(remotePubB64, Base64.DEFAULT)
            val kf = KeyFactory.getInstance("EC")
            val remotePub = kf.generatePublic(X509EncodedKeySpec(raw))
            val ka = KeyAgreement.getInstance("ECDH")
            ka.init(kp.private)
            ka.doPhase(remotePub, true)
            val digest = MessageDigest.getInstance("SHA-256").digest(ka.generateSecret())
            return SecretKeySpec(digest, "AES")
        }
    }
}
