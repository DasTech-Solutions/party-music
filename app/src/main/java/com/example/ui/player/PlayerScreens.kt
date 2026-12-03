package com.example.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.MonitorHeart
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.common.FormatUtils
import com.example.core.model.PartyRoom
import com.example.core.model.PlaybackState
import com.example.core.model.RepeatMode
import com.example.core.model.SyncDiagnostics
import com.example.network.client.GuestConnectionState
import com.example.ui.components.AnimatedSoundWave
import com.example.ui.components.StatusPill
import com.example.ui.components.StudioCard
import com.example.ui.components.SyncTopBar
import com.example.ui.components.TrackArtwork
import com.example.ui.theme.SyncError
import com.example.ui.theme.SyncSuccess

@Composable
fun HostMusicPlayerScreen(
    activeHostRoom: PartyRoom?,
    connectedDeviceCount: Int,
    playbackState: PlaybackState,
    localVolume: Float,
    onBack: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrevious: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onVolumeChange: (Float) -> Unit,
    onOpenLibrary: () -> Unit,
    onOpenDevices: () -> Unit,
    onOpenQrCode: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onCloseParty: () -> Unit
) {
    var isSeeking by remember { mutableStateOf(false) }
    var seekSliderPos by remember { mutableFloatStateOf(0f) }

    val duration = playbackState.durationMs.coerceAtLeast(1L)
    val displayedProgress = if (isSeeking) seekSliderPos else (playbackState.positionMs.toFloat() / duration.toFloat()).coerceIn(0f, 1f)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                        MaterialTheme.colorScheme.background,
                        MaterialTheme.colorScheme.background
                    )
                )
            ),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        SyncTopBar(
            title = stringResource(R.string.player_host_title),
            subtitle = if (activeHostRoom != null) "Room ${activeHostRoom.roomCode} • $connectedDeviceCount phone(s) synced" else "Local Studio Playback",
            onBack = onBack,
            trailing = {
                Row {
                    if (activeHostRoom != null) {
                        IconButton(onClick = onOpenQrCode, modifier = Modifier.testTag("host_player_qr_btn")) {
                            Icon(Icons.Rounded.QrCode2, contentDescription = "Party QR")
                        }
                        IconButton(onClick = onOpenDevices, modifier = Modifier.testTag("host_player_devices_btn")) {
                            Icon(Icons.Rounded.Devices, contentDescription = "Connected Devices")
                        }
                    }
                    IconButton(onClick = onOpenDiagnostics, modifier = Modifier.testTag("host_player_diag_btn")) {
                        Icon(Icons.Rounded.MonitorHeart, contentDescription = "Sync Diagnostics")
                    }
                }
            }
        )

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 620.dp),
            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            item {
                if (activeHostRoom != null) {
                    StatusPill(
                        text = "MASTER CLOCK • ${activeHostRoom.hostIp} • $connectedDeviceCount LISTENER(S)",
                        dotColor = SyncSuccess
                    )
                }
            }

            item {
                TrackArtwork(
                    artworkUri = playbackState.currentTrack?.artworkUri,
                    contentDescription = playbackState.currentTrack?.title ?: "No Track Selected",
                    size = 248.dp,
                    cornerRadius = 28.dp
                )
            }

            item {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = playbackState.currentTrack?.title ?: "Select a Track to Start the Party",
                        style = MaterialTheme.typography.headlineLarge,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = playbackState.currentTrack?.let { "${it.artist} • ${it.album}" }
                            ?: "Import local MP3, AAC, M4A, or WAV audio files",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            item {
                AnimatedSoundWave(
                    isPlaying = playbackState.isPlaying,
                    barCount = 28,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(38.dp)
                )
            }

            // Seek Timeline
            item {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Slider(
                        value = displayedProgress,
                        onValueChange = {
                            isSeeking = true
                            seekSliderPos = it
                        },
                        onValueChangeFinished = {
                            isSeeking = false
                            onSeekTo((seekSliderPos * duration).toLong())
                        },
                        enabled = playbackState.currentTrack != null,
                        colors = SliderDefaults.colors(
                            thumbColor = MaterialTheme.colorScheme.secondary,
                            activeTrackColor = MaterialTheme.colorScheme.primary
                        ),
                        modifier = Modifier.testTag("host_player_seek_slider")
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = FormatUtils.formatDuration(
                                if (isSeeking) (seekSliderPos * duration).toLong() else playbackState.positionMs
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = FormatUtils.formatDuration(playbackState.durationMs),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Authoritative Transport Controls
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = onToggleShuffle,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("host_player_shuffle_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Shuffle,
                            contentDescription = "Shuffle",
                            tint = if (playbackState.shuffleEnabled) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    IconButton(
                        onClick = onSkipPrevious,
                        modifier = Modifier
                            .size(52.dp)
                            .testTag("host_player_prev_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SkipPrevious,
                            contentDescription = "Previous track",
                            modifier = Modifier.size(34.dp)
                        )
                    }

                    Surface(
                        onClick = onTogglePlayPause,
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .size(72.dp)
                            .testTag("host_player_play_pause_btn")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (playbackState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = if (playbackState.isPlaying) "Pause" else "Play",
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(38.dp)
                            )
                        }
                    }

                    IconButton(
                        onClick = onSkipNext,
                        modifier = Modifier
                            .size(52.dp)
                            .testTag("host_player_next_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SkipNext,
                            contentDescription = "Next track",
                            modifier = Modifier.size(34.dp)
                        )
                    }

                    IconButton(
                        onClick = onCycleRepeat,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("host_player_repeat_btn")
                    ) {
                        Icon(
                            imageVector = if (playbackState.repeatMode == RepeatMode.ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                            contentDescription = "Repeat mode",
                            tint = if (playbackState.repeatMode != RepeatMode.OFF) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Host Local Speaker Volume
            item {
                StudioCard(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.VolumeUp, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                        Spacer(modifier = Modifier.width(10.dp))
                        Slider(
                            value = localVolume,
                            onValueChange = onVolumeChange,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("host_volume_slider")
                        )
                    }
                }
            }

            // Queue & Room Actions
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onOpenLibrary,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("host_player_pick_music_btn"),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Rounded.LibraryMusic, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Pick Music")
                    }
                    if (activeHostRoom != null) {
                        OutlinedButton(
                            onClick = onCloseParty,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("host_player_close_party_btn"),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = SyncError)
                        ) {
                            Text(stringResource(R.string.party_close_room))
                        }
                    }
                }
            }

            item { Spacer(modifier = Modifier.height(32.dp)) }
        }
    }
}

@Composable
fun ListenerMusicPlayerScreen(
    guestState: GuestConnectionState,
    playbackState: PlaybackState,
    diagnostics: SyncDiagnostics,
    localVolume: Float,
    onBack: () -> Unit,
    onVolumeChange: (Float) -> Unit,
    onForceResync: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onLeaveParty: () -> Unit
) {
    val connected = guestState as? GuestConnectionState.Connected
    val duration = playbackState.durationMs.coerceAtLeast(1L)
    val progress = (playbackState.positionMs.toFloat() / duration.toFloat()).coerceIn(0f, 1f)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        MaterialTheme.colorScheme.secondary.copy(alpha = 0.14f),
                        MaterialTheme.colorScheme.background,
                        MaterialTheme.colorScheme.background
                    )
                )
            ),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        SyncTopBar(
            title = stringResource(R.string.player_listener_title),
            subtitle = connected?.let { "${it.roomName} • Host: ${it.hostName}" } ?: "Follower Speaker Mode",
            onBack = onBack,
            trailing = {
                IconButton(onClick = onOpenDiagnostics, modifier = Modifier.testTag("listener_diag_btn")) {
                    Icon(Icons.Rounded.MonitorHeart, contentDescription = "Sync Diagnostics")
                }
            }
        )

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 620.dp),
            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            item {
                val badgeText = when (guestState) {
                    is GuestConnectionState.Connected ->
                        "SYNCED • RTT ${diagnostics.networkLatencyRttMs}ms • DRIFT ${diagnostics.estimatedSyncErrorMs}ms"
                    is GuestConnectionState.Connecting -> "CONNECTING TO HOST…"
                    is GuestConnectionState.WaitingApproval -> "WAITING FOR HOST APPROVAL"
                    is GuestConnectionState.Error -> guestState.message.uppercase()
                    GuestConnectionState.Disconnected -> "DISCONNECTED"
                }
                StatusPill(
                    text = badgeText,
                    dotColor = if (guestState is GuestConnectionState.Connected) SyncSuccess else SyncError
                )
            }

            item {
                TrackArtwork(
                    artworkUri = null,
                    contentDescription = playbackState.currentTrack?.title ?: "Waiting for Host Track",
                    size = 240.dp,
                    cornerRadius = 28.dp
                )
            }

            item {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = playbackState.currentTrack?.title ?: "Waiting for Host to Play Music…",
                        style = MaterialTheme.typography.headlineLarge,
                        textAlign = TextAlign.Center,
                        maxLines = 2
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = playbackState.currentTrack?.artist
                            ?: "Host controls track selection & timeline",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            }

            item {
                AnimatedSoundWave(
                    isPlaying = playbackState.isPlaying,
                    barCount = 26,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(38.dp)
                )
            }

            // Read-only Host-driven progress bar (Listeners cannot seek Host timeline)
            item {
                Column(modifier = Modifier.fillMaxWidth()) {
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp),
                        color = MaterialTheme.colorScheme.secondary
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = FormatUtils.formatDuration(playbackState.positionMs),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "Speed ${String.format(java.util.Locale.US, "%.3fx", playbackState.playbackSpeed)} • Buf ${diagnostics.bufferLevelPercent}%",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.secondary
                        )
                        Text(
                            text = FormatUtils.formatDuration(playbackState.durationMs),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Personal Local Volume Slider (Only affects this phone's speaker)
            item {
                StudioCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = stringResource(R.string.player_personal_volume),
                            style = MaterialTheme.typography.titleSmall
                        )
                        Text(
                            text = "Adjusts only this smartphone's speaker output.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.AutoMirrored.Rounded.VolumeUp, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                            Spacer(modifier = Modifier.width(10.dp))
                            Slider(
                                value = localVolume,
                                onValueChange = onVolumeChange,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("listener_volume_slider")
                            )
                        }
                    }
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Button(
                        onClick = onForceResync,
                        modifier = Modifier
                            .weight(1f)
                            .height(50.dp)
                            .testTag("listener_force_resync_btn"),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Rounded.Sync, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.player_resync))
                    }
                    OutlinedButton(
                        onClick = onLeaveParty,
                        modifier = Modifier
                            .weight(1f)
                            .height(50.dp)
                            .testTag("listener_leave_party_btn"),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = SyncError)
                    ) {
                        Text(stringResource(R.string.party_leave_room))
                    }
                }
            }
        }
    }
}
