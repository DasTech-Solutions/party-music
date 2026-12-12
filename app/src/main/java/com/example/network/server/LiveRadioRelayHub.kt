package com.example.network.server

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import com.example.core.common.DiagnosticLogger
import com.example.core.model.Track
import com.example.online.RadioBrowserRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.BufferedInputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.net.URL
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Single-upstream, multi-subscriber Live Online Radio Relay Hub running on the Host device.
 *
 * Solves three real-world Android multi-phone radio streaming problems at once:
 * 1. Cross-protocol redirects (`http://` <-> `https://`) & SHOUTcast `ICY 200 OK` headers:
 *    Java's default `HttpURLConnection` blocks `http -> https` redirects (causing 502 Bad Gateway
 *    on Guests while Host ExoPlayer plays fine). This hub manually follows up to 5 hops across
 *    protocols and falls back to raw socket ICY parsing if needed.
 * 2. Single shared upstream connection: opens ONE internet stream on the Host's internet-validated
 *    Network (Cellular 4G/5G or Internet Wi-Fi) and fans out the exact same 4KB audio frames to
 *    BOTH the Host's own ExoPlayer (via 127.0.0.1) and all connected Guests over Hotspot/LAN.
 *    Prevents radio-server per-IP connection bans, saves data, and keeps all phones tightly synced.
 * 3. Non-blocking per-client queues: a slow or dropping Guest never stalls the hub or other phones.
 */
class LiveRadioRelayHub(
    private val context: Context?,
    private val onBytesRelayed: (Long) -> Unit = {}
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private class Subscriber(
        val queue: ArrayBlockingQueue<ByteArray> = ArrayBlockingQueue(SUBSCRIBER_QUEUE_CHUNKS),
        val closed: AtomicBoolean = AtomicBoolean(false)
    ) {
        fun offerChunk(chunk: ByteArray) {
            if (closed.get()) return
            if (!queue.offer(chunk)) {
                // Drop oldest buffered chunk for this slow listener so live latency never spirals
                queue.poll()
                queue.offer(chunk)
            }
        }

        fun close() {
            if (closed.compareAndSet(false, true)) {
                queue.clear()
                queue.offer(END_OF_STREAM_SENTINEL)
            }
        }
    }

    private class ActiveStreamSession(
        val trackId: String,
        val upstreamUrl: String,
        val fallbackMimeType: String
    ) {
        val readyLatch = CountDownLatch(1)
        val subscribers = CopyOnWriteArrayList<Subscriber>()
        val recentChunksLock = Any()
        val recentChunks = ArrayDeque<ByteArray>()
        var recentBytesTotal: Int = 0

        @Volatile
        var contentType: String = fallbackMimeType.ifBlank { "audio/mpeg" }

        @Volatile
        var isReady: Boolean = false

        @Volatile
        var isEnded: Boolean = false

        @Volatile
        var errorMessage: String? = null

        @Volatile
        var activeConnection: HttpURLConnection? = null

        @Volatile
        var activeRawSocket: Socket? = null

        @Volatile
        var pumpJob: Job? = null

        fun addRecentChunk(chunk: ByteArray) {
            synchronized(recentChunksLock) {
                recentChunks.addLast(chunk)
                recentBytesTotal += chunk.size
                while (recentBytesTotal > PRE_ROLL_BUFFER_BYTES && recentChunks.isNotEmpty()) {
                    val removed = recentChunks.removeFirst()
                    recentBytesTotal -= removed.size
                }
            }
        }

        fun snapshotRecentChunks(): List<ByteArray> = synchronized(recentChunksLock) {
            recentChunks.toList()
        }

        fun finish(error: String? = null) {
            if (error != null && errorMessage == null) {
                errorMessage = error
            }
            isEnded = true
            readyLatch.countDown()
            subscribers.forEach { it.close() }
            subscribers.clear()
            runCatching { activeConnection?.disconnect() }
            runCatching { activeRawSocket?.close() }
            activeConnection = null
            activeRawSocket = null
        }
    }

    private val sessionLock = Any()

    @Volatile
    private var activeSession: ActiveStreamSession? = null

    /**
     * Pre-warms or reuses the shared upstream relay for [track] so Guests receive `HTTP 200 OK`
     * and live audio bytes immediately when they connect.
     */
    fun ensureActive(track: Track) {
        val url = track.uriString.trim()
        if (!isHttpUrl(url)) return

        synchronized(sessionLock) {
            val existing = activeSession
            if (existing != null &&
                existing.trackId == track.id &&
                existing.upstreamUrl == url &&
                !existing.isEnded
            ) {
                return
            }
            stopLocked()
            val session = ActiveStreamSession(
                trackId = track.id,
                upstreamUrl = url,
                fallbackMimeType = track.mimeType
            )
            activeSession = session
            session.pumpJob = scope.launch {
                runUpstreamPump(session)
            }
        }
    }

    fun stop() {
        synchronized(sessionLock) {
            stopLocked()
        }
    }

    private fun stopLocked() {
        val prev = activeSession
        activeSession = null
        if (prev != null) {
            prev.pumpJob?.cancel()
            prev.finish()
        }
    }

    /**
     * Streams the live audio for [track] to an HTTP client socket (Host loopback or Guest LAN).
     */
    fun streamToClient(
        track: Track,
        method: String,
        out: OutputStream,
        clientSocket: Socket
    ) {
        if (!isAllowedRelayUrl(track.uriString)) {
            writeStatus(out, "HTTP/1.1 403 Forbidden")
            return
        }

        ensureActive(track)
        val session = activeSession?.takeIf { it.trackId == track.id } ?: run {
            writeStatus(out, "HTTP/1.1 503 Service Unavailable")
            return
        }

        val ready = runCatching {
            session.readyLatch.await(UPSTREAM_READY_WAIT_MS, TimeUnit.MILLISECONDS)
        }.getOrDefault(false)

        if (!ready || !session.isReady || session.isEnded) {
            DiagnosticLogger.warn(
                "RadioRelay",
                "Upstream radio not ready for '${track.title}': ${session.errorMessage ?: "timeout"}"
            )
            writeStatus(out, "HTTP/1.1 502 Bad Gateway")
            return
        }

        val headers = "HTTP/1.1 200 OK\r\n" +
            "Content-Type: ${session.contentType}\r\n" +
            "Cache-Control: no-store\r\n" +
            "Pragma: no-cache\r\n" +
            "Connection: close\r\n\r\n"
        out.write(headers.toByteArray(Charsets.US_ASCII))
        out.flush()
        if (method.equals("HEAD", ignoreCase = true)) return

        val subscriber = Subscriber()
        // Seed recent small pre-roll chunks so ExoPlayer's MP3/AAC header parser locks immediately
        val preRoll = session.snapshotRecentChunks()
        session.subscribers.add(subscriber)

        try {
            for (chunk in preRoll) {
                if (clientSocket.isClosed || session.isEnded || activeSession !== session) return
                out.write(chunk)
                onBytesRelayed(chunk.size.toLong())
            }
            if (preRoll.isNotEmpty()) {
                out.flush()
            }

            while (!clientSocket.isClosed && !subscriber.closed.get() && !session.isEnded && activeSession === session) {
                val chunk = subscriber.queue.poll(2_500L, TimeUnit.MILLISECONDS) ?: continue
                if (chunk === END_OF_STREAM_SENTINEL || chunk.isEmpty()) break
                out.write(chunk)
                out.flush()
                onBytesRelayed(chunk.size.toLong())
            }
        } catch (_: Exception) {
            // Client disconnected or switched track
        } finally {
            subscriber.close()
            session.subscribers.remove(subscriber)
        }
    }

    private fun runUpstreamPump(session: ActiveStreamSession) {
        try {
            val internetNetwork = findBestInternetNetwork()
            val opened = openUpstreamFollowingRedirects(
                initialUrl = session.upstreamUrl,
                internetNetwork = internetNetwork,
                session = session
            )

            if (opened == null) {
                session.finish(session.errorMessage ?: "Could not connect to radio stream.")
                return
            }

            session.contentType = opened.contentType.ifBlank {
                session.fallbackMimeType.ifBlank { "audio/mpeg" }
            }
            session.isReady = true
            session.readyLatch.countDown()
            DiagnosticLogger.info(
                "RadioRelay",
                "Live Radio Hub connected (${session.contentType}) -> fanning out to party"
            )

            val buf = ByteArray(STREAM_CHUNK_BYTES)
            BufferedInputStream(opened.inputStream, 16 * 1024).use { upstreamIn ->
                while (activeSession === session && !session.isEnded) {
                    val read = upstreamIn.read(buf)
                    if (read <= 0) break
                    val copy = buf.copyOf(read)
                    session.addRecentChunk(copy)
                    for (sub in session.subscribers) {
                        sub.offerChunk(copy)
                    }
                }
            }
            session.finish()
        } catch (e: Exception) {
            DiagnosticLogger.warn("RadioRelay", "Live radio upstream ended: ${e.message}")
            session.finish(e.message)
        }
    }

    private data class OpenedUpstream(
        val inputStream: InputStream,
        val contentType: String
    )

    /**
     * Opens an HTTP/HTTPS stream following up to [MAX_REDIRECT_HOPS] redirects INCLUDING
     * cross-protocol redirects (`http://` -> `https://` and `https://` -> `http://`),
     * with automatic fallback from bound internet [Network] -> default routing -> raw ICY socket.
     */
    private fun openUpstreamFollowingRedirects(
        initialUrl: String,
        internetNetwork: Network?,
        session: ActiveStreamSession
    ): OpenedUpstream? {
        var currentUrl = initialUrl
        for (hop in 0..MAX_REDIRECT_HOPS) {
            if (activeSession !== session) return null
            if (!isAllowedRelayUrl(currentUrl)) {
                session.errorMessage = "Blocked unsafe redirect target"
                return null
            }

            val conn = try {
                openHttpConnection(currentUrl, internetNetwork)
            } catch (e: Exception) {
                // Retry once via default routing if explicit internetNetwork failed
                if (internetNetwork != null) {
                    runCatching { openHttpConnection(currentUrl, null) }.getOrElse {
                        session.errorMessage = e.message
                        return null
                    }
                } else {
                    session.errorMessage = e.message
                    return null
                }
            }

            session.activeConnection = conn

            val code = try {
                conn.responseCode
            } catch (e: Exception) {
                runCatching { conn.disconnect() }
                // SHOUTcast v1 servers respond with "ICY 200 OK" which some HttpURLConnection stacks reject
                if (currentUrl.startsWith("http://", ignoreCase = true)) {
                    val icyFallback = openRawIcyHttpStream(currentUrl, internetNetwork, session)
                    if (icyFallback != null) return icyFallback
                }
                session.errorMessage = e.message
                return null
            }

            if (code in setOf(301, 302, 303, 307, 308)) {
                val location = conn.getHeaderField("Location")?.trim()
                runCatching { conn.disconnect() }
                if (location.isNullOrBlank()) {
                    session.errorMessage = "Empty redirect Location (HTTP $code)"
                    return null
                }
                currentUrl = resolveRedirectUrl(currentUrl, location) ?: run {
                    session.errorMessage = "Invalid redirect URL"
                    return null
                }
                continue
            }

            if (code !in 200..299) {
                runCatching { conn.disconnect() }
                session.errorMessage = "Upstream HTTP $code"
                return null
            }

            val contentType = conn.contentType
                ?.substringBefore(';')
                ?.trim()
                ?.takeIf { it.isNotBlank() && !it.equals("application/octet-stream", ignoreCase = true) }
                ?: session.fallbackMimeType.ifBlank { "audio/mpeg" }

            return OpenedUpstream(
                inputStream = conn.inputStream,
                contentType = contentType
            )
        }
        session.errorMessage = "Too many redirects"
        return null
    }

    private fun openHttpConnection(rawUrl: String, internetNetwork: Network?): HttpURLConnection {
        val url = URL(rawUrl)
        val conn = (if (internetNetwork != null) {
            internetNetwork.openConnection(url)
        } else {
            url.openConnection()
        }) as HttpURLConnection
        conn.requestMethod = "GET"
        conn.instanceFollowRedirects = false // Handled manually to allow http <-> https hops!
        conn.connectTimeout = 9_000
        conn.readTimeout = 20_000
        conn.useCaches = false
        conn.setRequestProperty("User-Agent", "SyncParty/1.1 (Android; ExoPlayer)")
        conn.setRequestProperty("Accept", "*/*")
        conn.setRequestProperty("Icy-MetaData", "0")
        return conn
    }

    /**
     * Minimal raw-socket fallback for legacy SHOUTcast v1 (`ICY 200 OK`) plain HTTP radio streams.
     */
    private fun openRawIcyHttpStream(
        rawUrl: String,
        internetNetwork: Network?,
        session: ActiveStreamSession
    ): OpenedUpstream? {
        return try {
            val uri = URI(rawUrl)
            val host = uri.host ?: return null
            val port = if (uri.port > 0) uri.port else 80
            val path = buildString {
                append(uri.rawPath?.ifBlank { "/" } ?: "/")
                if (!uri.rawQuery.isNullOrBlank()) append("?${uri.rawQuery}")
            }
            val sock = internetNetwork?.socketFactory?.createSocket() ?: Socket()
            sock.soTimeout = 15_000
            sock.connect(InetSocketAddress(host, port), 8_000)
            session.activeRawSocket = sock

            val req = "GET $path HTTP/1.0\r\n" +
                "Host: $host\r\n" +
                "User-Agent: SyncParty/1.1 (Android)\r\n" +
                "Accept: */*\r\n" +
                "Icy-MetaData: 0\r\n\r\n"
            val out = sock.getOutputStream()
            out.write(req.toByteArray(Charsets.US_ASCII))
            out.flush()

            val bis = BufferedInputStream(sock.getInputStream(), 16 * 1024)
            val statusLine = readAsciiLine(bis) ?: run {
                sock.close()
                return null
            }
            if (!statusLine.contains("200")) {
                sock.close()
                return null
            }
            var contentType = session.fallbackMimeType.ifBlank { "audio/mpeg" }
            while (true) {
                val line = readAsciiLine(bis) ?: break
                if (line.isEmpty()) break
                if (line.startsWith("content-type:", ignoreCase = true)) {
                    contentType = line.substringAfter(':').substringBefore(';').trim()
                        .ifBlank { contentType }
                }
            }
            OpenedUpstream(inputStream = bis, contentType = contentType)
        } catch (_: Exception) {
            null
        }
    }

    private fun readAsciiLine(input: BufferedInputStream): String? {
        val sb = StringBuilder(64)
        var prev = -1
        while (sb.length < 2048) {
            val b = input.read()
            if (b == -1) return if (sb.isEmpty()) null else sb.toString()
            if (b == '\n'.code) {
                if (prev == '\r'.code && sb.isNotEmpty()) sb.setLength(sb.length - 1)
                return sb.toString()
            }
            sb.append(b.toChar())
            prev = b
        }
        return sb.toString()
    }

    @Suppress("DEPRECATION")
    private fun findBestInternetNetwork(): Network? {
        val ctx = context?.applicationContext ?: return null
        return runCatching {
            val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return@runCatching null
            val active = cm.activeNetwork
            val activeCaps = active?.let { cm.getNetworkCapabilities(it) }
            if (active != null &&
                activeCaps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true &&
                activeCaps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            ) {
                return@runCatching active
            }
            // Fallback: scan all networks for a validated internet transport (e.g. Cellular while Local Hotspot is active)
            cm.allNetworks.firstOrNull { net ->
                val caps = cm.getNetworkCapabilities(net)
                caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true &&
                    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            }
        }.getOrNull()
    }

    private fun writeStatus(out: OutputStream, statusLine: String) {
        runCatching {
            out.write("$statusLine\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray(Charsets.US_ASCII))
            out.flush()
        }
    }

    internal fun isAllowedRelayUrl(rawUrl: String): Boolean {
        if (allowLoopbackForTests && (rawUrl.startsWith("http://127.0.0.1:") || rawUrl.startsWith("http://localhost:"))) {
            return true
        }
        return RadioBrowserRepository.isSafePublicStreamUrl(rawUrl)
    }

    companion object {
        private const val MAX_REDIRECT_HOPS = 5
        private const val UPSTREAM_READY_WAIT_MS = 12_000L
        private const val STREAM_CHUNK_BYTES = 4 * 1024
        private const val PRE_ROLL_BUFFER_BYTES = 48 * 1024
        private const val SUBSCRIBER_QUEUE_CHUNKS = 48
        private val END_OF_STREAM_SENTINEL = ByteArray(0)

        /** Test-only flag allowing local mock HTTP servers on 127.0.0.1 during JVM unit tests. */
        @Volatile
        internal var allowLoopbackForTests: Boolean = false

        fun isHttpUrl(rawUrl: String): Boolean =
            rawUrl.startsWith("http://", ignoreCase = true) ||
                rawUrl.startsWith("https://", ignoreCase = true)

        internal fun resolveRedirectUrl(baseUrl: String, location: String): String? {
            return runCatching {
                URI(baseUrl).resolve(location).toString()
            }.getOrNull()
        }
    }
}
