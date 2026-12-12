package com.example.network.discovery

import android.content.Context
import android.net.wifi.WifiManager
import com.example.core.common.DiagnosticLogger
import com.example.core.model.DiscoveredParty
import com.example.core.model.PartyRoom
import com.example.network.protocol.PartyProtocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException

class PartyDiscoveryManager(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var broadcastJob: Job? = null
    private var listenJob: Job? = null
    private var multicastLock: WifiManager.MulticastLock? = null

    private val _discoveredParties = MutableStateFlow<List<DiscoveredParty>>(emptyList())
    val discoveredParties: StateFlow<List<DiscoveredParty>> = _discoveredParties.asStateFlow()

    fun startBroadcasting(roomProvider: () -> PartyRoom?, clientCountProvider: () -> Int) {
        stopBroadcasting()
        broadcastJob = scope.launch {
            var socket: DatagramSocket? = null
            try {
                socket = DatagramSocket().apply { broadcast = true }
                DiagnosticLogger.info("Discovery", "Host UDP discovery beacon active on port ${PartyProtocol.DEFAULT_DISCOVERY_PORT}")
                while (isActive) {
                    val room = roomProvider()
                    if (room != null) {
                        val payload = JSONObject().apply {
                            put("type", PartyProtocol.TYPE_DISCOVERY_BEACON)
                            put("roomCode", room.roomCode)
                            put("roomName", room.roomName)
                            put("hostName", room.hostName)
                            put("hostIp", room.hostIp)
                            put("controlPort", room.controlPort)
                            put("streamPort", room.streamPort)
                            put("udpSyncPort", room.udpSyncPort)
                            put("clients", clientCountProvider())
                        }.toString().toByteArray(Charsets.UTF_8)

                        val targets = buildSet {
                            add("255.255.255.255")
                            if (room.hostIp != "127.0.0.1") {
                                add(computeSubnetBroadcast(room.hostIp))
                            }
                            addAll(collectInterfaceBroadcastAddresses())
                        }

                        for (targetIp in targets) {
                            runCatching {
                                val packet = DatagramPacket(
                                    payload,
                                    payload.size,
                                    InetAddress.getByName(targetIp),
                                    PartyProtocol.DEFAULT_DISCOVERY_PORT
                                )
                                socket.send(packet)
                            }
                        }
                    }
                    delay(1800L)
                }
            } catch (e: Exception) {
                DiagnosticLogger.warn("Discovery", "Beacon stopped: ${e.message}")
            } finally {
                runCatching { socket?.close() }
            }
        }
    }

    fun stopBroadcasting() {
        broadcastJob?.cancel()
        broadcastJob = null
    }

    fun startListening() {
        if (listenJob?.isActive == true) return
        acquireMulticastLock()
        listenJob = scope.launch {
            var socket: DatagramSocket? = null
            val seen = LinkedHashMap<String, DiscoveredParty>()
            try {
                socket = DatagramSocket(null).apply {
                    reuseAddress = true
                    bind(InetSocketAddress(PartyProtocol.DEFAULT_DISCOVERY_PORT))
                    soTimeout = 1500
                }
                val buffer = ByteArray(2048)
                DiagnosticLogger.info("Discovery", "Listening for local SyncParty beacons…")
                while (isActive) {
                    try {
                        val packet = DatagramPacket(buffer, buffer.size)
                        socket.receive(packet)
                        val raw = String(packet.data, 0, packet.length, Charsets.UTF_8)
                        val json = PartyProtocol.validateControlMessage(raw)
                        if (json != null && json.optString("type") == PartyProtocol.TYPE_DISCOVERY_BEACON) {
                            val code = json.optString("roomCode")
                            val reportedIp = json.optString("hostIp").trim()
                            val senderIp = packet.address?.hostAddress?.trim().orEmpty()
                            val hostIp = if (senderIp.isNotBlank() && senderIp != "127.0.0.1") {
                                senderIp
                            } else {
                                reportedIp
                            }
                            if (PartyProtocol.isValidRoomCode(code) && hostIp.isNotBlank() && hostIp != "127.0.0.1") {
                                seen[code] = DiscoveredParty(
                                    roomCode = code,
                                    roomName = json.optString("roomName", "SyncParty Room"),
                                    hostName = json.optString("hostName", "Host"),
                                    hostIp = hostIp,
                                    controlPort = json.optInt("controlPort", PartyProtocol.DEFAULT_CONTROL_PORT),
                                    streamPort = json.optInt("streamPort", PartyProtocol.DEFAULT_STREAM_PORT),
                                    udpSyncPort = json.optInt("udpSyncPort", PartyProtocol.DEFAULT_UDP_SYNC_PORT),
                                    connectedCount = json.optInt("clients", 0),
                                    lastSeenMs = System.currentTimeMillis()
                                )
                            }
                        }
                    } catch (_: SocketTimeoutException) {
                        // Periodic prune tick
                    }
                    val now = System.currentTimeMillis()
                    seen.entries.removeAll { now - it.value.lastSeenMs > 7000L }
                    _discoveredParties.value = seen.values.sortedByDescending { it.lastSeenMs }
                }
            } catch (e: Exception) {
                DiagnosticLogger.warn("Discovery", "Discovery listener ended: ${e.message}")
            } finally {
                runCatching { socket?.close() }
                releaseMulticastLock()
            }
        }
    }

    fun stopListening() {
        listenJob?.cancel()
        listenJob = null
        releaseMulticastLock()
    }

    private fun computeSubnetBroadcast(ip: String): String {
        val parts = ip.split('.')
        return if (parts.size == 4) "${parts[0]}.${parts[1]}.${parts[2]}.255" else "255.255.255.255"
    }

    private fun collectInterfaceBroadcastAddresses(): List<String> {
        return runCatching {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                .filter { it.isUp && !it.isLoopback }
                .flatMap { nif ->
                    nif.interfaceAddresses.mapNotNull { ia ->
                        ia.broadcast?.hostAddress?.takeIf { it != "127.0.0.1" && !it.contains(':') }
                    }
                }
                .distinct()
        }.getOrDefault(emptyList())
    }

    private fun acquireMulticastLock() {
        runCatching {
            val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            if (multicastLock == null) {
                multicastLock = wm.createMulticastLock("syncparty_discovery_lock").apply {
                    setReferenceCounted(false)
                }
            }
            if (multicastLock?.isHeld == false) {
                multicastLock?.acquire()
            }
        }
    }

    private fun releaseMulticastLock() {
        runCatching {
            if (multicastLock?.isHeld == true) {
                multicastLock?.release()
            }
        }
    }
}
