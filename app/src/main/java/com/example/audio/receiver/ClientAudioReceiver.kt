package com.example.audio.receiver

import android.os.SystemClock
import com.example.audio.player.SyncPartyPlayerEngine
import com.example.core.common.DiagnosticLogger
import com.example.core.model.Track
import com.example.network.client.GuestConnectionState
import com.example.network.client.RemoteSyncCommand
import com.example.network.protocol.PartyProtocol
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicLong

/**
 * Dedicated audio message pipeline connecting:
 *   GuestPartyClient.onMessageReceived -> ClientAudioReceiver -> SyncPartyPlayerEngine (ExoPlayer)
 *
 * Parses TCP socket control messages, resolves the authenticated Host HTTP/TCP audio stream URL,
 * and dispatches synchronized playback, seek, volume, and stop directives to the local player engine.
 */
class ClientAudioReceiver(
    private val playerEngine: SyncPartyPlayerEngine
) {
    private val handledMessages = AtomicLong(0L)

    val handledAudioMessagesCount: Long
        get() = handledMessages.get()

    fun onMessageReceived(
        msg: JSONObject,
        connection: GuestConnectionState.Connected,
        onTelemetryTick: (bufferPct: Int, posMs: Long, driftMs: Long, isReady: Boolean) -> Unit
    ): Boolean {
        return when (msg.optString("type")) {
            PartyProtocol.TYPE_PLAY_SYNC,
            PartyProtocol.TYPE_PAUSE_SYNC,
            PartyProtocol.TYPE_SEEK_SYNC,
            PartyProtocol.TYPE_TRACK_META -> {
                val cmd = parseRemoteSyncCommand(msg, connection) ?: return false
                handledMessages.incrementAndGet()
                DiagnosticLogger.info(
                    "AudioReceiver",
                    "Dispatching ${msg.optString("type")} '${cmd.track.title}' -> ExoPlayer (playing=${cmd.isPlaying}, pos=${cmd.anchorPositionMs}ms)"
                )
                playerEngine.applyRemoteSyncCommand(cmd, onTelemetryTick)
                true
            }

            PartyProtocol.TYPE_PREFETCH_TRACK -> {
                val trackId = msg.optString("trackId")
                val streamPath = msg.optString("streamPath")
                if (trackId.isNotBlank()) {
                    val resolvedPath = streamPath.ifBlank {
                        "/stream?token=${connection.sessionToken}&trackId=$trackId"
                    }
                    val normalizedPath = if (resolvedPath.startsWith("/")) resolvedPath else "/$resolvedPath"
                    val url = "http://${connection.hostIp}:${connection.streamPort}$normalizedPath"
                    handledMessages.incrementAndGet()
                    DiagnosticLogger.info(
                        "AudioReceiver",
                        "Pre-fetching upcoming track '${msg.optString("title", trackId)}' into local cache"
                    )
                    playerEngine.prefetchRemoteTrack(trackId, url)
                    true
                } else {
                    false
                }
            }

            PartyProtocol.TYPE_MASTER_VOLUME -> {
                val vol = msg.optDouble("volume", 0.7).toFloat().coerceIn(0f, 1f)
                handledMessages.incrementAndGet()
                playerEngine.setLocalSpeakerVolume(vol)
                true
            }

            PartyProtocol.TYPE_STOP -> {
                handledMessages.incrementAndGet()
                playerEngine.stopAndClear()
                true
            }

            else -> false
        }
    }

    companion object {
        fun parseRemoteSyncCommand(
            msg: JSONObject,
            connection: GuestConnectionState.Connected,
            fallbackHostTimeMs: Long = SystemClock.elapsedRealtime()
        ): RemoteSyncCommand? {
            val type = msg.optString("type")
            return buildRemoteSyncCommand(
                type = type,
                trackId = msg.optString("trackId", "remote"),
                title = msg.optString("title", "Party Track"),
                artist = msg.optString("artist", connection.hostName),
                album = msg.optString("album", connection.roomName),
                durationMs = msg.optLong("durationMs", 0L),
                mimeType = msg.optString("mimeType", "audio/mpeg"),
                streamPath = msg.optString("streamPath", ""),
                positionMs = msg.optLong("positionMs", 0L),
                hostTimeMs = msg.optLong("hostTimeMs", fallbackHostTimeMs),
                isPlaying = msg.optBoolean("isPlaying", type == PartyProtocol.TYPE_PLAY_SYNC),
                connection = connection
            )
        }

        fun buildRemoteSyncCommand(
            type: String,
            trackId: String,
            title: String,
            artist: String,
            album: String,
            durationMs: Long,
            mimeType: String,
            streamPath: String,
            positionMs: Long,
            hostTimeMs: Long,
            isPlaying: Boolean,
            connection: GuestConnectionState.Connected
        ): RemoteSyncCommand? {
            if (type !in setOf(
                    PartyProtocol.TYPE_PLAY_SYNC,
                    PartyProtocol.TYPE_PAUSE_SYNC,
                    PartyProtocol.TYPE_SEEK_SYNC,
                    PartyProtocol.TYPE_TRACK_META
                )
            ) {
                return null
            }

            val resolvedTrackId = trackId.ifBlank { "remote" }
            val track = Track(
                id = resolvedTrackId,
                title = title.ifBlank { "Party Track" },
                artist = artist.ifBlank { connection.hostName },
                album = album.ifBlank { connection.roomName },
                durationMs = durationMs.coerceAtLeast(0L),
                uriString = "",
                mimeType = mimeType.ifBlank { "audio/mpeg" }
            )
            val resolvedPath = streamPath.ifBlank {
                "/stream?token=${connection.sessionToken}&trackId=$resolvedTrackId"
            }
            val normalizedPath = if (resolvedPath.startsWith("/")) resolvedPath else "/$resolvedPath"
            val url = "http://${connection.hostIp}:${connection.streamPort}$normalizedPath"

            return RemoteSyncCommand(
                track = track,
                streamUrl = url,
                anchorPositionMs = positionMs.coerceAtLeast(0L),
                scheduledHostTimeMs = hostTimeMs,
                isPlaying = isPlaying
            )
        }
    }
}
