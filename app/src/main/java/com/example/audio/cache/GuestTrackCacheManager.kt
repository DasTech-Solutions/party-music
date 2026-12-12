package com.example.audio.cache

import android.content.Context
import android.net.Network
import com.example.core.common.DiagnosticLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

/**
 * Temporary local track cache for Guest listeners ("Hybrid Stream + Background Transfer").
 *
 * - Downloads the active track and upcoming queue track over local Wi-Fi/Hotspot into
 *   `cacheDir/syncparty_tracks/` using atomic `.part` -> `.audio` writes.
 * - Explicitly opens HTTP connections on the active local Wi-Fi [Network] when available so
 *   offline hotspots never misroute downloads over 4G/5G Mobile Data.
 * - Enforces a bounded cache ceiling (150 MB) and automatically wipes all temporary files
 *   when the party session ends.
 */
class GuestTrackCacheManager(
    context: Context? = null,
    customCacheDir: File? = null
) {
    private val cacheDir: File = customCacheDir
        ?: File(requireNotNull(context).applicationContext.cacheDir, CACHE_SUBDIR)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val cachedFiles = ConcurrentHashMap<String, File>()
    private val activeDownloads = ConcurrentHashMap<String, Job>()

    init {
        runCatching {
            if (!cacheDir.exists()) cacheDir.mkdirs()
            // Remove any leftover incomplete `.part` files from prior crashes
            cacheDir.listFiles()?.forEach { file ->
                if (file.name.endsWith(".part")) {
                    file.delete()
                }
            }
        }
    }

    fun getCachedFile(trackId: String): File? {
        if (trackId.isBlank()) return null
        val memFile = cachedFiles[trackId]
        if (memFile != null && memFile.exists() && memFile.length() > 0L) {
            memFile.setLastModified(System.currentTimeMillis())
            return memFile
        }
        val diskFile = targetFileFor(trackId)
        if (diskFile.exists() && diskFile.length() > 0L) {
            diskFile.setLastModified(System.currentTimeMillis())
            cachedFiles[trackId] = diskFile
            return diskFile
        }
        cachedFiles.remove(trackId)
        return null
    }

    fun isTrackCached(trackId: String): Boolean = getCachedFile(trackId) != null

    fun prefetchTrack(
        trackId: String,
        streamUrl: String,
        wifiNetworkProvider: () -> Network? = { null },
        onCompleted: ((File) -> Unit)? = null
    ) {
        if (trackId.isBlank() || streamUrl.isBlank()) return

        getCachedFile(trackId)?.let { existing ->
            onCompleted?.invoke(existing)
            return
        }

        if (activeDownloads[trackId]?.isActive == true) {
            return
        }

        val job = scope.launch {
            val resultFile = downloadTrackBlocking(trackId, streamUrl, wifiNetworkProvider)
            activeDownloads.remove(trackId)
            if (resultFile != null && isActive) {
                cachedFiles[trackId] = resultFile
                pruneIfOverLimit(keepTrackId = trackId)
                onCompleted?.invoke(resultFile)
            }
        }
        activeDownloads[trackId] = job
    }

    internal fun downloadTrackBlocking(
        trackId: String,
        streamUrl: String,
        wifiNetworkProvider: () -> Network? = { null }
    ): File? {
        if (!cacheDir.exists()) {
            cacheDir.mkdirs()
        }
        val finalFile = targetFileFor(trackId)
        if (finalFile.exists() && finalFile.length() > 0L) {
            return finalFile
        }
        val partFile = File(cacheDir, "${sanitizeTrackId(trackId)}.part")
        var connection: HttpURLConnection? = null
        return try {
            val url = URL(streamUrl)
            val wifiNet = runCatching { wifiNetworkProvider() }.getOrNull()
            connection = (if (wifiNet != null) {
                wifiNet.openConnection(url)
            } else {
                url.openConnection()
            }) as HttpURLConnection

            connection.requestMethod = "GET"
            connection.connectTimeout = 6_000
            connection.readTimeout = 20_000
            connection.useCaches = false
            connection.setRequestProperty("Connection", "close")
            connection.connect()

            if (connection.responseCode !in 200..299) {
                return null
            }

            val expectedLength = connection.contentLengthLong
            if (expectedLength > MAX_SINGLE_TRACK_BYTES) {
                DiagnosticLogger.warn(
                    "TrackCache",
                    "Skipping cache for oversized track ($trackId, ${expectedLength / (1024 * 1024)} MB)"
                )
                return null
            }

            var totalWritten = 0L
            val buffer = ByteArray(64 * 1024)
            connection.inputStream.use { input ->
                FileOutputStream(partFile).use { output ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        totalWritten += read
                        if (totalWritten > MAX_SINGLE_TRACK_BYTES) {
                            partFile.delete()
                            return null
                        }
                        output.write(buffer, 0, read)
                    }
                    output.flush()
                }
            }

            val complete = totalWritten > 0L && (expectedLength <= 0L || totalWritten >= expectedLength)
            if (!complete) {
                partFile.delete()
                return null
            }

            if (finalFile.exists()) finalFile.delete()
            if (!partFile.renameTo(finalFile)) {
                partFile.copyTo(finalFile, overwrite = true)
                partFile.delete()
            }
            DiagnosticLogger.info(
                "TrackCache",
                "Cached track '$trackId' locally (${totalWritten / 1024} KB) for zero-lag playback"
            )
            finalFile
        } catch (e: Exception) {
            partFile.delete()
            DiagnosticLogger.warn("TrackCache", "Background cache skipped for '$trackId': ${e.message}")
            null
        } finally {
            runCatching { connection?.disconnect() }
        }
    }

    fun cancelActiveDownloads(keepTrackId: String? = null) {
        val iterator = activeDownloads.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (entry.key != keepTrackId) {
                entry.value.cancel()
                iterator.remove()
            }
        }
    }

    fun clearPartyCache() {
        activeDownloads.values.forEach { it.cancel() }
        activeDownloads.clear()
        cachedFiles.clear()
        runCatching {
            cacheDir.listFiles()?.forEach { it.delete() }
        }
    }

    fun totalCachedBytes(): Long {
        return runCatching {
            cacheDir.listFiles()?.sumOf { it.length() } ?: 0L
        }.getOrDefault(0L)
    }

    private fun pruneIfOverLimit(keepTrackId: String) {
        val keepFile = targetFileFor(keepTrackId)
        val files = cacheDir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".audio") }
            ?.sortedBy { it.lastModified() }
            ?: return

        var totalBytes = files.sumOf { it.length() }
        for (file in files) {
            if (totalBytes <= MAX_TOTAL_CACHE_BYTES) break
            if (file.absolutePath == keepFile.absolutePath) continue
            val len = file.length()
            if (file.delete()) {
                totalBytes -= len
                cachedFiles.entries.removeIf { it.value.absolutePath == file.absolutePath }
            }
        }
    }

    private fun targetFileFor(trackId: String): File =
        File(cacheDir, "${sanitizeTrackId(trackId)}.audio")

    companion object {
        private const val CACHE_SUBDIR = "syncparty_tracks"
        private const val MAX_TOTAL_CACHE_BYTES = 150L * 1024L * 1024L // 150 MB cap
        private const val MAX_SINGLE_TRACK_BYTES = 80L * 1024L * 1024L // 80 MB per track safety cap

        internal fun sanitizeTrackId(trackId: String): String {
            val cleaned = trackId.replace(Regex("[^A-Za-z0-9._-]"), "_")
            return if (cleaned.isBlank()) "track_default" else cleaned.take(72)
        }
    }
}
