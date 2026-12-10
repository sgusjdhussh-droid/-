package com.wesal.chat

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.DataInputStream
import java.io.DataOutputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * Zero-cost phone-to-phone transport over Bluetooth Classic (RFCOMM).
 *
 * It needs no Wi-Fi, no data package, no SIM balance and no server: two phones
 * with the app installed and Bluetooth on can exchange signed + encrypted
 * packets. Packets addressed to somebody else are cached and forwarded later
 * (store & forward), so a message can hop through a friend's phone when the
 * recipient is not next to the sender.
 */
class MeshBluetooth(
    private val context: Context,
    private val listener: Listener
) {

    interface Listener {
        fun onPeersChanged(peers: List<MeshPeer>)
        fun onEnvelopes(envelopes: List<MeshEnvelope>)
        fun onAck(ids: List<String>)
        fun onLog(line: String)
    }

    private val serviceUuid: UUID = UUID.fromString(SERVICE_UUID)
    private val main = Handler(Looper.getMainLooper())
    private val links = ConcurrentHashMap<String, Link>()
    private val recentAttempts = ConcurrentHashMap<String, Long>()
    private val peers = ConcurrentHashMap<String, MeshPeer>()

    @Volatile
    private var running = false

    @Volatile
    private var serverSocket: BluetoothServerSocket? = null

    private var acceptThread: Thread? = null
    private var bossThread: Thread? = null
    private var receiverRegistered = false

    val adapter: BluetoothAdapter?
        get() = (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    fun isBluetoothReady(): Boolean = try {
        val ad = adapter
        ad != null && ad.isEnabled
    } catch (_: Throwable) {
        false
    }

    val connectedCount: Int
        get() = links.size

    fun start() {
        if (running) return
        if (!hasScanPermission() || !hasConnectPermission()) {
            listener.onLog("محتاجين صلاحية البلوتوث الأول")
            return
        }
        val ad = adapter
        if (ad == null) {
            listener.onLog("الجهاز ده مفيهوش بلوتوث")
            return
        }
        if (!ad.isEnabled) {
            listener.onLog("شغّل البلوتوث عشان الوضع بدون نت يشتغل")
            return
        }
        running = true
        registerReceiver()
        startServer()
        startBoss()
    }

    fun stop() {
        running = false
        try {
            serverSocket?.close()
        } catch (_: Throwable) {
        }
        serverSocket = null
        links.values.toList().forEach { it.close() }
        links.clear()
        peers.clear()
        stopDiscovery()
        unregisterReceiver()
        publishPeers()
    }

    /** Sends the given packets to every connected phone (relays included). */
    fun push(envelopes: List<MeshEnvelope>) {
        if (envelopes.isEmpty()) return
        val chunkSize = 12
        val chunks = envelopes.chunked(chunkSize)
        val targets = links.values.toList()
        if (targets.isEmpty()) return
        for (chunk in chunks) {
            val arr = JSONArray()
            chunk.forEach { arr.put(it.toJson()) }
            val frame = JSONObject().apply {
                put("t", "env")
                put("l", arr)
            }.toString()
            targets.forEach { it.send(frame) }
        }
    }

    fun sendAck(ids: List<String>) {
        if (ids.isEmpty()) return
        val arr = JSONArray()
        ids.forEach { arr.put(it) }
        val frame = JSONObject().apply {
            put("t", "ack")
            put("ids", arr)
        }.toString()
        links.values.forEach { it.send(frame) }
    }

    // ---------------- server side ----------------

    @SuppressLint("MissingPermission")
    private fun startServer() {
        val ad = adapter ?: return
        try {
            serverSocket = ad.listenUsingInsecureRfcommWithServiceRecord(SERVICE_NAME, serviceUuid)
        } catch (t: Throwable) {
            listener.onLog("تعذر تشغيل مستقبل البلوتوث")
            return
        }
        acceptThread = thread(name = "mesh-accept", isDaemon = true) {
            while (running) {
                val socket: BluetoothSocket? = try {
                    serverSocket?.accept()
                } catch (_: Throwable) {
                    null
                }
                if (socket == null) {
                    if (!running) break
                    try {
                        Thread.sleep(600)
                    } catch (_: Throwable) {
                    }
                    continue
                }
                attach(socket)
            }
        }
    }

    // ---------------- discovery / outgoing connections ----------------

    private fun startBoss() {
        bossThread = thread(name = "mesh-boss", isDaemon = true) {
            while (running) {
                try {
                    val ad = adapter
                    if (ad != null && ad.isEnabled && hasScanPermission()) {
                        tryConnectBonded(ad)
                        if (!ad.isDiscovering) {
                            try {
                                ad.startDiscovery()
                            } catch (_: Throwable) {
                            }
                        }
                    }
                } catch (_: Throwable) {
                }
                try {
                    Thread.sleep(DISCOVERY_PERIOD_MS)
                } catch (_: Throwable) {
                    break
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun tryConnectBonded(ad: BluetoothAdapter) {
        val bonded = try {
            ad.bondedDevices
        } catch (_: Throwable) {
            null
        } ?: return
        bonded.take(6).forEach { tryConnect(it) }
    }

    private fun stopDiscovery() {
        try {
            adapter?.cancelDiscovery()
        } catch (_: Throwable) {
        }
    }

    private fun registerReceiver() {
        if (receiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_FOUND)
            addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
        }
        try {
            ContextCompat.registerReceiver(context, discoveryReceiver, filter, ContextCompat.RECEIVER_EXPORTED)
            receiverRegistered = true
        } catch (_: Throwable) {
        }
    }

    private fun unregisterReceiver() {
        if (!receiverRegistered) return
        try {
            context.unregisterReceiver(discoveryReceiver)
        } catch (_: Throwable) {
        }
        receiverRegistered = false
    }

    private val discoveryReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            when (intent?.action) {
                BluetoothDevice.ACTION_FOUND -> {
                    val device = extractDevice(intent) ?: return
                    tryConnect(device)
                }
                BluetoothAdapter.ACTION_DISCOVERY_FINISHED -> {
                    peers.entries.removeAll { !it.value.connected && System.currentTimeMillis() - it.value.lastSeenMs > PEER_TTL_MS }
                    publishPeers()
                }
                BluetoothAdapter.ACTION_STATE_CHANGED -> {
                    val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1)
                    if (state == BluetoothAdapter.STATE_OFF) {
                        links.values.toList().forEach { it.close() }
                        links.clear()
                        publishPeers()
                    }
                }
            }
        }
    }

    private fun extractDevice(intent: Intent): BluetoothDevice? = try {
        if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE) as? BluetoothDevice
        }
    } catch (_: Throwable) {
        null
    }

    @SuppressLint("MissingPermission")
    private fun tryConnect(device: BluetoothDevice) {
        if (!running) return
        val ad = adapter ?: return
        if (!hasConnectPermission()) return
        val address: String = try {
            device.address.orEmpty()
        } catch (_: Throwable) {
            ""
        }
        if (address.isBlank()) return
        if (links.containsKey(address)) return
        val now = System.currentTimeMillis()
        val last = recentAttempts[address] ?: 0L
        if (now - last < RECONNECT_COOLDOWN_MS) return
        if (recentAttempts.size > 60) recentAttempts.clear()
        recentAttempts[address] = now
        try {
            ad.cancelDiscovery()
        } catch (_: Throwable) {
        }
        thread(name = "mesh-connect", isDaemon = true) {
            val socket = try {
                device.createInsecureRfcommSocketToServiceRecord(serviceUuid)
            } catch (_: Throwable) {
                null
            } ?: return@thread
            try {
                socket.connect()
                attach(socket)
            } catch (_: Throwable) {
                try {
                    socket.close()
                } catch (_: Throwable) {
                }
            }
        }
    }

    // ---------------- one connected phone ----------------

    private fun attach(socket: BluetoothSocket) {
        val address = try {
            socket.remoteDevice?.address.orEmpty()
        } catch (_: Throwable) {
            ""
        }
        if (address.isBlank()) {
            try {
                socket.close()
            } catch (_: Throwable) {
            }
            return
        }
        if (links.containsKey(address)) {
            try {
                socket.close()
            } catch (_: Throwable) {
            }
            return
        }
        val link = Link(address, socket)
        links[address] = link
        link.start()
        publishPeers()
    }

    private inner class Link(private val address: String, private val socket: BluetoothSocket) {

        private val queue = LinkedBlockingQueue<String>()
        private val closed = AtomicBoolean(false)
        private var writer: Thread? = null
        private var reader: Thread? = null

        @Volatile
        private var peerName: String = "جهاز قريب"

        @Volatile
        private var peerHash: String = ""

        @SuppressLint("MissingPermission")
        private fun deviceName(): String = try {
            socket.remoteDevice?.name ?: "جهاز قريب"
        } catch (_: Throwable) {
            "جهاز قريب"
        }

        fun start() {
            peerName = deviceName()
            writer = thread(name = "mesh-tx", isDaemon = true) {
                val out = try {
                    DataOutputStream(socket.outputStream)
                } catch (_: Throwable) {
                    null
                }
                if (out == null) {
                    close()
                    return@thread
                }
                try {
                    sendHello(out)
                    while (!closed.get()) {
                        val frame = queue.poll(1, java.util.concurrent.TimeUnit.SECONDS)
                        if (frame != null) writeFrame(out, frame)
                    }
                } catch (_: Throwable) {
                } finally {
                    close()
                }
            }
            reader = thread(name = "mesh-rx", isDaemon = true) {
                val input = try {
                    DataInputStream(socket.inputStream)
                } catch (_: Throwable) {
                    null
                }
                if (input == null) {
                    close()
                    return@thread
                }
                try {
                    while (!closed.get()) {
                        val length = input.readInt()
                        if (length <= 0 || length > MAX_FRAME_BYTES) break
                        val buffer = ByteArray(length)
                        input.readFully(buffer)
                        handleFrame(String(buffer, Charsets.UTF_8))
                    }
                } catch (_: Throwable) {
                } finally {
                    close()
                }
            }
        }

        private fun sendHello(out: DataOutputStream) {
            val store = LocalStore(context)
            val frame = JSONObject().apply {
                put("t", "hi")
                put("n", store.getDisplayName().ifBlank { "مستخدم وصال" })
                put("h", store.getMyPhoneHash())
                put("v", MeshProtocol.VERSION)
            }.toString()
            writeFrame(out, frame)
        }

        private fun handleFrame(raw: String) {
            val json = try {
                JSONObject(raw)
            } catch (_: Throwable) {
                return
            }
            when (json.optString("t", "")) {
                "hi" -> {
                    peerName = json.optString("n", "جهاز قريب").ifBlank { "جهاز قريب" }
                    peerHash = json.optString("h", "")
                    if (peerHash.isNotBlank()) MeshStore(context).setLastPeerName(peerHash, peerName)
                    peers[address] = MeshPeer(
                        name = peerName,
                        address = address,
                        connected = true,
                        lastSeenMs = System.currentTimeMillis()
                    )
                    publishPeers()
                    listener.onLog("اتوصلنا بجهاز: $peerName")
                }
                "env" -> {
                    val arr = json.optJSONArray("l") ?: return
                    val list = ArrayList<MeshEnvelope>(arr.length())
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val env = MeshEnvelope.fromJson(o) ?: continue
                        list.add(env)
                    }
                    if (list.isNotEmpty()) listener.onEnvelopes(list)
                }
                "ack" -> {
                    val arr = json.optJSONArray("ids") ?: return
                    val ids = ArrayList<String>(arr.length())
                    for (i in 0 until arr.length()) {
                        val id = arr.optString(i, "")
                        if (id.isNotBlank()) ids.add(id)
                    }
                    if (ids.isNotEmpty()) listener.onAck(ids)
                }
            }
        }

        fun send(frame: String) {
            if (closed.get()) return
            queue.offer(frame)
        }

        fun close() {
            if (!closed.compareAndSet(false, true)) return
            try {
                socket.close()
            } catch (_: Throwable) {
            }
            links.remove(address)
            main.post {
                peers[address] = MeshPeer(
                    name = peerName,
                    address = address,
                    connected = false,
                    lastSeenMs = System.currentTimeMillis()
                )
                publishPeers()
            }
        }
    }

    private fun writeFrame(out: DataOutputStream, frame: String) {
        val bytes = frame.toByteArray(Charsets.UTF_8)
        if (bytes.size > MAX_FRAME_BYTES) return
        synchronized(out) {
            out.writeInt(bytes.size)
            out.write(bytes)
            out.flush()
        }
    }

    private fun publishPeers() {
        val snapshot = peers.values
            .sortedWith(compareByDescending<MeshPeer> { it.connected }.thenByDescending { it.lastSeenMs })
            .take(8)
        main.post { listener.onPeersChanged(snapshot) }
    }

    // ---------------- permissions ----------------

    fun hasScanPermission(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_SCAN) ==
                PackageManager.PERMISSION_GRANTED
        }
        return ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
    }

    fun hasConnectPermission(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) ==
                PackageManager.PERMISSION_GRANTED
        }
        return true
    }

    companion object {
        const val SERVICE_NAME = "WesalOfflineMesh"
        /** Same UUID must be used by both phones. */
        const val SERVICE_UUID = "7d9c5b2e-3a4f-4c19-9c8d-2f6a1e5b8c31"
        private const val MAX_FRAME_BYTES = 96_000
        private const val DISCOVERY_PERIOD_MS = 45_000L
        private const val RECONNECT_COOLDOWN_MS = 40_000L
        private const val PEER_TTL_MS = 10 * 60_000L
    }
}
