package com.example.online

import com.example.core.common.DiagnosticLogger
import com.example.core.model.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder

enum class RadioCategory(val id: String, val label: String) {
    BENGALI("bengali", "Bengali"),
    BOLLYWOOD("hindi", "Bollywood / Hindi"),
    PARTY_EDM("edm", "Party / EDM"),
    LOFI("lofi", "Lofi / Chill"),
    TOP_INDIA("india", "Top India")
}

data class RadioStation(
    val stationUuid: String,
    val name: String,
    val streamUrl: String,
    val faviconUrl: String = "",
    val country: String = "",
    val tags: String = "",
    val codec: String = "MP3",
    val bitrateKbps: Int = 0
) {
    fun toPartyTrack(): Track {
        val cleanId = "radio_${stationUuid.replace(Regex("[^a-zA-Z0-9_]"), "").take(18)}"
        val metaParts = buildList {
            add("Live Radio")
            if (country.isNotBlank()) add(country)
            if (bitrateKbps > 0) add("${bitrateKbps}kbps")
        }
        val mime = when {
            codec.contains("AAC", ignoreCase = true) -> "audio/aac"
            codec.contains("OGG", ignoreCase = true) -> "audio/ogg"
            else -> "audio/mpeg"
        }
        return Track(
            id = cleanId,
            title = name.ifBlank { "Live Radio" },
            artist = metaParts.joinToString(" • "),
            album = "Live Online Radio",
            durationMs = 0L, // 0L signals an infinite live radio stream
            uriString = streamUrl,
            artworkUri = faviconUrl.takeIf { it.startsWith("https://") },
            mimeType = mime,
            sizeBytes = 0L,
            addedAtMs = System.currentTimeMillis()
        )
    }
}

sealed class RadioCatalogState {
    data object Idle : RadioCatalogState()
    data object Loading : RadioCatalogState()
    data class Loaded(val stations: List<RadioStation>) : RadioCatalogState()
    data class Error(val message: String) : RadioCatalogState()
}

/**
 * Free, zero-API-key client for the public Radio Browser directory (radio-browser.info).
 * Queries multiple official public mirrors with automatic failover and strictly returns
 * verified (`lastcheckok == 1`), direct MP3/AAC/OGG streams (`hls == 0`) so Host playback
 * and Host-to-Guest local Hotspot relay both work reliably.
 */
object RadioBrowserRepository {

    private val mirrors = listOf(
        "https://de1.api.radio-browser.info",
        "https://nl1.api.radio-browser.info",
        "https://at1.api.radio-browser.info"
    )

    suspend fun fetchStationsByCategory(category: RadioCategory): Result<List<RadioStation>> {
        val path = when (category) {
            RadioCategory.BENGALI ->
                "/json/stations/search?language=bengali&hidebroken=true&order=clickcount&reverse=true&limit=35"
            RadioCategory.BOLLYWOOD ->
                "/json/stations/search?language=hindi&hidebroken=true&order=clickcount&reverse=true&limit=40"
            RadioCategory.PARTY_EDM ->
                "/json/stations/search?tag=edm&hidebroken=true&order=clickcount&reverse=true&limit=35"
            RadioCategory.LOFI ->
                "/json/stations/search?tag=lofi&hidebroken=true&order=clickcount&reverse=true&limit=35"
            RadioCategory.TOP_INDIA ->
                "/json/stations/search?countrycode=IN&hidebroken=true&order=clickcount&reverse=true&limit=40"
        }
        return fetchFromMirrors(path)
    }

    suspend fun searchStations(query: String): Result<List<RadioStation>> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return fetchStationsByCategory(RadioCategory.TOP_INDIA)
        val encoded = URLEncoder.encode(trimmed, Charsets.UTF_8.name())
        val path = "/json/stations/search?name=$encoded&hidebroken=true&order=clickcount&reverse=true&limit=40"
        return fetchFromMirrors(path)
    }

    private suspend fun fetchFromMirrors(path: String): Result<List<RadioStation>> = withContext(Dispatchers.IO) {
        var lastError: Throwable? = null
        for (base in mirrors) {
            try {
                val url = URL("$base$path")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 7_000
                    readTimeout = 9_000
                    setRequestProperty("User-Agent", "SyncParty/1.0 (Android; RadioBrowser)")
                    setRequestProperty("Accept", "application/json")
                }
                try {
                    val code = conn.responseCode
                    if (code !in 200..299) {
                        throw IllegalStateException("Mirror HTTP $code")
                    }
                    val body = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
                    val stations = parseStationsJson(body)
                    DiagnosticLogger.info("RadioBrowser", "Loaded ${stations.size} active stations from $base")
                    return@withContext Result.success(stations)
                } finally {
                    runCatching { conn.disconnect() }
                }
            } catch (e: Exception) {
                lastError = e
                DiagnosticLogger.warn("RadioBrowser", "Mirror $base failed (${e.message}), trying next…")
            }
        }
        Result.failure(lastError ?: IllegalStateException("Could not reach free radio servers. Check internet connection."))
    }

    internal fun parseStationsJson(rawJson: String): List<RadioStation> {
        val arr = JSONArray(rawJson)
        val seenUrls = HashSet<String>()
        val results = mutableListOf<RadioStation>()

        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val isOk = obj.optInt("lastcheckok", 0) == 1
            val isHls = obj.optInt("hls", 0) == 1
            if (!isOk || isHls) continue

            val rawUrl = obj.optString("url_resolved").ifBlank { obj.optString("url") }.trim()
            if (!isSafePublicStreamUrl(rawUrl)) continue
            if (!seenUrls.add(rawUrl.lowercase())) continue

            val name = obj.optString("name").trim().replace(Regex("\\s+"), " ")
            if (name.isBlank()) continue

            val uuid = obj.optString("stationuuid").ifBlank { "st_$i" }
            val codec = obj.optString("codec").trim().uppercase().ifBlank { "MP3" }
            val bitrate = obj.optInt("bitrate", 0).coerceAtLeast(0)
            val country = obj.optString("country").trim()
            val tags = obj.optString("tags").trim()
            val favicon = obj.optString("favicon").trim()

            results += RadioStation(
                stationUuid = uuid,
                name = name.take(72),
                streamUrl = rawUrl,
                faviconUrl = favicon,
                country = country.take(32),
                tags = tags.take(64),
                codec = codec.take(12),
                bitrateKbps = bitrate
            )
        }
        return results
    }

    /**
     * Strictly allows only public http/https audio stream URLs and blocks private/loopback SSRF hosts.
     */
    fun isSafePublicStreamUrl(rawUrl: String): Boolean {
        if (rawUrl.isBlank()) return false
        return try {
            val uri = URI(rawUrl)
            val scheme = uri.scheme?.lowercase() ?: return false
            if (scheme != "http" && scheme != "https") return false
            val host = uri.host?.lowercase() ?: return false
            if (host == "localhost" ||
                host.startsWith("127.") ||
                host.startsWith("10.") ||
                host.startsWith("192.168.") ||
                host == "0.0.0.0" ||
                host == "::1" ||
                host.endsWith(".local")
            ) {
                return false
            }
            // Skip playlist wrapper extensions that aren't direct HTTP byte streams
            val lowerPath = (uri.path ?: "").lowercase()
            if (lowerPath.endsWith(".m3u8") || lowerPath.endsWith(".pls") || lowerPath.endsWith(".m3u")) {
                return false
            }
            true
        } catch (_: Exception) {
            false
        }
    }
}
