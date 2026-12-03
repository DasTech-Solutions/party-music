package com.example.network.client

import android.os.SystemClock
import com.example.core.common.DiagnosticLogger
import com.example.core.model.Track
import com.example.network.protocol.PartyProtocol
import com.example.sync.ClockSyncEngine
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
    private val clockSyncEngine: ClockSyncEngine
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

    private var onSyncCommand: ((RemoteSyncCommand) -> Unit)? = null
    private var onMasterVolumeCommand: ((Float) -> Unit)? = null
    private var onStopCommand: (() -> Unit)? = null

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
        autoReconnect: Boolean
    ) {
        disconnect()
        shouldReconnect = autoReconnect
        clockSyncEngine.reset()

        connectionJob = scope.launch {
            var attempt = 0
            while (isActive) {
                attempt++
                _connectionState.value = GuestConnectionState.Connecting(hostIp)
                DiagnosticLogger.info("GuestClient", "Connecting to $hostIp:$controlPort (Room $roomCode, attempt $attempt)…")

                var authRejected = false
                try {
                    val sock = Socket()
                    sock.tcpNoDelay = true
                    sock.connect(InetSocketAddress(hostIp, controlPort), 6000)
                    sock.soTimeout = 25_000
                    socket = sock

                    val reader = BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.UTF_8))
                    val out = BufferedWriter(OutputStreamWriter(sock.getOutputStream(), Charsets.UTF_8))
                    writer = out

                    val hello = PartyProtocol.encodeHello(roomCode, sessionToken, deviceId, deviceName)
                    sendLine(hello)

                    while (isActive && !sock.isClosed) {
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
                                val resolvedToken = msg.optString("sessionToken", sessionToken)
                                val streamPort = msg.optInt("streamPort", PartyProtocol.DEFAULT_STREAM_PORT)
                                val udpPort = msg.optInt("udpSyncPort", PartyProtocol.DEFAULT_UDP_SYNC_PORT)
                                val connected = GuestConnectionState.Connected(
                                    roomCode = msg.optString("roomCode", roomCode),
                                    roomName = msg.optString("roomName", "SyncParty"),
                                    hostName = msg.optString("hostName", "Host"),
                                    hostIp = hostIp,
                                    streamPort = streamPort,
                                    udpSyncPort = udpPort,
                                    sessionToken = resolvedToken
                                )
                                _connectionState.value = connected
                                attempt = 0
                                DiagnosticLogger.info("GuestClient", "Connected to ${connected.roomName} hosted by ${connected.hostName}")
                                startUdpClockSync(hostIp, udpPort)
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
                            PartyProtocol.TYPE_PLAY_SYNC, PartyProtocol.TYPE_PAUSE_SYNC, PartyProtocol.TYPE_SEEK_SYNC -> {
                                val current = _connectionState.value as? GuestConnectionState.Connected ?: continue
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
                            PartyProtocol.TYPE_STOP -> {
                                onStopCommand?.invoke()
                            }
                            PartyProtocol.TYPE_MASTER_VOLUME -> {
                                val vol = msg.optDouble("volume", 0.7).toFloat()
                                onMasterVolumeCommand?.invoke(vol)
                            }
                        }
                    }
                } catch (e: Exception) {
                    DiagnosticLogger.warn("GuestClient", "Connection error: ${e.message}")
                    if (!authRejected) {
                        _connectionState.value = GuestConnectionState.Error(
                            "Host unreachable on $hostIp. Ensure you are connected to the Host's Hotspot or Wi-Fi."
                        )
                    }
                } finally {
                    stopSubJobs()
                    runCatching { socket?.close() }
                    socket = null
                    writer = null
                }

                if (!shouldReconnect || authRejected || attempt >= 4) {
                    break
                }
                delay(2500L)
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

    private fun startUdpClockSync(hostIp: String, udpPort: Int) {
        udpClockJob?.cancel()
        udpClockJob = scope.launch {
            var udpSocket: DatagramSocket? = null
            try {
                udpSocket = DatagramSocket().apply { soTimeout = 1200 }
                val address = InetAddress.getByName(hostIp)
                val recvBuf = ByteArray(64)
                // Burst 5 rapid samples initially for immediate offset lock, then every 2s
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
                    delay(if (sampleIdx < 5) 180L else 2200L)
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
                sendLine(beat)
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
}
