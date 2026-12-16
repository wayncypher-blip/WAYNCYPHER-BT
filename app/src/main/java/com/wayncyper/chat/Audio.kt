package com.wayncyper.chat

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import org.json.JSONObject
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** G.711 µ-law: 16-bit PCM <-> 8-bit, halves bandwidth so voice & video share Bluetooth cleanly. */
fun ulawEncode(sample: Int): Byte {
    var x = sample
    val sign = if (x < 0) { x = -x; 0x80 } else 0
    if (x > 32635) x = 32635
    x += 0x84
    var exp = 7
    var mask = 0x4000
    while (exp > 0 && (x and mask) == 0) { exp--; mask = mask shr 1 }
    val mant = (x shr (exp + 3)) and 0x0F
    return ((sign or (exp shl 4) or mant).inv() and 0xFF).toByte()
}

fun ulawDecode(b: Byte): Short {
    val u = b.toInt().inv() and 0xFF
    val sign = u and 0x80
    val exp = (u shr 4) and 7
    val mant = u and 0x0F
    var s = ((mant shl 3) + 0x84) shl exp
    s -= 0x84
    return (if (sign != 0) -s else s).toShort()
}

/**
 * Enhanced full-duplex audio engine:
 * - Attaches hardware AcousticEchoCanceler & NoiseSuppressor when supported
 * - 12 kHz clear voice on Bluetooth (or 16 kHz on Wi-Fi) with low-jitter adaptive playback queue
 */
class AudioEngine(private val rate: Int) {
    @Volatile private var run = false
    private val q = LinkedBlockingQueue<ByteArray>()
    private val frame = rate / 50

    @SuppressLint("MissingPermission")
    fun start() {
        run = true
        val minIn = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = AudioRecord(
            MediaRecorder.AudioSource.VOICE_COMMUNICATION, rate, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT, maxOf(minIn, frame * 2 * 8)
        )
        val aec = runCatching {
            if (AcousticEchoCanceler.isAvailable()) AcousticEchoCanceler.create(rec.audioSessionId)?.apply { enabled = true }
            else null
        }.getOrNull()
        val ns = runCatching {
            if (NoiseSuppressor.isAvailable()) NoiseSuppressor.create(rec.audioSessionId)?.apply { enabled = true }
            else null
        }.getOrNull()

        val minOut = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
            )
            .setAudioFormat(
                AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
            )
            .setBufferSizeInBytes(maxOf(minOut, rate * 2 / 5))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()

        Thread {
            try {
                if (rec.state != AudioRecord.STATE_INITIALIZED) return@Thread
                rec.startRecording()
                val pcm = ShortArray(frame)
                val out = ByteArray(frame)
                while (run) {
                    var n = 0
                    while (n < frame && run) {
                        val k = rec.read(pcm, n, frame - n)
                        if (k < 0) return@Thread
                        n += k
                    }
                    if (n < frame || CallManager.muted) continue
                    for (i in 0 until frame) out[i] = ulawEncode(pcm[i].toInt())
                    ChatManager.sendNow(JSONObject().put("t", "ca"), out)
                }
            } catch (_: Exception) {
            } finally {
                runCatching { aec?.release() }
                runCatching { ns?.release() }
                runCatching { rec.stop() }
                runCatching { rec.release() }
            }
        }.start()

        Thread {
            try {
                track.play()
                var lastPcm = ShortArray(0)
                while (run) {
                    val d = q.poll(45, TimeUnit.MILLISECONDS)
                    if (d == null) {
                        // Gentle fade-out comfort silence when a Bluetooth/Wi-Fi packet arrives late
                        if (lastPcm.isNotEmpty()) {
                            for (i in lastPcm.indices) lastPcm[i] = (lastPcm[i] * 7 / 10).toShort()
                            track.write(lastPcm, 0, minOf(lastPcm.size, frame / 2))
                        }
                        continue
                    }
                    while (q.size > 8) q.poll()
                    val s = ShortArray(d.size) { ulawDecode(d[it]) }
                    lastPcm = s
                    track.write(s, 0, s.size)
                }
            } catch (_: Exception) {
            } finally { runCatching { track.stop() }; runCatching { track.release() } }
        }.start()
    }

    fun play(b: ByteArray) { if (run) q.offer(b) }
    fun stop() { run = false; q.clear() }
}
