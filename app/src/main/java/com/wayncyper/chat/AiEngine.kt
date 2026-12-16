package com.wayncyper.chat

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class AiChatItem(
    val id: String,
    val mine: Boolean,
    val text: String,
    val ts: Long = System.currentTimeMillis()
)

data class Ai2ModelSpec(
    val id: String,
    val name: String,
    val sizeLabel: String,
    val fileName: String,
    val url: String,
    val description: String
)

fun interface TokenCallback {
    fun onToken(piece: String)
}

object NativeLlm {
    val libraryPresent: Boolean = runCatching {
        System.loadLibrary("wayncyper_llama")
        true
    }.getOrDefault(false)

    val engineReady: Boolean
        get() = libraryPresent && runCatching { nativeEngineCompiled() }.getOrDefault(false)

    external fun nativeEngineCompiled(): Boolean
    external fun nativeLoad(modelPath: String, threads: Int): Boolean
    external fun nativeGenerate(prompt: String, maxTokens: Int, cb: TokenCallback): String
    external fun nativeStop()
    external fun nativeFree()
}

/**
 * Dual-mode Offline AI Manager:
 * - AI 1: Built-in Lightweight Offline Assistant compiled right into the APK (0 extra MB, instant replies).
 * - AI 2: SmolLM2 On-Device Neural LLM (GGUF) downloaded when you want via Wi-Fi into private app storage.
 */
object AiManager {
    private lateinit var app: Context
    private var inited = false
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val ai1Messages = mutableStateListOf<AiChatItem>()
    val ai2Messages = mutableStateListOf<AiChatItem>()

    val ai2Catalog = listOf(
        Ai2ModelSpec(
            id = "smollm2_135m_q4",
            name = "SmolLM2 135M Instruct",
            sizeLabel = "~105 MB",
            fileName = "SmolLM2-135M-Instruct.Q4_K_M.gguf",
            url = "https://huggingface.co/QuantFactory/SmolLM2-135M-Instruct-GGUF/resolve/main/SmolLM2-135M-Instruct.Q4_K_M.gguf",
            description = "Fastest offline neural chat model. Best balance of speed and battery."
        ),
        Ai2ModelSpec(
            id = "smollm2_360m_q4",
            name = "SmolLM2 360M Instruct",
            sizeLabel = "~271 MB",
            fileName = "SmolLM2-360M-Instruct.Q4_K_M.gguf",
            url = "https://huggingface.co/QuantFactory/SmolLM2-360M-Instruct-GGUF/resolve/main/SmolLM2-360M-Instruct.Q4_K_M.gguf",
            description = "Richer answers and better reasoning. Recommended on 4 GB+ RAM phones."
        )
    )

    var ai1Busy by mutableStateOf(false)
    var ai2Busy by mutableStateOf(false)
    var ai2Downloading by mutableStateOf(false)
    var ai2DownloadProgress by mutableFloatStateOf(0f)
    var ai2DownloadStatus by mutableStateOf("")
    var ai2LoadedModelId by mutableStateOf<String?>(null)
    @Volatile private var cancelDownloadFlag = false

    fun init(c: Context) {
        if (inited) return
        inited = true
        app = c.applicationContext
        loadHistory(1, ai1Messages)
        loadHistory(2, ai2Messages)
        if (ai1Messages.isEmpty()) {
            ai1Messages += AiChatItem(
                id = "welcome1",
                mine = false,
                text = "Hi! I'm AI 1 — built right inside WAYNCYPER for instant offline chat, message drafting, summaries, quick math, unit conversion, and app help. Ask me anything!"
            )
        }
        if (ai2Messages.isEmpty()) {
            ai2Messages += AiChatItem(
                id = "welcome2",
                mine = false,
                text = "Welcome to AI 2 (SmolLM2 Neural LLM). Download the model once whenever you're on Wi-Fi, then chat completely offline with real on-device AI generation."
            )
        }
    }

    fun modelsDir(): File = File(app.filesDir, "ai_models").apply { mkdirs() }
    fun selectedSpec(): Ai2ModelSpec = ai2Catalog.firstOrNull { it.id == Prefs.ai2ModelId } ?: ai2Catalog.first()
    fun modelFile(spec: Ai2ModelSpec = selectedSpec()): File = File(modelsDir(), spec.fileName)
    fun isModelDownloaded(spec: Ai2ModelSpec = selectedSpec()): Boolean {
        val f = modelFile(spec)
        return f.exists() && f.length() > 10_000_000L
    }
    fun downloadedModelsBytes(): Long = modelsDir().listFiles()?.sumOf { it.length() } ?: 0L

    fun clearHistory(slot: Int) {
        val list = if (slot == 1) ai1Messages else ai2Messages
        list.clear()
        File(app.filesDir, "ai_${slot}_history.json").delete()
    }

    fun sendToAi1(userText: String) {
        val clean = userText.trim()
        if (clean.isEmpty() || ai1Busy) return
        ai1Messages += AiChatItem("u_" + System.currentTimeMillis(), true, clean)
        ai1Busy = true
        saveHistory(1, ai1Messages)
        scope.launch {
            val reply = Ai1LightweightEngine.reply(clean)
            app.mainExecutor.execute {
                ai1Messages += AiChatItem("a_" + System.currentTimeMillis(), false, reply)
                ai1Busy = false
                saveHistory(1, ai1Messages)
            }
        }
    }

    fun startDownloadAi2(spec: Ai2ModelSpec = selectedSpec()) {
        if (ai2Downloading) return
        Prefs.updateAi2ModelId(spec.id)
        cancelDownloadFlag = false
        ai2Downloading = true
        ai2DownloadProgress = 0f
        ai2DownloadStatus = "Connecting to Hugging Face..."
        scope.launch {
            val dest = modelFile(spec)
            val tmp = File(dest.parentFile, dest.name + ".part")
            var conn: HttpURLConnection? = null
            try {
                var currentUrl = spec.url
                var redirects = 0
                while (redirects < 6) {
                    conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                        instanceFollowRedirects = false
                        connectTimeout = 20_000
                        readTimeout = 30_000
                        setRequestProperty("User-Agent", "WAYNCYPER-Android/1.6")
                    }
                    val code = conn.responseCode
                    if (code in 300..399) {
                        val loc = conn.getHeaderField("Location") ?: break
                        conn.disconnect()
                        currentUrl = URL(URL(currentUrl), loc).toString()
                        redirects++
                    } else break
                }
                val activeConn = conn ?: error("Connection failed")
                if (activeConn.responseCode !in 200..299) error("HTTP ${activeConn.responseCode}")
                val total = activeConn.contentLengthLong
                val inp = activeConn.inputStream
                FileOutputStream(tmp).use { out ->
                    val buf = ByteArray(65536)
                    var readTotal = 0L
                    var lastUi = 0L
                    while (!cancelDownloadFlag) {
                        val n = inp.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        readTotal += n
                        val now = System.currentTimeMillis()
                        if (now - lastUi > 160) {
                            lastUi = now
                            val pct = if (total > 0) (readTotal.toFloat() / total).coerceIn(0f, 1f) else 0f
                            val mbDone = readTotal / (1024 * 1024)
                            val mbTot = if (total > 0) " / ${total / (1024 * 1024)} MB" else " MB"
                            app.mainExecutor.execute {
                                ai2DownloadProgress = pct
                                ai2DownloadStatus = "Downloading ${mbDone}${mbTot}..."
                            }
                        }
                    }
                }
                if (cancelDownloadFlag) {
                    tmp.delete()
                    app.mainExecutor.execute {
                        ai2Downloading = false
                        ai2DownloadStatus = "Download cancelled"
                    }
                    return@launch
                }
                // Verify GGUF magic header ("GGUF")
                val magic = ByteArray(4)
                tmp.inputStream().use { it.read(magic) }
                if (String(magic) != "GGUF") {
                    tmp.delete()
                    error("Downloaded file is not a valid GGUF model")
                }
                if (dest.exists()) dest.delete()
                tmp.renameTo(dest)
                app.mainExecutor.execute {
                    ai2Downloading = false
                    ai2DownloadProgress = 1f
                    ai2DownloadStatus = "${spec.name} ready offline"
                }
            } catch (e: Exception) {
                tmp.delete()
                app.mainExecutor.execute {
                    ai2Downloading = false
                    ai2DownloadStatus = "Download failed: ${e.message ?: "check Wi-Fi"}"
                }
            } finally {
                runCatching { conn?.disconnect() }
            }
        }
    }

    fun cancelDownloadAi2() { cancelDownloadFlag = true }

    fun deleteAi2Models() {
        stopAi2Generation()
        runCatching { NativeLlm.nativeFree() }
        ai2LoadedModelId = null
        modelsDir().listFiles()?.forEach { it.delete() }
        ai2DownloadStatus = ""
        ai2DownloadProgress = 0f
    }

    fun stopAi2Generation() {
        runCatching { NativeLlm.nativeStop() }
        ai2Busy = false
    }

    fun sendToAi2(userText: String) {
        val clean = userText.trim()
        if (clean.isEmpty() || ai2Busy) return
        val spec = selectedSpec()
        val mf = modelFile(spec)
        if (!isModelDownloaded(spec)) {
            ai2Messages += AiChatItem("err_" + System.currentTimeMillis(), false, "Please download ${spec.name} (${spec.sizeLabel}) first.")
            return
        }
        ai2Messages += AiChatItem("u_" + System.currentTimeMillis(), true, clean)
        val botId = "a_" + System.currentTimeMillis()
        ai2Messages += AiChatItem(botId, false, "Thinking...")
        ai2Busy = true
        saveHistory(2, ai2Messages)

        scope.launch {
            if (!NativeLlm.engineReady) {
                val fallback = "Native SmolLM2 C++ engine is not compiled in this local debug build (build via GitHub Actions to bundle llama.cpp). Quick answer from AI 1 instead:\n\n" +
                    Ai1LightweightEngine.reply(clean)
                app.mainExecutor.execute {
                    replaceMsg(ai2Messages, botId, fallback)
                    ai2Busy = false
                    saveHistory(2, ai2Messages)
                }
                return@launch
            }
            if (ai2LoadedModelId != spec.id) {
                app.mainExecutor.execute { replaceMsg(ai2Messages, botId, "Loading ${spec.name} into memory...") }
                val threads = (Runtime.getRuntime().availableProcessors() - 1).coerceIn(2, 6)
                val ok = NativeLlm.nativeLoad(mf.absolutePath, threads)
                if (!ok) {
                    app.mainExecutor.execute {
                        replaceMsg(ai2Messages, botId, "Could not load ${spec.name}. Try re-downloading or clearing RAM.")
                        ai2Busy = false
                    }
                    return@launch
                }
                ai2LoadedModelId = spec.id
            }

            val prompt = buildChatMlPrompt(ai2Messages.dropLast(1).takeLast(8))
            val sb = StringBuilder()
            val full = NativeLlm.nativeGenerate(prompt, 240) { piece ->
                sb.append(piece)
                val current = sb.toString()
                app.mainExecutor.execute { replaceMsg(ai2Messages, botId, current) }
            }
            val finalText = full.ifBlank { sb.toString() }.trim().ifBlank { "I didn't generate a response. Try phrasing it differently." }
            app.mainExecutor.execute {
                replaceMsg(ai2Messages, botId, finalText)
                ai2Busy = false
                saveHistory(2, ai2Messages)
            }
        }
    }

    private fun buildChatMlPrompt(history: List<AiChatItem>): String {
        val sb = StringBuilder()
        sb.append("<|im_start|>system\nYou are AI 2, a helpful concise offline assistant inside the WAYNCYPER Android messaging app. Give clear, friendly, accurate answers.<|im_end|>\n")
        for (m in history) {
            if (m.id.startsWith("welcome") || m.id.startsWith("err_")) continue
            val role = if (m.mine) "user" else "assistant"
            sb.append("<|im_start|>").append(role).append("\n").append(m.text).append("<|im_end|>\n")
        }
        sb.append("<|im_start|>assistant\n")
        return sb.toString()
    }

    private fun replaceMsg(list: MutableList<AiChatItem>, id: String, text: String) {
        val idx = list.indexOfFirst { it.id == id }
        if (idx >= 0) list[idx] = list[idx].copy(text = text)
    }

    private fun saveHistory(slot: Int, list: List<AiChatItem>) {
        runCatching {
            val arr = JSONArray()
            list.takeLast(60).forEach {
                arr.put(JSONObject().put("id", it.id).put("mine", it.mine).put("text", it.text).put("ts", it.ts))
            }
            File(app.filesDir, "ai_${slot}_history.json").writeText(arr.toString())
        }
    }

    private fun loadHistory(slot: Int, target: MutableList<AiChatItem>) {
        runCatching {
            val f = File(app.filesDir, "ai_${slot}_history.json")
            if (!f.exists()) return
            val arr = JSONArray(f.readText())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                target += AiChatItem(o.getString("id"), o.getBoolean("mine"), o.getString("text"), o.optLong("ts", 0L))
            }
        }
    }
}

/** Pure-Kotlin fast offline assistant built directly into the APK (< 1 MB). */
object Ai1LightweightEngine {
    private val jokes = listOf(
        "Why do programmers prefer dark mode? Because light attracts bugs.",
        "Why did the Bluetooth device go to therapy? It kept dropping connections.",
        "What did Wi-Fi say to Bluetooth? You're a little close, aren't you?",
        "Why was the smartphone wearing glasses? It lost all its contacts!"
    )

    private val knowledge = listOf(
        listOf("wayncyper", "connect", "pair", "online", "wifi", "bluetooth") to
            "WAYNCYPER connects nearby phones over Wi-Fi/hotspot or paired Bluetooth automatically with ECDH + AES-256-GCM encryption and no PIN prompt needed. Just keep Wi-Fi or Bluetooth turned on and friends appear with a green 'online' badge.",
        listOf("ai 2", "smollm", "model", "download", "neural") to
            "AI 1 (me!) is built right inside the APK for instant replies, drafts, math, and summaries. Open the AI 2 tab if you want to download the SmolLM2 neural LLM (~105 MB) over Wi-Fi for deeper free-form conversations.",
        listOf("applock", "lock", "fingerprint", "biometric", "pin") to
            "You can lock WAYNCYPER under Settings -> Privacy, Last Seen & App Lock using a 4-6 digit PIN plus fingerprint or face unlock.",
        listOf("battery", "background", "notification", "silent") to
            "Silent background mode runs WAYNCYPER without showing 'WAYNCYPER is running' in the bar. For best reliability, enable 'Unrestricted background' in Settings -> Permissions & System Health.",
        listOf("photosynthesis") to "Photosynthesis is how green plants convert sunlight, water, and CO2 into glucose (energy) and oxygen using chlorophyll.",
        listOf("gravity") to "Gravity is a fundamental attractive force between objects with mass; on Earth its acceleration is ~9.81 m/s^2.",
        listOf("http", "https", "tcp", "udp") to "TCP delivers ordered, reliable streams (used for WAYNCYPER chat/files), while UDP sends fast connectionless datagrams (used for WAYNCYPER local presence discovery)."
    )

    fun reply(input: String): String {
        val q = input.trim()
        val lo = q.lowercase(Locale.getDefault())

        // 1. Time & Date
        if (Regex("^(what('| i)s the )?(current )?(time|date|day)\b").containsMatchIn(lo) || lo == "time" || lo == "date") {
            val fmt = SimpleDateFormat("EEEE, MMM d, yyyy · HH:mm", Locale.getDefault())
            return "Local time: ${fmt.format(Date())}"
        }

        // 2. Greetings
        if (Regex("^(hi|hello|hey|yo|sup|good morning|good afternoon|good evening|how are you)\b.*").matches(lo) && lo.length < 40) {
            return "Hey! I'm doing great and running 100% offline inside WAYNCYPER. Need me to draft a message, summarize text, convert units, solve math, or answer a question?"
        }

        // 3. Thanks / Bye
        if (Regex("^(thanks|thank you|thx|ok cool|bye|goodbye)\b.*").matches(lo)) {
            return "You're welcome! Anytime you need a quick draft, calculation, or idea offline, I'm right here."
        }

        // 4. Jokes
        if ("joke" in lo || "funny" in lo || "laugh" in lo) {
            return jokes[(System.currentTimeMillis() % jokes.size).toInt()]
        }

        // 5. Unit Conversions (e.g. "10 km to miles", "30 c to f", "50 kg to lb")
        convertUnits(lo)?.let { return it }

        // 6. Math expression (e.g. "25 * 4 + 10", "calc (120 / 4) * 3", "sqrt 144")
        evalMathIfPresent(lo)?.let { return it }

        // 7. Summarizer ("summarize: <text>" or "shorten: <text>")
        if (lo.startsWith("summarize:") || lo.startsWith("summary:") || lo.startsWith("tldr:")) {
            val body = q.substringAfter(':').trim()
            return summarize(body)
        }

        // 8. Message Drafter ("write a message...", "draft...", "reply politely...")
        if (lo.startsWith("draft ") || lo.startsWith("write ") || lo.startsWith("reply ") || "polite" in lo || "apolog" in lo || "invite" in lo) {
            return draftMessage(q, lo)
        }

        // 9. Knowledge Bank matching
        for ((keys, ans) in knowledge) {
            if (keys.count { it in lo } >= 2 || (keys.size == 1 && keys[0] in lo)) return ans
        }

        // 10. Helpful general fallback pointing seamlessly to AI 2 when needed
        val wordCount = q.split(Regex("\\s+")).size
        return if (wordCount > 18) {
            "Summary of your text:\n" + summarize(q) + "\n\nTip: Switch to AI 2 (SmolLM2) for deeper open-ended reasoning."
        } else {
            "Got it! As AI 1 (lightweight offline), I can:\n" +
                "• Draft messages (e.g. 'Draft a polite late message')\n" +
                "• Calculate math or units (e.g. '45 * 18' or '12 km to miles')\n" +
                "• Summarize pasted paragraphs ('summarize: ...')\n\n" +
                "For full free-form LLM chat on any topic, tap the AI 2 tab above."
        }
    }

    private fun summarize(text: String): String {
        if (text.length < 40) return "Paste a longer paragraph after 'summarize:' and I'll condense the key points."
        val sents = text.split(Regex("(?<=[.!?])\\s+")).map { it.trim() }.filter { it.length > 10 }
        if (sents.size <= 2) return text
        val top = listOf(sents.first(), sents[sents.size / 2], sents.last()).distinct().take(2)
        return top.joinToString(" ")
    }

    private fun draftMessage(raw: String, lo: String): String = when {
        "late" in lo || "delay" in lo ->
            "Hey! Running a little behind schedule right now — I'll be there as soon as I can. Thanks for understanding!"
        "apolog" in lo || "sorry" in lo ->
            "Hey, I'm really sorry about the mix-up earlier. Let's catch up soon and sort everything out."
        "invite" in lo || "meet" in lo || "hang" in lo ->
            "Hey! Are you free to meet up later today? Let me know what time works best for you."
        "polite" in lo || "formal" in lo ->
            "Hello, hope you're doing well. Reaching out regarding: ${raw.substringAfter("about", raw.substringAfter("message", "")).trim().ifEmpty { "our upcoming plans" }}. Please let me know your thoughts when free."
        "busy" in lo || "later" in lo ->
            "In the middle of something right now — I'll message you back shortly!"
        else ->
            "Here's a clean message draft:\n\"Hey! Just checking in about ${raw.removePrefix("draft ").removePrefix("write ").trim()}. Let me know when you're free to talk.\""
    }

    private fun convertUnits(lo: String): String? {
        val m = Regex("(-?\\d+(?:\\.\\d+)?)\\s*(km|mi|mile|miles|kg|lb|lbs|c|f|mb|gb)\\s*(?:to|in)\\s*(km|mi|mile|miles|kg|lb|lbs|c|f|mb|gb)").find(lo)
            ?: return null
        val v = m.groupValues[1].toDoubleOrNull() ?: return null
        val from = m.groupValues[2].let { if (it.startsWith("mile")) "mi" else if (it == "lbs") "lb" else it }
        val to = m.groupValues[3].let { if (it.startsWith("mile")) "mi" else if (it == "lbs") "lb" else it }
        val res = when ("$from->$to") {
            "km->mi" -> v * 0.621371
            "mi->km" -> v / 0.621371
            "kg->lb" -> v * 2.20462
            "lb->kg" -> v / 2.20462
            "c->f" -> (v * 9.0 / 5.0) + 32.0
            "f->c" -> (v - 32.0) * 5.0 / 9.0
            "gb->mb" -> v * 1024.0
            "mb->gb" -> v / 1024.0
            else -> return null
        }
        val rounded = (res * 100.0).roundToInt() / 100.0
        return "$v $from = $rounded $to"
    }

    private fun evalMathIfPresent(lo: String): String? {
        val cleaned = lo.removePrefix("calc ").removePrefix("calculate ").removePrefix("what is ").trim()
        if (cleaned.startsWith("sqrt ")) {
            val v = cleaned.removePrefix("sqrt ").trim().toDoubleOrNull() ?: return null
            if (v < 0) return "Square root of a negative number isn't real."
            return "√$v = ${((sqrt(v) * 10000.0).roundToInt() / 10000.0)}"
        }
        if (!Regex("^[0-9.+\\-*/^()%\\s]+$").matches(cleaned) || !cleaned.any { it in "+-*/^%" }) return null
        return runCatching {
            val ans = SimpleExprParser(cleaned).parse()
            val formatted = if (ans % 1.0 == 0.0 && kotlin.math.abs(ans) < 1e12) ans.toLong().toString()
            else ((ans * 10000.0).roundToInt() / 10000.0).toString()
            "$cleaned = $formatted"
        }.getOrNull()
    }

    private class SimpleExprParser(private val s: String) {
        private var pos = 0
        fun parse(): Double = expr()
        private fun skip() { while (pos < s.length && s[pos].isWhitespace()) pos++ }
        private fun expr(): Double {
            var v = term()
            while (true) {
                skip()
                v = when {
                    match('+') -> v + term()
                    match('-') -> v - term()
                    else -> return v
                }
            }
        }
        private fun term(): Double {
            var v = factor()
            while (true) {
                skip()
                v = when {
                    match('*') -> v * factor()
                    match('/') -> v / factor()
                    match('%') -> v % factor()
                    else -> return v
                }
            }
        }
        private fun factor(): Double {
            skip()
            if (match('+')) return factor()
            if (match('-')) return -factor()
            var v = if (match('(')) {
                val inner = expr()
                match(')')
                inner
            } else {
                val start = pos
                while (pos < s.length && (s[pos].isDigit() || s[pos] == '.')) pos++
                s.substring(start, pos).toDouble()
            }
            skip()
            if (match('^')) v = v.pow(factor())
            return v
        }
        private fun match(ch: Char): Boolean {
            skip()
            if (pos < s.length && s[pos] == ch) { pos++; return true }
            return false
        }
    }
}
