package com.wayncyper.chat

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import java.io.File

/** Hold-to-record voice notes (AAC/.m4a) with elapsed timer, live level & slide-to-cancel. */
class VoiceRecorder(private val c: Context) {
    private var rec: MediaRecorder? = null
    private var file: File? = null
    private var startAt = 0L

    fun start(): Boolean = try {
        val f = File(c.filesDir, "sent/voice_${System.currentTimeMillis()}.m4a")
        f.parentFile?.mkdirs()
        val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(c) else @Suppress("DEPRECATION") MediaRecorder()
        r.setAudioSource(MediaRecorder.AudioSource.MIC)
        r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
        r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
        r.setAudioEncodingBitRate(64000)
        r.setAudioSamplingRate(44100)
        r.setOutputFile(f.path)
        r.prepare(); r.start()
        rec = r; file = f; startAt = System.currentTimeMillis()
        true
    } catch (e: Exception) { rec = null; false }

    fun elapsedMs(): Long = if (rec != null) (System.currentTimeMillis() - startAt).coerceAtLeast(0L) else 0L

    fun amplitude(): Int = runCatching { rec?.maxAmplitude ?: 0 }.getOrDefault(0)

    fun cancel() {
        val r = rec ?: return
        rec = null
        runCatching { r.stop() }
        runCatching { r.release() }
        runCatching { file?.delete() }
        file = null
    }

    /** Returns the file and its length in ms, or null if too short / failed. */
    fun stop(): Pair<File, Long>? {
        val r = rec ?: return null
        rec = null
        val d = System.currentTimeMillis() - startAt
        return try {
            r.stop(); r.release()
            if (d < 600) { file?.delete(); null } else file!! to d
        } catch (e: Exception) { runCatching { r.release() }; file?.delete(); null }
    }
}
