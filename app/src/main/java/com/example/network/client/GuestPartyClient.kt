package com.example.network.client

import android.net.Network
import android.os.SystemClock
import com.example.core.common.DiagnosticLogger
import com.example.core.model.Track
import com.example.network.protocol.PartyProtocol
import com.example.sync.ClockSyncEngine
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
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

sealed class GuestConnectionState {
    data object Disconnected : GuestConnectionState()
    data class Connecting(val hostIp: String) : GuestConnectionState()
    data class WaitingApproval(val roomName: String, val hostName: String) : GuestConnectionState()
    data class Connected(
        val roomCode: String,
        val roomName: String,
        val hostName: String,
        val hostIp: String,
        val streamPort: Int,
        val udpSyncPort: Int,
        val sessionToken: String
    ) : GuestConnectionState()
    data class Error(val message: String) : GuestConnectionState()
}

data class RemoteSyncCommand(
    val track: Track,
    val streamUrl: String,
    val anchorPositionMs: Long,
    val scheduledHostTimeMs: Long,
    val isPlaying: Boolean
)

class GuestPartyClient(
    private val clockSyncEngine: ClockSyncEngine,
    private val wifiNetworkProvider: () -> Network? = { null }
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val deviceId: String = UUID.randomUUID().toString().take(12)

    private var connectionJob: Job? = null
    private var udpClockJob: Job? = null
    private var heartbeatJob: Job? = null

    @Volatile
    private var socket: Socket? = null

    @Volatile
    private var writer: BufferedWriter? = null

    @Volatile
    private var shouldReconnect: Boolean = false

    private val _connectionState = MutableStateFlow<GuestConnectionState>(GuestConnectionState.Disconnected)
    val connectionState: StateFlow<GuestConnectionState> = _connectionState.asStateFlow()

    private val _packetsReceived = AtomicLong(0L)
    val packetsReceivedCount: Long get() = _packetsReceived.get()

    private var onMessageReceivedCallback: ((JSONObject, GuestConnectionState.Connected) -> Unit)? = null
    private var onSyncCommand: ((RemoteSyncCommand) -> Unit)? = null
    private var onMasterVolumeCommand: ((Float) -> Unit)? = null
    private var onStopCommand: (() -> Unit)? = null

    fun setOnMessageReceived(listener: (JSONObject, GuestConnectionState.Connected) -> Unit) {
        onMessageReceivedCallback = listener
    }

    fun setCallbacks(
        onSync: (RemoteSyncCommand) -> Unit,
        onMasterVolume: (Float) -> Unit,
        onStop: () -> Unit
    ) {
        onSyncCommand = onSync
        onMasterVolumeCommand = onMasterVolume
        onStopCommand = onStop
    }

    fun connect(
        hostIp: String,
        controlPort: Int,
        roomCode: String,
        sessionToken: String,
        deviceName: String,
        autoReconnect: Boolean,
        fallbackHostIps: List<String> = emptyList()
    ) {
        disconnect()
        shouldReconnect = autoReconnect
        clockSyncEngine.reset()

        val candidates = resolveCandidateHostIps(hostIp, fallbackHostIps)
        if (candidates.isEmpty() || (candidates.size == 1 && candidates.first() == "127.0.0.1")) {
            _connectionState.value = GuestConnectionState.Error(
                "Host Hotspot/Wi-Fi IP not detected (127.0.0.1). Turn ON Hotspot on the Host phone or connect both phones to the same Wi-Fi."
            )
            return
        }

        connectionJob = scope.launch {
            var attempt = 0
            while (isActive) {
                attempt++
                val wifiNetwork = runCatching { wifiNetworkProvider() }.getOrNull()
                var authRejected = false
                var lastConnectError: String? = null
                var connectedSock: Socket? = null
                var resolvedHostIp: String = candidates.first()

                for (candidateIp in candidates) {
                    if (!isActive) break
                    _connectionState.value = GuestConnectionState.Connecting(candidateIp)
                    DiagnosticLogger.info(
                        "GuestClient",
                        "Connecting to $candidateIp:$controlPort (Room $roomCode, attempt $attempt, wifiBound=${wifiNetwork != null})…"
                    )
                    try {
                        val sock = wifiNetwork?.socketFactory?.createSocket() ?: Socket()
                        sock.tcpNoDelay = true
                        sock.keepAlive = true
                        sock.connect(InetSocketAddress(candidateIp, controlPort), 3800)
                        sock.soTimeout = 60_000
                        connectedSock = sock
                        resolvedHostIp = candidateIp
                        break
                    } catch (e: Exception) {
                        lastConnectError = e.message
                        DiagnosticLogger.warn("GuestClient", "Attempt to $candidateIp:$controlPort failed: ${e.message}")
                    }
                }

                if (connectedSock == null) {
                    val willRetry = shouldReconnect && attempt < MAX_RECONNECT_ATTEMPTS
                    if (!willRetry) {
                        val triedList = candidates.joinToString(", ")
                        _connectionState.value = GuestConnectionState.Error(
                            "Could not reach Host ($triedList). Make sure this phone is connected to the Host's Hotspot or same Wi-Fi" +
                                if (!lastConnectError.isNullOrBlank()) " ($lastConnectError)." else "."
                        )
                        onStopCommand?.invoke()
                    }
                } else {
                    try {
                        socket = connectedSock
                        val reader = BufferedReader(InputStreamReader(connectedSock.getInputStream(), Charsets.UTF_8))
                        val out = BufferedWriter(OutputStreamWriter(connectedSock.getOutputStream(), Charsets.UTF_8))
                        writer = out

                        val hello = PartyProtocol.encodeHello(roomCode, sessionToken, deviceId, deviceName)
                        sendLine(hello)

                        while (isActive && !connectedSock.isClosed) {
                            val line = reader.readLine() ?: break
                            _packetsReceived.incrementAndGet()
                            val msg = PartyProtocol.validateControlMessage(line) ?: continue
                            when (msg.optString("type")) {
                                PartyProtocol.TYPE_AUTH_PENDING -> {
                                    _connectionState.value = GuestConnectionState.WaitingApproval(
                                        roomName = msg.optString("roomName", "SyncParty"),
                                        hostName = msg.optString("hostName", "Host")
                                    )
                                }
                                PartyProtocol.TYPE_AUTH_OK -> {
                                    val hostTimeFromAuth = msg.optLong("hostTimeMs", 0L)
                                    if (hostTimeFromAuth > 0L) {
                                        clockSyncEngine.seedInitialOffset(
                                            hostMonotonicMs = hostTimeFromAuth,
                                            localMonotonicMs = SystemClock.elapsedRealtime()
                                        )
                                    }
                                    val resolvedToken = msg.optString("sessionToken", sessionToken)
                                    val streamPort = msg.optInt("streamPort", PartyProtocol.DEFAULT_STREAM_PORT)
                                    val udpPort = msg.optInt("udpSyncPort", PartyProtocol.DEFAULT_UDP_SYNC_PORT)
                                    val connected = GuestConnectionState.Connected(
                                        roomCode = msg.optString("roomCode", roomCode),
                                        roomName = msg.optString("roomName", "SyncParty"),
                                        hostName = msg.optString("hostName", "Host"),
                                        hostIp = resolvedHostIp,
                                        streamPort = streamPort,
                                        udpSyncPort = udpPort,
                                        sessionToken = resolvedToken
                                    )
                                    _connectionState.value = connected
                                    attempt = 0
                                    DiagnosticLogger.info("GuestClient", "Connected to ${connected.roomName} hosted by ${connected.hostName} at $resolvedHostIp")
                                    startUdpClockSync(resolvedHostIp, udpPort, wifiNetwork)
                                    startHeartbeatLoop()
                                }
                                PartyProtocol.TYPE_AUTH_REJECTED -> {
                                    authRejected = true
                                    shouldReconnect = false
                                    val reason = msg.optString("reason", "Authorization failed.")
                                    _connectionState.value = GuestConnectionState.Error(reason)
                                    DiagnosticLogger.warn("GuestClient", "Rejected: $reason")
                                    break
                                }
                                PartyProtocol.TYPE_KICKED -> {
                                    authRejected = true
                                    shouldReconnect = false
                                    val reason = msg.optString("reason", "Removed from party by Host.")
                                    _connectionState.value = GuestConnectionState.Error(reason)
                                    onStopCommand?.invoke()
                                    break
                                }
                                PartyProtocol.TYPE_ROOM_CLOSED -> {
                                    authRejected = true
                                    shouldReconnect = false
                                    _connectionState.value = GuestConnectionState.Error("Host closed the Party Room.")
                                    onStopCommand?.invoke()
                                    break
                                }
                                PartyProtocol.TYPE_PLAY_SYNC,
                                PartyProtocol.TYPE_PAUSE_SYNC,
                                PartyProtocol.TYPE_SEEK_SYNC,
                                PartyProtocol.TYPE_TRACK_META -> {
                                    val current = _connectionState.value as? GuestConnectionState.Connected ?: continue
                                    val messageListener = onMessageReceivedCallback
                                    if (messageListener != null) {
                                        messageListener.invoke(msg, current)
                                    } else {
                                        val track = Track(
                                            id = msg.optString("trackId", "remote"),
                                            title = msg.optString("title", "Party Track"),
                                            artist = msg.optString("artist", current.hostName),
                                            album = msg.optString("album", current.roomName),
                                            durationMs = msg.optLong("durationMs", 0L),
                                            uriString = "",
                                            mimeType = msg.optString("mimeType", "audio/mpeg")
                                        )
                                        val streamPath = msg.optString("streamPath", "/stream?token=${current.sessionToken}&trackId=${track.id}")
                                        val url = "http://${current.hostIp}:${current.streamPort}$streamPath"
                                        onSyncCommand?.invoke(
                                            RemoteSyncCommand(
                                                track = track,
                                                streamUrl = url,
                                                anchorPositionMs = msg.optLong("positionMs", 0L),
                                                scheduledHostTimeMs = msg.optLong("hostTimeMs", SystemClock.elapsedRealtime()),
                                                isPlaying = msg.optBoolean("isPlaying", false)
                                            )
                                        )
                                    }
                                }
                                PartyProtocol.TYPE_PREFETCH_TRACK -> {
                                    val current = _connectionState.value as? GuestConnectionState.Connected ?: continue
                                    onMessageReceivedCallback?.invoke(msg, current)
                                }
                                PartyProtocol.TYPE_STOP -> {
                                    val current = _connectionState.value as? GuestConnectionState.Connected
                                    val messageListener = onMessageReceivedCallback
                                    if (messageListener != null && current != null) {
                                        messageListener.invoke(msg, current)
                                    } else {
                                        onStopCommand?.invoke()
                                    }
                                }
                                PartyProtocol.TYPE_MASTER_VOLUME -> {
                                    val current = _connectionState.value as? GuestConnectionState.Connected
                                    val messageListener = onMessageReceivedCallback
                                    if (messageListener != null && current != null) {
                                        messageListener.invoke(msg, current)
                                    } else {
                                        val vol = msg.optDouble("volume", 0.7).toFloat()
                                        onMasterVolumeCommand?.invoke(vol)
                                    }
                                }
                            }
                        }
                        if (!authRejected && isActive) {
                            val willRetry = shouldReconnect && attempt < MAX_RECONNECT_ATTEMPTS
                            if (willRetry) {
                                _connectionState.value = GuestConnectionState.Connecting(resolvedHostIp)
                                DiagnosticLogger.warn("GuestClient", "Control stream closed by $resolvedHostIp; auto-reconnecting…")
                            } else {
                                _connectionState.value = GuestConnectionState.Error(
                                    "Disconnected from Host ($resolvedHostIp). Check Wi-Fi/Hotspot connection."
                                )
                                onStopCommand?.invoke()
                            }
                        }
                    } catch (e: Exception) {
                        DiagnosticLogger.warn("GuestClient", "Session interrupted on $resolvedHostIp: ${e.message}")
                        if (!authRejected && isActive) {
                            val willRetry = shouldReconnect && attempt < MAX_RECONNECT_ATTEMPTS
                            if (willRetry) {
                                _connectionState.value = GuestConnectionState.Connecting(resolvedHostIp)
                            } else {
                                _connectionState.value = GuestConnectionState.Error(
                                    "Disconnected from Host ($resolvedHostIp). Check Wi-Fi/Hotspot connection."
                                )
                                onStopCommand?.invoke()
                            }
                        }
                    } finally {
                        stopSubJobs()
                        runCatching { connectedSock.close() }
                        socket = null
                        writer = null
                    }
                }

                if (!shouldReconnect || authRejected || attempt >= MAX_RECONNECT_ATTEMPTS) {
                    break
                }
                delay((1000L + (attempt - 1).coerceAtLeast(0) * 250L).coerceAtMost(3_000L))
            }
        }
    }

    fun sendTelemetry(
        bufferPercent: Int,
        positionMs: Long,
        driftMs: Long,
        isReady: Boolean
    ) {
        val json = PartyProtocol.encodeClientTelemetry(
            deviceId = deviceId,
            bufferPercent = bufferPercent,
            positionMs = positionMs,
            driftMs = driftMs,
            rttMs = clockSyncEngine.medianRttMs,
            clockOffsetMs = clockSyncEngine.estimatedOffsetMs,
            isReady = isReady
        )
        scope.launch { sendLine(json) }
    }

    fun disconnect() {
        shouldReconnect = false
        stopSubJobs()
        connectionJob?.cancel()
        connectionJob = null
        runCatching { socket?.close() }
        socket = null
        writer = null
        _connectionState.value = GuestConnectionState.Disconnected
    }

    private fun startUdpClockSync(hostIp: String, udpPort: Int, wifiNetwork: Network?) {
        udpClockJob?.cancel()
        udpClockJob = scope.launch {
            var udpSocket: DatagramSocket? = null
            try {
                udpSocket = DatagramSocket().apply { soTimeout = 1200 }
                if (wifiNetwork != null) {
                    runCatching { wifiNetwork.bindSocket(udpSocket) }
                }
                val address = InetAddress.getByName(hostIp)
                val recvBuf = ByteArray(64)
                // Burst 8 rapid samples initially for immediate sub-5ms offset lock, then every 1.5s
                var sampleIdx = 0
                while (isActive) {
                    try {
                        val t1 = SystemClock.elapsedRealtime()
                        val reqBytes = PartyProtocol.encodeUdpSyncRequest(t1)
                        udpSocket.send(DatagramPacket(reqBytes, reqBytes.size, address, udpPort))
                        val reply = DatagramPacket(recvBuf, recvBuf.size)
                        udpSocket.receive(reply)
                        val t4 = SystemClock.elapsedRealtime()
                        val parsed = PartyProtocol.decodeUdpSyncPacket(reply.data.copyOf(reply.length))
                        if (parsed != null && parsed.first == t1) {
                            clockSyncEngine.recordSample(t1, parsed.second, parsed.third, t4)
                        }
                    } catch (_: Exception) {
                        // Single UDP drop is harmless; retry next tick
                    }
                    sampleIdx++
                    delay(if (sampleIdx < 8) 100L else 1500L)
                }
            } catch (e: Exception) {
                DiagnosticLogger.warn("ClockSync", "UDP clock sync paused: ${e.message}")
            } finally {
                runCatching { udpSocket?.close() }
            }
        }
    }

    private fun startHeartbeatLoop() {
        heartbeatJob?.cancel()
        heartbeatJob = scope.launch {
            val beat = JSONObject().put("type", PartyProtocol.TYPE_HEARTBEAT).toString()
            while (isActive) {
                delay(5000L)
                if (!sendLine(beat)) {
                    // Close dead socket immediately so reader.readLine() wakes up and auto-reconnects fast
                    runCatching { socket?.close() }
                    break
                }
            }
        }
    }

    private fun stopSubJobs() {
        udpClockJob?.cancel()
        heartbeatJob?.cancel()
        udpClockJob = null
        heartbeatJob = null
    }

    @Synchronized
    private fun sendLine(line: String): Boolean {
        val out = writer ?: return false
        return try {
            out.write(line)
            out.newLine()
            out.flush()
            true
        } catch (_: Exception) {
            false
        }
    }

    companion object {
        private const val MAX_RECONNECT_ATTEMPTS = 15

        fun resolveCandidateHostIps(primaryIp: String, fallbackIps: List<String> = emptyList()): List<String> {
            val cleaned = buildList {
                val p = primaryIp.trim()
                if (p.isNotBlank()) add(p)
                fallbackIps.forEach { ip ->
                    val trimmed = ip.trim()
                    if (trimmed.isNotBlank()) add(trimmed)
                }
            }.distinct()

            val nonLoopback = cleaned.filter { it != "127.0.0.1" && it != "0.0.0.0" }
            return nonLoopback.ifEmpty { cleaned }
        }

        /**
         * Probes all candidate Host IPs in parallel on the currently active Wi-Fi network.
         * If the Guest is already connected to the Host's Hotspot OR the same Wi-Fi router,
         * returns the first reachable Host IP in ~20-150ms so SyncParty can join immediately
         * without invoking Android's slow/OEM-restricted WifiNetworkSpecifier popup.
         */
        suspend fun probeReachableHostIp(
            candidateIps: List<String>,
            port: Int,
            wifiNetwork: Network? = null,
            timeoutMs: Int = 850
        ): String? = withContext(Dispatchers.IO) {
            val validIps = candidateIps
                .map { it.trim() }
                .filter { it.isNotBlank() && it != "127.0.0.1" && it != "0.0.0.0" }
                .distinct()
            if (validIps.isEmpty()) return@withContext null

            coroutineScope {
                val results = validIps.map { ip ->
                    async {
                        try {
                            val sock = wifiNetwork?.socketFactory?.createSocket() ?: Socket()
                            sock.use { s ->
                                s.connect(InetSocketAddress(ip, port), timeoutMs)
                            }
                            ip
                        } catch (_: Exception) {
                            null
                        }
                    }
                }.awaitAll()
                results.firstOrNull { it != null }
            }
        }
    }
}
