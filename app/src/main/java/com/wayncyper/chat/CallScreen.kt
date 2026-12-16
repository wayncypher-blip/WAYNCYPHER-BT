package com.wayncyper.chat

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner

private val Teal: Color get() = Pal.accent

@Composable
private fun RoundBtn(icon: ImageVector, bg: Color, desc: String, onClick: () -> Unit) {
    Box(Modifier.size(62.dp).clip(CircleShape).background(bg), contentAlignment = Alignment.Center) {
        IconButton(onClick, Modifier.fillMaxSize()) { Icon(icon, desc, tint = Color.White, modifier = Modifier.size(28.dp)) }
    }
}

/** Ringing, in-call and incoming screens for Wi-Fi and Enhanced Bluetooth voice & video calls. */
@Composable
fun CallScreen() {
    val ctx = LocalContext.current
    val st = CallManager.state
    val video = CallManager.video
    val name = CallManager.peerName.ifBlank { "Peer" }
    val peerId = CallManager.peerId.ifBlank { ChatManager.viewPeer?.id ?: "" }
    val isBt = ChatManager.linkKind == "Bluetooth"
    val linkBadge = when {
        isBt && video -> "Bluetooth · Adaptive Video"
        isBt -> "Bluetooth · Enhanced Voice (AEC/NS)"
        video -> "Wi‑Fi · HD Video"
        else -> "Wi‑Fi · HD Voice"
    }
    val need = if (video) arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA)
    else arrayOf(Manifest.permission.RECORD_AUDIO)
    val perm = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        if (r.values.all { it }) CallManager.accept() else CallManager.decline()
    }
    var pendingUp by remember { mutableStateOf("") }
    val camPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) { if (pendingUp == "ask") CallManager.requestVideo() else if (pendingUp == "ok") CallManager.answerUpgrade(true) }
        else if (pendingUp == "ok") CallManager.answerUpgrade(false)
        pendingUp = ""
    }
    val hasCam = ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    if (st == CallState.ACTIVE && video) {
        DisposableEffect(CallManager.cameraOn, CallManager.frontCam) {
            if (CallManager.cameraOn) (ctx as? LifecycleOwner)?.let { CallManager.bindCamera(it) }
            onDispose { CallManager.unbindCamera() }
        }
    }

    val statusText = when (st) {
        CallState.OUTGOING -> "Calling…"
        CallState.INCOMING -> if (video) "Incoming video call" else "Incoming voice call"
        CallState.ACTIVE -> if (CallManager.upgradePending) "Asking to switch to video…" else fmtDur(CallManager.seconds * 1000)
        else -> ""
    }

    Box(Modifier.fillMaxSize().background(Color(0xFF020A10))) {
        val rf = CallManager.remoteFrame
        if (video && st == CallState.ACTIVE && rf != null && CallManager.peerCamOn) {
            Image(rf, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        } else {
            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                Avatar(peerId.takeIf { it.isNotEmpty() }?.let { ChatManager.peerPhoto(it) }, name, 140.dp)
                Spacer(Modifier.height(16.dp))
                Text(name, color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                Text(statusText, color = Teal, fontSize = 16.sp)
                Text(linkBadge, color = Color(0xFF90A4AE), fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
                if (video && st == CallState.ACTIVE) Text("Camera off", color = Color.Gray, fontSize = 12.sp)
            }
        }

        if (video && st == CallState.ACTIVE) {
            Column(Modifier.align(Alignment.TopStart).statusBarsPadding().padding(16.dp)) {
                Text("$name · $statusText", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Text(linkBadge, color = Teal, fontSize = 11.sp)
            }
            val lf = CallManager.localFrame
            if (CallManager.cameraOn && lf != null) {
                Image(
                    lf, null,
                    Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(12.dp)
                        .size(96.dp, 128.dp).clip(RoundedCornerShape(12.dp))
                        .graphicsLayer { scaleX = if (CallManager.frontCam) -1f else 1f },
                    contentScale = ContentScale.Crop
                )
            }
        }

        if (CallManager.upgradeAsk) {
            Column(
                Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(16.dp)
                    .clip(RoundedCornerShape(16.dp)).background(Color(0xE6102027)).padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("$name wants to switch to video", color = Color.White)
                Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button({
                        if (hasCam) CallManager.answerUpgrade(true) else { pendingUp = "ok"; camPerm.launch(Manifest.permission.CAMERA) }
                    }) { Text("Accept") }
                    OutlinedButton({ CallManager.answerUpgrade(false) }) { Text("Not now") }
                }
            }
        }

        Row(
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 32.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically
        ) {
            if (st == CallState.INCOMING) {
                RoundBtn(Icons.Default.CallEnd, Color(0xFFE53935), "Decline") { CallManager.decline() }
                Spacer(Modifier.width(40.dp))
                RoundBtn(if (video) Icons.Default.Videocam else Icons.Default.Call, Color(0xFF2E7D32), "Accept") {
                    val ok = need.all { ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED }
                    if (ok) CallManager.accept() else perm.launch(need)
                }
            } else {
                RoundBtn(
                    if (CallManager.muted) Icons.Default.MicOff else Icons.Default.Mic,
                    if (CallManager.muted) Color(0xFFB71C1C) else Color(0xFF263B4A), "Mute"
                ) { CallManager.toggleMute() }
                RoundBtn(
                    Icons.Default.VolumeUp,
                    if (CallManager.speaker) Color(0xFF14594F) else Color(0xFF263B4A), "Speaker"
                ) { CallManager.toggleSpeaker() }
                if (st == CallState.ACTIVE && !video) {
                    RoundBtn(Icons.Default.Videocam, Color(0xFF263B4A), "Switch to video") {
                        if (!CallManager.upgradePending) {
                            if (hasCam) CallManager.requestVideo() else { pendingUp = "ask"; camPerm.launch(Manifest.permission.CAMERA) }
                        }
                    }
                }
                if (video && st == CallState.ACTIVE) {
                    RoundBtn(
                        if (CallManager.cameraOn) Icons.Default.Videocam else Icons.Default.VideocamOff,
                        Color(0xFF263B4A), "Camera"
                    ) { CallManager.setCamera(!CallManager.cameraOn) }
                    RoundBtn(Icons.Default.FlipCameraAndroid, Color(0xFF263B4A), "Flip camera") { CallManager.flipCamera() }
                }
                RoundBtn(Icons.Default.CallEnd, Color(0xFFE53935), "End call") { CallManager.end() }
            }
        }
    }
}
