package com.wayncyper.chat

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.media.MediaPlayer
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val Teal: Color get() = Pal.accent
private val OnlineGreen = Color(0xFF4CAF50)
private val SeenBlue = Color(0xFF4FC3F7)
private val Grey: Color get() = Pal.muted
private val timeFmt = SimpleDateFormat("HH:mm", Locale.getDefault())

class MainActivity : ComponentActivity() {
    private var appLocked by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.init(this)
        ChatManager.init(this)
        Pal.init(this)
        ChatService.ensureStarted(this)
        if (Prefs.appLockEnabled && Prefs.appLockPin.length >= 4) appLocked = true
        handleOpenPeer(intent)
        setContent {
            val p = Pal.current
            val view = LocalView.current
            SideEffect {
                val w = (view.context as? Activity)?.window ?: return@SideEffect
                WindowCompat.getInsetsController(w, view).apply {
                    isAppearanceLightStatusBars = !p.dark
                    isAppearanceLightNavigationBars = !p.dark
                }
            }
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, baseDensity.fontScale * Prefs.fontScale)
            ) {
                MaterialTheme(
                    colorScheme = if (p.dark) darkColorScheme(
                        primary = p.accent, onPrimary = p.onAccent, background = p.bg, surface = p.surface,
                        onBackground = p.text, onSurface = p.text, surfaceVariant = p.variant
                    ) else lightColorScheme(
                        primary = p.accent, onPrimary = p.onAccent, background = p.bg, surface = p.surface,
                        onBackground = p.text, onSurface = p.text, surfaceVariant = p.variant
                    ),
                    typography = wayncyperTypography(Prefs.fontFamily)
                ) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                        val act = LocalContext.current as? Activity
                        var showSettings by remember { mutableStateOf(false) }
                        var activeAiSlot by remember { mutableStateOf<Int?>(null) }
                        LaunchedEffect(CallManager.state) {
                            act?.setShowWhenLocked(CallManager.state != CallState.IDLE)
                            act?.setTurnScreenOn(CallManager.state == CallState.INCOMING)
                        }
                        when {
                            CallManager.state != CallState.IDLE -> CallScreen()
                            appLocked && Prefs.appLockEnabled -> AppLockScreen { appLocked = false }
                            showSettings -> SettingsScreen { showSettings = false }
                            activeAiSlot != null -> AiChatScreen(activeAiSlot!!) { activeAiSlot = null }
                            ChatManager.viewPeer != null -> ChatScreen(onOpenSettings = { showSettings = true })
                            else -> ConnectScreen(
                                onOpenSettings = { showSettings = true },
                                onOpenAi = { slot -> activeAiSlot = slot }
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleOpenPeer(intent)
    }

    private fun handleOpenPeer(i: Intent?) {
        val pid = i?.getStringExtra("peer_id") ?: return
        if (pid.isNotEmpty()) ChatManager.openChatById(pid)
    }

    override fun onResume() {
        super.onResume()
        ChatManager.visible = true
        ChatManager.clearNotifications()
        ChatManager.markSeen()
        if (Prefs.backgroundService) ChatService.ensureStarted(this)
    }

    override fun onPause() { super.onPause(); ChatManager.visible = false }

    override fun onStop() {
        super.onStop()
        if (Prefs.appLockEnabled && Prefs.appLockPin.length >= 4 && CallManager.state == CallState.IDLE) {
            appLocked = true
        }
    }
}

private fun neededPerms(): Array<String> {
    val l = mutableListOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA)
    if (Build.VERSION.SDK_INT >= 31) {
        l += Manifest.permission.BLUETOOTH_CONNECT
        l += Manifest.permission.BLUETOOTH_SCAN
        l += Manifest.permission.BLUETOOTH_ADVERTISE
    } else l += Manifest.permission.ACCESS_FINE_LOCATION
    if (Build.VERSION.SDK_INT >= 33) l += Manifest.permission.POST_NOTIFICATIONS
    return l.toTypedArray()
}

// ------------------------------------------------------------------ APP LOCK

@Composable
fun AppLockScreen(onUnlock: () -> Unit) {
    val ctx = LocalContext.current
    var entered by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf("") }

    val triggerBio: () -> Unit = {
        runCatching {
            val bm = ctx.getSystemService(BiometricManager::class.java)
            @Suppress("DEPRECATION")
            val ok = bm != null && bm.canAuthenticate() == BiometricManager.BIOMETRIC_SUCCESS
            if (ok) {
                val prompt = BiometricPrompt.Builder(ctx)
                    .setTitle("Unlock WAYNCYPER")
                    .setSubtitle("Confirm fingerprint or face to open your chats")
                    .setNegativeButton("Use PIN", ContextCompat.getMainExecutor(ctx)) { _, _ -> }
                    .build()
                prompt.authenticate(
                    CancellationSignal(),
                    ContextCompat.getMainExecutor(ctx),
                    object : BiometricPrompt.AuthenticationCallback() {
                        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                            onUnlock()
                        }
                    }
                )
            }
        }
    }

    LaunchedEffect(Unit) {
        if (Prefs.appLockBiometric) triggerBio()
    }

    Column(
        Modifier.fillMaxSize().systemBarsPadding().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Image(
            painter = painterResource(R.drawable.ic_wayncyper_logo),
            contentDescription = null,
            modifier = Modifier.size(64.dp).clip(RoundedCornerShape(16.dp))
        )
        Spacer(Modifier.height(14.dp))
        Text("WAYNCYPER Locked", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Teal)
        Text("Enter your App Lock PIN", fontSize = 13.sp, color = Grey, modifier = Modifier.padding(top = 4.dp))
        Spacer(Modifier.height(20.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val dots = maxOf(4, Prefs.appLockPin.length)
            repeat(dots) { i ->
                Box(
                    Modifier.size(16.dp).clip(CircleShape)
                        .background(if (i < entered.length) Teal else Pal.current.surface)
                        .border(1.dp, Teal, CircleShape)
                )
            }
        }
        if (errorMsg.isNotEmpty()) {
            Text(errorMsg, color = Color(0xFFE57373), fontSize = 12.sp, modifier = Modifier.padding(top = 10.dp))
        }
        Spacer(Modifier.height(24.dp))

        val rows = listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"))
        rows.forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.padding(vertical = 6.dp)) {
                row.forEach { d ->
                    FilledTonalButton(
                        onClick = {
                            if (entered.length < 6) {
                                errorMsg = ""
                                entered += d
                                if (entered == Prefs.appLockPin) onUnlock()
                                else if (entered.length >= Prefs.appLockPin.length) {
                                    errorMsg = "Incorrect PIN"
                                    entered = ""
                                }
                            }
                        },
                        modifier = Modifier.size(68.dp),
                        shape = CircleShape
                    ) { Text(d, fontSize = 22.sp, fontWeight = FontWeight.SemiBold) }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.padding(top = 6.dp)) {
            FilledTonalButton(
                onClick = { if (Prefs.appLockBiometric) triggerBio() },
                enabled = Prefs.appLockBiometric,
                modifier = Modifier.size(68.dp),
                shape = CircleShape
            ) { Icon(Icons.Default.Fingerprint, "Biometric") }

            FilledTonalButton(
                onClick = {
                    if (entered.length < 6) {
                        errorMsg = ""
                        entered += "0"
                        if (entered == Prefs.appLockPin) onUnlock()
                        else if (entered.length >= Prefs.appLockPin.length) {
                            errorMsg = "Incorrect PIN"
                            entered = ""
                        }
                    }
                },
                modifier = Modifier.size(68.dp),
                shape = CircleShape
            ) { Text("0", fontSize = 22.sp, fontWeight = FontWeight.SemiBold) }

            FilledTonalButton(
                onClick = { if (entered.isNotEmpty()) entered = entered.dropLast(1) },
                modifier = Modifier.size(68.dp),
                shape = CircleShape
            ) { Icon(Icons.AutoMirrored.Filled.Backspace, "Backspace") }
        }
    }
}

// ------------------------------------------------------------------ AVATAR

@Composable
fun Avatar(file: File?, name: String, size: Dp, online: Boolean = false, onClick: (() -> Unit)? = null) {
    val tick = ChatManager.photoTick
    val bmp by produceState<ImageBitmap?>(null, file?.path, tick) {
        value = file?.let { f -> withContext(Dispatchers.IO) { decodeScaled(f.path, 256)?.asImageBitmap() } }
    }
    Box(Modifier.size(size)) {
        Box(
            Modifier.fillMaxSize().clip(CircleShape).background(Pal.mine)
                .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier),
            contentAlignment = Alignment.Center
        ) {
            val b = bmp
            if (b != null) Image(b, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else Text(
                name.firstOrNull()?.uppercase() ?: "?", color = Teal,
                fontSize = (size.value / 2).sp, fontWeight = FontWeight.Bold
            )
        }
        if (online) {
            Box(
                Modifier.align(Alignment.BottomEnd).size((size.value * 0.28f).coerceAtLeast(10f).dp)
                    .clip(CircleShape).background(OnlineGreen).border(1.5.dp, Pal.current.bg, CircleShape)
            )
        }
    }
}

// ------------------------------------------------------------------ CONNECT

private fun formatLastSeen(ts: Long): String {
    if (ts <= 0L) return ""
    val diff = System.currentTimeMillis() - ts
    return when {
        diff < 90_000L -> "just now"
        diff < 3_600_000L -> "${(diff / 60_000L).coerceAtLeast(1)}m ago"
        diff < 86_400_000L -> "today ${timeFmt.format(Date(ts))}"
        else -> SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).format(Date(ts))
    }
}

@SuppressLint("MissingPermission")
@Composable
fun ConnectScreen(onOpenSettings: () -> Unit, onOpenAi: (Int) -> Unit) {
    val ctx = LocalContext.current
    var ip by remember { mutableStateOf("") }
    var showGroup by remember { mutableStateOf(false) }
    var groupName by remember { mutableStateOf("") }
    var permTick by remember { mutableIntStateOf(0) }
    val perms = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        permTick++
        ChatService.ensureStarted(ctx, "SYNC_PERMS")
        ChatManager.refreshNearby(ctx)
    }
    val photoPick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { u ->
        if (u != null) ChatManager.setProfilePhoto(u)
    }
    LaunchedEffect(Unit) { perms.launch(neededPerms()); ChatManager.refreshRecents() }
    val bt = (BtTransport.paired(ctx) + BtTransport.found).distinctBy { it.address }
    val gw = WifiTransport.gateway
    val btEnabled = BtTransport.isEnabled(ctx)
    val permsOk = remember(permTick) { hasAllCriticalPermissions(ctx) }
    val onlineNow = WifiTransport.onlinePeers.toList()

    LazyColumn(Modifier.fillMaxSize().systemBarsPadding().padding(horizontal = 16.dp)) {
        item {
            Row(
                Modifier.fillMaxWidth().padding(top = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Image(
                    painter = painterResource(R.drawable.ic_wayncyper_logo),
                    contentDescription = "WAYNCYPER logo",
                    modifier = Modifier.size(46.dp).clip(RoundedCornerShape(12.dp))
                )
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text("WAYNCYPER", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Teal)
                    Text(
                        ChatManager.myName + if (Prefs.encryptTraffic) " · 🔒 Auto-Encrypted" else "",
                        fontSize = 11.sp, color = Grey, maxLines = 1
                    )
                }
                Avatar(ChatManager.profilePhoto(), ChatManager.myName, 40.dp, online = true) {
                    photoPick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }
                Spacer(Modifier.width(4.dp))
                BadgedBox(
                    badge = {
                        if (!permsOk) Badge(containerColor = Color(0xFFFFB74D))
                    }
                ) {
                    IconButton(onClick = onOpenSettings) {
                        Icon(Icons.Default.Settings, "Settings", tint = Teal)
                    }
                }
            }

            Text(ChatManager.statusText, color = Teal, fontSize = 13.sp, modifier = Modifier.padding(vertical = 8.dp))

            if (!btEnabled) {
                Surface(
                    color = Pal.current.surface,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
                ) {
                    Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.BluetoothDisabled, null, tint = Color(0xFFFFB74D))
                        Spacer(Modifier.width(8.dp))
                        Text("Bluetooth is off", fontSize = 13.sp, modifier = Modifier.weight(1f))
                        TextButton({
                            runCatching { ctx.startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) }
                        }) { Text("Turn On") }
                    }
                }
            }

            Row(
                Modifier.fillMaxWidth().padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = { onOpenAi(1) },
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp)
                ) {
                    Icon(Icons.Default.Bolt, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Column {
                        Text("AI 1", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        Text("Built-in · Fast", fontSize = 10.sp)
                    }
                }
                val ai2Ready = AiManager.isModelDownloaded()
                FilledTonalButton(
                    onClick = { onOpenAi(2) },
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp)
                ) {
                    Icon(Icons.Default.Psychology, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Column {
                        Text("AI 2", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        Text(if (ai2Ready) "SmolLM2 Ready" else "Download LLM", fontSize = 10.sp)
                    }
                }
            }

            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(onClick = { ChatManager.refreshNearby(ctx) }) {
                    Icon(Icons.Default.Refresh, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Scan")
                }
                OutlinedButton(onClick = { showGroup = true }) {
                    Icon(Icons.Default.Group, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("New group")
                }
                Spacer(Modifier.weight(1f))
                OutlinedButton(onClick = {
                    runCatching {
                        ctx.startActivity(
                            Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE)
                                .putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 300)
                        )
                    }
                }) { Text("Visible") }
            }

            if (showGroup) AlertDialog(
                onDismissRequest = { showGroup = false },
                title = { Text("New group") },
                text = {
                    Column {
                        OutlinedTextField(groupName, { groupName = it }, label = { Text("Group name") }, singleLine = true)
                        Text(
                            "Your phone hosts the group. Friends join by tapping your phone under “Nearby devices”.",
                            fontSize = 12.sp, color = Grey, modifier = Modifier.padding(top = 8.dp)
                        )
                    }
                },
                confirmButton = {
                    TextButton({ showGroup = false; ChatManager.startGroup(groupName); groupName = "" }) { Text("Start") }
                },
                dismissButton = { TextButton({ showGroup = false }) { Text("Cancel") } }
            )
        }

        if (onlineNow.isNotEmpty()) {
            item {
                Text(
                    "Online WAYNCYPER users (${onlineNow.size})",
                    fontWeight = FontWeight.Bold, color = OnlineGreen,
                    modifier = Modifier.padding(top = 12.dp, bottom = 4.dp)
                )
            }
            items(onlineNow, key = { it.id }) { op ->
                ListItem(
                    headlineContent = { Text(op.name, fontWeight = FontWeight.SemiBold) },
                    supportingContent = { Text("Online · ${op.transport}", color = OnlineGreen, fontSize = 12.sp) },
                    leadingContent = { Avatar(ChatManager.peerPhoto(op.id), op.name, 42.dp, online = true) },
                    trailingContent = {
                        Button(
                            onClick = { ChatManager.connectAddr(ctx, op.addr) },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                        ) { Text("Chat", fontSize = 12.sp) }
                    },
                    modifier = Modifier.clickable { ChatManager.connectAddr(ctx, op.addr) }
                )
            }
        }

        item {
            Text("Nearby Wi‑Fi & Bluetooth", fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 14.dp, bottom = 4.dp))
            if (onlineNow.isEmpty() && WifiTransport.found.isEmpty() && bt.isEmpty() && gw == null) {
                Text(
                    "Open WAYNCYPER on another phone on the same Wi‑Fi/hotspot or Bluetooth to appear Online automatically.",
                    fontSize = 12.sp, color = Grey
                )
            }
        }

        if (gw != null) item {
            ListItem(
                headlineContent = { Text("Hotspot phone / Wi‑Fi gateway") },
                supportingContent = { Text("Wi‑Fi · $gw") },
                leadingContent = { Icon(Icons.Default.Wifi, null, tint = Teal) },
                modifier = Modifier.clickable { ChatManager.connectAddr(ctx, "wifi:$gw") }
            )
        }
        items(WifiTransport.found) { s ->
            ListItem(
                headlineContent = { Text(WifiTransport.nameOf(s)) },
                supportingContent = { Text("Online · Wi‑Fi (NSD)", color = OnlineGreen) },
                leadingContent = { Icon(Icons.Default.Wifi, null, tint = OnlineGreen) },
                modifier = Modifier.clickable { WifiTransport.connectService(ctx, s) }
            )
        }
        items(bt) { d ->
            val n = runCatching { d.name }.getOrNull() ?: "Unknown device"
            ListItem(
                headlineContent = { Text(n) },
                supportingContent = { Text("Bluetooth · ${d.address}") },
                leadingContent = { Icon(Icons.Default.Bluetooth, null, tint = Teal) },
                modifier = Modifier.clickable { ChatManager.connectAddr(ctx, "bt:${d.address}") }
            )
        }
        item {
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    ip, { ip = it }, label = { Text("Or connect by IP (Wi‑Fi)") }, singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                Button(onClick = { if (ip.isNotBlank()) ChatManager.connectAddr(ctx, "wifi:${ip.trim()}") }) { Text("Go") }
            }
            if (WifiTransport.myIp.isNotBlank()) Text("Your IP: ${WifiTransport.myIp}", fontSize = 12.sp, color = Grey)
            Text("Recent chats", fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 16.dp))
            if (ChatManager.recents.isEmpty()) Text("No chats yet.", fontSize = 12.sp, color = Grey)
        }
        items(ChatManager.recents, key = { it.id }) { p ->
            val isOn = ChatManager.isPeerOnline(p.id)
            ListItem(
                headlineContent = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(p.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (isOn) {
                            Spacer(Modifier.width(6.dp))
                            Text("● online", fontSize = 11.sp, color = OnlineGreen, fontWeight = FontWeight.Medium)
                        } else if (Prefs.showLastSeen && p.lastSeen > 0L) {
                            Spacer(Modifier.width(6.dp))
                            Text("· ${formatLastSeen(p.lastSeen)}", fontSize = 10.sp, color = Grey)
                        }
                    }
                },
                supportingContent = { Text(p.preview, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                leadingContent = { Avatar(ChatManager.peerPhoto(p.id), p.name, 46.dp, online = isOn) },
                trailingContent = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (p.unread > 0) {
                            Badge(containerColor = Teal, contentColor = Pal.current.onAccent) {
                                Text(p.unread.toString())
                            }
                            Spacer(Modifier.width(6.dp))
                        }
                        if (p.lastTs > 0) Text(timeFmt.format(Date(p.lastTs)), fontSize = 11.sp, color = Grey)
                        IconButton({ ChatManager.deletePeer(p.id) }) { Icon(Icons.Default.Delete, "Delete", tint = Grey) }
                    }
                },
                modifier = Modifier.clickable { ChatManager.openChat(p) }
            )
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

// ------------------------------------------------------------------ EMOJI PICKER

private val EMOJI_CATS = listOf(
    "Smileys" to listOf("😀","😂","😍","🥰","😎","🤩","🥳","😊","😉","🤔","😅","😭","😮","😴","🤯","🙏"),
    "Hands" to listOf("👍","👎","👏","🙌","🤝","✌️","🤞","🤟","👌","🤙","💪","🫶","👋","🫡","✍️","🔥"),
    "Hearts" to listOf("❤️","🧡","💛","💚","💙","💜","🖤","🤍","💖","💘","💯","✨","⭐","🌟","🎉","🎊"),
    "Media" to listOf("📷","📹","🎤","🎧","📞","🎵","🎬","📁","📍","🔒","⚡","🚀","📶","🛰️","🎮","☕")
)

@Composable
fun EmojiPanel(onPick: (String) -> Unit) {
    var tab by remember { mutableIntStateOf(0) }
    Surface(color = Pal.current.surface, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(EMOJI_CATS.indices.toList()) { i ->
                    FilterChip(
                        selected = tab == i,
                        onClick = { tab = i },
                        label = { Text(EMOJI_CATS[i].first, fontSize = 12.sp) }
                    )
                }
            }
            val list = EMOJI_CATS[tab].second
            Column(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                list.chunked(8).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        row.forEach { em ->
                            Text(
                                em,
                                fontSize = 24.sp,
                                modifier = Modifier.clip(RoundedCornerShape(8.dp))
                                    .clickable { onPick(em) }
                                    .padding(6.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ CHAT

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(onOpenSettings: () -> Unit) {
    val ctx = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val peer = ChatManager.viewPeer ?: return
    val live = ChatManager.connected && (ChatManager.activePeerId() == peer.id)
    val peerOnline = live || ChatManager.isPeerOnline(peer.id)
    var text by remember { mutableStateOf("") }
    var menu by remember { mutableStateOf(false) }
    var showTheme by remember { mutableStateOf(false) }
    var showMembers by remember { mutableStateOf(false) }
    var showEmoji by remember { mutableStateOf(false) }
    var showCameraSheet by remember { mutableStateOf(false) }
    var searchOpen by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var replyTarget by remember { mutableStateOf<ChatMsg?>(null) }
    var actionMsg by remember { mutableStateOf<ChatMsg?>(null) }

    val isGroup = ChatManager.isGroupConv
    var attach by remember { mutableStateOf(false) }
    var recording by remember { mutableStateOf(false) }
    var recCancelled by remember { mutableStateOf(false) }
    var recElapsed by remember { mutableLongStateOf(0L) }
    var recLevel by remember { mutableFloatStateOf(0f) }

    var imgIndex by remember { mutableIntStateOf(-1) }
    var media by remember { mutableStateOf<ChatMsg?>(null) }
    val list = rememberLazyListState()
    val recorder = remember { VoiceRecorder(ctx) }

    LaunchedEffect(recording) {
        while (recording) {
            recElapsed = recorder.elapsedMs()
            recLevel = (recorder.amplitude() / 16000f).coerceIn(0.08f, 1f)
            delay(80)
        }
        recElapsed = 0L
        recLevel = 0f
    }

    // In-chat Camera launchers (photo + video)
    var pendingCamFile by remember { mutableStateOf<File?>(null) }
    var pendingCamIsVideo by remember { mutableStateOf(false) }
    val takePhoto = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val f = pendingCamFile
        pendingCamFile = null
        if (ok && f != null) ChatManager.sendCapturedFile(f) else runCatching { f?.delete() }
    }
    val takeVideo = rememberLauncherForActivityResult(ActivityResultContracts.CaptureVideo()) { ok ->
        val f = pendingCamFile
        pendingCamFile = null
        if (ok && f != null) ChatManager.sendCapturedFile(f) else runCatching { f?.delete() }
    }
    val launchCam: (Boolean) -> Unit = { isVid ->
        val ext = if (isVid) "mp4" else "jpg"
        val f = File(ctx.filesDir, "sent/cam_${System.currentTimeMillis()}.$ext")
        f.parentFile?.mkdirs()
        pendingCamFile = f
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fp", f)
        if (isVid) takeVideo.launch(uri) else takePhoto.launch(uri)
    }
    val camPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) launchCam(pendingCamIsVideo)
    }
    val openCameraMode: (Boolean) -> Unit = { isVid ->
        showCameraSheet = false
        pendingCamIsVideo = isVid
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            launchCam(isVid)
        } else camPerm.launch(Manifest.permission.CAMERA)
    }

    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(20)) { us ->
        us.forEach { ChatManager.sendUri(it) }
    }
    val docPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { us ->
        us.forEach { ChatManager.sendUri(it) }
    }
    val micPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    var pendingVideo by remember { mutableStateOf(false) }
    val callPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        if (r.values.all { it }) CallManager.invite(pendingVideo)
    }
    val startCall: (Boolean) -> Unit = { v ->
        val need = if (v) arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA)
        else arrayOf(Manifest.permission.RECORD_AUDIO)
        if (need.all { ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED }) {
            CallManager.invite(v)
        } else { pendingVideo = v; callPerm.launch(need) }
    }

    BackHandler(enabled = !live || searchOpen || showEmoji) {
        when {
            showEmoji -> showEmoji = false
            searchOpen -> { searchOpen = false; searchQuery = "" }
            else -> ChatManager.closeChat()
        }
    }

    val displayedMessages = remember(ChatManager.messages.size, searchOpen, searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (!searchOpen || q.isEmpty()) ChatManager.messages.toList()
        else ChatManager.messages.filter {
            it.text.lowercase().contains(q) || it.fname.lowercase().contains(q) || it.from.lowercase().contains(q)
        }
    }

    LaunchedEffect(displayedMessages.size) {
        if (displayedMessages.isNotEmpty() && !searchOpen) list.animateScrollToItem(displayedMessages.size - 1)
    }

    val images = ChatManager.messages.filter { it.type == "file" && it.path != null && kindOf(it.fname) == Kind.IMAGE }
    val onOpen: (ChatMsg) -> Unit = { m ->
        when (kindOf(m.fname)) {
            Kind.IMAGE -> imgIndex = images.indexOfFirst { it.id == m.id }
            Kind.VIDEO, Kind.AUDIO -> media = m
            else -> m.path?.let { openExternal(ctx, it, m.fname) }
        }
    }

    Column(Modifier.fillMaxSize().systemBarsPadding().imePadding()) {
        TopAppBar(
            navigationIcon = {
                IconButton({ ChatManager.closeChat() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Avatar(ChatManager.peerPhoto(peer.id), peer.name, 38.dp, online = peerOnline)
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(peer.name, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (live && ChatManager.encryptedLink) {
                                Spacer(Modifier.width(4.dp))
                                Icon(Icons.Default.Lock, "Encrypted", Modifier.size(13.dp), tint = Teal)
                            }
                        }
                        Text(
                            when {
                                !live && peerOnline -> "Online nearby · tap Reconnect"
                                !live && Prefs.showLastSeen && peer.lastSeen > 0L -> "Last seen ${formatLastSeen(peer.lastSeen)} · queued"
                                !live -> "Offline · messages queued"
                                isGroup -> if (ChatManager.isHub) "${ChatManager.memberCount} member(s) connected" else "Group chat"
                                ChatManager.peerTyping -> "typing…"
                                else -> "online · ${ChatManager.linkKind}"
                            },
                            fontSize = 12.sp,
                            color = if (peerOnline) OnlineGreen else Teal
                        )
                    }
                }
            },
            actions = {
                if (live && !isGroup) {
                    IconButton({ startCall(false) }) { Icon(Icons.Default.Call, "Voice call", tint = Teal) }
                    IconButton({ startCall(true) }) { Icon(Icons.Default.Videocam, "Video call", tint = Teal) }
                }
                if (!live && peer.addr == "hub") TextButton({ ChatManager.resumeGroup(peer) }) { Text("Host") }
                if (!live && peer.addr != null && peer.addr != "hub") {
                    TextButton({ ChatManager.connectAddr(ctx, peer.addr) }) { Text("Reconnect") }
                }
                IconButton({ menu = true }) { Icon(Icons.Default.MoreVert, null) }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem(
                        leadingIcon = { Icon(Icons.Default.Search, null) },
                        text = { Text("Search messages") },
                        onClick = { menu = false; searchOpen = !searchOpen }
                    )
                    if (isGroup && ChatManager.isHub) {
                        DropdownMenuItem(
                            leadingIcon = { Icon(Icons.Default.Group, null) },
                            text = { Text("Members (${ChatManager.memberCount})") },
                            onClick = { menu = false; showMembers = true }
                        )
                    }
                    DropdownMenuItem(
                        leadingIcon = { Icon(Icons.Default.Settings, null) },
                        text = { Text("Settings") },
                        onClick = { menu = false; onOpenSettings() }
                    )
                    DropdownMenuItem(
                        leadingIcon = { Icon(Icons.Default.Palette, null) },
                        text = { Text("Theme") },
                        onClick = { menu = false; showTheme = true }
                    )
                    DropdownMenuItem(
                        leadingIcon = { Icon(Icons.Default.DeleteSweep, null) },
                        text = { Text("Clear chat") },
                        onClick = { menu = false; ChatManager.clearChat() }
                    )
                    if (live && ChatManager.isHub) {
                        DropdownMenuItem(text = { Text("Close group") }, onClick = { menu = false; ChatManager.endGroup() })
                    } else if (live) {
                        DropdownMenuItem(
                            text = { Text(if (isGroup) "Leave group" else "Disconnect") },
                            onClick = { menu = false; ChatManager.disconnect() })
                    }
                }
            }
        )

        if (searchOpen) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("Search messages or files…") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                IconButton({ searchOpen = false; searchQuery = "" }) {
                    Icon(Icons.Default.Close, "Close search")
                }
            }
        }

        LazyColumn(
            Modifier.weight(1f).fillMaxWidth().padding(horizontal = 8.dp),
            state = list, verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            items(displayedMessages, key = { it.id }) { m ->
                Bubble(m, onOpen = onOpen, onLongPress = { actionMsg = m })
            }
        }

        if (recording) {
            Row(
                Modifier.fillMaxWidth().background(Pal.current.surface).padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(Color(0xFFE53935)))
                Spacer(Modifier.width(8.dp))
                Text(fmtDur(recElapsed.toInt()), fontWeight = FontWeight.Bold, color = Teal)
                Spacer(Modifier.width(12.dp))
                LinearProgressIndicator(
                    progress = { recLevel },
                    modifier = Modifier.weight(1f).height(6.dp).clip(RoundedCornerShape(3.dp)),
                    color = if (recCancelled) Color(0xFFE53935) else Teal
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    if (recCancelled) "Release to cancel" else "← Slide to cancel",
                    fontSize = 11.sp,
                    color = if (recCancelled) Color(0xFFE53935) else Grey
                )
            }
        }

        replyTarget?.let { rt ->
            Row(
                Modifier.fillMaxWidth().background(Pal.current.surface).padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Default.Reply, null, tint = Teal, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    rt.text.ifBlank { rt.fname.ifBlank { "Voice note" } },
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    fontSize = 12.sp, color = Pal.text, modifier = Modifier.weight(1f)
                )
                IconButton({ replyTarget = null }, Modifier.size(28.dp)) {
                    Icon(Icons.Default.Close, "Cancel reply", modifier = Modifier.size(16.dp))
                }
            }
        }

        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton({ showEmoji = !showEmoji }, Modifier.size(38.dp)) {
                Icon(Icons.Default.EmojiEmotions, "Emoji", tint = if (showEmoji) Color(0xFFFFCA28) else Teal)
            }
            Box {
                IconButton({ attach = true }, Modifier.size(38.dp)) { Icon(Icons.Default.AttachFile, "Attach", tint = Teal) }
                DropdownMenu(attach, { attach = false }) {
                    DropdownMenuItem(
                        leadingIcon = { Icon(Icons.Default.CameraAlt, null) },
                        text = { Text("Take photo") },
                        onClick = { attach = false; openCameraMode(false) }
                    )
                    DropdownMenuItem(
                        leadingIcon = { Icon(Icons.Default.Videocam, null) },
                        text = { Text("Record video") },
                        onClick = { attach = false; openCameraMode(true) }
                    )
                    DropdownMenuItem(
                        leadingIcon = { Icon(Icons.Default.PhotoLibrary, null) },
                        text = { Text("Photos & videos") },
                        onClick = {
                            attach = false
                            photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                        })
                    DropdownMenuItem(
                        leadingIcon = { Icon(Icons.Default.AudioFile, null) },
                        text = { Text("Audio") },
                        onClick = { attach = false; docPicker.launch(arrayOf("audio/*")) })
                    DropdownMenuItem(
                        leadingIcon = { Icon(Icons.Default.Description, null) },
                        text = { Text("Documents & any file") },
                        onClick = { attach = false; docPicker.launch(arrayOf("*/*")) })
                    DropdownMenuItem(
                        leadingIcon = { Icon(Icons.Default.Android, null) },
                        text = { Text("APK apps") },
                        onClick = { attach = false; docPicker.launch(arrayOf("application/vnd.android.package-archive")) })
                }
            }
            IconButton({ showCameraSheet = true }, Modifier.size(38.dp)) {
                Icon(Icons.Default.CameraAlt, "Camera", tint = Teal)
            }
            OutlinedTextField(
                value = text,
                onValueChange = { text = it; if (it.isNotEmpty()) ChatManager.onTyping() },
                modifier = Modifier.weight(1f),
                placeholder = {
                    Text(
                        when {
                            recording -> "Recording…"
                            !live -> "Message (queued)"
                            else -> "Message"
                        },
                        maxLines = 1
                    )
                },
                maxLines = 4
            )
            Spacer(Modifier.width(4.dp))
            if (text.isNotBlank()) {
                FilledIconButton({
                    val rt = replyTarget
                    val preview = rt?.text?.ifBlank { rt.fname.ifBlank { "Voice note" } }?.take(60) ?: ""
                    ChatManager.sendText(text.trim(), rt?.id ?: "", preview)
                    text = ""
                    replyTarget = null
                    showEmoji = false
                }) {
                    Icon(Icons.AutoMirrored.Filled.Send, "Send")
                }
            } else {
                Box(
                    Modifier.size(46.dp).clip(CircleShape)
                        .background(if (recording) Color(0xFFE53935) else Teal)
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                val ok = ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) ==
                                    PackageManager.PERMISSION_GRANTED
                                if (!ok) {
                                    micPerm.launch(Manifest.permission.RECORD_AUDIO)
                                    return@awaitEachGesture
                                }
                                if (!recorder.start()) return@awaitEachGesture
                                recording = true
                                recCancelled = false
                                var totalDx = 0f
                                while (true) {
                                    val ev = awaitPointerEvent()
                                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: ev.changes.firstOrNull() ?: break
                                    totalDx += ch.position.x - ch.previousPosition.x
                                    recCancelled = totalDx < -120f
                                    if (!ch.pressed) break
                                }
                                recording = false
                                if (recCancelled) recorder.cancel()
                                else recorder.stop()?.let { ChatManager.sendVoice(it.first, it.second) }
                                recCancelled = false
                            }
                        },
                    contentAlignment = Alignment.Center
                ) { Icon(Icons.Default.Mic, "Hold to record", tint = Color(0xFF00201B)) }
            }
        }

        if (showEmoji) {
            EmojiPanel { em -> text += em }
        }
    }

    if (showCameraSheet) {
        AlertDialog(
            onDismissRequest = { showCameraSheet = false },
            title = { Text("In-Chat Camera") },
            text = {
                Column {
                    TextButton({ openCameraMode(false) }, Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.PhotoCamera, null)
                        Spacer(Modifier.width(8.dp))
                        Text("Take photo & send")
                    }
                    TextButton({ openCameraMode(true) }, Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.Videocam, null)
                        Spacer(Modifier.width(8.dp))
                        Text("Record video & send")
                    }
                }
            },
            confirmButton = { TextButton({ showCameraSheet = false }) { Text("Cancel") } }
        )
    }

    actionMsg?.let { m ->
        AlertDialog(
            onDismissRequest = { actionMsg = null },
            title = { Text("Message options") },
            text = {
                Column {
                    if (m.type != "sys") {
                        Row(
                            Modifier.fillMaxWidth().padding(bottom = 8.dp),
                            horizontalArrangement = Arrangement.SpaceEvenly
                        ) {
                            listOf("👍", "❤️", "😂", "😮", "😢", "🙏").forEach { em ->
                                Text(
                                    em,
                                    fontSize = 22.sp,
                                    modifier = Modifier.clip(CircleShape)
                                        .clickable { ChatManager.sendReaction(m.id, em); actionMsg = null }
                                        .padding(6.dp)
                                )
                            }
                        }
                        HorizontalDivider(Modifier.padding(bottom = 6.dp))
                    }
                    if (m.type == "text") {
                        TextButton({
                            clipboard.setText(AnnotatedString(m.text))
                            Toast.makeText(ctx, "Copied", Toast.LENGTH_SHORT).show()
                            actionMsg = null
                        }, Modifier.fillMaxWidth()) { Text("Copy text") }
                    }
                    if (m.type != "sys") {
                        TextButton({ replyTarget = m; actionMsg = null }, Modifier.fillMaxWidth()) { Text("Reply") }
                    }
                    if (m.mine && m.status == 0) {
                        TextButton({ ChatManager.retryMessage(m.id); actionMsg = null }, Modifier.fillMaxWidth()) {
                            Text("Retry send")
                        }
                    }
                    if (m.path != null) {
                        TextButton({ saveWithToast(ctx, m); actionMsg = null }, Modifier.fillMaxWidth()) { Text("Save to phone") }
                        TextButton({ shareExternal(ctx, m.path, m.fname); actionMsg = null }, Modifier.fillMaxWidth()) {
                            Text("Share externally")
                        }
                    }
                    TextButton({ ChatManager.deleteMessage(m.id); actionMsg = null }, Modifier.fillMaxWidth()) {
                        Text("Delete message", color = Color(0xFFE57373))
                    }
                }
            },
            confirmButton = { TextButton({ actionMsg = null }) { Text("Close") } }
        )
    }

    if (showMembers) {
        AlertDialog(
            onDismissRequest = { showMembers = false },
            title = { Text("Group Members (${ChatManager.groupMembers.size})") },
            text = {
                Column {
                    if (ChatManager.groupMembers.isEmpty()) Text("No members connected yet.", color = Grey)
                    ChatManager.groupMembers.forEach { gm ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("${gm.name} (${gm.preview})", modifier = Modifier.weight(1f))
                            IconButton({ ChatManager.kickMember(gm.id) }) {
                                Icon(Icons.Default.PersonRemove, "Remove", tint = Color(0xFFE57373))
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton({ showMembers = false }) { Text("Done") } }
        )
    }

    if (showTheme) ThemePicker { showTheme = false }
    if (imgIndex in images.indices) ImageViewer(images, imgIndex) { imgIndex = -1 }
    media?.let { MediaViewer(it) { media = null } }
}

private fun parseReactionCounts(raw: String): List<Pair<String, Int>> {
    if (raw.isEmpty()) return emptyList()
    return runCatching {
        val j = JSONObject(raw)
        val counts = LinkedHashMap<String, Int>()
        val keys = j.keys()
        while (keys.hasNext()) {
            val em = j.optString(keys.next())
            if (em.isNotEmpty()) counts[em] = (counts[em] ?: 0) + 1
        }
        counts.entries.map { it.key to it.value }
    }.getOrDefault(emptyList())
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Bubble(m: ChatMsg, onOpen: (ChatMsg) -> Unit, onLongPress: () -> Unit) {
    if (m.type == "sys") {
        Box(Modifier.fillMaxWidth().padding(vertical = 4.dp), contentAlignment = Alignment.Center) {
            Text(m.text, fontSize = 12.sp, color = Grey)
        }
        return
    }
    val reacts = remember(m.reactions) { parseReactionCounts(m.reactions) }
    Column(
        Modifier.fillMaxWidth(),
        horizontalAlignment = if (m.mine) Alignment.End else Alignment.Start
    ) {
        Surface(
            color = if (m.mine) Pal.mine else Pal.other,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.widthIn(max = 300.dp).combinedClickable(
                onClick = { if (m.type == "file" && m.path != null) onOpen(m) },
                onLongClick = onLongPress
            )
        ) {
            Column(Modifier.padding(if (Prefs.compactBubbles) 5.dp else 8.dp)) {
                if (!m.mine && m.from.isNotEmpty()) {
                    Text(
                        m.from, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                        color = Color.hsv(
                            (kotlin.math.abs(m.from.hashCode()) % 360).toFloat(), 0.45f,
                            if (Pal.current.dark) 0.95f else 0.55f
                        )
                    )
                }
                if (m.replyText.isNotEmpty()) {
                    Surface(
                        color = Color(0x22000000),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp)
                    ) {
                        Text(
                            m.replyText, fontSize = 11.sp, color = Grey, maxLines = 2,
                            overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(6.dp)
                        )
                    }
                }
                when (m.type) {
                    "text" -> Text(m.text, color = Pal.text)
                    "voice" -> VoiceBubble(m)
                    else -> FileBubble(m, onOpen)
                }
                Row(Modifier.align(Alignment.End), verticalAlignment = Alignment.CenterVertically) {
                    Text(timeFmt.format(Date(m.ts)), fontSize = 11.sp, color = Grey)
                    if (m.mine) { Spacer(Modifier.width(4.dp)); Ticks(m.status) }
                }
            }
        }
        if (reacts.isNotEmpty()) {
            Row(
                Modifier.padding(top = 2.dp, start = 4.dp, end = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                reacts.forEach { (em, count) ->
                    Surface(color = Pal.current.surface, shape = RoundedCornerShape(10.dp)) {
                        Text(
                            if (count > 1) "$em $count" else em,
                            fontSize = 11.sp,
                            color = Pal.text,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }
        }
    }
}

/** ⏲ queued · ✓ sent · ✓✓ delivered · blue ✓✓ seen */
@Composable
fun Ticks(status: Int) {
    val icon = when (status) { 0 -> Icons.Default.Schedule; 1 -> Icons.Default.Done; else -> Icons.Default.DoneAll }
    Icon(icon, null, Modifier.size(15.dp), tint = if (status >= 3) SeenBlue else Grey)
}

@Composable
fun FileBubble(m: ChatMsg, onOpen: (ChatMsg) -> Unit) {
    val ctx = LocalContext.current
    val kind = kindOf(m.fname)
    val thumb by produceState<ImageBitmap?>(null, m.path) {
        val p = m.path
        value = if (p == null) null else withContext(Dispatchers.IO) {
            when (kind) {
                Kind.IMAGE -> decodeScaled(p, 512)
                Kind.VIDEO -> videoThumb(p)
                else -> null
            }?.asImageBitmap()
        }
    }
    Column(Modifier.clickable(enabled = m.path != null) { onOpen(m) }) {
        thumb?.let {
            Box {
                Image(
                    it, null,
                    Modifier.fillMaxWidth().heightIn(max = 220.dp).clip(RoundedCornerShape(8.dp)),
                    contentScale = ContentScale.Crop
                )
                if (kind == Kind.VIDEO) Icon(
                    Icons.Default.PlayCircle, null, Modifier.align(Alignment.Center).size(48.dp), tint = Color.White
                )
            }
            Spacer(Modifier.height(4.dp))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                when (kind) {
                    Kind.AUDIO -> Icons.Default.AudioFile
                    Kind.VIDEO -> Icons.Default.Movie
                    Kind.APK -> Icons.Default.Android
                    Kind.IMAGE -> Icons.Default.Image
                    else -> Icons.Default.InsertDriveFile
                }, null, tint = Teal
            )
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f, fill = false)) {
                Text(m.fname, color = Pal.text, maxLines = 2)
                Text(sizeText(m.size), fontSize = 11.sp, color = Grey)
            }
            if (m.path != null) IconButton({ saveWithToast(ctx, m) }) {
                Icon(Icons.Default.Download, "Save to phone", tint = Teal)
            }
        }
        ChatManager.progress[m.id]?.let {
            LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
        }
    }
}

@Composable
fun VoiceBubble(m: ChatMsg) {
    var playing by remember { mutableStateOf(false) }
    var posMs by remember { mutableIntStateOf(0) }
    var durMs by remember { mutableIntStateOf(m.durMs.toInt().coerceAtLeast(1000)) }
    val holder = remember { arrayOfNulls<MediaPlayer>(1) }
    DisposableEffect(Unit) { onDispose { runCatching { holder[0]?.release() } } }
    LaunchedEffect(playing) {
        while (playing) {
            posMs = holder[0]?.currentPosition ?: 0
            durMs = (holder[0]?.duration ?: durMs).coerceAtLeast(1)
            delay(150)
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.widthIn(min = 190.dp)) {
        IconButton({
            if (playing) {
                runCatching { holder[0]?.release() }; holder[0] = null; playing = false; posMs = 0
            } else runCatching {
                val p = MediaPlayer()
                p.setDataSource(m.path)
                p.prepare()
                durMs = p.duration.coerceAtLeast(1)
                p.setOnCompletionListener { it.release(); holder[0] = null; playing = false; posMs = 0 }
                p.start(); holder[0] = p; playing = true
            }
        }, enabled = m.path != null) {
            Icon(if (playing) Icons.Default.Stop else Icons.Default.PlayArrow, null, tint = Teal)
        }
        Column(Modifier.weight(1f)) {
            LinearProgressIndicator(
                progress = { if (playing) (posMs.toFloat() / durMs).coerceIn(0f, 1f) else 0f },
                modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
                color = Teal
            )
            Spacer(Modifier.height(4.dp))
            Text(
                if (playing) "${fmtDur(posMs)} / ${fmtDur(durMs)}" else "Voice note · ${fmtDur(m.durMs.toInt())}",
                fontSize = 12.sp, color = Pal.text
            )
        }
    }
}
