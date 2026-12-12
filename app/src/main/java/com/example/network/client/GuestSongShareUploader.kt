package com.example.network.client

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Network
import android.net.Uri
import android.provider.OpenableColumns
import com.example.core.common.DiagnosticLogger
import com.example.network.server.HostPartyServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

sealed class GuestSongUploadState {
    data object Idle : GuestSongUploadState()
    data class Uploading(val trackTitle: String, val progress: Float) : GuestSongUploadState()
    data class Uploaded(val trackTitle: String) : GuestSongUploadState()
    data class Failed(val message: String) : GuestSongUploadState()
}

/**
 * Offline Guest-to-Host audio uploader:
 * Streams a Guest's picked local audio file over the local Wi-Fi/Hotspot directly to the Host's
 * HTTP server (`POST /upload?token=<sessionToken>`) with fixed-length streaming (low RAM) and
 * live progress callbacks, explicitly bound to the local Wi-Fi Network so cellular data is never used.
 */
object GuestSongShareUploader {

    private data class LocalAudioMeta(
        val title: String,
        val artist: String,
        val durationMs: Long,
        val mimeType: String,
        val sizeBytes: Long
    )

    suspend fun uploadSongToHost(
        context: Context,
        uri: Uri,
        connection: GuestConnectionState.Connected,
        senderName: String,
        wifiNetwork: Network?,
        onProgress: (title: String, progress: Float) -> Unit
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val meta = resolveMetadata(context, uri)
            if (meta.sizeBytes <= 0L) {
                throw IllegalStateException("Could not read audio file size. Pick another MP3/M4A/WAV file.")
            }
            if (meta.sizeBytes > HostPartyServer.MAX_GUEST_UPLOAD_BYTES) {
                val maxMb = HostPartyServer.MAX_GUEST_UPLOAD_BYTES / (1024 * 1024)
                throw IllegalStateException("Audio file is larger than ${maxMb}MB limit.")
            }

            onProgress(meta.title, 0f)

            val uploadUrl = URL("http://${connection.hostIp}:${connection.streamPort}/upload?token=${connection.sessionToken}")
            val conn = ((wifiNetwork?.openConnection(uploadUrl) ?: uploadUrl.openConnection()) as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                doInput = true
                useCaches = false
                connectTimeout = 8_000
                readTimeout = 30_000
                setFixedLengthStreamingMode(meta.sizeBytes)
                setRequestProperty("Content-Type", meta.mimeType)
                setRequestProperty("X-Track-Title", encodeHeader(meta.title))
                setRequestProperty("X-Track-Artist", encodeHeader(meta.artist))
                setRequestProperty("X-Sender-Name", encodeHeader(senderName.ifBlank { "Friend" }))
                setRequestProperty("X-Track-Duration-Ms", meta.durationMs.toString())
            }

            try {
                context.contentResolver.openInputStream(uri)?.use { rawIn ->
                    val bufferedIn = BufferedInputStream(rawIn, 64 * 1024)
                    val buf = ByteArray(32 * 1024)
                    var uploaded = 0L
                    var lastReportedPct = -1
                    conn.outputStream.use { out ->
                        while (true) {
                            val read = bufferedIn.read(buf)
                            if (read <= 0) break
                            out.write(buf, 0, read)
                            uploaded += read
                            val pct = ((uploaded * 100L) / meta.sizeBytes).toInt().coerceIn(0, 100)
                            if (pct != lastReportedPct && (pct - lastReportedPct >= 3 || pct == 100)) {
                                lastReportedPct = pct
                                onProgress(meta.title, pct / 100f)
                            }
                        }
                        out.flush()
                    }
                } ?: throw IllegalStateException("Unable to open selected audio file.")

                val code = conn.responseCode
                if (code !in 200..299) {
                    throw IllegalStateException("Host rejected upload (HTTP $code).")
                }

                DiagnosticLogger.info(
                    "GuestUpload",
                    "Sent '${meta.title}' (${meta.sizeBytes / 1024} KB) to Host ${connection.hostIp}:${connection.streamPort}"
                )
                meta.title
            } finally {
                runCatching { conn.disconnect() }
            }
        }
    }

    private fun resolveMetadata(context: Context, uri: Uri): LocalAudioMeta {
        var displayName = ""
        var sizeBytes = -1L

        runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0) displayName = cursor.getString(nameIdx).orEmpty()
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) sizeBytes = cursor.getLong(sizeIdx)
                }
            }
        }

        if (sizeBytes <= 0L) {
            sizeBytes = runCatching {
                context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
            }.getOrDefault(-1L)
        }

        val mimeType = runCatching { context.contentResolver.getType(uri) }
            .getOrNull()
            ?.takeIf { it.startsWith("audio/") }
            ?: "audio/mpeg"

        var metaTitle = ""
        var metaArtist = ""
        var durationMs = 0L
        val mmr = MediaMetadataRetriever()
        try {
            mmr.setDataSource(context, uri)
            metaTitle = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE).orEmpty().trim()
            metaArtist = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST).orEmpty().trim()
            durationMs = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (_: Exception) {
            // Fall back to filename if tags are absent
        } finally {
            runCatching { mmr.release() }
        }

        val cleanName = displayName.substringBeforeLast('.').trim()
        val finalTitle = metaTitle.ifBlank { cleanName.ifBlank { "Shared Song" } }

        return LocalAudioMeta(
            title = finalTitle.take(100),
            artist = metaArtist.take(100),
            durationMs = durationMs.coerceAtLeast(0L),
            mimeType = mimeType,
            sizeBytes = sizeBytes
        )
    }

    internal fun encodeHeader(raw: String): String {
        return runCatching {
            URLEncoder.encode(raw.replace("\r", "").replace("\n", "").trim(), Charsets.UTF_8.name())
        }.getOrDefault("Track")
    }
}
