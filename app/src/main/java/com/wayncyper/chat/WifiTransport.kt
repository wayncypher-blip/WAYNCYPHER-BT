package com.wayncyper.chat

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors

/**
 * TCP + mDNS (NSD) + UDP LAN Presence Beacon (port 8989).
 * Automatically detects every phone running WAYNCYPER on the same Wi-Fi/hotspot and marks them Online.
 */
object WifiTransport {
    private const val PORT = 8988
    private const val BEACON_PORT = 8989
    private const val TYPE = "_wayncyper._tcp."
    private val main = Handler(Looper.getMainLooper())
    private val resolveExec = Executors.newSingleThreadExecutor()
    private var server: ServerSocket? = null
    private var beaconSock: DatagramSocket? = null
    @Volatile private var beaconRunning = false
    private var nsd: NsdManager? = null
    private var regL: NsdManager.RegistrationListener? = null
    private var discL: NsdManager.DiscoveryListener? = null
    @Volatile private var resolving = false

    val found = mutableStateListOf<NsdServiceInfo>()
    val onlinePeers = mutableStateListOf<OnlinePeer>()
    var myIp by mutableStateOf("")
    var gateway by mutableStateOf<String?>(null)

    fun nameOf(s: NsdServiceInfo): String = s.serviceName.removePrefix("WAYNCYPER-").drop(9).ifBlank { "Phone" }

    fun host(c: Context) {
        val m = c.applicationContext.getSystemService(NsdManager::class.java)
        nsd = m
        runCatching { server?.close() }
        regL?.let { runCatching { m.unregisterService(it) } }
        myIp = localIp()
        gateway = gatewayIp(c)
        Thread {
            try {
                val s = ServerSocket(PORT)
                server = s
                while (true) {
                    val sock = s.accept()
                    ChatManager.attach(wrap(sock, false))
                }
            } catch (_: Exception) { }
        }.start()

        startBeacon(c.applicationContext)

        val info = NsdServiceInfo().apply {
            serviceName = "WAYNCYPER-${ChatManager.myId.take(8)}-${ChatManager.myName.take(30)}"
            serviceType = TYPE
            port = PORT
        }
        val l = object : NsdManager.RegistrationListener {
            override fun onRegistrationFailed(s: NsdServiceInfo, e: Int) {}
            override fun onUnregistrationFailed(s: NsdServiceInfo, e: Int) {}
            override fun onServiceRegistered(s: NsdServiceInfo) {}
            override fun onServiceUnregistered(s: NsdServiceInfo) {}
        }
        regL = l
        runCatching { m.registerService(info, NsdManager.PROTOCOL_DNS_SD, l) }
    }

    private fun startBeacon(c: Context) {
        if (beaconRunning) return
        beaconRunning = true
        // Listener thread: receives presence beacons from all WAYNCYPER phones on same Wi-Fi/hotspot
        Thread {
            try {
                val s = DatagramSocket(null).apply {
                    reuseAddress = true
                    broadcast = true
                    bind(InetSocketAddress(BEACON_PORT))
                }
                beaconSock = s
                val buf = ByteArray(1024)
                while (beaconRunning) {
                    val p = DatagramPacket(buf, buf.size)
                    s.receive(p)
                    val raw = String(p.data, 0, p.length, Charsets.UTF_8)
                    val j = runCatching { JSONObject(raw) }.getOrNull() ?: continue
                    val id = j.optString("id")
                    if (id.isEmpty() || id == ChatManager.myId) continue
                    val name = j.optString("name", "Phone")
                    val ip = p.address?.hostAddress ?: continue
                    val now = System.currentTimeMillis()
                    main.post {
                        val idx = onlinePeers.indexOfFirst { it.id == id }
                        val item = OnlinePeer(id, name, "wifi:$ip", "Wi‑Fi", now)
                        if (idx >= 0) onlinePeers[idx] = item else onlinePeers.add(item)
                        ChatManager.markPeerOnline(id, name, "wifi:$ip", "Wi‑Fi")
                    }
                    if (Prefs.autoConnectNearby && !ChatManager.connected && !ChatManager.isHub) {
                        ChatManager.autoConnectIfIdle("wifi:$ip", id)
                    }
                }
            } catch (_: Exception) {
            } finally {
                beaconRunning = false
            }
        }.start()

        // Broadcaster thread: announces our presence every 3.5s & expires offline peers (>12s)
        Thread {
            while (beaconRunning) {
                runCatching {
                    val payload = JSONObject()
                        .put("id", ChatManager.myId)
                        .put("name", ChatManager.myName)
                        .put("port", PORT)
                        .toString()
                        .toByteArray(Charsets.UTF_8)
                    val targets = HashSet<InetAddress>()
                    runCatching { targets.add(InetAddress.getByName("255.255.255.255")) }
                    NetworkInterface.getNetworkInterfaces().toList().forEach { ni ->
                        if (runCatching { ni.isUp && !ni.isLoopback }.getOrDefault(false)) {
                            ni.interfaceAddresses.forEach { ia -> ia.broadcast?.let { targets.add(it) } }
                        }
                    }
                    val sock = beaconSock
                    if (sock != null && !sock.isClosed) {
                        targets.forEach { addr ->
                            runCatching { sock.send(DatagramPacket(payload, payload.size, addr, BEACON_PORT)) }
                        }
                    }
                }
                val cutoff = System.currentTimeMillis() - 12_000L
                main.post {
                    val expired = onlinePeers.filter { it.lastSeen < cutoff }
                    if (expired.isNotEmpty()) {
                        onlinePeers.removeAll(expired)
                        expired.forEach { ChatManager.unmarkPeerOnline(it.id) }
                    }
                }
                runCatching { Thread.sleep(3500) }
            }
        }.start()
    }

    fun discover(c: Context) {
        val m = c.applicationContext.getSystemService(NsdManager::class.java)
        nsd = m
        discL?.let { runCatching { m.stopServiceDiscovery(it) } }
        found.clear()
        myIp = localIp()
        gateway = gatewayIp(c)
        val l = object : NsdManager.DiscoveryListener {
            override fun onStartDiscoveryFailed(t: String, e: Int) {}
            override fun onStopDiscoveryFailed(t: String, e: Int) {}
            override fun onDiscoveryStarted(t: String) {}
            override fun onDiscoveryStopped(t: String) {}
            override fun onServiceFound(s: NsdServiceInfo) {
                if (s.serviceName.contains(ChatManager.myId.take(8))) return
                main.post { if (found.none { it.serviceName == s.serviceName }) found.add(s) }
            }
            override fun onServiceLost(s: NsdServiceInfo) {
                main.post { found.removeAll { it.serviceName == s.serviceName } }
            }
        }
        discL = l
        runCatching { m.discoverServices(TYPE, NsdManager.PROTOCOL_DNS_SD, l) }
    }

    fun connectService(c: Context, s: NsdServiceInfo) {
        if (resolving) return
        resolving = true
        ChatManager.status("Resolving…")
        val m = c.applicationContext.getSystemService(NsdManager::class.java)
        if (Build.VERSION.SDK_INT >= 34) {
            var cbRef: NsdManager.ServiceInfoCallback? = null
            val cb = object : NsdManager.ServiceInfoCallback {
                override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {
                    resolving = false
                    ChatManager.status("Could not reach that phone, try again")
                }
                override fun onServiceUpdated(serviceInfo: NsdServiceInfo) {
                    val host = serviceInfo.hostAddresses.firstOrNull { it is Inet4Address }?.hostAddress
                        ?: serviceInfo.hostAddresses.firstOrNull()?.hostAddress
                    if (host != null) {
                        resolving = false
                        cbRef?.let { runCatching { m.unregisterServiceInfoCallback(it) } }
                        ChatManager.connectAddr(c, "wifi:$host")
                    }
                }
                override fun onServiceLost() {}
                override fun onServiceInfoCallbackUnregistered() { resolving = false }
            }
            cbRef = cb
            runCatching { m.registerServiceInfoCallback(s, resolveExec, cb) }.onFailure { resolving = false }
            main.postDelayed({
                if (resolving) {
                    resolving = false
                    runCatching { m.unregisterServiceInfoCallback(cb) }
                    ChatManager.status("Wi‑Fi resolve timed out, try again")
                }
            }, 6000)
        } else {
            @Suppress("DEPRECATION")
            m.resolveService(s, object : NsdManager.ResolveListener {
                override fun onResolveFailed(i: NsdServiceInfo, e: Int) {
                    resolving = false
                    ChatManager.status("Could not reach that phone, try again")
                }
                override fun onServiceResolved(i: NsdServiceInfo) {
                    resolving = false
                    @Suppress("DEPRECATION")
                    i.host?.hostAddress?.let { ChatManager.connectAddr(c, "wifi:$it") }
                }
            })
        }
    }

    fun connectBlocking(ip: String): Boolean = try {
        val sock = Socket()
        sock.connect(InetSocketAddress(ip.trim(), PORT), 5000)
        ChatManager.attach(wrap(sock, true))
        true
    } catch (e: Exception) {
        ChatManager.status("Wi‑Fi: could not connect to $ip")
        false
    }

    fun stop() {
        beaconRunning = false
        runCatching { beaconSock?.close() }
        beaconSock = null
        runCatching { server?.close() }
        val m = nsd
        if (m != null) {
            regL?.let { runCatching { m.unregisterService(it) } }
            discL?.let { runCatching { m.stopServiceDiscovery(it) } }
        }
    }

    private fun wrap(s: Socket, outgoing: Boolean): Link {
        s.tcpNoDelay = true
        return Link(s.getInputStream(), s.getOutputStream(), s, "Wi‑Fi", "wifi:${s.inetAddress?.hostAddress ?: ""}", outgoing)
    }

    @Suppress("DEPRECATION")
    private fun gatewayIp(c: Context): String? {
        val g = (c.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager)?.dhcpInfo?.gateway ?: 0
        if (g == 0) return null
        return "${g and 0xff}.${(g shr 8) and 0xff}.${(g shr 16) and 0xff}.${(g shr 24) and 0xff}"
    }

    private fun localIp(): String = runCatching {
        val candidates = NetworkInterface.getNetworkInterfaces().toList()
            .filter { runCatching { it.isUp && !it.isLoopback }.getOrDefault(false) }
            .flatMap { iface ->
                val name = iface.name.lowercase()
                val score = when {
                    name.startsWith("wlan") || name.startsWith("ap") || name.startsWith("swlan") -> 0
                    name.startsWith("eth") -> 1
                    name.startsWith("tun") || name.startsWith("ppp") || name.startsWith("rmnet") -> 10
                    else -> 3
                }
                iface.inetAddresses.toList()
                    .filter { !it.isLoopbackAddress && it is Inet4Address && it.isSiteLocalAddress }
                    .map { score to it.hostAddress }
            }
        candidates.minByOrNull { it.first }?.second
    }.getOrNull() ?: "unknown"
}
