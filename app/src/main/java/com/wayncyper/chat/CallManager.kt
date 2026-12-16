package com.wayncyper.chat

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.concurrent.Executors

/**
 * Enhanced Voice & Video Call Manager supporting BOTH Wi-Fi and Bluetooth links:
 * - Adaptive Bluetooth video (220px JPEG q32 ~4.5 fps) so voice stays crystal-clear
 * - Automatic Bluetooth headset / SCO audio routing & hardware AEC/NS
 */
object CallManager {
    private lateinit var app: Context
    private val main = Handler(Looper.getMainLooper())

    var state by mutableStateOf(CallState.IDLE)
    var video by mutableStateOf(false)
    var muted by mutableStateOf(false)
    var speaker by mutableStateOf(false)
    var cameraOn by mutableStateOf(true)
    var frontCam by mutableStateOf(true)
    var peerCamOn by mutableStateOf(false)
    var seconds by mutableIntStateOf(0)
    var upgradeAsk by mutableStateOf(false)
    var upgradePending by mutableStateOf(false)
    var peerName by mutableStateOf("")
    var peerId by mutableStateOf("")
    var remoteFrame by mutableStateOf<ImageBitmap?>(null)
    var localFrame by mutableStateOf<ImageBitmap?>(null)
    @Volatile var active = false

    private var cid = ""
    private var outgoing = false
    private var audio: AudioEngine? = null
    private var ringtone: Ringtone? = null
    private var provider: ProcessCameraProvider? = null
    private val camExec = Executors.newSingleThreadExecutor()
    private val videoSendExec = Executors.newSingleThreadExecutor()
    @Volatile private var sendingVideoFrame = false
    private var lastFrameAt = 0L
    private var wake: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    private val tick = object : Runnable {
        override fun run() { if (state == CallState.ACTIVE) { seconds++; main.postDelayed(this, 1000) } }
    }
    private val timeout = Runnable {
        when (state) {
            CallState.OUTGOING -> end()
            CallState.INCOMING -> conclude()
            else -> {}
        }
    }

    fun init(c: Context) { app = c.applicationContext }

    private fun signal(op: String) =
        ChatManager.sendAsync(JSONObject().put("t", "call").put("op", op).put("cid", cid))

    fun invite(v: Boolean) {
        if (state != CallState.IDLE || !ChatManager.connected) return
        cid = UUID.randomUUID().toString()
        outgoing = true; video = v; speaker = v || Prefs.speakerDefault; muted = false; cameraOn = true
        peerId = ChatManager.activePeerId()
        peerName = ChatManager.activePeerName().ifBlank { ChatManager.viewPeer?.name ?: "Peer" }
        state = CallState.OUTGOING
        ChatManager.sendAsync(JSONObject().put("t", "call").put("op", "invite").put("video", v).put("cid", cid))
        main.postDelayed(timeout, 45000)
    }

    fun accept() {
        if (state != CallState.INCOMING) return
        signal("accept")
        begin()
    }

    fun decline() {
        if (state != CallState.INCOMING) return
        signal("reject")
        conclude("${icon()} Declined ${kind()}")
    }

    fun end() {
        if (state == CallState.IDLE) return
        signal("end")
        conclude()
    }

    private fun begin() {
        state = CallState.ACTIVE
        active = true
        seconds = 0; peerCamOn = false; remoteFrame = null; upgradeAsk = false; upgradePending = false
        main.removeCallbacks(timeout)
        stopRing(); Notifier.clearCall(app)
        val rate = if (ChatManager.linkKind == "Bluetooth") 12000 else 16000
        locks(true); audioMode(true)
        audio = AudioEngine(rate).also { it.start() }
        main.postDelayed(tick, 1000)
        service(if (video) "CALL_VIDEO_ON" else "CALL_ON")
    }

    fun onSignal(h: JSONObject) {
        val op = h.optString("op")
        val id = h.optString("cid")
        main.post {
            when (op) {
                "invite" -> {
                    if (state != CallState.IDLE) {
                        ChatManager.sendAsync(JSONObject().put("t", "call").put("op", "reject").put("cid", id))
                    } else {
                        cid = id; outgoing = false; video = h.optBoolean("video")
                        speaker = video || Prefs.speakerDefault; muted = false; cameraOn = true
                        peerId = ChatManager.activePeerId()
                        peerName = ChatManager.activePeerName().ifBlank { ChatManager.viewPeer?.name ?: "Incoming caller" }
                        state = CallState.INCOMING
                        startRing()
                        if (!ChatManager.visible) {
                            Notifier.incomingCall(app, peerName, video, ChatManager.peerPhoto(peerId))
                        }
                        main.postDelayed(timeout, 45000)
                    }
                }
                "accept" -> if (state == CallState.OUTGOING && id == cid) begin()
                "reject" -> if (state == CallState.OUTGOING && id == cid) conclude("${icon()} ${kind().cap()} declined")
                "end" -> if (state != CallState.IDLE && id == cid) conclude()
                "upgrade" -> if (state == CallState.ACTIVE && id == cid && !video) {
                    if (upgradePending) { upgradePending = false; signal("upgrade_ok"); makeVideo() } else upgradeAsk = true
                }
                "upgrade_ok" -> if (id == cid) { upgradePending = false; makeVideo() }
                "upgrade_no" -> if (id == cid) upgradePending = false
                "cam" -> if (id == cid) { peerCamOn = h.optBoolean("on"); if (!peerCamOn) remoteFrame = null }
            }
        }
    }

    fun onAudio(b: ByteArray) { if (active) audio?.play(b) }

    fun onVideo(b: ByteArray) {
        if (!active) return
        val bmp = BitmapFactory.decodeByteArray(b, 0, b.size) ?: return
        val ib = bmp.asImageBitmap()
        main.post { remoteFrame = ib; peerCamOn = true }
    }

    fun onLinkLost() { main.post { if (state != CallState.IDLE) conclude() } }

    fun requestVideo() {
        if (state == CallState.ACTIVE && !video && !upgradePending) {
            upgradePending = true
            signal("upgrade")
        }
    }

    fun answerUpgrade(ok: Boolean) {
        upgradeAsk = false
        if (ok) { signal("upgrade_ok"); makeVideo() } else signal("upgrade_no")
    }

    private fun makeVideo() {
        video = true; cameraOn = true; speaker = true; applySpeaker()
        service("CALL_VIDEO_ON")
    }

    fun toggleMute() { muted = !muted }
    fun toggleSpeaker() { speaker = !speaker; applySpeaker() }
    fun flipCamera() { frontCam = !frontCam }
    fun setCamera(on: Boolean) {
        cameraOn = on
        if (!on) localFrame = null
        ChatManager.sendAsync(JSONObject().put("t", "call").put("op", "cam").put("cid", cid).put("on", on))
    }

    fun bindCamera(owner: LifecycleOwner) {
        val f = ProcessCameraProvider.getInstance(app)
        f.addListener({
            try {
                val p = f.get()
                provider = p
                p.unbindAll()
                val analysis = ImageAnalysis.Builder()
                    .setResolutionSelector(
                        ResolutionSelector.Builder().setResolutionStrategy(
                            ResolutionStrategy(Size(640, 480), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER)
                        ).build()
                    )
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                    .build()
                analysis.setAnalyzer(camExec) { img -> analyze(img) }
                p.bindToLifecycle(
                    owner,
                    if (frontCam) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA,
                    analysis
                )
            } catch (_: Exception) { }
        }, ContextCompat.getMainExecutor(app))
    }

    fun unbindCamera() { runCatching { provider?.unbindAll() } }

    private fun analyze(img: ImageProxy) {
        var src: Bitmap? = null
        try {
            val isBt = ChatManager.linkKind == "Bluetooth"
            val minIntervalMs = if (isBt) 210L else 95L
            val now = System.currentTimeMillis()
            if (!active || !cameraOn || now - lastFrameAt < minIntervalMs) return
            lastFrameAt = now
            src = img.toBitmap()
            val (targetMax, jpegQ) = if (isBt) {
                220 to 32
            } else when (Prefs.videoQuality) {
                0 -> 320 to 40
                2 -> 560 to 68
                else -> 400 to 52
            }
            val m = Matrix()
            m.postRotate(img.imageInfo.rotationDegrees.toFloat())
            val sc = targetMax.toFloat() / maxOf(src.width, src.height)
            m.postScale(sc, sc)
            val bmp = Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
            src.recycle()
            src = null
            if (!sendingVideoFrame) {
                sendingVideoFrame = true
                val bos = ByteArrayOutputStream()
                bmp.compress(Bitmap.CompressFormat.JPEG, jpegQ, bos)
                val bytes = bos.toByteArray()
                videoSendExec.execute {
                    try { ChatManager.sendNow(JSONObject().put("t", "cv"), bytes) } finally { sendingVideoFrame = false }
                }
            }
            val ib = bmp.asImageBitmap()
            main.post { localFrame = ib }
        } catch (_: Exception) {
        } finally {
            runCatching { src?.recycle() }
            img.close()
        }
    }

    private fun icon() = if (video) "📹" else "📞"
    private fun kind() = if (video) "video call" else "voice call"
    private fun String.cap() = replaceFirstChar { it.uppercase() }

    private fun conclude(override: String? = null) {
        val was = state
        val secs = seconds
        val out = outgoing
        main.removeCallbacks(timeout)
        stopMedia(); stopRing(); Notifier.clearCall(app)
        val text = override ?: when (was) {
            CallState.ACTIVE -> "${icon()} ${kind().cap()} · ${fmtDur(secs * 1000)}"
            CallState.INCOMING -> "${icon()} Missed ${kind()}"
            else -> "${icon()} ${kind().cap()} not answered"
        }
        state = CallState.IDLE
        ChatManager.logCall(text, out)
    }

    private fun stopMedia() {
        active = false
        audio?.stop(); audio = null
        main.removeCallbacks(tick)
        unbindCamera()
        localFrame = null; remoteFrame = null; peerCamOn = false; upgradeAsk = false; upgradePending = false
        audioMode(false); locks(false)
        service("CALL_OFF")
    }

    private fun startRing() {
        runCatching {
            val r = RingtoneManager.getRingtone(app, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE))
            r.isLooping = true
            r.play()
            ringtone = r
        }
    }

    private fun stopRing() { runCatching { ringtone?.stop() }; ringtone = null }

    private fun service(action: String) = ChatService.ensureStarted(app, action)

    private fun audioMode(on: Boolean) {
        val am = app.getSystemService(AudioManager::class.java)
        if (on) { am.mode = AudioManager.MODE_IN_COMMUNICATION; applySpeaker() }
        else {
            if (Build.VERSION.SDK_INT >= 31) am.clearCommunicationDevice() else setSpeakerLegacy(am, false)
            am.mode = AudioManager.MODE_NORMAL
        }
    }

    private fun applySpeaker() {
        val am = app.getSystemService(AudioManager::class.java)
        if (Build.VERSION.SDK_INT >= 31) {
            val devs = am.availableCommunicationDevices
            if (speaker) {
                devs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }?.let { am.setCommunicationDevice(it) }
            } else {
                val btHeadset = devs.firstOrNull {
                    it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
                }
                if (btHeadset != null) am.setCommunicationDevice(btHeadset) else am.clearCommunicationDevice()
            }
        } else {
            setSpeakerLegacy(am, speaker)
        }
    }

    @Suppress("DEPRECATION")
    private fun setSpeakerLegacy(am: AudioManager, on: Boolean) { am.isSpeakerphoneOn = on }

    @Suppress("WakelockTimeout")
    private fun locks(on: Boolean) {
        if (on) {
            val pm = app.getSystemService(PowerManager::class.java)
            wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "wayncyper:call").apply { acquire(3 * 60 * 60 * 1000L) }
            val wm = app.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, "wayncyper:call").apply { acquire() }
        } else {
            runCatching { wake?.release() }; wake = null
            runCatching { wifiLock?.release() }; wifiLock = null
        }
    }
}
