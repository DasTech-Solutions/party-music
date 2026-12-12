package com.example.audio.player

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioManager
import android.net.Network
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.example.audio.cache.GuestTrackCacheManager
import com.example.core.common.DiagnosticLogger
import com.example.core.model.PlaybackState
import com.example.core.model.RepeatMode
import com.example.core.model.Track
import com.example.network.client.RemoteSyncCommand
import com.example.sync.ClockSyncEngine
import com.example.sync.DriftCorrectionAction
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Shared Media3 ExoPlayer engine supporting both:
 * 1) Authoritative Host Playback (local storage URI + scheduled start + periodic real-position anchors)
 * 2) Synchronized Guest Listener Playback (LAN-tuned buffers + low-latency Wi-Fi/CPU wake locks + smooth drift lock)
 */
@OptIn(UnstableApi::class)
class SyncPartyPlayerEngine(
    private val context: Context,
    private val clockSyncEngine: ClockSyncEngine,
    private val trackCacheManager: GuestTrackCacheManager = GuestTrackCacheManager(context),
    private val wifiNetworkProvider: () -> Network? = { null }
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val powerManager = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
    private val wifiManager = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager

    private var cpuWakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    private val exoPlayer: ExoPlayer = run {
        // LAN-tuned LoadControl: fast start (350ms), fast rebuffer recovery (600ms instead of 5000ms),
        // and continuous HTTP streaming (6s..15s buffer instead of 50s idle pauses).
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs = */ 6_000,
                /* maxBufferMs = */ 15_000,
                /* bufferForPlaybackMs = */ 350,
                /* bufferForPlaybackAfterRebufferMs = */ 600
            )
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()

        val httpFactory = DefaultHttpDataSource.Factory()
            .setConnectTimeoutMs(12_000)
            .setReadTimeoutMs(25_000)
            .setAllowCrossProtocolRedirects(true)

        val mediaSourceFactory = DefaultMediaSourceFactory(
            DefaultDataSource.Factory(appContext, httpFactory)
        )

        ExoPlayer.Builder(appContext)
            .setLoadControl(loadControl)
            .setMediaSourceFactory(mediaSourceFactory)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                true
            )
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setHandleAudioBecomingNoisy(true)
            .build()
    }

    private val _playbackState = MutableStateFlow(PlaybackState())
    val playbackState: StateFlow<PlaybackState> = _playbackState.asStateFlow()

    private val _localVolume = MutableStateFlow(readSystemVolumeNormalized())
    val localVolume: StateFlow<Float> = _localVolume.asStateFlow()

    private var positionTickerJob: Job? = null
    private var scheduledPlayJob: Job? = null
    private var guestDriftLoopJob: Job? = null
    private var hostAnchorLoopJob: Job? = null

    private var lastRemoteCommand: RemoteSyncCommand? = null
    private var lastLoadedRemoteUrl: String? = null
    private var lastLoadedRemoteTrackId: String? = null
    private var isPlayingFromLocalCache: Boolean = false
    private var pendingReadySyncSnap: Boolean = false
    private var lastHardSeekRealtimeMs: Long = 0L
    private var lastAppliedSpeed: Float = 1.0f
    private var lastErrorRecoveryRealtimeMs: Long = 0L
    private var driftCorrectionsCount: Int = 0
    private var latestEstimatedDriftMs: Long = 0L

    private var onTrackEndedCallback: (() -> Unit)? = null
    private var activeHostAnchorBroadcaster: ((anchorPosMs: Long, scheduledHostTimeMs: Long, isPlaying: Boolean) -> Unit)? = null
    private var activeHostDirectFallbackTrack: Track? = null
    private var hostUsedRelayFallback: Boolean = false

    val currentBufferPercent: Int
        get() = exoPlayer.bufferedPercentage.coerceIn(0, 100)

    val driftCorrectionsApplied: Int
        get() = driftCorrectionsCount

    val latestDriftMs: Long
        get() = latestEstimatedDriftMs

    init {
        exoPlayer.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                _playbackState.update {
                    it.copy(
                        isBuffering = state == Player.STATE_BUFFERING,
                        durationMs = exoPlayer.duration.takeIf { d -> d > 0 } ?: it.durationMs
                    )
                }
                if (state == Player.STATE_READY && pendingReadySyncSnap) {
                    val cmd = lastRemoteCommand
                    if (cmd != null && cmd.isPlaying && clockSyncEngine.hasSyncLock) {
                        val nowLocal = SystemClock.elapsedRealtime()
                        val localStart = clockSyncEngine.hostToLocalTime(cmd.scheduledHostTimeMs)
                        if (nowLocal >= localStart) {
                            val expectedNow = clampToTrackDuration(
                                clockSyncEngine.computeExpectedPositionMs(
                                    anchorTrackPositionMs = cmd.anchorPositionMs,
                                    anchorHostTimeMs = cmd.scheduledHostTimeMs,
                                    currentHostTimeMs = clockSyncEngine.localToHostTime(nowLocal),
                                    isPlaying = true
                                )
                            )
                            val diff = abs(expectedNow - exoPlayer.currentPosition)
                            if (diff >= 35L) {
                                exoPlayer.seekTo(expectedNow)
                                lastHardSeekRealtimeMs = nowLocal
                            }
                            exoPlayer.play()
                            pendingReadySyncSnap = false
                        }
                    } else {
                        pendingReadySyncSnap = false
                    }
                }
                if (state == Player.STATE_ENDED) {
                    onTrackEndedCallback?.invoke()
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                _playbackState.update { it.copy(isPlaying = isPlaying) }
            }

            override fun onPlayerError(error: PlaybackException) {
                DiagnosticLogger.error(
                    "PlayerEngine",
                    "ExoPlayer error (${error.errorCodeName}): ${error.message}"
                )
                val now = SystemClock.elapsedRealtime()
                val cmd = lastRemoteCommand

                // Host fallback: if Host local loopback relay failed for a live radio, fall back to direct upstream URL
                if (cmd == null) {
                    val fallbackTrack = activeHostDirectFallbackTrack
                    if (fallbackTrack != null && !hostUsedRelayFallback && fallbackTrack.uriString.startsWith("http", ignoreCase = true)) {
                        hostUsedRelayFallback = true
                        DiagnosticLogger.warn(
                            "HostPlayer",
                            "Local radio relay loopback error; falling back to direct stream for '${fallbackTrack.title}'"
                        )
                        scope.launch {
                            delay(250L)
                            exoPlayer.stop()
                            exoPlayer.setMediaItem(buildMediaItem(fallbackTrack, Uri.parse(fallbackTrack.uriString)))
                            exoPlayer.prepare()
                            exoPlayer.playWhenReady = true
                        }
                    }
                    return
                }

                // Auto-recover transient Guest LAN HTTP / Live Radio relay hiccup without permanently freezing playback
                if (cmd.isPlaying && now - lastErrorRecoveryRealtimeMs > 2_500L) {
                    lastErrorRecoveryRealtimeMs = now
                    scope.launch {
                        val isRadio = cmd.track.id.startsWith("radio_")
                        delay(if (isRadio) 900L else 450L)
                        val activeCmd = lastRemoteCommand ?: return@launch
                        if (!activeCmd.isPlaying) return@launch

                        if (activeCmd.track.id.startsWith("radio_")) {
                            // Never seek on an infinite live radio stream; cleanly re-open the Host relay URL
                            DiagnosticLogger.info(
                                "GuestPlayer",
                                "Reconnecting Live Radio relay stream for '${activeCmd.track.title}'"
                            )
                            exoPlayer.stop()
                            exoPlayer.setMediaItem(buildMediaItem(activeCmd.track, Uri.parse(activeCmd.streamUrl)))
                            exoPlayer.prepare()
                            exoPlayer.playWhenReady = true
                            return@launch
                        }

                        val expected = clampToTrackDuration(
                            clockSyncEngine.computeExpectedPositionMs(
                                anchorTrackPositionMs = activeCmd.anchorPositionMs,
                                anchorHostTimeMs = activeCmd.scheduledHostTimeMs,
                                currentHostTimeMs = clockSyncEngine.localToHostTime(SystemClock.elapsedRealtime()),
                                isPlaying = true
                            )
                        )
                        val cachedLocal = trackCacheManager.getCachedFile(activeCmd.track.id)
                        if (cachedLocal != null && !isPlayingFromLocalCache) {
                            DiagnosticLogger.info(
                                "GuestPlayer",
                                "Recovering seamlessly from local cached file at ${expected}ms"
                            )
                            loadLocalCachedMediaItem(activeCmd.track, cachedLocal, expected, playWhenReady = true)
                        } else {
                            DiagnosticLogger.info("GuestPlayer", "Auto-recovering stream at ${expected}ms after transient error")
                            exoPlayer.prepare()
                            exoPlayer.seekTo(expected)
                            exoPlayer.playWhenReady = true
                        }
                    }
                }
            }
        })
        startPositionTicker()
    }

    /**
     * Holds CPU PARTIAL_WAKE_LOCK and Low-Latency Wi-Fi Lock while Hosting or Listening so
     * Android Wi-Fi power-save and screen-off Doze do not stall or stutter audio streaming.
     */
    @SuppressLint("WakelockTimeout")
    @Suppress("DEPRECATION")
    fun acquirePartyPowerLocks() {
        runCatching {
            if (cpuWakeLock == null) {
                cpuWakeLock = powerManager?.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK,
                    "SyncParty::AudioSyncWakeLock"
                )?.apply { setReferenceCounted(false) }
            }
            if (cpuWakeLock?.isHeld == false) {
                cpuWakeLock?.acquire(4 * 60 * 60 * 1000L) // safety cap: 4 hours
            }
        }
        runCatching {
            if (wifiLock == null) {
                val lockMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                } else {
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF
                }
                wifiLock = wifiManager?.createWifiLock(lockMode, "SyncParty::LowLatencyWifiLock")?.apply {
                    setReferenceCounted(false)
                }
            }
            if (wifiLock?.isHeld == false) {
                wifiLock?.acquire()
            }
        }
    }

    fun releasePartyPowerLocks() {
        runCatching {
            if (wifiLock?.isHeld == true) wifiLock?.release()
        }
        runCatching {
            if (cpuWakeLock?.isHeld == true) cpuWakeLock?.release()
        }
    }

    fun setOnTrackEnded(callback: () -> Unit) {
        onTrackEndedCallback = callback
    }

    fun playHostTrack(
        track: Track,
        queue: List<Track>,
        queueIndex: Int,
        scheduleLeadMs: Long = 450L,
        playbackUriOverride: String? = null,
        onScheduledBroadcast: (anchorPosMs: Long, scheduledHostTimeMs: Long, isPlaying: Boolean) -> Unit
    ) {
        guestDriftLoopJob?.cancel()
        scheduledPlayJob?.cancel()
        hostAnchorLoopJob?.cancel()
        lastRemoteCommand = null
        lastLoadedRemoteUrl = null
        lastLoadedRemoteTrackId = null
        isPlayingFromLocalCache = false
        activeHostAnchorBroadcaster = onScheduledBroadcast
        activeHostDirectFallbackTrack = if (!playbackUriOverride.isNullOrBlank()) track else null
        hostUsedRelayFallback = false
        lastAppliedSpeed = 1.0f

        val effectiveUri = playbackUriOverride?.takeIf { it.isNotBlank() } ?: track.uriString
        val mediaItem = buildMediaItem(track, Uri.parse(effectiveUri))

        exoPlayer.stop()
        exoPlayer.clearMediaItems()
        exoPlayer.playbackParameters = PlaybackParameters.DEFAULT
        exoPlayer.setMediaItem(mediaItem)
        exoPlayer.prepare()
        exoPlayer.playWhenReady = false

        val isLiveRadio = track.id.startsWith("radio_")
        val effectiveLead = if (isLiveRadio) scheduleLeadMs.coerceAtMost(250L) else scheduleLeadMs
        val scheduledHostTime = SystemClock.elapsedRealtime() + effectiveLead
        _playbackState.update {
            it.copy(
                currentTrack = track,
                queue = queue,
                queueIndex = queueIndex,
                durationMs = if (isLiveRadio) 0L else track.durationMs,
                positionMs = 0L,
                isBuffering = true,
                scheduledStartHostTimeMs = scheduledHostTime,
                playbackSpeed = 1.0f
            )
        }

        // Notify connected clients first so they begin buffering ahead of scheduledStartHostTime
        onScheduledBroadcast(0L, scheduledHostTime, true)

        scheduledPlayJob = scope.launch {
            val waitMs = (scheduledHostTime - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
            if (waitMs > 0L) delay(waitMs)
            exoPlayer.playWhenReady = true
            DiagnosticLogger.info("HostPlayer", "Started '${track.title}' at scheduled host time $scheduledHostTime")
            startHostPeriodicAnchorLoop(onScheduledBroadcast)
        }
    }

    fun toggleHostPlayPause(
        scheduleLeadMs: Long = 300L,
        onBroadcast: (anchorPosMs: Long, scheduledHostTimeMs: Long, isPlaying: Boolean) -> Unit
    ) {
        val currentTrack = _playbackState.value.currentTrack ?: return
        scheduledPlayJob?.cancel()
        activeHostAnchorBroadcaster = onBroadcast

        if (exoPlayer.isPlaying || exoPlayer.playWhenReady) {
            hostAnchorLoopJob?.cancel()
            val pos = exoPlayer.currentPosition.coerceAtLeast(0L)
            exoPlayer.pause()
            val hostTime = SystemClock.elapsedRealtime()
            _playbackState.update { it.copy(isPlaying = false, positionMs = pos) }
            onBroadcast(pos, hostTime, false)
            DiagnosticLogger.info("HostPlayer", "Paused '${currentTrack.title}' at ${pos}ms")
        } else {
            val pos = exoPlayer.currentPosition.coerceAtLeast(0L)
            val scheduledHostTime = SystemClock.elapsedRealtime() + scheduleLeadMs
            onBroadcast(pos, scheduledHostTime, true)
            scheduledPlayJob = scope.launch {
                val waitMs = (scheduledHostTime - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
                if (waitMs > 0L) delay(waitMs)
                exoPlayer.play()
                startHostPeriodicAnchorLoop(onBroadcast)
            }
            DiagnosticLogger.info("HostPlayer", "Scheduled resume '${currentTrack.title}' at ${pos}ms")
        }
    }

    fun seekHostTo(
        positionMs: Long,
        scheduleLeadMs: Long = 350L,
        onBroadcast: (anchorPosMs: Long, scheduledHostTimeMs: Long, isPlaying: Boolean) -> Unit
    ) {
        val target = positionMs.coerceAtLeast(0L)
        scheduledPlayJob?.cancel()
        hostAnchorLoopJob?.cancel()
        activeHostAnchorBroadcaster = onBroadcast
        val wasPlaying = exoPlayer.isPlaying || exoPlayer.playWhenReady
        exoPlayer.pause()
        exoPlayer.seekTo(target)
        _playbackState.update { it.copy(positionMs = target) }

        if (wasPlaying) {
            val scheduledHostTime = SystemClock.elapsedRealtime() + scheduleLeadMs
            onBroadcast(target, scheduledHostTime, true)
            scheduledPlayJob = scope.launch {
                val waitMs = (scheduledHostTime - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
                if (waitMs > 0L) delay(waitMs)
                exoPlayer.play()
                startHostPeriodicAnchorLoop(onBroadcast)
            }
        } else {
            onBroadcast(target, SystemClock.elapsedRealtime(), false)
        }
    }

    /**
     * Periodically broadcasts the Host's REAL ExoPlayer playback position + monotonic clock so
     * Guests never accumulate slow audio-clock drift or initial local-prepare offset.
     */
    private fun startHostPeriodicAnchorLoop(
        onBroadcast: (anchorPosMs: Long, scheduledHostTimeMs: Long, isPlaying: Boolean) -> Unit
    ) {
        hostAnchorLoopJob?.cancel()
        hostAnchorLoopJob = scope.launch {
            // Confirm exact live position shortly after Host decoder starts outputting audio
            delay(900L)
            while (isActive) {
                if (exoPlayer.playbackState == Player.STATE_READY && exoPlayer.isPlaying) {
                    val livePos = exoPlayer.currentPosition.coerceAtLeast(0L)
                    val hostNow = SystemClock.elapsedRealtime()
                    onBroadcast(livePos, hostNow, true)
                }
                delay(3_500L)
            }
        }
    }

    fun prefetchRemoteTrack(trackId: String, streamUrl: String) {
        trackCacheManager.prefetchTrack(
            trackId = trackId,
            streamUrl = streamUrl,
            wifiNetworkProvider = wifiNetworkProvider
        )
    }

    fun clearGuestTrackCache() {
        trackCacheManager.clearPartyCache()
    }

    private fun buildMediaItem(track: Track, uri: Uri): MediaItem =
        MediaItem.Builder()
            .setUri(uri)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(track.title)
                    .setArtist(track.artist)
                    .setAlbumTitle(track.album)
                    .build()
            )
            .build()

    private fun loadLocalCachedMediaItem(
        track: Track,
        localFile: File,
        seekPositionMs: Long,
        playWhenReady: Boolean
    ) {
        isPlayingFromLocalCache = true
        exoPlayer.setMediaItem(buildMediaItem(track, Uri.fromFile(localFile)))
        exoPlayer.prepare()
        exoPlayer.seekTo(clampToTrackDuration(seekPositionMs))
        exoPlayer.playWhenReady = playWhenReady
    }

    fun applyRemoteSyncCommand(
        cmd: RemoteSyncCommand,
        onTelemetryTick: (bufferPct: Int, posMs: Long, driftMs: Long, isReady: Boolean) -> Unit
    ) {
        scope.launch {
            val sameTrackAlreadyLoaded = lastLoadedRemoteUrl == cmd.streamUrl
            val alreadyPlayingSameTrack = sameTrackAlreadyLoaded &&
                cmd.isPlaying &&
                exoPlayer.playbackState == Player.STATE_READY &&
                exoPlayer.isPlaying

            lastRemoteCommand = cmd
            val isLiveRadio = cmd.track.id.startsWith("radio_")
            val cachedFile = if (isLiveRadio) null else trackCacheManager.getCachedFile(cmd.track.id)

            if (!sameTrackAlreadyLoaded) {
                scheduledPlayJob?.cancel()
                pendingReadySyncSnap = false
                lastLoadedRemoteUrl = cmd.streamUrl
                lastLoadedRemoteTrackId = cmd.track.id
                lastHardSeekRealtimeMs = 0L
                applyPlaybackSpeedIfChanged(1.0f)

                // Immediately halt the previous track (and any old background track cache download)
                // so old local music can NEVER keep playing underneath when Host switches to Live Radio.
                trackCacheManager.cancelActiveDownloads(keepTrackId = if (isLiveRadio) null else cmd.track.id)
                exoPlayer.stop()
                exoPlayer.clearMediaItems()

                if (cachedFile != null) {
                    // Instant zero-network local playback (already pre-fetched or repeated!)
                    isPlayingFromLocalCache = true
                    exoPlayer.setMediaItem(buildMediaItem(cmd.track, Uri.fromFile(cachedFile)))
                    exoPlayer.prepare()
                    DiagnosticLogger.info(
                        "GuestPlayer",
                        "Playing from local cache (0% network lag): ${cmd.track.title}"
                    )
                } else {
                    // Instant 0ms live LAN HTTP stream (+ parallel background caching for non-live tracks)
                    isPlayingFromLocalCache = false
                    exoPlayer.setMediaItem(buildMediaItem(cmd.track, Uri.parse(cmd.streamUrl)))
                    exoPlayer.prepare()
                    if (isLiveRadio) {
                        DiagnosticLogger.info("GuestPlayer", "Streaming Live Radio relay: ${cmd.track.title}")
                    } else {
                        DiagnosticLogger.info(
                            "GuestPlayer",
                            "Streaming LAN + caching in background: ${cmd.track.title}"
                        )
                        trackCacheManager.prefetchTrack(
                            trackId = cmd.track.id,
                            streamUrl = cmd.streamUrl,
                            wifiNetworkProvider = wifiNetworkProvider
                        ) { downloadedFile ->
                            // If paused when background transfer finishes, silently upgrade to local file
                            scope.launch {
                                val active = lastRemoteCommand ?: return@launch
                                if (active.track.id == cmd.track.id &&
                                    !isPlayingFromLocalCache &&
                                    !active.isPlaying &&
                                    !exoPlayer.isPlaying
                                ) {
                                    loadLocalCachedMediaItem(
                                        track = active.track,
                                        localFile = downloadedFile,
                                        seekPositionMs = active.anchorPositionMs,
                                        playWhenReady = false
                                    )
                                    DiagnosticLogger.info(
                                        "GuestPlayer",
                                        "Silently upgraded paused track to local cache: ${active.track.title}"
                                    )
                                }
                            }
                        }
                    }
                }
            }

            _playbackState.update {
                it.copy(
                    currentTrack = cmd.track,
                    durationMs = if (isLiveRadio) 0L else (cmd.track.durationMs.takeIf { d -> d > 0 } ?: it.durationMs),
                    scheduledStartHostTimeMs = cmd.scheduledHostTimeMs
                )
            }

            if (isLiveRadio) {
                scheduledPlayJob?.cancel()
                pendingReadySyncSnap = false
                applyPlaybackSpeedIfChanged(1.0f)
                if (cmd.isPlaying) {
                    // If a previous live radio attempt failed or ended, re-prepare cleanly on Host anchor!
                    if (sameTrackAlreadyLoaded &&
                        (exoPlayer.playbackState == Player.STATE_IDLE || exoPlayer.playbackState == Player.STATE_ENDED)
                    ) {
                        exoPlayer.setMediaItem(buildMediaItem(cmd.track, Uri.parse(cmd.streamUrl)))
                        exoPlayer.prepare()
                    }
                    exoPlayer.playWhenReady = true
                    if (guestDriftLoopJob?.isActive != true) {
                        startGuestDriftCorrectionLoop(onTelemetryTick)
                    }
                } else {
                    exoPlayer.pause()
                }
                return@launch
            }

            if (!cmd.isPlaying) {
                scheduledPlayJob?.cancel()
                pendingReadySyncSnap = false
                exoPlayer.pause()
                applyPlaybackSpeedIfChanged(1.0f)
                val targetPausePos = clampToTrackDuration(cmd.anchorPositionMs)
                if (!isPlayingFromLocalCache && cachedFile != null) {
                    loadLocalCachedMediaItem(cmd.track, cachedFile, targetPausePos, playWhenReady = false)
                } else {
                    exoPlayer.seekTo(targetPausePos)
                }
                latestEstimatedDriftMs = 0L
                _playbackState.update { it.copy(isPlaying = false, positionMs = cmd.anchorPositionMs, playbackSpeed = 1.0f) }
                onTelemetryTick(currentBufferPercent, cmd.anchorPositionMs, 0L, true)
                return@launch
            }

            // If this is a periodic anchor refresh for the SAME already-playing track,
            // do NOT pause or interrupt ExoPlayer — let the smooth drift loop gently hold lock!
            if (alreadyPlayingSameTrack && clockSyncEngine.hasSyncLock) {
                val expectedNow = clampToTrackDuration(
                    clockSyncEngine.computeExpectedPositionMs(
                        anchorTrackPositionMs = cmd.anchorPositionMs,
                        anchorHostTimeMs = cmd.scheduledHostTimeMs,
                        currentHostTimeMs = clockSyncEngine.localToHostTime(SystemClock.elapsedRealtime()),
                        isPlaying = true
                    )
                )
                val jumpMs = abs(expectedNow - exoPlayer.currentPosition)
                // Only immediate-seek if Host performed a real manual seek (> 650ms jump)
                if (jumpMs > 650L) {
                    if (!isPlayingFromLocalCache && cachedFile != null) {
                        // Seamlessly upgrade to local cached file during Host seek for instant zero-lag seeks
                        loadLocalCachedMediaItem(cmd.track, cachedFile, expectedNow, playWhenReady = true)
                        DiagnosticLogger.info("GuestPlayer", "Upgraded to local cache on seek -> ${expectedNow}ms")
                    } else {
                        exoPlayer.seekTo(expectedNow)
                    }
                    lastHardSeekRealtimeMs = SystemClock.elapsedRealtime()
                    applyPlaybackSpeedIfChanged(1.0f)
                }
                if (guestDriftLoopJob?.isActive != true) {
                    startGuestDriftCorrectionLoop(onTelemetryTick)
                }
                return@launch
            }

            scheduledPlayJob?.cancel()
            val localStartTime = if (clockSyncEngine.hasSyncLock) {
                clockSyncEngine.hostToLocalTime(cmd.scheduledHostTimeMs)
            } else {
                SystemClock.elapsedRealtime()
            }
            val nowLocal = SystemClock.elapsedRealtime()

            if (clockSyncEngine.hasSyncLock && localStartTime > nowLocal && (localStartTime - nowLocal) < 10_000L) {
                pendingReadySyncSnap = false
                exoPlayer.pause()
                exoPlayer.seekTo(clampToTrackDuration(cmd.anchorPositionMs))
                scheduledPlayJob = scope.launch {
                    val waitMs = (localStartTime - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
                    if (waitMs > 0L) delay(waitMs)
                    applyPlaybackSpeedIfChanged(1.0f)
                    if (exoPlayer.playbackState == Player.STATE_READY) {
                        exoPlayer.play()
                    } else {
                        pendingReadySyncSnap = true
                        exoPlayer.playWhenReady = true
                    }
                }
            } else {
                val expectedNow = if (clockSyncEngine.hasSyncLock) {
                    clampToTrackDuration(
                        clockSyncEngine.computeExpectedPositionMs(
                            anchorTrackPositionMs = cmd.anchorPositionMs,
                            anchorHostTimeMs = cmd.scheduledHostTimeMs,
                            currentHostTimeMs = clockSyncEngine.localToHostTime(nowLocal),
                            isPlaying = true
                        )
                    )
                } else {
                    clampToTrackDuration(cmd.anchorPositionMs)
                }
                pendingReadySyncSnap = exoPlayer.playbackState != Player.STATE_READY
                exoPlayer.seekTo(expectedNow)
                lastHardSeekRealtimeMs = nowLocal
                applyPlaybackSpeedIfChanged(1.0f)
                exoPlayer.play()
            }

            startGuestDriftCorrectionLoop(onTelemetryTick)
        }
    }

    private fun startGuestDriftCorrectionLoop(
        onTelemetryTick: (bufferPct: Int, posMs: Long, driftMs: Long, isReady: Boolean) -> Unit
    ) {
        guestDriftLoopJob?.cancel()
        guestDriftLoopJob = scope.launch {
            var tickCount = 0
            while (isActive) {
                delay(800L)
                tickCount++
                val cmd = lastRemoteCommand ?: continue
                if (cmd.track.id.startsWith("radio_")) {
                    if (tickCount % 3 == 0) {
                        onTelemetryTick(
                            currentBufferPercent,
                            exoPlayer.currentPosition.coerceAtLeast(0L),
                            0L,
                            exoPlayer.playbackState == Player.STATE_READY
                        )
                    }
                    continue
                }
                if (!cmd.isPlaying || exoPlayer.playbackState != Player.STATE_READY || !clockSyncEngine.hasSyncLock) {
                    if (tickCount % 3 == 0) {
                        onTelemetryTick(
                            currentBufferPercent,
                            exoPlayer.currentPosition.coerceAtLeast(0L),
                            0L,
                            exoPlayer.playbackState == Player.STATE_READY
                        )
                    }
                    continue
                }

                val nowLocal = SystemClock.elapsedRealtime()
                val currentHostTime = clockSyncEngine.localToHostTime(nowLocal)
                val expectedPos = clampToTrackDuration(
                    clockSyncEngine.computeExpectedPositionMs(
                        anchorTrackPositionMs = cmd.anchorPositionMs,
                        anchorHostTimeMs = cmd.scheduledHostTimeMs,
                        currentHostTimeMs = currentHostTime,
                        isPlaying = true
                    )
                )
                val actualPos = exoPlayer.currentPosition.coerceAtLeast(0L)

                // Use 18ms smooth deadband and 350ms HardSeek threshold to prevent constant resampler chatter & seek stutters
                val action = clockSyncEngine.evaluateDriftCorrection(
                    expectedPositionMs = expectedPos,
                    actualClientPositionMs = actualPos,
                    deadbandMs = 18L,
                    hardSeekThresholdMs = 350L
                )

                when (action) {
                    DriftCorrectionAction.None -> {
                        latestEstimatedDriftMs = expectedPos - actualPos
                        applyPlaybackSpeedIfChanged(1.0f)
                    }
                    is DriftCorrectionAction.AdjustPlaybackSpeed -> {
                        latestEstimatedDriftMs = action.driftMs
                        if (applyPlaybackSpeedIfChanged(action.speed)) {
                            driftCorrectionsCount++
                        }
                    }
                    is DriftCorrectionAction.HardSeek -> {
                        latestEstimatedDriftMs = action.driftMs
                        val cooldownElapsed = (nowLocal - lastHardSeekRealtimeMs) >= 4_500L
                        val bufferedAheadMs = (exoPlayer.bufferedPosition - actualPos).coerceAtLeast(0L)
                        if (cooldownElapsed && bufferedAheadMs >= 800L) {
                            lastHardSeekRealtimeMs = nowLocal
                            driftCorrectionsCount++
                            applyPlaybackSpeedIfChanged(1.0f)
                            exoPlayer.seekTo(clampToTrackDuration(action.targetPositionMs))
                            DiagnosticLogger.info(
                                "DriftSync",
                                "Hard re-sync seek by ${action.driftMs}ms -> ${action.targetPositionMs}ms"
                            )
                        } else {
                            // During cooldown or low buffer, gently bend speed instead of cutting audio!
                            val gentleSpeed = if (action.driftMs > 0L) 1.04f else 0.96f
                            applyPlaybackSpeedIfChanged(gentleSpeed)
                        }
                    }
                }

                if (tickCount % 3 == 0) {
                    onTelemetryTick(
                        currentBufferPercent,
                        actualPos,
                        latestEstimatedDriftMs,
                        true
                    )
                }
            }
        }
    }

    /**
     * Hysteresis guard: only updates ExoPlayer PlaybackParameters when speed changes meaningfully
     * (>= 0.008f) or returns to 1.0f, avoiding continuous SonicAudioProcessor audio jitter.
     */
    private fun applyPlaybackSpeedIfChanged(targetSpeed: Float): Boolean {
        val needsChange = if (targetSpeed == 1.0f) {
            lastAppliedSpeed != 1.0f
        } else {
            abs(targetSpeed - lastAppliedSpeed) >= 0.008f
        }
        if (!needsChange) return false

        lastAppliedSpeed = targetSpeed
        exoPlayer.playbackParameters = if (targetSpeed == 1.0f) {
            PlaybackParameters.DEFAULT
        } else {
            PlaybackParameters(targetSpeed)
        }
        _playbackState.update { it.copy(playbackSpeed = targetSpeed) }
        return true
    }

    private fun clampToTrackDuration(positionMs: Long): Long {
        val safePos = positionMs.coerceAtLeast(0L)
        val knownDur = exoPlayer.duration.takeIf { it > 0L }
            ?: lastRemoteCommand?.track?.durationMs?.takeIf { it > 0L }
            ?: return safePos
        return safePos.coerceAtMost((knownDur - 400L).coerceAtLeast(0L))
    }

    fun forceGuestResync() {
        val cmd = lastRemoteCommand ?: return
        if (!cmd.isPlaying) return
        val expected = clampToTrackDuration(
            clockSyncEngine.computeExpectedPositionMs(
                anchorTrackPositionMs = cmd.anchorPositionMs,
                anchorHostTimeMs = cmd.scheduledHostTimeMs,
                currentHostTimeMs = clockSyncEngine.localToHostTime(SystemClock.elapsedRealtime()),
                isPlaying = true
            )
        )
        applyPlaybackSpeedIfChanged(1.0f)
        exoPlayer.seekTo(expected)
        lastHardSeekRealtimeMs = SystemClock.elapsedRealtime()
        driftCorrectionsCount++
        latestEstimatedDriftMs = 0L
        DiagnosticLogger.info("DriftSync", "Manual force re-sync to ${expected}ms")
    }

    fun toggleShuffle() {
        _playbackState.update { it.copy(shuffleEnabled = !it.shuffleEnabled) }
    }

    fun cycleRepeatMode() {
        _playbackState.update { current ->
            val next = when (current.repeatMode) {
                RepeatMode.OFF -> RepeatMode.ALL
                RepeatMode.ALL -> RepeatMode.ONE
                RepeatMode.ONE -> RepeatMode.OFF
            }
            current.copy(repeatMode = next)
        }
    }

    fun setLocalSpeakerVolume(normalized: Float) {
        val clamped = normalized.coerceIn(0f, 1f)
        _localVolume.value = clamped
        val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val targetIndex = (clamped * maxVol).toInt().coerceIn(0, maxVol)
        runCatching {
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, targetIndex, 0)
        }
    }

    fun stopAndClear() {
        scheduledPlayJob?.cancel()
        guestDriftLoopJob?.cancel()
        hostAnchorLoopJob?.cancel()
        activeHostAnchorBroadcaster = null
        activeHostDirectFallbackTrack = null
        hostUsedRelayFallback = false
        lastRemoteCommand = null
        lastLoadedRemoteUrl = null
        lastLoadedRemoteTrackId = null
        isPlayingFromLocalCache = false
        pendingReadySyncSnap = false
        lastHardSeekRealtimeMs = 0L
        lastAppliedSpeed = 1.0f
        trackCacheManager.cancelActiveDownloads()
        exoPlayer.stop()
        exoPlayer.clearMediaItems()
        exoPlayer.playbackParameters = PlaybackParameters.DEFAULT
        _playbackState.value = PlaybackState()
    }

    fun release() {
        positionTickerJob?.cancel()
        scheduledPlayJob?.cancel()
        guestDriftLoopJob?.cancel()
        hostAnchorLoopJob?.cancel()
        trackCacheManager.clearPartyCache()
        releasePartyPowerLocks()
        exoPlayer.release()
    }

    private fun startPositionTicker() {
        positionTickerJob?.cancel()
        positionTickerJob = scope.launch {
            while (isActive) {
                if (exoPlayer.mediaItemCount > 0) {
                    val pos = exoPlayer.currentPosition.coerceAtLeast(0L)
                    val dur = exoPlayer.duration.takeIf { it > 0 } ?: _playbackState.value.durationMs
                    _playbackState.update { it.copy(positionMs = pos, durationMs = dur) }
                }
                delay(400L)
            }
        }
    }

    private fun readSystemVolumeNormalized(): Float {
        return runCatching {
            val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            val current = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
            current.toFloat() / max.toFloat()
        }.getOrDefault(0.7f)
    }
}
