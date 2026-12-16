package com.wayncyper.chat

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner

fun hasAllCriticalPermissions(c: Context): Boolean {
    val mic = ContextCompat.checkSelfPermission(c, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    val bt = if (Build.VERSION.SDK_INT >= 31) {
        ContextCompat.checkSelfPermission(c, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(c, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED
    } else {
        ContextCompat.checkSelfPermission(c, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    }
    val notif = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(c, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    return mic && bt && notif
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val clipboard = LocalClipboardManager.current

    BackHandler { onBack() }

    var name by remember { mutableStateOf(ChatManager.myName) }
    var appLockPinInput by remember { mutableStateOf(Prefs.appLockPin) }
    var showAppLockDialog by remember { mutableStateOf(false) }
    var showClearConfirm by remember { mutableStateOf(false) }
    var stats by remember { mutableStateOf(ChatManager.storageStats()) }
    var permTick by remember { mutableIntStateOf(0) }
    val lifecycleOwner = ctx as? LifecycleOwner
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, ev ->
            if (ev == Lifecycle.Event.ON_RESUME) permTick++
        }
        lifecycleOwner?.lifecycle?.addObserver(obs)
        onDispose { lifecycleOwner?.lifecycle?.removeObserver(obs) }
    }

    val photoPick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { u ->
        if (u != null) ChatManager.setProfilePhoto(u)
    }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        permTick++
        ChatManager.refreshNearby(ctx)
    }

    val hasBt = remember(permTick) {
        if (Build.VERSION.SDK_INT >= 31) {
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(ctx, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(ctx, Manifest.permission.BLUETOOTH_ADVERTISE) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        }
    }
    val hasMic = remember(permTick) {
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    }
    val hasCam = remember(permTick) {
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    }
    val hasNotif = remember(permTick) {
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    }
    val hasFullScreen = remember(permTick) { Notifier.canFullScreen(ctx) }
    val canInstallApk = remember(permTick) {
        Build.VERSION.SDK_INT < 26 || ctx.packageManager.canRequestPackageInstalls()
    }
    val ignoringBattery = remember(permTick) { ChatService.isBatteryUnrestricted(ctx) }

    Column(Modifier.fillMaxSize().systemBarsPadding()) {
        TopAppBar(
            navigationIcon = {
                IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            },
            title = { Text("Settings", fontWeight = FontWeight.Bold) }
        )

        LazyColumn(
            Modifier.fillMaxSize().padding(horizontal = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(top = 8.dp, bottom = 28.dp)
        ) {
            // 1. PROFILE & IDENTITY
            item {
                SettingsSection("Profile & Identity", Icons.Default.Person) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Avatar(ChatManager.profilePhoto(), ChatManager.myName, 58.dp) {
                            photoPick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        }
                        Spacer(Modifier.width(12.dp))
                        OutlinedTextField(
                            value = name,
                            onValueChange = { name = it; ChatManager.setName(it) },
                            label = { Text("Display name") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    SettingsActionRow(
                        title = "Device ID",
                        subtitle = ChatManager.myId.take(12) + " (tap to copy)",
                        icon = Icons.Default.ContentCopy
                    ) {
                        clipboard.setText(AnnotatedString(ChatManager.myId))
                        Toast.makeText(ctx, "Device ID copied", Toast.LENGTH_SHORT).show()
                    }
                }
            }

            // 2. APPEARANCE, THEMES & FONTS
            item {
                SettingsSection("Appearance, Themes & Fonts", Icons.Default.Palette) {
                    Text("Theme palette (${Pal.current.name})", fontSize = 13.sp, color = Pal.text)
                    ThemeSwatchRow()
                    Spacer(Modifier.height(8.dp))
                    Text("Font style", fontSize = 13.sp, color = Pal.text)
                    Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("sans" to "Clean", "serif" to "Serif", "mono" to "Mono", "script" to "Script").forEach { (key, label) ->
                            FilterChip(
                                selected = Prefs.fontFamily == key,
                                onClick = { Prefs.updateFontFamily(key) },
                                label = { Text(label) }
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text("Text size (${(Prefs.fontScale * 100).toInt()}%)", fontSize = 13.sp, color = Pal.text)
                    Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("Small" to 0.88f, "Normal" to 1.0f, "Large" to 1.12f, "XL" to 1.24f).forEach { (label, sc) ->
                            val active = kotlin.math.abs(Prefs.fontScale - sc) < 0.04f
                            FilterChip(
                                selected = active,
                                onClick = { Prefs.updateFontScale(sc) },
                                label = { Text(label) }
                            )
                        }
                    }
                    SettingsSwitchRow(
                        title = "Compact chat bubbles",
                        subtitle = "Fit more messages on screen at once",
                        checked = Prefs.compactBubbles,
                        onChecked = { Prefs.updateCompactBubbles(it) }
                    )
                }
            }

            // 3. PUSH NOTIFICATIONS
            item {
                SettingsSection("Push Notifications", Icons.Default.Notifications) {
                    SettingsSwitchRow(
                        title = "Message push notifications",
                        subtitle = "Show heads-up message alerts with inline notification Reply",
                        checked = Prefs.notifMessages,
                        onChecked = { Prefs.updateNotifMessages(it) }
                    )
                    SettingsSwitchRow(
                        title = "Notification sound",
                        subtitle = "Play alert tone for new incoming messages",
                        checked = Prefs.notifSound,
                        onChecked = { Prefs.updateNotifSound(it) }
                    )
                    SettingsSwitchRow(
                        title = "Vibration",
                        subtitle = "Vibrate when receiving messages",
                        checked = Prefs.notifVibrate,
                        onChecked = { Prefs.updateNotifVibrate(it) }
                    )
                    SettingsSwitchRow(
                        title = "Show message preview",
                        subtitle = "Display message text inside notifications (disable for privacy)",
                        checked = Prefs.notifPreview,
                        onChecked = { Prefs.updateNotifPreview(it) }
                    )
                    SettingsSwitchRow(
                        title = "Friend online push alerts",
                        subtitle = "Notify when a saved WAYNCYPER friend comes online nearby",
                        checked = Prefs.notifFriendOnline,
                        onChecked = { Prefs.updateNotifFriendOnline(it) }
                    )
                    SettingsSwitchRow(
                        title = "Incoming call notifications",
                        subtitle = "Show ring popup with Accept / Decline buttons",
                        checked = Prefs.notifCalls,
                        onChecked = { Prefs.updateNotifCalls(it) }
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { Notifier.testNotification(ctx) }) {
                            Icon(Icons.Default.NotificationsActive, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Test Push")
                        }
                        OutlinedButton(onClick = {
                            runCatching {
                                ctx.startActivity(
                                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                        .putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)
                                )
                            }
                        }) {
                            Text("System Channels")
                        }
                    }
                }
            }

            // 4. PRIVACY, LAST SEEN & APP LOCK
            item {
                SettingsSection("Privacy, Last Seen & App Lock", Icons.Default.Security) {
                    SettingsSwitchRow(
                        title = "Show my online status",
                        subtitle = "Display green online status to nearby WAYNCYPER users",
                        checked = Prefs.showOnlineStatus,
                        onChecked = { Prefs.updateShowOnlineStatus(it) }
                    )
                    SettingsSwitchRow(
                        title = "Show last seen timestamps",
                        subtitle = "Display when contacts were last seen online",
                        checked = Prefs.showLastSeen,
                        onChecked = { Prefs.updateShowLastSeen(it) }
                    )
                    SettingsSwitchRow(
                        title = "App Lock (PIN / Biometric)",
                        subtitle = if (Prefs.appLockEnabled) "WAYNCYPER locks when minimized" else "Protect WAYNCYPER with a 4–6 digit PIN & fingerprint",
                        checked = Prefs.appLockEnabled,
                        onChecked = { enable ->
                            if (enable) {
                                if (Prefs.appLockPin.length >= 4) Prefs.updateAppLock(true)
                                else { appLockPinInput = ""; showAppLockDialog = true }
                            } else {
                                Prefs.updateAppLock(false)
                            }
                        }
                    )
                    if (Prefs.appLockEnabled) {
                        SettingsActionRow(
                            title = "Change App Lock PIN",
                            subtitle = "4–6 digits configured",
                            icon = Icons.Default.Pin
                        ) {
                            appLockPinInput = ""
                            showAppLockDialog = true
                        }
                        SettingsSwitchRow(
                            title = "Unlock with Fingerprint / Face",
                            subtitle = "Use device biometrics alongside your App Lock PIN",
                            checked = Prefs.appLockBiometric,
                            onChecked = { Prefs.updateAppLockBiometric(it) }
                        )
                    }
                    HorizontalDivider(Modifier.padding(vertical = 4.dp), color = Pal.bg)
                    SettingsSwitchRow(
                        title = "Encrypt links automatically (ECDH + AES-GCM)",
                        subtitle = "Zero-PIN automatic encryption for Wi‑Fi & Bluetooth",
                        checked = Prefs.encryptTraffic,
                        onChecked = { Prefs.updateEncrypt(it) }
                    )
                    SettingsSwitchRow(
                        title = "Read receipts",
                        subtitle = "Send blue checkmarks when you open messages",
                        checked = Prefs.readReceipts,
                        onChecked = { Prefs.updateReadReceipts(it) }
                    )
                    SettingsSwitchRow(
                        title = "Typing indicators",
                        subtitle = "Show when you are typing in 1:1 chats",
                        checked = Prefs.typingIndicators,
                        onChecked = { Prefs.updateTyping(it) }
                    )
                    SettingsSwitchRow(
                        title = "Auto-save received media",
                        subtitle = "Automatically export incoming photos/videos/files to device folders",
                        checked = Prefs.autoSaveMedia,
                        onChecked = { Prefs.updateAutoSave(it) }
                    )
                }
            }

            // 4. CONNECTIVITY & CALLS
            item {
                SettingsSection("Connectivity & Calls", Icons.Default.Wifi) {
                    SettingsSwitchRow(
                        title = "Auto-connect & show nearby WAYNCYPER online",
                        subtitle = "Automatically find and connect to WAYNCYPER phones on your Wi‑Fi or Bluetooth",
                        checked = Prefs.autoConnectNearby,
                        onChecked = { Prefs.updateAutoConnect(it) }
                    )
                    SettingsSwitchRow(
                        title = "Keep background service running",
                        subtitle = "Stay online and reply from notifications when minimized",
                        checked = Prefs.backgroundService,
                        onChecked = {
                            Prefs.updateBackgroundService(it)
                            if (it) ChatService.ensureStarted(ctx, "SYNC_PERMS")
                            else ctx.stopService(Intent(ctx, ChatService::class.java))
                        }
                    )
                    SettingsSwitchRow(
                        title = "Silent background (hide running notification)",
                        subtitle = "Run in background without showing 'WAYNCYPER is running' in the status bar",
                        checked = Prefs.silentBackground,
                        onChecked = {
                            Prefs.updateSilentBackground(it)
                            if (Prefs.backgroundService) ChatService.ensureStarted(ctx, "SYNC_PERMS")
                        }
                    )
                    SettingsSwitchRow(
                        title = "Auto-reconnect on drop",
                        subtitle = "Automatically retry connection up to 8 times",
                        checked = Prefs.autoReconnect,
                        onChecked = { Prefs.updateAutoReconnect(it) }
                    )
                    SettingsSwitchRow(
                        title = "Start voice calls on speaker",
                        subtitle = "Defaults speakerphone ON when answering voice calls",
                        checked = Prefs.speakerDefault,
                        onChecked = { Prefs.updateSpeakerDefault(it) }
                    )
                    Spacer(Modifier.height(6.dp))
                    Text("Wi‑Fi video call quality (Bluetooth auto-adapts)", fontSize = 13.sp, color = Pal.text)
                    Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(0 to "Data Saver", 1 to "Standard", 2 to "Sharp").forEach { (q, label) ->
                            FilterChip(
                                selected = Prefs.videoQuality == q,
                                onClick = { Prefs.updateVideoQuality(q) },
                                label = { Text(label) }
                            )
                        }
                    }
                    HorizontalDivider(Modifier.padding(vertical = 8.dp), color = Pal.bg)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = {
                            runCatching {
                                ctx.startActivity(
                                    Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE)
                                        .putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 300)
                                )
                            }
                        }) {
                            Icon(Icons.Default.Bluetooth, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Make BT Visible")
                        }
                        if (!BtTransport.isEnabled(ctx)) {
                            Button(onClick = {
                                runCatching { ctx.startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) }
                            }) { Text("Turn On BT") }
                        }
                    }
                    if (WifiTransport.myIp.isNotBlank()) {
                        Text(
                            "Local Wi‑Fi IP: ${WifiTransport.myIp} (TCP 8988 · Presence 8989)",
                            fontSize = 12.sp, color = Pal.muted, modifier = Modifier.padding(top = 6.dp)
                        )
                    }
                }
            }

            // 5. PERMISSIONS & SYSTEM HEALTH
            item {
                SettingsSection("Permissions & System Health", Icons.Default.VerifiedUser) {
                    PermissionRow("Bluetooth & Nearby", hasBt) {
                        val list = if (Build.VERSION.SDK_INT >= 31) arrayOf(
                            Manifest.permission.BLUETOOTH_CONNECT,
                            Manifest.permission.BLUETOOTH_SCAN,
                            Manifest.permission.BLUETOOTH_ADVERTISE
                        ) else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
                        permLauncher.launch(list)
                    }
                    PermissionRow("Microphone (voice notes & calls)", hasMic) {
                        permLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
                    }
                    PermissionRow("Camera (in-chat camera & video calls)", hasCam) {
                        permLauncher.launch(arrayOf(Manifest.permission.CAMERA))
                    }
                    PermissionRow("Notifications (inline reply & calls)", hasNotif) {
                        if (Build.VERSION.SDK_INT >= 33) {
                            permLauncher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
                        }
                    }
                    PermissionRow("Full-screen incoming calls", hasFullScreen) {
                        val action = if (Build.VERSION.SDK_INT >= 34) {
                            Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT
                        } else Settings.ACTION_APP_NOTIFICATION_SETTINGS
                        runCatching {
                            ctx.startActivity(Intent(action, Uri.parse("package:${ctx.packageName}")))
                        }
                    }
                    PermissionRow("Install received APK apps", canInstallApk) {
                        runCatching {
                            ctx.startActivity(
                                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
                            )
                        }
                    }
                    PermissionRow("Unrestricted background (no notification)", ignoringBattery) {
                        runCatching {
                            ctx.startActivity(
                                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}"))
                            )
                        }.onFailure {
                            runCatching { ctx.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
                        }
                    }
                }
            }

            // 6. STORAGE, AI MODELS & DATA
            item {
                val aiBytes = remember(permTick, stats) { AiManager.downloadedModelsBytes() }
                SettingsSection("Storage, AI Models & Data", Icons.Default.Storage) {
                    Text(
                        "Chats & media: ${sizeText(stats.totalBytes)} · AI 2 model: ${sizeText(aiBytes)}",
                        fontSize = 12.sp, color = Pal.muted
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = {
                            ChatManager.pruneOrphanedMedia { removed ->
                                stats = ChatManager.storageStats()
                                Toast.makeText(ctx, "Removed $removed unused media file(s)", Toast.LENGTH_SHORT).show()
                            }
                        }) {
                            Icon(Icons.Default.CleaningServices, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Clean")
                        }
                        if (aiBytes > 0L) {
                            OutlinedButton(onClick = {
                                AiManager.deleteAi2Models()
                                permTick++
                                Toast.makeText(ctx, "Removed downloaded AI 2 model", Toast.LENGTH_SHORT).show()
                            }) { Text("Clear AI 2") }
                        }
                        OutlinedButton(
                            onClick = { showClearConfirm = true },
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFE57373))
                        ) {
                            Icon(Icons.Default.DeleteForever, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Clear All")
                        }
                    }
                }
            }

            // 7. ABOUT & APP CONTROL
            item {
                SettingsSection("About WAYNCYPER", Icons.Default.Info) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Image(
                            painter = painterResource(R.drawable.ic_wayncyper_logo),
                            contentDescription = "WAYNCYPER icon",
                            modifier = Modifier.size(48.dp).clip(RoundedCornerShape(12.dp))
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text("WAYNCYPER v1.6", fontWeight = FontWeight.Bold, color = Pal.text)
                            Text("Offline P2P Chat, AI 1 & AI 2, Camera, App Lock & Calls", fontSize = 12.sp, color = Pal.muted)
                        }
                        TextButton(onClick = { ChatManager.quit(ctx) }) {
                            Text("Quit App", color = Color(0xFFE57373))
                        }
                    }
                }
            }
        }
    }

    if (showAppLockDialog) {
        AlertDialog(
            onDismissRequest = { showAppLockDialog = false },
            title = { Text("Set App Lock PIN") },
            text = {
                Column {
                    Text(
                        "Enter a 4–6 digit PIN to lock WAYNCYPER on your phone.",
                        fontSize = 12.sp, color = Pal.muted
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = appLockPinInput,
                        onValueChange = { if (it.length <= 6 && it.all { c -> c.isDigit() }) appLockPinInput = it },
                        label = { Text("4–6 digit PIN") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword)
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = appLockPinInput.length >= 4,
                    onClick = {
                        Prefs.updateAppLock(true, appLockPinInput)
                        showAppLockDialog = false
                        Toast.makeText(ctx, "App Lock enabled", Toast.LENGTH_SHORT).show()
                    }
                ) { Text("Save PIN") }
            },
            dismissButton = {
                TextButton({ showAppLockDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = { Text("Clear all chats & media?") },
            text = { Text("This deletes all stored messages, voice notes, and received files from WAYNCYPER.") },
            confirmButton = {
                TextButton({
                    showClearConfirm = false
                    ChatManager.clearAllMediaAndChats {
                        stats = ChatManager.storageStats()
                        Toast.makeText(ctx, "All chat data cleared", Toast.LENGTH_SHORT).show()
                    }
                }) { Text("Delete all", color = Color(0xFFE57373)) }
            },
            dismissButton = { TextButton({ showClearConfirm = false }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun SettingsSection(title: String, icon: ImageVector, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        color = Pal.current.surface,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 10.dp)) {
                Icon(icon, null, tint = Pal.accent, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = Pal.accent)
            }
            content()
        }
    }
}

@Composable
private fun SettingsSwitchRow(title: String, subtitle: String, checked: Boolean, onChecked: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onChecked(!checked) }.padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text(title, fontSize = 14.sp, color = Pal.text)
            Text(subtitle, fontSize = 11.sp, color = Pal.muted)
        }
        Switch(checked = checked, onCheckedChange = onChecked)
    }
}

@Composable
private fun SettingsActionRow(title: String, subtitle: String, icon: ImageVector, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onClick() }.padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 14.sp, color = Pal.text)
            Text(subtitle, fontSize = 11.sp, color = Pal.muted)
        }
        Icon(icon, null, tint = Pal.muted, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun PermissionRow(label: String, granted: Boolean, onGrant: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            if (granted) Icons.Default.CheckCircle else Icons.Default.Warning,
            null,
            tint = if (granted) Color(0xFF4CAF50) else Color(0xFFFFB74D),
            modifier = Modifier.size(18.dp)
        )
        Spacer(Modifier.width(8.dp))
        Text(label, fontSize = 13.sp, color = Pal.text, modifier = Modifier.weight(1f))
        if (!granted) {
            TextButton(onClick = onGrant, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
                Text("Grant", fontSize = 12.sp)
            }
        } else {
            Text("Ready", fontSize = 11.sp, color = Pal.muted)
        }
    }
}
