package com.wayncyper.chat

import android.annotation.SuppressLint
import android.bluetooth.*
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import androidx.compose.runtime.mutableStateListOf
import androidx.core.content.ContextCompat
import java.util.UUID

/** Classic Bluetooth (RFCOMM). Discovers & connects seamlessly with WAYNCYPER online tracking. */
@SuppressLint("MissingPermission")
object BtTransport {
    private val APP_UUID: UUID = UUID.fromString("8f1c6a52-3b7e-4c1d-9a55-5e0a7c11d001")
    val found = mutableStateListOf<BluetoothDevice>()
    private var server: BluetoothServerSocket? = null
    private var receiver: BroadcastReceiver? = null
    private var receiverRegistered = false
    private var appCtx: Context? = null

    private fun adapter(c: Context): BluetoothAdapter? =
        c.getSystemService(BluetoothManager::class.java)?.adapter

    fun isEnabled(c: Context): Boolean = runCatching { adapter(c)?.isEnabled == true }.getOrDefault(false)

    fun paired(c: Context): List<BluetoothDevice> =
        runCatching { adapter(c)?.bondedDevices?.toList() }.getOrNull() ?: emptyList()

    fun listen(c: Context) {
        appCtx = c.applicationContext
        val a = adapter(c) ?: return
        if (!runCatching { a.isEnabled }.getOrDefault(false)) return
        runCatching { server?.close() }
        Thread {
            try {
                val s = a.listenUsingRfcommWithServiceRecord("WAYNCYPER", APP_UUID)
                server = s
                while (true) {
                    val sock = s.accept()
                    ChatManager.attach(wrap(sock, "bt:${sock.remoteDevice.address}", false))
                }
            } catch (_: Exception) { }
        }.start()
    }

    fun connectBlocking(c: Context, mac: String): Boolean {
        return try {
            val a = adapter(c) ?: return false
            runCatching { a.cancelDiscovery() }
            val s = a.getRemoteDevice(mac).createRfcommSocketToServiceRecord(APP_UUID)
            s.connect()
            ChatManager.attach(wrap(s, "bt:$mac", true))
            true
        } catch (e: Exception) {
            ChatManager.status("Bluetooth: could not connect (ensure Bluetooth is on & WAYNCYPER is open)")
            false
        }
    }

    fun scan(c: Context) {
        appCtx = c.applicationContext
        val a = adapter(c) ?: return
        if (!runCatching { a.isEnabled }.getOrDefault(false)) return
        found.clear()
        if (!receiverRegistered) {
            val r = object : BroadcastReceiver() {
                override fun onReceive(ctx: Context, i: Intent) {
                    val d: BluetoothDevice? = if (Build.VERSION.SDK_INT >= 33)
                        i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                    else @Suppress("DEPRECATION") i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                    if (d != null && found.none { it.address == d.address }) found.add(d)
                }
            }
            receiver = r
            runCatching {
                ContextCompat.registerReceiver(
                    c.applicationContext, r, IntentFilter(BluetoothDevice.ACTION_FOUND), ContextCompat.RECEIVER_EXPORTED
                )
                receiverRegistered = true
            }
        }
        runCatching {
            a.cancelDiscovery()
            a.startDiscovery()
        }
    }

    /** Gently probes paired Bluetooth devices once when idle so WAYNCYPER peers auto-connect & show Online. */
    fun probePairedIfIdle(c: Context) {
        if (!Prefs.autoConnectNearby || ChatManager.connected || ChatManager.isHub) return
        val a = adapter(c) ?: return
        if (!runCatching { a.isEnabled }.getOrDefault(false)) return
        Thread {
            for (d in paired(c)) {
                if (ChatManager.connected) break
                val mac = d.address ?: continue
                if (!ChatManager.canAutoProbe("bt:$mac")) continue
                runCatching {
                    val s = a.getRemoteDevice(mac).createRfcommSocketToServiceRecord(APP_UUID)
                    s.connect()
                    ChatManager.attach(wrap(s, "bt:$mac", true))
                    return@Thread
                }
            }
        }.start()
    }

    fun stop() {
        runCatching { server?.close() }
        server = null
        appCtx?.let { ctx ->
            runCatching { adapter(ctx)?.cancelDiscovery() }
            if (receiverRegistered) {
                receiver?.let { r -> runCatching { ctx.unregisterReceiver(r) } }
                receiverRegistered = false
                receiver = null
            }
        }
    }

    private fun wrap(s: BluetoothSocket, addr: String, outgoing: Boolean) =
        Link(s.inputStream, s.outputStream, s, "Bluetooth", addr, outgoing)
}
