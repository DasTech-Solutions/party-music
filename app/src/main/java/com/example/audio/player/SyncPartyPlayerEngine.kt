package com.example.audio.player

import android.content.Context
import android.media.AudioManager
import android.net.Uri
import android.os.SystemClock
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.example.core.common.DiagnosticLogger
import com.example.core.model.PlaybackState
import com.example.core.model.RepeatMode
import com.example.core.model.Track
import com.example.network.client.RemoteSyncCommand
import com.example.sync.ClockSyncEngine
import com.example.sync.DriftCorrectionAction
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

/**
 * Shared Media3 ExoPlayer engine supporting both:
 * 1) Authoritative Host Playback (local storage URI + scheduled start broadcast)
 * 2) Synchronized Guest Listener Playback (Host HTTP LAN stream + clock-scheduled start + live drift correction)
 */
class SyncPartyPlayerEngine(
    private val context: Context,
    private val clockSyncEngine: ClockSyncEngine
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private val exoPlayer: ExoPlayer = ExoPlayer.Builder(context)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                .build(),
            true
        )
        .setHandleAudioBecomingNoisy(true)
        .build()

    private val _playbackState = MutableStateFlow(PlaybackState())
    val playbackState: StateFlow<PlaybackState> = _playbackState.asStateFlow()

    private val _localVolume = MutableStateFlow(readSystemVolumeNormalized())
    val localVolume: StateFlow<Float> = _localVolume.asStateFlow()

    private var positionTickerJob: Job? = null
    private var scheduledPlayJob: Job? = null
    private var guestDriftLoopJob: Job? = null

    private var lastRemoteCommand: RemoteSyncCommand? = null
    private var lastLoadedRemoteUrl: String? = null
    private var driftCorrectionsCount: Int = 0
    private var latestEstimatedDriftMs: Long = 0L

    private var onTrackEndedCallback: (() -> Unit)? = null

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
                if (state == Player.STATE_ENDED) {
                    onTrackEndedCallback?.invoke()
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                _playbackState.update { it.copy(isPlaying = isPlaying) }
            }
        })
        startPositionTicker()
    }

    fun setOnTrackEnded(callback: () -> Unit) {
        onTrackEndedCallback = callback
    }

    fun playHostTrack(
        track: Track,
        queue: List<Track>,
        queueIndex: Int,
        scheduleLeadMs: Long = 450L,
        onScheduledBroadcast: (anchorPosMs: Long, scheduledHostTimeMs: Long, isPlaying: Boolean) -> Unit
    ) {
        guestDriftLoopJob?.cancel()
        scheduledPlayJob?.cancel()
        lastRemoteCommand = null
        lastLoadedRemoteUrl = null

        val mediaItem = MediaItem.Builder()
            .setUri(Uri.parse(track.uriString))
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(track.title)
                    .setArtist(track.artist)
                    .setAlbumTitle(track.album)
                    .build()
            )
            .build()

        exoPlayer.playbackParameters = PlaybackParameters.DEFAULT
        exoPlayer.setMediaItem(mediaItem)
        exoPlayer.prepare()
        exoPlayer.playWhenReady = false

        val scheduledHostTime = SystemClock.elapsedRealtime() + scheduleLeadMs
        _playbackState.update {
            it.copy(
                currentTrack = track,
                queue = queue,
                queueIndex = queueIndex,
                durationMs = track.durationMs,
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
        }
    }

    fun toggleHostPlayPause(
        scheduleLeadMs: Long = 300L,
        onBroadcast: (anchorPosMs: Long, scheduledHostTimeMs: Long, isPlaying: Boolean) -> Unit
    ) {
        val currentTrack = _playbackState.value.currentTrack ?: return
        scheduledPlayJob?.cancel()

        if (exoPlayer.isPlaying || exoPlayer.playWhenReady) {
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
            }
        } else {
            onBroadcast(target, SystemClock.elapsedRealtime(), false)
        }
    }

    fun applyRemoteSyncCommand(
        cmd: RemoteSyncCommand,
        onTelemetryTick: (bufferPct: Int, posMs: Long, driftMs: Long, isReady: Boolean) -> Unit
    ) {
        scope.launch {
            lastRemoteCommand = cmd
            scheduledPlayJob?.cancel()

            if (lastLoadedRemoteUrl != cmd.streamUrl) {
                lastLoadedRemoteUrl = cmd.streamUrl
                val item = MediaItem.Builder()
                    .setUri(Uri.parse(cmd.streamUrl))
                    .setMediaMetadata(
                        MediaMetadata.Builder()
                            .setTitle(cmd.track.title)
                            .setArtist(cmd.track.artist)
                            .setAlbumTitle(cmd.track.album)
                            .build()
                    )
                    .build()
                exoPlayer.setMediaItem(item)
                exoPlayer.prepare()
                DiagnosticLogger.info("GuestPlayer", "Buffering LAN stream: ${cmd.track.title}")
            }

            _playbackState.update {
                it.copy(
                    currentTrack = cmd.track,
                    durationMs = cmd.track.durationMs,
                    scheduledStartHostTimeMs = cmd.scheduledHostTimeMs
                )
            }

            if (!cmd.isPlaying) {
                exoPlayer.pause()
                exoPlayer.playbackParameters = PlaybackParameters.DEFAULT
                exoPlayer.seekTo(cmd.anchorPositionMs.coerceAtLeast(0L))
                latestEstimatedDriftMs = 0L
                _playbackState.update { it.copy(isPlaying = false, positionMs = cmd.anchorPositionMs, playbackSpeed = 1.0f) }
                onTelemetryTick(currentBufferPercent, cmd.anchorPositionMs, 0L, true)
                return@launch
            }

            val localStartTime = clockSyncEngine.hostToLocalTime(cmd.scheduledHostTimeMs)
            val nowLocal = SystemClock.elapsedRealtime()

            if (localStartTime > nowLocal) {
                exoPlayer.pause()
                exoPlayer.seekTo(cmd.anchorPositionMs.coerceAtLeast(0L))
                scheduledPlayJob = scope.launch {
                    val waitMs = (localStartTime - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
                    if (waitMs > 0L) delay(waitMs)
                    exoPlayer.playbackParameters = PlaybackParameters.DEFAULT
                    exoPlayer.play()
                }
            } else {
                val expectedNow = clockSyncEngine.computeExpectedPositionMs(
                    anchorTrackPositionMs = cmd.anchorPositionMs,
                    anchorHostTimeMs = cmd.scheduledHostTimeMs,
                    currentHostTimeMs = clockSyncEngine.localToHostTime(nowLocal),
                    isPlaying = true
                )
                exoPlayer.seekTo(expectedNow)
                exoPlayer.playbackParameters = PlaybackParameters.DEFAULT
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
            while (isActive) {
                delay(1500L)
                val cmd = lastRemoteCommand ?: continue
                if (!cmd.isPlaying || exoPlayer.playbackState != Player.STATE_READY) {
                    onTelemetryTick(
                        currentBufferPercent,
                        exoPlayer.currentPosition.coerceAtLeast(0L),
                        0L,
                        exoPlayer.playbackState == Player.STATE_READY
                    )
                    continue
                }

                val currentHostTime = clockSyncEngine.localToHostTime(SystemClock.elapsedRealtime())
                val expectedPos = clockSyncEngine.computeExpectedPositionMs(
                    anchorTrackPositionMs = cmd.anchorPositionMs,
                    anchorHostTimeMs = cmd.scheduledHostTimeMs,
                    currentHostTimeMs = currentHostTime,
                    isPlaying = true
                )
                val actualPos = exoPlayer.currentPosition.coerceAtLeast(0L)
                val action = clockSyncEngine.evaluateDriftCorrection(expectedPos, actualPos)

                when (action) {
                    DriftCorrectionAction.None -> {
                        latestEstimatedDriftMs = expectedPos - actualPos
                        if (exoPlayer.playbackParameters.speed != 1.0f) {
                            exoPlayer.playbackParameters = PlaybackParameters.DEFAULT
                            _playbackState.update { it.copy(playbackSpeed = 1.0f) }
                        }
                    }
                    is DriftCorrectionAction.AdjustPlaybackSpeed -> {
                        latestEstimatedDriftMs = action.driftMs
                        driftCorrectionsCount++
                        exoPlayer.playbackParameters = PlaybackParameters(action.speed)
                        _playbackState.update { it.copy(playbackSpeed = action.speed) }
                    }
                    is DriftCorrectionAction.HardSeek -> {
                        latestEstimatedDriftMs = action.driftMs
                        driftCorrectionsCount++
                        exoPlayer.playbackParameters = PlaybackParameters.DEFAULT
                        exoPlayer.seekTo(action.targetPositionMs)
                        _playbackState.update { it.copy(playbackSpeed = 1.0f) }
                        DiagnosticLogger.info("DriftSync", "Hard re-sync seek by ${action.driftMs}ms -> ${action.targetPositionMs}ms")
                    }
                }

                onTelemetryTick(
                    currentBufferPercent,
                    actualPos,
                    latestEstimatedDriftMs,
                    true
                )
            }
        }
    }

    fun forceGuestResync() {
        val cmd = lastRemoteCommand ?: return
        if (!cmd.isPlaying) return
        val expected = clockSyncEngine.computeExpectedPositionMs(
            anchorTrackPositionMs = cmd.anchorPositionMs,
            anchorHostTimeMs = cmd.scheduledHostTimeMs,
            currentHostTimeMs = clockSyncEngine.localToHostTime(SystemClock.elapsedRealtime()),
            isPlaying = true
        )
        exoPlayer.playbackParameters = PlaybackParameters.DEFAULT
        exoPlayer.seekTo(expected)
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
        lastRemoteCommand = null
        lastLoadedRemoteUrl = null
        exoPlayer.stop()
        exoPlayer.clearMediaItems()
        exoPlayer.playbackParameters = PlaybackParameters.DEFAULT
        _playbackState.value = PlaybackState()
    }

    fun release() {
        positionTickerJob?.cancel()
        scheduledPlayJob?.cancel()
        guestDriftLoopJob?.cancel()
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
