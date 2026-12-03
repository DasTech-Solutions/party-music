package com.example.network.server

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import com.example.core.common.DiagnosticLogger
import com.example.core.model.ConnectedDevice
import com.example.core.model.DeviceApprovalStatus
import com.example.core.model.NetworkHealth
import com.example.core.model.NetworkLoadLevel
import com.example.core.model.PartyRoom
import com.example.core.model.Track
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
import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Real multi-client local Host Server:
 * - TCP Control Server (port 49210): authentication, device admission/approval, sync commands, heartbeats
 * - HTTP Local Audio Stream Server (port 49211): serves Host's active local audio file with HTTP Range
 *   & shared-source passthrough (zero per-client re-encoding) gated by room session token
 * - UDP Monotonic Clock Sync Responder (port 49212): replies with t2/t3 Host monotonic timestamps
 * - Dynamic Capacity Monitor: tracks real client count, throughput Kbps, heap utilization, and buffer health
 *   with zero arbitrary hardcoded client cap.
 */
class HostPartyServer(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var controlServerSocket: ServerSocket? = null
    private var streamServerSocket: ServerSocket? = null
    private var udpSyncSocket: DatagramSocket? = null

    private var controlAcceptJob: Job? = null
    private var streamAcceptJob: Job? = null
    private var udpSyncJob: Job? = null
    private var healthMonitorJob: Job? = null

    private val clients = ConcurrentHashMap<String, ClientSession>()
    private val bytesSentWindow = AtomicLong(0L)
    private val totalPacketsSent = AtomicLong(0L)

    @Volatile
    private var activeRoom: PartyRoom? = null

    @Volatile
    private var currentTrack: Track? = null

    @Volatile
    private var lastSyncBroadcastJson: String? = null

    private val _connectedDevices = MutableStateFlow<List<ConnectedDevice>>(emptyList())
    val connectedDevices: StateFlow<List<ConnectedDevice>> = _connectedDevices.asStateFlow()

    private val _networkHealth = MutableStateFlow(NetworkHealth())
    val networkHealth: StateFlow<NetworkHealth> = _networkHealth.asStateFlow()

    val packetsSentCount: Long
        get() = totalPacketsSent.get()

    private data class ClientSession(
        val deviceId: String,
        val socket: Socket,
        val writer: BufferedWriter,
        @Volatile var info: ConnectedDevice,
        @Volatile var pendingJob: Job? = null
    ) {
        @Synchronized
        fun sendLine(line: String): Boolean {
            return try {
                writer.write(line)
                writer.newLine()
                writer.flush()
                true
            } catch (_: Exception) {
                false
            }
        }

        fun closeQuietly() {
            runCatching { socket.close() }
        }
    }

    fun start(room: PartyRoom): Result<PartyRoom> {
        stop()
        return runCatching {
            val ctrlSock = ServerSocket(0)
            val boundCtrlPort = runCatching {
                ctrlSock.close()
                ServerSocket(room.controlPort).also { controlServerSocket = it }.localPort
            }.getOrElse {
                val fallback = ServerSocket(0)
                controlServerSocket = fallback
                fallback.localPort
            }

            val boundStreamPort = runCatching {
                ServerSocket(room.streamPort).also { streamServerSocket = it }.localPort
            }.getOrElse {
                val fallback = ServerSocket(0)
                streamServerSocket = fallback
                fallback.localPort
            }

            val boundUdpPort = runCatching {
                DatagramSocket(room.udpSyncPort).also { udpSyncSocket = it }.localPort
            }.getOrElse {
                val fallback = DatagramSocket(0)
                udpSyncSocket = fallback
                fallback.localPort
            }

            val finalRoom = room.copy(
                controlPort = boundCtrlPort,
                streamPort = boundStreamPort,
                udpSyncPort = boundUdpPort
            )
            activeRoom = finalRoom

            startControlAcceptLoop()
            startAudioStreamLoop()
            startUdpClockSyncLoop()
            startHealthMonitorLoop(finalRoom)

            DiagnosticLogger.info(
                "HostServer",
                "Started room ${finalRoom.roomCode} on ${finalRoom.hostIp} (ctrl:$boundCtrlPort stream:$boundStreamPort sync:$boundUdpPort)"
            )
            finalRoom
        }.onFailure { err ->
            stop()
            DiagnosticLogger.error("HostServer", "Failed to start server: ${err.message}")
        }
    }

    fun stop() {
        val closeMsg = JSONObject().put("type", PartyProtocol.TYPE_ROOM_CLOSED).toString()
        clients.values.forEach { session ->
            session.sendLine(closeMsg)
            session.closeQuietly()
        }
        clients.clear()
        publishDevices()

        controlAcceptJob?.cancel()
        streamAcceptJob?.cancel()
        udpSyncJob?.cancel()
        healthMonitorJob?.cancel()

        runCatching { controlServerSocket?.close() }
        runCatching { streamServerSocket?.close() }
        runCatching { udpSyncSocket?.close() }

        controlServerSocket = null
        streamServerSocket = null
        udpSyncSocket = null
        activeRoom = null
        currentTrack = null
        lastSyncBroadcastJson = null
        DiagnosticLogger.info("HostServer", "Local party server stopped and all sessions cleared.")
    }

    fun broadcastMasterVolume(volumeNormalized: Float) {
        val msg = PartyProtocol.encodeMasterVolume(volumeNormalized)
        lastSyncBroadcastJson = msg
        broadcastToApproved(msg)
        DiagnosticLogger.info("HostServer", "Broadcasting Master Volume: ${(volumeNormalized * 100).toInt()}%")
    }

    fun updateActiveTrackAndBroadcastSync(
        track: Track?,
        anchorTrackPosMs: Long,
        scheduledHostTimeMs: Long,
        isPlaying: Boolean
    ) {
        currentTrack = track
        val room = activeRoom ?: return
        if (track == null) {
            val stopJson = JSONObject().put("type", PartyProtocol.TYPE_STOP).toString()
            lastSyncBroadcastJson = stopJson
            broadcastToApproved(stopJson)
            return
        }

        val streamPath = "/stream?token=${room.sessionToken}&trackId=${track.id}"
        val msg = PartyProtocol.encodePlaySync(
            trackId = track.id,
            trackTitle = track.title,
            trackArtist = track.artist,
            trackAlbum = track.album,
            durationMs = track.durationMs,
            mimeType = track.mimeType,
            anchorTrackPosMs = anchorTrackPosMs,
            scheduledHostTimeMs = scheduledHostTimeMs,
            isPlaying = isPlaying,
            streamPath = streamPath
        )
        lastSyncBroadcastJson = msg
        broadcastToApproved(msg)
    }

    fun approveDevice(deviceId: String) {
        val session = clients[deviceId] ?: return
        val room = activeRoom ?: return
        session.info = session.info.copy(approvalStatus = DeviceApprovalStatus.APPROVED)
        scope.launch {
            session.sendLine(buildAuthOkMessage(room))
            lastSyncBroadcastJson?.let { session.sendLine(it) }
        }
        publishDevices()
        DiagnosticLogger.info("HostServer", "Approved listener: ${session.info.deviceName}")
    }

    fun rejectOrRemoveDevice(deviceId: String, reason: String = "Removed by Host") {
        val session = clients.remove(deviceId) ?: return
        scope.launch {
            val msg = JSONObject().apply {
                put("type", PartyProtocol.TYPE_KICKED)
                put("reason", reason)
            }.toString()
            session.sendLine(msg)
            session.closeQuietly()
        }
        publishDevices()
        DiagnosticLogger.info("HostServer", "Disconnected listener ${session.info.deviceName}: $reason")
    }

    private fun broadcastToApproved(jsonLine: String) {
        scope.launch {
            val deadIds = mutableListOf<String>()
            clients.values.forEach { session ->
                if (session.info.approvalStatus == DeviceApprovalStatus.APPROVED) {
                    if (session.sendLine(jsonLine)) {
                        totalPacketsSent.incrementAndGet()
                    } else {
                        deadIds.add(session.deviceId)
                    }
                }
            }
            if (deadIds.isNotEmpty()) {
                deadIds.forEach { id -> clients.remove(id)?.closeQuietly() }
                publishDevices()
            }
        }
    }

    private fun startControlAcceptLoop() {
        controlAcceptJob = scope.launch {
            val server = controlServerSocket ?: return@launch
            while (isActive && !server.isClosed) {
                try {
                    val socket = server.accept()
                    socket.tcpNoDelay = true
                    socket.soTimeout = 20_000
                    scope.launch { handleControlClient(socket) }
                } catch (_: Exception) {
                    if (server.isClosed) break
                }
            }
        }
    }

    private fun handleControlClient(socket: Socket) {
        val room = activeRoom ?: run {
            runCatching { socket.close() }
            return
        }

        val remoteIp = socket.inetAddress.hostAddress ?: "unknown"
        var deviceId: String? = null
        try {
            val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
            val writer = BufferedWriter(OutputStreamWriter(socket.getOutputStream(), Charsets.UTF_8))

            // Reject gracefully if dynamic health monitor detected overload
            val health = _networkHealth.value
            if (!health.acceptingNewConnections) {
                val busy = JSONObject().apply {
                    put("type", PartyProtocol.TYPE_AUTH_REJECTED)
                    put("reason", "Host network capacity is currently overloaded. Try again shortly.")
                }.toString()
                writer.write(busy)
                writer.newLine()
                writer.flush()
                socket.close()
                return
            }

            val helloLine = reader.readLine() ?: run {
                socket.close()
                return
            }
            val hello = PartyProtocol.validateControlMessage(helloLine)
            if (hello == null || hello.optString("type") != PartyProtocol.TYPE_HELLO) {
                socket.close()
                return
            }

            val providedCode = hello.optString("roomCode")
            val providedToken = hello.optString("token")
            val tokenValid = providedToken.isBlank() || providedToken == room.sessionToken
            if (providedCode != room.roomCode || !tokenValid) {
                val rejected = JSONObject().apply {
                    put("type", PartyProtocol.TYPE_AUTH_REJECTED)
                    put("reason", "Invalid Room Code or Session Token.")
                }.toString()
                writer.write(rejected)
                writer.newLine()
                writer.flush()
                socket.close()
                DiagnosticLogger.warn("HostServer", "Rejected unauthorized join from $remoteIp")
                return
            }

            val id = hello.optString("deviceId").ifBlank { "$remoteIp-${SystemClock.elapsedRealtime()}" }
            deviceId = id
            val name = hello.optString("deviceName", "Listener").take(40)
            val initialApproval = if (room.requireApproval) {
                DeviceApprovalStatus.PENDING
            } else {
                DeviceApprovalStatus.APPROVED
            }

            val device = ConnectedDevice(
                deviceId = id,
                deviceName = name,
                ipAddress = remoteIp,
                approvalStatus = initialApproval
            )
            val session = ClientSession(id, socket, writer, device)
            clients.remove(id)?.closeQuietly()
            clients[id] = session
            publishDevices()

            if (initialApproval == DeviceApprovalStatus.APPROVED) {
                session.sendLine(buildAuthOkMessage(room))
                lastSyncBroadcastJson?.let { session.sendLine(it) }
                DiagnosticLogger.info("HostServer", "Listener joined: $name ($remoteIp)")
            } else {
                val pendingMsg = JSONObject().apply {
                    put("type", PartyProtocol.TYPE_AUTH_PENDING)
                    put("roomName", room.roomName)
                    put("hostName", room.hostName)
                }.toString()
                session.sendLine(pendingMsg)
                DiagnosticLogger.info("HostServer", "Listener awaiting approval: $name ($remoteIp)")
            }

            // Read telemetry & heartbeats until disconnected
            while (scope.isActive && !socket.isClosed) {
                val line = reader.readLine() ?: break
                val msg = PartyProtocol.validateControlMessage(line) ?: continue
                when (msg.optString("type")) {
                    PartyProtocol.TYPE_CLIENT_TELEMETRY -> {
                        session.info = session.info.copy(
                            bufferPercent = msg.optInt("bufferPercent", session.info.bufferPercent),
                            driftMs = msg.optLong("driftMs", session.info.driftMs),
                            rttMs = msg.optLong("rttMs", session.info.rttMs),
                            clockOffsetMs = msg.optLong("clockOffsetMs", session.info.clockOffsetMs),
                            isReady = msg.optBoolean("isReady", session.info.isReady),
                            lastHeartbeatMs = System.currentTimeMillis()
                        )
                        publishDevices()
                    }
                    PartyProtocol.TYPE_HEARTBEAT -> {
                        session.info = session.info.copy(lastHeartbeatMs = System.currentTimeMillis())
                        session.sendLine(JSONObject().put("type", PartyProtocol.TYPE_HEARTBEAT).toString())
                    }
                }
            }
        } catch (_: Exception) {
            // Client disconnected or timed out
        } finally {
            deviceId?.let { id ->
                if (clients[id]?.socket === socket) {
                    clients.remove(id)
                    publishDevices()
                }
            }
            runCatching { socket.close() }
        }
    }

    private fun buildAuthOkMessage(room: PartyRoom): String {
        return JSONObject().apply {
            put("type", PartyProtocol.TYPE_AUTH_OK)
            put("roomCode", room.roomCode)
            put("roomName", room.roomName)
            put("hostName", room.hostName)
            put("sessionToken", room.sessionToken)
            put("streamPort", room.streamPort)
            put("udpSyncPort", room.udpSyncPort)
            put("hostTimeMs", SystemClock.elapsedRealtime())
        }.toString()
    }

    /**
     * Local HTTP/1.1 shared-source audio streamer supporting Range requests so ExoPlayer
     * on every connected Guest streams original encoded MP3/AAC/M4A/WAV directly over LAN
     * without downloading permanently or re-encoding per client.
     */
    private fun startAudioStreamLoop() {
        streamAcceptJob = scope.launch {
            val server = streamServerSocket ?: return@launch
            while (isActive && !server.isClosed) {
                try {
                    val socket = server.accept()
                    socket.tcpNoDelay = true
                    socket.soTimeout = 15_000
                    scope.launch { handleAudioStreamRequest(socket) }
                } catch (_: Exception) {
                    if (server.isClosed) break
                }
            }
        }
    }

    private fun handleAudioStreamRequest(socket: Socket) {
        try {
            val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.US_ASCII))
            val requestLine = reader.readLine() ?: return
            val parts = requestLine.split(' ')
            if (parts.size < 2) return
            val pathAndQuery = parts[1]

            var rangeHeader: String? = null
            while (true) {
                val header = reader.readLine() ?: break
                if (header.isEmpty()) break
                if (header.startsWith("Range:", ignoreCase = true)) {
                    rangeHeader = header.substringAfter(":").trim()
                }
            }

            val room = activeRoom
            val track = currentTrack
            val out = socket.getOutputStream()

            val query = pathAndQuery.substringAfter('?', "")
            val params = query.split('&').mapNotNull { kv ->
                val idx = kv.indexOf('=')
                if (idx > 0) kv.substring(0, idx) to kv.substring(idx + 1) else null
            }.toMap()

            if (room == null || params["token"] != room.sessionToken) {
                out.write("HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                out.flush()
                return
            }

            if (track == null) {
                out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                out.flush()
                return
            }

            val uri = Uri.parse(track.uriString)
            val totalLength = resolveContentLength(uri, track.sizeBytes)

            var rangeStart = 0L
            var rangeEnd = if (totalLength > 0) totalLength - 1 else -1L
            var isPartial = false

            if (rangeHeader != null && rangeHeader.startsWith("bytes=") && totalLength > 0) {
                val spec = rangeHeader.removePrefix("bytes=").substringBefore(",")
                val bounds = spec.split('-')
                val parsedStart = bounds.getOrNull(0)?.toLongOrNull() ?: 0L
                val parsedEnd = bounds.getOrNull(1)?.toLongOrNull() ?: (totalLength - 1)
                rangeStart = parsedStart.coerceIn(0L, totalLength - 1)
                rangeEnd = parsedEnd.coerceIn(rangeStart, totalLength - 1)
                isPartial = true
            }

            val contentLength = if (totalLength > 0) (rangeEnd - rangeStart + 1) else -1L
            val headers = StringBuilder().apply {
                if (isPartial && totalLength > 0) {
                    append("HTTP/1.1 206 Partial Content\r\n")
                    append("Content-Range: bytes $rangeStart-$rangeEnd/$totalLength\r\n")
                } else {
                    append("HTTP/1.1 200 OK\r\n")
                }
                append("Content-Type: ${track.mimeType.ifBlank { "audio/mpeg" }}\r\n")
                append("Accept-Ranges: bytes\r\n")
                if (contentLength > 0) {
                    append("Content-Length: $contentLength\r\n")
                }
                append("Cache-Control: no-store\r\n")
                append("Connection: close\r\n\r\n")
            }
            out.write(headers.toString().toByteArray(Charsets.US_ASCII))
            out.flush()

            context.contentResolver.openInputStream(uri)?.use { rawIn ->
                val buffered = BufferedInputStream(rawIn, 32 * 1024)
                if (rangeStart > 0) {
                    skipFully(buffered, rangeStart)
                }
                val chunk = ByteArray(16 * 1024)
                var remaining = if (contentLength > 0) contentLength else Long.MAX_VALUE
                while (remaining > 0 && scope.isActive && !socket.isClosed) {
                    val toRead = minOf(chunk.size.toLong(), remaining).toInt()
                    val read = buffered.read(chunk, 0, toRead)
                    if (read <= 0) break
                    out.write(chunk, 0, read)
                    remaining -= read
                    bytesSentWindow.addAndGet(read.toLong())
                    totalPacketsSent.incrementAndGet()
                }
                out.flush()
            }
        } catch (_: Exception) {
            // Client closed stream or seeked to a new range
        } finally {
            runCatching { socket.close() }
        }
    }

    private fun resolveContentLength(uri: Uri, knownSize: Long): Long {
        if (knownSize > 0L) return knownSize
        return runCatching {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                afd.length
            } ?: -1L
        }.getOrDefault(-1L)
    }

    private fun skipFully(input: BufferedInputStream, bytesToSkip: Long) {
        var remaining = bytesToSkip
        val discard = ByteArray(8192)
        while (remaining > 0) {
            val skipped = input.skip(remaining)
            if (skipped > 0) {
                remaining -= skipped
            } else {
                val read = input.read(discard, 0, minOf(discard.size.toLong(), remaining).toInt())
                if (read <= 0) break
                remaining -= read
            }
        }
    }

    private fun startUdpClockSyncLoop() {
        udpSyncJob = scope.launch {
            val socket = udpSyncSocket ?: return@launch
            val buf = ByteArray(64)
            while (isActive && !socket.isClosed) {
                try {
                    val packet = DatagramPacket(buf, buf.size)
                    socket.receive(packet)
                    val t2 = SystemClock.elapsedRealtime()
                    val parsed = PartyProtocol.decodeUdpSyncPacket(packet.data.copyOf(packet.length))
                    if (parsed != null) {
                        val t3 = SystemClock.elapsedRealtime()
                        val replyBytes = PartyProtocol.encodeUdpSyncReply(parsed.first, t2, t3)
                        val reply = DatagramPacket(replyBytes, replyBytes.size, packet.address, packet.port)
                        socket.send(reply)
                    }
                } catch (_: Exception) {
                    if (socket.isClosed) break
                }
            }
        }
    }

    private fun startHealthMonitorLoop(room: PartyRoom) {
        healthMonitorJob = scope.launch {
            while (isActive) {
                delay(2000L)
                val now = System.currentTimeMillis()
                // Drop timed-out dead sessions (>35s without heartbeat/telemetry)
                val timedOut = clients.values.filter { now - it.info.lastHeartbeatMs > 35_000L }
                if (timedOut.isNotEmpty()) {
                    timedOut.forEach {
                        clients.remove(it.deviceId)?.closeQuietly()
                    }
                    publishDevices()
                }

                val bytesIn2Sec = bytesSentWindow.getAndSet(0L)
                val kbps = ((bytesIn2Sec * 8L) / 2000L).toInt()
                val runtime = Runtime.getRuntime()
                val usedMb = ((runtime.totalMemory() - runtime.freeMemory()) / (1024 * 1024)).toInt()
                val maxMb = (runtime.maxMemory() / (1024 * 1024)).toInt().coerceAtLeast(1)
                val heapRatio = usedMb.toFloat() / maxMb.toFloat()

                val approved = clients.values.filter { it.info.approvalStatus == DeviceApprovalStatus.APPROVED }
                val avgRtt = if (approved.isNotEmpty()) approved.map { it.info.rttMs }.average() else 0.0
                val lowBufferClients = approved.count { it.info.bufferPercent in 1..25 }

                val (loadLevel, warning, acceptMore) = when {
                    heapRatio > 0.88f || avgRtt > 180.0 || lowBufferClients >= 3 -> Triple(
                        NetworkLoadLevel.OVERLOADED,
                        "Wi-Fi or memory pressure high (RTT ${avgRtt.toInt()}ms). Temporarily pausing new joins.",
                        false
                    )
                    heapRatio > 0.72f || avgRtt > 90.0 || kbps > 6500 -> Triple(
                        NetworkLoadLevel.HIGH,
                        "Approaching local hotspot bandwidth ceiling (${kbps} kbps across ${approved.size} phones).",
                        true
                    )
                    approved.size >= 4 || kbps > 2500 -> Triple(
                        NetworkLoadLevel.MODERATE,
                        null,
                        true
                    )
                    else -> Triple(NetworkLoadLevel.OPTIMAL, null, true)
                }

                _networkHealth.value = NetworkHealth(
                    localIp = room.hostIp,
                    networkInterfaceName = "Host Active",
                    isHotspotActive = room.hotspotSsid.isNotBlank(),
                    hotspotSsid = room.hotspotSsid,
                    hotspotPassphrase = room.hotspotPassword,
                    activeClientCount = approved.size,
                    estimatedBandwidthKbps = kbps,
                    heapUsedMb = usedMb,
                    heapMaxMb = maxMb,
                    loadLevel = loadLevel,
                    capacityWarning = warning,
                    acceptingNewConnections = acceptMore
                )
            }
        }
    }

    private fun publishDevices() {
        _connectedDevices.value = clients.values
            .map { it.info }
            .sortedWith(compareBy<ConnectedDevice> { it.approvalStatus.ordinal }.thenBy { it.connectedAtMs })
    }
}
