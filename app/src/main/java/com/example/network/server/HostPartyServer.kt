package com.example.network.server

import android.content.Context
import android.media.MediaMetadataRetriever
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
import java.io.BufferedOutputStream
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.net.URLDecoder
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import com.example.online.RadioBrowserRepository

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

    private val liveRadioRelayHub = LiveRadioRelayHub(context) { relayedBytes ->
        bytesSentWindow.addAndGet(relayedBytes)
        totalPacketsSent.incrementAndGet()
    }

    @Volatile
    private var activeRoom: PartyRoom? = null

    private val servableTracks = ConcurrentHashMap<String, Track>()

    @Volatile
    private var currentTrack: Track? = null

    @Volatile
    private var lastSyncBroadcastJson: String? = null

    @Volatile
    private var lastPrefetchBroadcastJson: String? = null

    @Volatile
    private var lastMasterVolumeJson: String? = null

    private val _connectedDevices = MutableStateFlow<List<ConnectedDevice>>(emptyList())
    val connectedDevices: StateFlow<List<ConnectedDevice>> = _connectedDevices.asStateFlow()

    private val _networkHealth = MutableStateFlow(NetworkHealth())
    val networkHealth: StateFlow<NetworkHealth> = _networkHealth.asStateFlow()

    private val _sharedGuestTracks = MutableStateFlow<List<Track>>(emptyList())
    val sharedGuestTracks: StateFlow<List<Track>> = _sharedGuestTracks.asStateFlow()

    @Volatile
    private var onGuestTrackReceivedListener: ((track: Track, senderName: String) -> Unit)? = null

    fun setOnGuestTrackReceivedListener(listener: ((track: Track, senderName: String) -> Unit)?) {
        onGuestTrackReceivedListener = listener
    }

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
            val boundCtrlPort = runCatching {
                ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress(room.controlPort))
                }.also { controlServerSocket = it }.localPort
            }.getOrElse {
                val fallback = ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress(0))
                }
                controlServerSocket = fallback
                fallback.localPort
            }

            val boundStreamPort = runCatching {
                ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress(room.streamPort))
                }.also { streamServerSocket = it }.localPort
            }.getOrElse {
                val fallback = ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress(0))
                }
                streamServerSocket = fallback
                fallback.localPort
            }

            val boundUdpPort = runCatching {
                DatagramSocket(null).apply {
                    reuseAddress = true
                    bind(InetSocketAddress(room.udpSyncPort))
                }.also { udpSyncSocket = it }.localPort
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

        liveRadioRelayHub.stop()
        controlServerSocket = null
        streamServerSocket = null
        udpSyncSocket = null
        activeRoom = null
        currentTrack = null
        servableTracks.clear()
        clearGuestUploads()
        lastSyncBroadcastJson = null
        lastPrefetchBroadcastJson = null
        lastMasterVolumeJson = null
        DiagnosticLogger.info("HostServer", "Local party server stopped and all sessions cleared.")
    }

    fun clearGuestUploads() {
        _sharedGuestTracks.value = emptyList()
        runCatching {
            val dir = File(context.cacheDir, GUEST_UPLOAD_DIR)
            if (dir.exists()) {
                dir.listFiles()?.forEach { runCatching { it.delete() } }
            }
        }
    }

    fun updateRoomMetadata(updated: PartyRoom) {
        val current = activeRoom ?: return
        if (current.roomCode == updated.roomCode) {
            activeRoom = updated
        }
    }

    fun broadcastMasterVolume(volumeNormalized: Float) {
        val msg = PartyProtocol.encodeMasterVolume(volumeNormalized)
        lastMasterVolumeJson = msg
        broadcastToApproved(msg)
        DiagnosticLogger.info("HostServer", "Broadcasting Master Volume: ${(volumeNormalized * 100).toInt()}%")
    }

    /**
     * Registers [track] on the local HTTP server and, if it is a live HTTP/HTTPS radio stream,
     * immediately pre-warms the shared [LiveRadioRelayHub] and returns a local loopback URL so
     * the Host's own ExoPlayer and all connected Guests consume the exact same single upstream
     * connection in tight sync.
     */
    fun prepareTrackForHostPlayback(track: Track): String? {
        val room = activeRoom ?: return null
        servableTracks[track.id] = track
        return if (LiveRadioRelayHub.isHttpUrl(track.uriString)) {
            liveRadioRelayHub.ensureActive(track)
            "http://127.0.0.1:${room.streamPort}/stream?token=${room.sessionToken}&trackId=${track.id}"
        } else {
            liveRadioRelayHub.stop()
            null
        }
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
            liveRadioRelayHub.stop()
            val stopJson = JSONObject().put("type", PartyProtocol.TYPE_STOP).toString()
            lastSyncBroadcastJson = stopJson
            broadcastToApproved(stopJson)
            return
        }

        servableTracks[track.id] = track
        if (LiveRadioRelayHub.isHttpUrl(track.uriString)) {
            if (isPlaying) {
                liveRadioRelayHub.ensureActive(track)
            }
        } else {
            liveRadioRelayHub.stop()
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

    /**
     * Registers the upcoming track on the local HTTP server and signals Guests to pre-cache it
     * in the background while the current track plays, so the next track starts with 0ms lag.
     */
    fun registerUpcomingTrackAndBroadcastPrefetch(nextTrack: Track?) {
        val room = activeRoom ?: return
        if (nextTrack == null || nextTrack.id == currentTrack?.id) {
            lastPrefetchBroadcastJson = null
            return
        }
        servableTracks[nextTrack.id] = nextTrack
        // Keep servable map tidy for long sessions while preserving current + upcoming tracks
        if (servableTracks.size > 16) {
            val currentId = currentTrack?.id
            servableTracks.keys
                .filter { it != currentId && it != nextTrack.id }
                .take(servableTracks.size - 12)
                .forEach { servableTracks.remove(it) }
        }
        val streamPath = "/stream?token=${room.sessionToken}&trackId=${nextTrack.id}"
        val msg = PartyProtocol.encodePrefetchTrack(
            trackId = nextTrack.id,
            trackTitle = nextTrack.title,
            streamPath = streamPath
        )
        lastPrefetchBroadcastJson = msg
        broadcastToApproved(msg)
    }

    fun approveDevice(deviceId: String) {
        val session = clients[deviceId] ?: return
        val room = activeRoom ?: return
        session.info = session.info.copy(approvalStatus = DeviceApprovalStatus.APPROVED)
        scope.launch {
            session.sendLine(buildAuthOkMessage(room))
            lastSyncBroadcastJson?.let { session.sendLine(it) }
            lastPrefetchBroadcastJson?.let { session.sendLine(it) }
            lastMasterVolumeJson?.let { session.sendLine(it) }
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
                    socket.keepAlive = true
                    socket.soTimeout = 60_000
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

            // Only pause brand-new joins under severe memory exhaustion; never reject reconnecting clients
            val health = _networkHealth.value
            val isReconnecting = clients.containsKey(id)
            if (!health.acceptingNewConnections && !isReconnecting) {
                val busy = JSONObject().apply {
                    put("type", PartyProtocol.TYPE_AUTH_REJECTED)
                    put("reason", "Host memory is critically full. Close background apps and try again.")
                }.toString()
                writer.write(busy)
                writer.newLine()
                writer.flush()
                socket.close()
                return
            }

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
                lastPrefetchBroadcastJson?.let { session.sendLine(it) }
                lastMasterVolumeJson?.let { session.sendLine(it) }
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
                    socket.soTimeout = 45_000
                    runCatching { socket.sendBufferSize = 64 * 1024 }
                    scope.launch { handleAudioStreamRequest(socket) }
                } catch (_: Exception) {
                    if (server.isClosed) break
                }
            }
        }
    }

    private fun handleAudioStreamRequest(socket: Socket) {
        try {
            val input = BufferedInputStream(socket.getInputStream(), 64 * 1024)
            val requestLine = readHttpLine(input) ?: return
            val parts = requestLine.split(' ')
            if (parts.size < 2) return
            val method = parts[0].uppercase()
            val pathAndQuery = parts[1]

            val headersMap = mutableMapOf<String, String>()
            var headerBytesRead = requestLine.length
            while (headerBytesRead < MAX_HTTP_HEADER_BYTES) {
                val header = readHttpLine(input) ?: break
                if (header.isEmpty()) break
                headerBytesRead += header.length + 2
                val colonIdx = header.indexOf(':')
                if (colonIdx > 0) {
                    val key = header.substring(0, colonIdx).trim().lowercase()
                    val value = header.substring(colonIdx + 1).trim()
                    headersMap[key] = value
                }
            }

            val room = activeRoom
            val out = socket.getOutputStream()

            val path = pathAndQuery.substringBefore('?')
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

            if (method == "POST" && path == "/upload") {
                handleGuestSongUpload(input, out, headersMap)
                return
            }

            val rangeHeader = headersMap["range"]
            val requestedTrackId = params["trackId"]
            val track = if (!requestedTrackId.isNullOrBlank()) {
                servableTracks[requestedTrackId] ?: currentTrack
            } else {
                currentTrack
            }

            if (track == null) {
                out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                out.flush()
                return
            }

            // Live Online Radio relay: forward Host's upstream HTTP radio stream to Guests over offline Hotspot
            if (track.uriString.startsWith("http://", ignoreCase = true) ||
                track.uriString.startsWith("https://", ignoreCase = true)
            ) {
                handleRemoteRadioRelay(track, method, out, socket)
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
            if (method == "HEAD") return

            val chunk = ByteArray(32 * 1024)
            var remaining = if (contentLength > 0) contentLength else Long.MAX_VALUE

            // Direct FileInputStream fast path for local cached/guest-uploaded file:// URIs
            val localFile = if (uri.scheme == "file" && !uri.path.isNullOrBlank()) File(uri.path!!) else null
            if (localFile != null && localFile.exists()) {
                FileInputStream(localFile).use { fis ->
                    if (rangeStart > 0) {
                        fis.channel.position(rangeStart)
                    }
                    while (remaining > 0 && scope.isActive && !socket.isClosed) {
                        val toRead = minOf(chunk.size.toLong(), remaining).toInt()
                        val read = fis.read(chunk, 0, toRead)
                        if (read <= 0) break
                        out.write(chunk, 0, read)
                        remaining -= read
                        bytesSentWindow.addAndGet(read.toLong())
                        totalPacketsSent.incrementAndGet()
                    }
                    out.flush()
                }
                return
            }

            // Prefer O(1) random-access FileChannel seek via ParcelFileDescriptor so Range seeks
            // take <1ms instead of linearly reading megabytes from byte 0
            val pfd = runCatching { context.contentResolver.openFileDescriptor(uri, "r") }.getOrNull()
            if (pfd != null) {
                pfd.use { descriptor ->
                    FileInputStream(descriptor.fileDescriptor).use { fis ->
                        if (rangeStart > 0) {
                            fis.channel.position(rangeStart)
                        }
                        while (remaining > 0 && scope.isActive && !socket.isClosed) {
                            val toRead = minOf(chunk.size.toLong(), remaining).toInt()
                            val read = fis.read(chunk, 0, toRead)
                            if (read <= 0) break
                            out.write(chunk, 0, read)
                            remaining -= read
                            bytesSentWindow.addAndGet(read.toLong())
                            totalPacketsSent.incrementAndGet()
                        }
                        out.flush()
                    }
                }
            } else {
                context.contentResolver.openInputStream(uri)?.use { rawIn ->
                    val buffered = BufferedInputStream(rawIn, 64 * 1024)
                    if (rangeStart > 0) {
                        skipFully(buffered, rangeStart)
                    }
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
            }
        } catch (_: Exception) {
            // Client closed stream or seeked to a new range
        } finally {
            runCatching { socket.close() }
        }
    }

    private fun handleRemoteRadioRelay(
        track: Track,
        method: String,
        out: OutputStream,
        socket: Socket
    ) {
        liveRadioRelayHub.streamToClient(
            track = track,
            method = method,
            out = out,
            clientSocket = socket
        )
    }

    /**
     * Receives an offline audio file shared by an authenticated Guest over the local Hotspot/Wi-Fi,
     * saves it into temporary party cache, registers it on the Host's stream server, and notifies
     * the Host UI so the Host can immediately play it for everyone in sync.
     */
    private fun handleGuestSongUpload(
        input: BufferedInputStream,
        out: OutputStream,
        headers: Map<String, String>
    ) {
        val contentLength = headers["content-length"]?.toLongOrNull() ?: -1L
        if (contentLength <= 0L) {
            out.write("HTTP/1.1 400 Bad Request\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
            out.flush()
            return
        }
        if (contentLength > MAX_GUEST_UPLOAD_BYTES) {
            out.write("HTTP/1.1 413 Payload Too Large\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
            out.flush()
            return
        }

        val uploadDir = File(context.cacheDir, GUEST_UPLOAD_DIR).apply { if (!exists()) mkdirs() }
        val trackId = "guest_${UUID.randomUUID().toString().replace("-", "").take(12)}"
        val partFile = File(uploadDir, "$trackId.part")
        val finalFile = File(uploadDir, "$trackId.audio")

        try {
            var remaining = contentLength
            val buf = ByteArray(32 * 1024)
            var totalWritten = 0L
            BufferedOutputStream(FileOutputStream(partFile), 64 * 1024).use { fos ->
                while (remaining > 0 && scope.isActive) {
                    val toRead = minOf(buf.size.toLong(), remaining).toInt()
                    val read = input.read(buf, 0, toRead)
                    if (read <= 0) break
                    fos.write(buf, 0, read)
                    remaining -= read
                    totalWritten += read
                }
                fos.flush()
            }

            if (totalWritten != contentLength) {
                runCatching { partFile.delete() }
                out.write("HTTP/1.1 400 Bad Request\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                out.flush()
                return
            }

            if (finalFile.exists()) finalFile.delete()
            if (!partFile.renameTo(finalFile)) {
                partFile.copyTo(finalFile, overwrite = true)
                partFile.delete()
            }

            val rawTitle = decodeHeaderValue(headers["x-track-title"]).ifBlank { "Shared Party Track" }
            val rawArtist = decodeHeaderValue(headers["x-track-artist"])
            val senderName = decodeHeaderValue(headers["x-sender-name"]).ifBlank { "Friend" }
            val mimeType = headers["content-type"]?.substringBefore(';')?.trim()?.ifBlank { "audio/mpeg" } ?: "audio/mpeg"
            var durationMs = headers["x-track-duration-ms"]?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L

            if (durationMs <= 0L) {
                durationMs = extractLocalFileDurationMs(finalFile)
            }

            val artistLabel = if (rawArtist.isNotBlank() && !rawArtist.equals("Unknown Artist", ignoreCase = true)) {
                "$rawArtist • from $senderName"
            } else {
                "Shared by $senderName"
            }

            val receivedTrack = Track(
                id = trackId,
                title = rawTitle.take(100),
                artist = artistLabel.take(100),
                album = "Shared in Party",
                durationMs = durationMs,
                uriString = Uri.fromFile(finalFile).toString(),
                artworkUri = null,
                mimeType = mimeType,
                sizeBytes = totalWritten,
                addedAtMs = System.currentTimeMillis()
            )

            servableTracks[receivedTrack.id] = receivedTrack
            _sharedGuestTracks.value = listOf(receivedTrack) + _sharedGuestTracks.value.filterNot { it.id == receivedTrack.id }
            DiagnosticLogger.info(
                "HostServer",
                "Received guest-shared song '${receivedTrack.title}' (${totalWritten / 1024} KB) from $senderName"
            )
            onGuestTrackReceivedListener?.invoke(receivedTrack, senderName)

            val responseBody = JSONObject().apply {
                put("ok", true)
                put("trackId", receivedTrack.id)
                put("title", receivedTrack.title)
            }.toString().toByteArray(Charsets.UTF_8)

            val okHeaders = "HTTP/1.1 200 OK\r\n" +
                "Content-Type: application/json\r\n" +
                "Content-Length: ${responseBody.size}\r\n" +
                "Connection: close\r\n\r\n"
            out.write(okHeaders.toByteArray(Charsets.US_ASCII))
            out.write(responseBody)
            out.flush()
        } catch (e: Exception) {
            runCatching { partFile.delete() }
            runCatching { finalFile.delete() }
            DiagnosticLogger.warn("HostServer", "Guest song upload failed: ${e.message}")
            runCatching {
                out.write("HTTP/1.1 500 Internal Server Error\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                out.flush()
            }
        }
    }

    private fun readHttpLine(input: BufferedInputStream): String? {
        val baos = ByteArrayOutputStream(128)
        var prev = -1
        while (baos.size() < 4096) {
            val b = input.read()
            if (b == -1) {
                return if (baos.size() == 0) null else baos.toString(Charsets.US_ASCII.name())
            }
            if (b == '\n'.code) {
                val bytes = baos.toByteArray()
                val len = if (prev == '\r'.code && bytes.isNotEmpty()) bytes.size - 1 else bytes.size
                return String(bytes, 0, len, Charsets.US_ASCII)
            }
            baos.write(b)
            prev = b
        }
        return baos.toString(Charsets.US_ASCII.name())
    }

    private fun decodeHeaderValue(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        return runCatching {
            URLDecoder.decode(raw, Charsets.UTF_8.name())
        }.getOrDefault(raw).replace("\r", "").replace("\n", "").trim()
    }

    private fun extractLocalFileDurationMs(file: File): Long {
        val mmr = MediaMetadataRetriever()
        return try {
            mmr.setDataSource(file.absolutePath)
            mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (_: Exception) {
            0L
        } finally {
            runCatching { mmr.release() }
        }
    }

    private fun resolveContentLength(uri: Uri, knownSize: Long): Long {
        if (knownSize > 0L) return knownSize
        if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
            val f = File(uri.path!!)
            if (f.exists()) return f.length()
        }
        return runCatching {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                afd.length
            } ?: -1L
        }.getOrDefault(-1L)
    }

    companion object {
        const val GUEST_UPLOAD_DIR = "syncparty_guest_uploads"
        const val MAX_GUEST_UPLOAD_BYTES = 50L * 1024L * 1024L // 50 MB cap
        private const val MAX_HTTP_HEADER_BYTES = 16 * 1024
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
                // Drop timed-out dead sessions (>75s without heartbeat/telemetry)
                val timedOut = clients.values.filter { now - it.info.lastHeartbeatMs > 75_000L }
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

                // Never falsely reject Guests due to brief RTT/buffer spikes when switching to Live Radio
                val (loadLevel, warning, acceptMore) = when {
                    heapRatio > 0.92f && approved.size >= 16 -> Triple(
                        NetworkLoadLevel.OVERLOADED,
                        "Host memory pressure critical (${usedMb}/${maxMb} MB). Temporarily pausing new joins.",
                        false
                    )
                    heapRatio > 0.78f || avgRtt > 140.0 || kbps > 6500 -> Triple(
                        NetworkLoadLevel.HIGH,
                        "High local hotspot traffic (${kbps} kbps across ${approved.size} phones).",
                        true
                    )
                    approved.size >= 4 || kbps > 2500 -> Triple(
                        NetworkLoadLevel.MODERATE,
                        null,
                        true
                    )
                    else -> Triple(NetworkLoadLevel.OPTIMAL, null, true)
                }

                val liveRoom = activeRoom ?: room
                _networkHealth.value = NetworkHealth(
                    localIp = liveRoom.hostIp,
                    networkInterfaceName = "Host Active",
                    isHotspotActive = liveRoom.hotspotSsid.isNotBlank(),
                    hotspotSsid = liveRoom.hotspotSsid,
                    hotspotPassphrase = liveRoom.hotspotPassword,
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
