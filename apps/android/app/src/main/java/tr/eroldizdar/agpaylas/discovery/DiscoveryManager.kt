package tr.eroldizdar.agpaylas.discovery

import android.content.Context
import android.net.wifi.WifiManager
import org.json.JSONObject
import tr.eroldizdar.agpaylas.data.PeerInfo
import tr.eroldizdar.agpaylas.data.SettingsStore
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

class DiscoveryManager(
    private val context: Context,
    private val store: SettingsStore,
    private val onPeersChanged: (List<PeerInfo>) -> Unit
) {
    private val peers = ConcurrentHashMap<String, PeerInfo>()
    private var multicastLock: WifiManager.MulticastLock? = null
    private var listenSocket: DatagramSocket? = null
    private var scheduler: ScheduledExecutorService? = null
    @Volatile private var running = false

    init {
        store.loadKnownPeers().forEach { peers[it.id] = it }
    }

    fun localBeaconJson(): String = JSONObject()
        .put("app", "agpaylas")
        .put("proto", SettingsStore.PROTO_VERSION)
        .put("id", store.deviceId)
        .put("name", store.deviceName)
        .put("platform", store.platform)
        .put("httpPort", store.httpPort)
        .put("shareLabel", store.sharedLabel)
        .put("accessMode", store.accessMode)
        .put("version", SettingsStore.APP_VERSION)
        .toString()

    fun start(listen: Boolean = true) {
        if (running) return
        running = true
        if (listen) {
            try {
                val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                multicastLock = wm?.createMulticastLock("AgPaylasLock")?.apply {
                    setReferenceCounted(false)
                    acquire()
                }
            } catch (_: Exception) {}

            Thread({ listenLoop() }, "AgPaylas-UDP-Listen").start()
        }
        scheduler = Executors.newSingleThreadScheduledExecutor().apply {
            scheduleAtFixedRate({ sendBeacon() }, 0, 2, TimeUnit.SECONDS)
        }
    }

    fun stop() {
        running = false
        try { listenSocket?.close() } catch (_: Exception) {}
        scheduler?.shutdownNow()
        scheduler = null
        try {
            if (multicastLock?.isHeld == true) multicastLock?.release()
        } catch (_: Exception) {}
    }

    fun registerPeer(peer: PeerInfo) {
        if (peer.id.isBlank() || peer.id == store.deviceId) return
        val prev = peers[peer.id]
        peers[peer.id] = peer
        if (prev == null || prev.name != peer.name || prev.host != peer.host || prev.httpPort != peer.httpPort) {
            store.saveKnownPeers(peers.values.toList())
        }
        onPeersChanged(listPeers())
    }

    fun removePeer(id: String) {
        peers.remove(id)
        store.saveKnownPeers(peers.values.toList())
        onPeersChanged(listPeers())
    }

    fun listPeers(): List<PeerInfo> {
        val now = System.currentTimeMillis()
        return peers.values
            .map { it.copy(online = (now - it.lastSeenMs) <= 12_000L) }
            .sortedWith(compareByDescending<PeerInfo> { it.online }.thenBy { it.name.lowercase() })
    }

    private fun listenLoop() {
        try {
            val sock = DatagramSocket(SettingsStore.DISCOVERY_PORT, InetAddress.getByName("0.0.0.0")).apply {
                broadcast = true
                reuseAddress = true
            }
            listenSocket = sock
            val buf = ByteArray(4096)
            while (running) {
                val pkt = DatagramPacket(buf, buf.size)
                sock.receive(pkt)
                val text = String(pkt.data, 0, pkt.length, Charsets.UTF_8)
                try {
                    val o = JSONObject(text)
                    if (o.optString("app") != "agpaylas") continue
                    val id = o.optString("id")
                    if (id.isBlank() || id == store.deviceId) continue
                    val peer = PeerInfo(
                        id = id,
                        name = o.optString("name", "Device"),
                        platform = o.optString("platform", "other"),
                        host = pkt.address.hostAddress ?: continue,
                        httpPort = o.optInt("httpPort", SettingsStore.DEFAULT_HTTP_PORT),
                        shareLabel = o.optString("shareLabel", "Shared"),
                        accessMode = o.optString("accessMode", SettingsStore.MODE_FULL),
                        version = o.optString("version", "1.0.0"),
                        lastSeenMs = System.currentTimeMillis(),
                        online = true
                    )
                    registerPeer(peer)
                } catch (_: Exception) {}
            }
        } catch (_: Exception) {}
    }

    private fun sendBeacon() {
        try {
            val bytes = localBeaconJson().toByteArray(Charsets.UTF_8)
            DatagramSocket().use { sock ->
                sock.broadcast = true
                val bcast = InetAddress.getByName("255.255.255.255")
                sock.send(DatagramPacket(bytes, bytes.size, bcast, SettingsStore.DISCOVERY_PORT))
                NetworkInterface.getNetworkInterfaces()?.toList()?.forEach { nif ->
                    if (!nif.isUp || nif.isLoopback) return@forEach
                    nif.interfaceAddresses?.forEach { ia ->
                        val addr = ia.broadcast ?: return@forEach
                        try {
                            sock.send(DatagramPacket(bytes, bytes.size, addr, SettingsStore.DISCOVERY_PORT))
                        } catch (_: Exception) {}
                    }
                }
            }
        } catch (_: Exception) {}
    }

    companion object {
        fun localIpv4(): String {
            try {
                NetworkInterface.getNetworkInterfaces()?.toList()?.forEach { nif ->
                    if (!nif.isUp || nif.isLoopback) return@forEach
                    nif.inetAddresses?.toList()?.forEach { addr ->
                        if (addr is Inet4Address && !addr.isLoopbackAddress) {
                            return addr.hostAddress ?: ""
                        }
                    }
                }
            } catch (_: Exception) {}
            return "127.0.0.1"
        }
    }
}
