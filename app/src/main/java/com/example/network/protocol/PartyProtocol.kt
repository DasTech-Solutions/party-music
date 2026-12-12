package com.example.network.protocol

import org.json.JSONObject
import java.nio.ByteBuffer
import java.security.SecureRandom

object PartyProtocol {
    const val DEFAULT_CONTROL_PORT = 49210
    const val DEFAULT_STREAM_PORT = 49211
    const val DEFAULT_UDP_SYNC_PORT = 49212
    const val DEFAULT_DISCOVERY_PORT = 49215

    const val MAX_CONTROL_LINE_BYTES = 16 * 1024
    const val AUDIO_FRAME_MAGIC = 0x53504146 // "SPAF"
    const val MAX_AUDIO_PAYLOAD_BYTES = 64 * 1024

    const val TYPE_HELLO = "HELLO"
    const val TYPE_AUTH_OK = "AUTH_OK"
    const val TYPE_AUTH_PENDING = "AUTH_PENDING"
    const val TYPE_AUTH_REJECTED = "AUTH_REJECTED"
    const val TYPE_TRACK_META = "TRACK_META"
    const val TYPE_PLAY_SYNC = "PLAY_SYNC"
    const val TYPE_PAUSE_SYNC = "PAUSE_SYNC"
    const val TYPE_SEEK_SYNC = "SEEK_SYNC"
    const val TYPE_STOP = "STOP"
    const val TYPE_CLIENT_TELEMETRY = "CLIENT_TELEMETRY"
    const val TYPE_HEARTBEAT = "HEARTBEAT"
    const val TYPE_KICKED = "KICKED"
    const val TYPE_ROOM_CLOSED = "ROOM_CLOSED"
    const val TYPE_MASTER_VOLUME = "MASTER_VOLUME"
    const val TYPE_PREFETCH_TRACK = "PREFETCH_TRACK"
    const val TYPE_DISCOVERY_BEACON = "SYNCPARTY_BEACON"

    private val secureRandom = SecureRandom()

    fun generateRoomCode(): String {
        val number = secureRandom.nextInt(900_000) + 100_000
        return number.toString()
    }

    fun generateSessionToken(): String {
        val bytes = ByteArray(16)
        secureRandom.nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    fun isValidRoomCode(code: String): Boolean =
        code.length == 6 && code.all { it.isDigit() }

    fun validateControlMessage(rawLine: String): JSONObject? {
        if (rawLine.isBlank() || rawLine.toByteArray(Charsets.UTF_8).size > MAX_CONTROL_LINE_BYTES) {
            return null
        }
        return runCatching {
            val obj = JSONObject(rawLine)
            if (obj.optString("type").isBlank()) null else obj
        }.getOrNull()
    }

    fun encodeHello(
        roomCode: String,
        sessionToken: String,
        deviceId: String,
        deviceName: String
    ): String = JSONObject().apply {
        put("type", TYPE_HELLO)
        put("roomCode", roomCode)
        put("token", sessionToken)
        put("deviceId", deviceId)
        put("deviceName", deviceName.take(40))
    }.toString()

    fun encodePlaySync(
        trackId: String,
        trackTitle: String,
        trackArtist: String,
        trackAlbum: String,
        durationMs: Long,
        mimeType: String,
        anchorTrackPosMs: Long,
        scheduledHostTimeMs: Long,
        isPlaying: Boolean,
        streamPath: String
    ): String = JSONObject().apply {
        put("type", if (isPlaying) TYPE_PLAY_SYNC else TYPE_PAUSE_SYNC)
        put("trackId", trackId)
        put("title", trackTitle)
        put("artist", trackArtist)
        put("album", trackAlbum)
        put("durationMs", durationMs)
        put("mimeType", mimeType)
        put("positionMs", anchorTrackPosMs)
        put("hostTimeMs", scheduledHostTimeMs)
        put("isPlaying", isPlaying)
        put("streamPath", streamPath)
    }.toString()

    fun encodeMasterVolume(volumeNormalized: Float): String = JSONObject().apply {
        put("type", TYPE_MASTER_VOLUME)
        put("volume", volumeNormalized.coerceIn(0f, 1f))
    }.toString()

    fun encodePrefetchTrack(
        trackId: String,
        trackTitle: String,
        streamPath: String
    ): String = JSONObject().apply {
        put("type", TYPE_PREFETCH_TRACK)
        put("trackId", trackId)
        put("title", trackTitle)
        put("streamPath", streamPath)
    }.toString()

    fun encodeClientTelemetry(
        deviceId: String,
        bufferPercent: Int,
        positionMs: Long,
        driftMs: Long,
        rttMs: Long,
        clockOffsetMs: Long,
        isReady: Boolean
    ): String = JSONObject().apply {
        put("type", TYPE_CLIENT_TELEMETRY)
        put("deviceId", deviceId)
        put("bufferPercent", bufferPercent.coerceIn(0, 100))
        put("positionMs", positionMs.coerceAtLeast(0L))
        put("driftMs", driftMs)
        put("rttMs", rttMs.coerceAtLeast(0L))
        put("clockOffsetMs", clockOffsetMs)
        put("isReady", isReady)
    }.toString()

    /**
     * Binary audio packet frame header (24 bytes):
     * [0..3]   Magic (0x53504146)
     * [4..7]   Sequence number (Int)
     * [8..15]  Presentation timestamp ms (Long)
     * [16..19] Track revision / stream ID (Int)
     * [20..23] Payload byte length (Int)
     */
    data class AudioPacketFrame(
        val sequenceNumber: Int,
        val presentationTimeMs: Long,
        val streamId: Int,
        val payload: ByteArray
    )

    fun encodeAudioFrame(frame: AudioPacketFrame): ByteArray {
        require(frame.payload.size <= MAX_AUDIO_PAYLOAD_BYTES) { "Audio frame exceeds max size" }
        val buffer = ByteBuffer.allocate(24 + frame.payload.size)
        buffer.putInt(AUDIO_FRAME_MAGIC)
        buffer.putInt(frame.sequenceNumber)
        buffer.putLong(frame.presentationTimeMs)
        buffer.putInt(frame.streamId)
        buffer.putInt(frame.payload.size)
        buffer.put(frame.payload)
        return buffer.array()
    }

    fun decodeAudioFrame(bytes: ByteArray): AudioPacketFrame? {
        if (bytes.size < 24) return null
        val buffer = ByteBuffer.wrap(bytes)
        val magic = buffer.int
        if (magic != AUDIO_FRAME_MAGIC) return null
        val seq = buffer.int
        val pts = buffer.long
        val streamId = buffer.int
        val len = buffer.int
        if (len < 0 || len > MAX_AUDIO_PAYLOAD_BYTES || bytes.size < 24 + len) return null
        val payload = ByteArray(len)
        buffer.get(payload)
        return AudioPacketFrame(seq, pts, streamId, payload)
    }

    // UDP 24-byte NTP-style sync packet: [t1:8][t2:8][t3:8]
    fun encodeUdpSyncRequest(t1ClientMs: Long): ByteArray {
        val buf = ByteBuffer.allocate(24)
        buf.putLong(t1ClientMs)
        buf.putLong(0L)
        buf.putLong(0L)
        return buf.array()
    }

    fun encodeUdpSyncReply(t1ClientMs: Long, t2HostRecvMs: Long, t3HostSendMs: Long): ByteArray {
        val buf = ByteBuffer.allocate(24)
        buf.putLong(t1ClientMs)
        buf.putLong(t2HostRecvMs)
        buf.putLong(t3HostSendMs)
        return buf.array()
    }

    fun decodeUdpSyncPacket(bytes: ByteArray): Triple<Long, Long, Long>? {
        if (bytes.size < 24) return null
        val buf = ByteBuffer.wrap(bytes)
        return Triple(buf.long, buf.long, buf.long)
    }
}
