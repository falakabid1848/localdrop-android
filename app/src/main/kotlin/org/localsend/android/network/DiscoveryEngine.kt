package org.localsend.android.network

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.localsend.android.data.SettingsRepository
import org.localsend.android.protocol.DeviceType
import org.localsend.android.protocol.MulticastDto
import org.localsend.android.protocol.PeerDevice
import org.localsend.android.protocol.RegisterDto
import java.net.DatagramPacket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.util.concurrent.ConcurrentHashMap

class DiscoveryEngine(
    private val context: Context,
    private val settingsRepository: SettingsRepository,
    private val client: LocalSendClient
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val peersMap = ConcurrentHashMap<String, PeerDevice>()

    private val _peers = MutableStateFlow<List<PeerDevice>>(emptyList())
    val peers: StateFlow<List<PeerDevice>> = _peers.asStateFlow()

    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    private var listenerJob: Job? = null
    private var announcerJob: Job? = null
    private var multicastSocket: MulticastSocket? = null
    private var multicastLock: WifiManager.MulticastLock? = null

    fun start() {
        if (listenerJob?.isActive == true) return
        acquireMulticastLock()

        listenerJob = scope.launch {
            runMulticastListener()
        }
        announcerJob = scope.launch {
            // Initial burst
            repeat(3) {
                sendAnnouncement()
                delay(600)
            }
            while (isActive) {
                delay(5_000)
                pruneStalePeers()
                sendAnnouncement()
            }
        }
    }

    fun stop() {
        listenerJob?.cancel()
        announcerJob?.cancel()
        runCatching { multicastSocket?.close() }
        multicastSocket = null
        releaseMulticastLock()
    }

    fun upsertPeer(peer: PeerDevice) {
        val selfFingerprint = settingsRepository.settings.value.fingerprint
        if (peer.fingerprint == selfFingerprint) return
        peersMap[peer.fingerprint] = peer.copy(lastSeenMs = System.currentTimeMillis())
        publishPeers()
    }

    fun refreshNow() {
        scope.launch {
            _isScanning.value = true
            try {
                repeat(2) {
                    sendAnnouncement()
                    delay(300)
                }
            } finally {
                _isScanning.value = false
            }
        }
    }

    suspend fun connectByIp(ip: String, port: Int = 53317): PeerDevice? {
        val cleanIp = ip.trim()
        if (cleanIp.isEmpty()) return null
        val peer = client.probeIp(cleanIp, port, buildSelfRegisterDto())
        if (peer != null) {
            upsertPeer(peer)
        }
        return peer
    }

    fun scanSubnet() {
        if (_isScanning.value) return
        scope.launch {
            _isScanning.value = true
            try {
                sendAnnouncement()
                val localIp = NetworkUtils.getLocalIpAddress()
                val prefix = NetworkUtils.getSubnetPrefix(localIp) ?: return@launch
                val port = settingsRepository.settings.value.port
                val selfDto = buildSelfRegisterDto()
                val semaphore = Semaphore(64)

                coroutineScope {
                    (1..254).map { host ->
                        val candidateIp = "$prefix.$host"
                        async {
                            if (candidateIp == localIp) return@async
                            semaphore.withPermit {
                                val peer = client.probeIp(candidateIp, port, selfDto)
                                if (peer != null) {
                                    upsertPeer(peer)
                                }
                            }
                        }
                    }.awaitAll()
                }
            } finally {
                _isScanning.value = false
            }
        }
    }

    private suspend fun runMulticastListener() {
        try {
            val group = InetAddress.getByName(MULTICAST_GROUP)
            val socket = MulticastSocket(null).apply {
                reuseAddress = true
                bind(InetSocketAddress(MULTICAST_PORT))
            }
            multicastSocket = socket

            // Try joining on the active Wi-Fi interface first, fallback to default joinGroup
            val wifiIntf = findWifiNetworkInterface()
            if (wifiIntf != null) {
                runCatching { socket.joinGroup(InetSocketAddress(group, MULTICAST_PORT), wifiIntf) }
                    .onFailure { @Suppress("DEPRECATION") socket.joinGroup(group) }
            } else {
                @Suppress("DEPRECATION")
                socket.joinGroup(group)
            }

            val buffer = ByteArray(8192)
            while (scope.isActive && !socket.isClosed) {
                val packet = DatagramPacket(buffer, buffer.size)
                socket.receive(packet)
                val senderIp = packet.address?.hostAddress ?: continue
                val payload = String(packet.data, 0, packet.length, Charsets.UTF_8)
                val msg = runCatching { json.decodeFromString<MulticastDto>(payload) }.getOrNull() ?: continue

                val self = settingsRepository.settings.value
                if (msg.fingerprint == self.fingerprint) continue

                val peer = PeerDevice(
                    ip = senderIp,
                    port = msg.port,
                    protocol = msg.protocol,
                    alias = msg.alias,
                    deviceModel = msg.deviceModel,
                    deviceType = msg.deviceType,
                    fingerprint = msg.fingerprint,
                    version = msg.version
                )
                upsertPeer(peer)

                if (msg.announce) {
                    scope.launch {
                        client.register(senderIp, msg.port, msg.protocol, buildSelfRegisterDto())
                    }
                }
            }
        } catch (_: Exception) {
            // Socket closed or network unavailable
        }
    }

    private fun sendAnnouncement() {
        runCatching {
            val self = settingsRepository.settings.value
            val dto = MulticastDto(
                alias = self.alias,
                version = "2.0",
                deviceModel = Build.MODEL,
                deviceType = DeviceType.mobile,
                fingerprint = self.fingerprint,
                port = self.port,
                protocol = self.protocol,
                download = false,
                announce = true
            )
            val bytes = json.encodeToString(dto).toByteArray(Charsets.UTF_8)
            val group = InetAddress.getByName(MULTICAST_GROUP)
            val targets = buildList {
                add(group)
                NetworkUtils.getSubnetPrefix(NetworkUtils.getLocalIpAddress())?.let { prefix ->
                    runCatching { add(InetAddress.getByName("$prefix.255")) }
                }
            }
            val socket = multicastSocket
            for (addr in targets) {
                val packet = DatagramPacket(bytes, bytes.size, addr, MULTICAST_PORT)
                if (socket != null && !socket.isClosed) {
                    runCatching { socket.send(packet) }
                } else {
                    runCatching { MulticastSocket().use { temp -> temp.send(packet) } }
                }
            }
        }
    }

    fun buildSelfRegisterDto(): RegisterDto {
        val self = settingsRepository.settings.value
        return RegisterDto(
            alias = self.alias,
            version = "2.0",
            deviceModel = Build.MODEL,
            deviceType = DeviceType.mobile,
            fingerprint = self.fingerprint,
            port = self.port,
            protocol = self.protocol,
            download = false
        )
    }

    private fun pruneStalePeers() {
        val now = System.currentTimeMillis()
        var changed = false
        peersMap.entries.removeIf { (_, peer) ->
            val expired = now - peer.lastSeenMs > PEER_TTL_MS
            if (expired) changed = true
            expired
        }
        if (changed) publishPeers()
    }

    private fun publishPeers() {
        _peers.value = peersMap.values.sortedBy { it.alias.lowercase() }
    }

    private fun findWifiNetworkInterface(): NetworkInterface? {
        return runCatching {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                .firstOrNull { it.isUp && !it.isLoopback && it.supportsMulticast() && it.name.lowercase().startsWith("wlan") }
        }.getOrNull()
    }

    private fun acquireMulticastLock() {
        runCatching {
            val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            multicastLock = wifiManager?.createMulticastLock("LocalSendMulticastLock")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        }
    }

    private fun releaseMulticastLock() {
        runCatching {
            if (multicastLock?.isHeld == true) {
                multicastLock?.release()
            }
        }
        multicastLock = null
    }

    companion object {
        const val MULTICAST_GROUP = "224.0.0.167"
        const val MULTICAST_PORT = 53317
        private const val PEER_TTL_MS = 45_000L
    }
}
