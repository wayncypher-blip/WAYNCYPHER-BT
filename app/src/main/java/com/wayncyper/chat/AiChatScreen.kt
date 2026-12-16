package com.wayncyper.chat

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiChatScreen(initialSlot: Int = 1, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var activeSlot by remember { mutableIntStateOf(initialSlot.coerceIn(1, 2)) }
    var input by remember { mutableStateOf("") }
    var showPrompts by remember { mutableStateOf(true) }

    BackHandler { onBack() }

    val messages = if (activeSlot == 1) AiManager.ai1Messages else AiManager.ai2Messages
    val busy = if (activeSlot == 1) AiManager.ai1Busy else AiManager.ai2Busy
    val listState = rememberLazyListState()

    LaunchedEffect(activeSlot, messages.size, messages.lastOrNull()?.text?.length) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.lastIndex)
    }

    val spec = AiManager.selectedSpec()
    val modelReady = AiManager.isModelDownloaded(spec)

    val quickPrompts = if (activeSlot == 1) {
        listOf(
            "Draft a polite late message",
            "Tell me a joke",
            "245 * 18",
            "12 km to miles",
            "Summarize: WAYNCYPER connects nearby phones offline via Bluetooth or Wi-Fi without needing internet or SIM cards."
        )
    } else {
        listOf(
            "Explain quantum computing simply",
            "Write a short motivational message",
            "Give 3 healthy breakfast ideas",
            "Help me reply nicely to a friend I missed"
        )
    }

    Column(Modifier.fillMaxSize().systemBarsPadding().imePadding()) {
        TopAppBar(
            navigationIcon = {
                IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            },
            title = {
                Column {
                    Text(
                        if (activeSlot == 1) "AI 1 · Lightweight (Built-in)" else "AI 2 · SmolLM2 Offline",
                        fontWeight = FontWeight.Bold,
                        fontSize = 17.sp
                    )
                    Text(
                        if (activeSlot == 1) "Instant offline replies · 0 extra MB"
                        else if (modelReady) "${spec.name} ready offline"
                        else "Download model when you want (${spec.sizeLabel})",
                        fontSize = 12.sp,
                        color = if (activeSlot == 1 || modelReady) Color(0xFF4CAF50) else Pal.muted
                    )
                }
            },
            actions = {
                IconButton(onClick = { AiManager.clearHistory(activeSlot) }) {
                    Icon(Icons.Default.DeleteSweep, "Clear AI chat")
                }
            }
        )

        // Quick switcher between AI 1 and AI 2
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = activeSlot == 1,
                onClick = { activeSlot = 1 },
                leadingIcon = { Icon(Icons.Default.Bolt, null, Modifier.size(16.dp)) },
                label = { Text("AI 1 (Built-in)") },
                modifier = Modifier.weight(1f)
            )
            FilterChip(
                selected = activeSlot == 2,
                onClick = { activeSlot = 2 },
                leadingIcon = { Icon(Icons.Default.Psychology, null, Modifier.size(16.dp)) },
                label = { Text(if (modelReady) "AI 2 (Ready)" else "AI 2 (Download)") },
                modifier = Modifier.weight(1f)
            )
        }

        // AI 2 Download / Model Picker Card when slot 2 is active and not yet downloaded (or downloading)
        if (activeSlot == 2 && (!modelReady || AiManager.ai2Downloading)) {
            Surface(
                color = Pal.surface,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Download SmolLM2 when you want", fontWeight = FontWeight.Bold, color = Pal.text)
                    Text(
                        "Pick an offline model size. Stored privately on your phone — no internet needed once downloaded.",
                        fontSize = 12.sp, color = Pal.muted
                    )
                    AiManager.ai2Catalog.forEach { item ->
                        val picked = Prefs.ai2ModelId == item.id
                        val hasFile = AiManager.isModelDownloaded(item)
                        Surface(
                            color = if (picked) Pal.accent.copy(alpha = 0.14f) else Pal.bg,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth().clickable(enabled = !AiManager.ai2Downloading) {
                                Prefs.updateAi2ModelId(item.id)
                            }
                        ) {
                            Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(
                                    selected = picked,
                                    onClick = { if (!AiManager.ai2Downloading) Prefs.updateAi2ModelId(item.id) }
                                )
                                Column(Modifier.weight(1f)) {
                                    Text("${item.name} · ${item.sizeLabel}", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = Pal.text)
                                    Text(item.description, fontSize = 11.sp, color = Pal.muted)
                                }
                                if (hasFile) {
                                    Text("Saved", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color(0xFF4CAF50))
                                }
                            }
                        }
                    }
                    if (AiManager.ai2Downloading) {
                        LinearProgressIndicator(progress = { AiManager.ai2DownloadProgress }, modifier = Modifier.fillMaxWidth())
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(AiManager.ai2DownloadStatus, fontSize = 12.sp, color = Pal.muted)
                            TextButton(onClick = { AiManager.cancelDownloadAi2() }) { Text("Cancel") }
                        }
                    } else {
                        Button(
                            onClick = { AiManager.startDownloadAi2(spec) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.Download, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Download ${spec.name} (${spec.sizeLabel})")
                        }
                        if (AiManager.ai2DownloadStatus.isNotBlank()) {
                            Text(AiManager.ai2DownloadStatus, fontSize = 12.sp, color = Pal.muted)
                        }
                    }
                }
            }
        } else if (activeSlot == 2 && modelReady) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("${spec.name} · 100% offline", fontSize = 11.sp, color = Pal.muted)
                TextButton(
                    onClick = {
                        AiManager.deleteAi2Models()
                        Toast.makeText(ctx, "Removed downloaded AI 2 model", Toast.LENGTH_SHORT).show()
                    },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                ) {
                    Text("Delete model", fontSize = 11.sp, color = Color(0xFFE57373))
                }
            }
        }

        // Chat thread
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(vertical = 8.dp)
        ) {
            items(messages, key = { it.id }) { m ->
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = if (m.mine) Arrangement.End else Arrangement.Start
                ) {
                    Surface(
                        color = if (m.mine) Pal.outBubble else Pal.inBubble,
                        shape = RoundedCornerShape(
                            topStart = 16.dp, topEnd = 16.dp,
                            bottomStart = if (m.mine) 16.dp else 4.dp,
                            bottomEnd = if (m.mine) 4.dp else 16.dp
                        ),
                        modifier = Modifier.widthIn(max = 310.dp)
                    ) {
                        Column(Modifier.padding(11.dp)) {
                            Text(m.text, color = Pal.text, fontSize = 14.sp)
                            if (!m.mine) {
                                Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.End) {
                                    Text(
                                        "Copy",
                                        fontSize = 11.sp,
                                        color = Pal.accent,
                                        modifier = Modifier.clickable {
                                            clipboard.setText(AnnotatedString(m.text))
                                            Toast.makeText(ctx, "Copied", Toast.LENGTH_SHORT).show()
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        if (showPrompts) {
            LazyRow(
                Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(quickPrompts) { p ->
                    SuggestionChip(
                        onClick = {
                            if (activeSlot == 1) AiManager.sendToAi1(p)
                            else if (modelReady) AiManager.sendToAi2(p)
                            else Toast.makeText(ctx, "Download AI 2 model first", Toast.LENGTH_SHORT).show()
                        },
                        label = { Text(p.take(36) + if (p.length > 36) "..." else "", fontSize = 12.sp) }
                    )
                }
            }
        }

        // Composer bar
        Surface(color = Pal.surface) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { showPrompts = !showPrompts }) {
                    Icon(Icons.Default.AutoAwesome, "Suggestions", tint = if (showPrompts) Pal.accent else Pal.muted)
                }
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    placeholder = {
                        Text(
                            if (activeSlot == 1) "Ask AI 1 anything..."
                            else if (modelReady) "Ask SmolLM2 offline..."
                            else "Download SmolLM2 above first..."
                        )
                    },
                    maxLines = 3,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(6.dp))
                if (busy && activeSlot == 2) {
                    IconButton(
                        onClick = { AiManager.stopAi2Generation() },
                        modifier = Modifier.size(44.dp).clip(CircleShape).background(Color(0xFFE53935))
                    ) {
                        Icon(Icons.Default.Stop, "Stop", tint = Color.White)
                    }
                } else {
                    IconButton(
                        onClick = {
                            val txt = input.trim()
                            if (txt.isEmpty()) return@IconButton
                            input = ""
                            if (activeSlot == 1) AiManager.sendToAi1(txt) else AiManager.sendToAi2(txt)
                        },
                        enabled = input.isNotBlank() && (activeSlot == 1 || modelReady),
                        modifier = Modifier.size(44.dp).clip(CircleShape).background(Pal.accent)
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Send, "Send", tint = Pal.onAccent)
                    }
                }
            }
        }
    }
}
