package com.example.ui.player

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.MonitorHeart
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Radio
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
import com.example.core.model.Track
import com.example.network.client.GuestConnectionState
import com.example.network.client.GuestSongUploadState
import com.example.ui.components.AnimatedSoundWave
import com.example.ui.components.StatusPill
import com.example.ui.components.StudioCard
import com.example.ui.components.SyncTopBar
import com.example.ui.components.TrackArtwork
import com.example.ui.theme.LocalSyncPartyDimens
import com.example.ui.theme.SyncError
import com.example.ui.theme.SyncSuccess

@Composable
fun HostMusicPlayerScreen(
    activeHostRoom: PartyRoom?,
    connectedDeviceCount: Int,
    sharedGuestTracks: List<Track> = emptyList(),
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
    onPlaySharedTrack: (Track) -> Unit = {},
    onOpenLibrary: () -> Unit,
    onOpenRadioList: () -> Unit = {},
    onOpenDevices: () -> Unit,
    onOpenQrCode: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onCloseParty: () -> Unit
) {
    val dimens = LocalSyncPartyDimens.current
    var isSeeking by remember { mutableStateOf(false) }
    var seekSliderPos by remember { mutableFloatStateOf(0f) }

    val isLiveRadio = playbackState.currentTrack?.id?.startsWith("radio_") == true
    val duration = playbackState.durationMs.coerceAtLeast(1L)
    val displayedProgress = when {
        isLiveRadio -> 1f
        isSeeking -> seekSliderPos
        else -> (playbackState.positionMs.toFloat() / duration.toFloat()).coerceIn(0f, 1f)
    }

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
                .widthIn(max = dimens.contentMaxWidth),
            contentPadding = PaddingValues(horizontal = dimens.screenPadding, vertical = dimens.itemSpacing),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(dimens.sectionSpacing)
        ) {
            item {
                if (activeHostRoom != null) {
                    StatusPill(
                        text = "MASTER • ${activeHostRoom.hostIp} • $connectedDeviceCount PHONE(S)",
                        dotColor = SyncSuccess
                    )
                }
            }

            item {
                TrackArtwork(
                    artworkUri = playbackState.currentTrack?.artworkUri,
                    contentDescription = playbackState.currentTrack?.title ?: "No Track Selected",
                    size = dimens.heroArtworkSize,
                    cornerRadius = dimens.cardCornerRadius
                )
            }

            item {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = playbackState.currentTrack?.title ?: "Select a Track to Start the Party",
                        style = MaterialTheme.typography.headlineMedium,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = playbackState.currentTrack?.let { "${it.artist} • ${it.album}" }
                            ?: "Tap Live Radio or Local Music to start playing",
                        style = MaterialTheme.typography.bodySmall,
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
                    barCount = 26,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(dimens.waveHeight)
                )
            }

            // Seek Timeline (or Live Radio Stream Indicator)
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
                        enabled = playbackState.currentTrack != null && !isLiveRadio,
                        colors = SliderDefaults.colors(
                            thumbColor = MaterialTheme.colorScheme.secondary,
                            activeTrackColor = if (isLiveRadio) SyncSuccess else MaterialTheme.colorScheme.primary
                        ),
                        modifier = Modifier.testTag("host_player_seek_slider")
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = if (isLiveRadio) {
                                "LIVE RADIO"
                            } else {
                                FormatUtils.formatDuration(
                                    if (isSeeking) (seekSliderPos * duration).toLong() else playbackState.positionMs
                                )
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = if (isLiveRadio) SyncSuccess else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = if (isLiveRadio) "LIVE STREAM" else FormatUtils.formatDuration(playbackState.durationMs),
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
                            .size(48.dp)
                            .testTag("host_player_prev_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SkipPrevious,
                            contentDescription = "Previous track",
                            modifier = Modifier.size(28.dp)
                        )
                    }

                    Surface(
                        onClick = onTogglePlayPause,
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .size(dimens.playButtonSize)
                            .testTag("host_player_play_pause_btn")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (playbackState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = if (playbackState.isPlaying) "Pause" else "Play",
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(32.dp)
                            )
                        }
                    }

                    IconButton(
                        onClick = onSkipNext,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("host_player_next_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SkipNext,
                            contentDescription = "Next track",
                            modifier = Modifier.size(28.dp)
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
                        modifier = Modifier.padding(horizontal = dimens.cardPadding, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.AutoMirrored.Rounded.VolumeUp,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(dimens.iconSize)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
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

            // Music List (Live Radio + Local Music) & Room Actions
            item {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(dimens.itemSpacing)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(dimens.itemSpacing)
                    ) {
                        Button(
                            onClick = onOpenRadioList,
                            contentPadding = PaddingValues(horizontal = 8.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(dimens.buttonHeight)
                                .testTag("host_player_radio_btn"),
                            shape = RoundedCornerShape(dimens.buttonCornerRadius),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.secondary,
                                contentColor = MaterialTheme.colorScheme.onSecondary
                            )
                        ) {
                            Icon(Icons.Rounded.Radio, contentDescription = null, modifier = Modifier.size(dimens.iconSize))
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = stringResource(R.string.host_radio_music_list),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        OutlinedButton(
                            onClick = onOpenLibrary,
                            contentPadding = PaddingValues(horizontal = 8.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(dimens.buttonHeight)
                                .testTag("host_player_pick_music_btn"),
                            shape = RoundedCornerShape(dimens.buttonCornerRadius)
                        ) {
                            Icon(Icons.Rounded.LibraryMusic, contentDescription = null, modifier = Modifier.size(dimens.iconSize))
                            Spacer(modifier = Modifier.width(5.dp))
                            Text("Local Music", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    if (activeHostRoom != null) {
                        OutlinedButton(
                            onClick = onCloseParty,
                            contentPadding = PaddingValues(horizontal = 10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(dimens.buttonHeight)
                                .testTag("host_player_close_party_btn"),
                            shape = RoundedCornerShape(dimens.buttonCornerRadius),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = SyncError)
                        ) {
                            Text(
                                text = stringResource(R.string.party_close_room),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            // Friends-Shared Songs Card (100% Offline Guest-to-Host uploads)
            if (sharedGuestTracks.isNotEmpty()) {
                item {
                    StudioCard(
                        borderColor = MaterialTheme.colorScheme.secondary.copy(alpha = 0.5f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("host_shared_guest_tracks_card")
                    ) {
                        Column(
                            modifier = Modifier.padding(dimens.cardPadding),
                            verticalArrangement = Arrangement.spacedBy(dimens.itemSpacing)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.MusicNote,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.size(dimens.iconSize)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "Shared by Friends (${sharedGuestTracks.size})",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                StatusPill(text = "TAP TO PLAY", dotColor = SyncSuccess)
                            }
                            sharedGuestTracks.forEach { track ->
                                val isCurrent = playbackState.currentTrack?.id == track.id
                                Surface(
                                    onClick = { onPlaySharedTrack(track) },
                                    shape = RoundedCornerShape(dimens.buttonCornerRadius),
                                    color = if (isCurrent) {
                                        MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                                    } else {
                                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("host_shared_track_${track.id}")
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 10.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = track.title,
                                                style = MaterialTheme.typography.titleSmall,
                                                color = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            val durLabel = if (track.durationMs > 0L) " • ${FormatUtils.formatDuration(track.durationMs)}" else ""
                                            Text(
                                                text = "${track.artist}$durLabel",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Surface(
                                            shape = CircleShape,
                                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
                                            modifier = Modifier.size(34.dp)
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(
                                                    imageVector = if (isCurrent && playbackState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                                    contentDescription = "Play ${track.title}",
                                                    tint = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.size(dimens.iconSize)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            } else if (activeHostRoom != null && playbackState.currentTrack == null) {
                item {
                    StudioCard(
                        borderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(dimens.cardPadding),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CloudUpload,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(dimens.iconSize)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "No songs on this phone? Any friend in the party can tap \"Send Song to Party\" to share their MP3 offline!",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            item { Spacer(modifier = Modifier.height(dimens.bottomListSpacer)) }
        }
    }
}

@Composable
fun ListenerMusicPlayerScreen(
    guestState: GuestConnectionState,
    playbackState: PlaybackState,
    diagnostics: SyncDiagnostics,
    localVolume: Float,
    uploadState: GuestSongUploadState = GuestSongUploadState.Idle,
    onBack: () -> Unit,
    onVolumeChange: (Float) -> Unit,
    onSendSongToHost: (Uri) -> Unit = {},
    onForceResync: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onLeaveParty: () -> Unit
) {
    val dimens = LocalSyncPartyDimens.current
    val connected = guestState as? GuestConnectionState.Connected
    val duration = playbackState.durationMs.coerceAtLeast(1L)
    val progress = (playbackState.positionMs.toFloat() / duration.toFloat()).coerceIn(0f, 1f)

    // Zero-permission SAF audio picker for 100% offline Guest-to-Host song sharing
    val songPickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            onSendSongToHost(uri)
        }
    }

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
                .widthIn(max = dimens.contentMaxWidth),
            contentPadding = PaddingValues(horizontal = dimens.screenPadding, vertical = dimens.itemSpacing),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(dimens.sectionSpacing)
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
                    size = dimens.heroArtworkSize,
                    cornerRadius = dimens.cardCornerRadius
                )
            }

            item {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = playbackState.currentTrack?.title ?: "Waiting for Host to Play Music…",
                        style = MaterialTheme.typography.headlineMedium,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = playbackState.currentTrack?.artist
                            ?: "Host controls track selection & timeline",
                        style = MaterialTheme.typography.bodySmall,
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
                    barCount = 24,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(dimens.waveHeight)
                )
            }

            // Read-only Host-driven progress bar (Listeners cannot seek Host timeline)
            item {
                val isLiveRadio = playbackState.currentTrack?.id?.startsWith("radio_") == true
                Column(modifier = Modifier.fillMaxWidth()) {
                    LinearProgressIndicator(
                        progress = { if (isLiveRadio) 1f else progress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp),
                        color = if (isLiveRadio) SyncSuccess else MaterialTheme.colorScheme.secondary
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = if (isLiveRadio) "LIVE RADIO" else FormatUtils.formatDuration(playbackState.positionMs),
                            style = MaterialTheme.typography.labelMedium,
                            color = if (isLiveRadio) SyncSuccess else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = if (isLiveRadio) {
                                "Host Relay • Buf ${diagnostics.bufferLevelPercent}%"
                            } else {
                                "Speed ${String.format(java.util.Locale.US, "%.3fx", playbackState.playbackSpeed)} • Buf ${diagnostics.bufferLevelPercent}%"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.secondary
                        )
                        Text(
                            text = if (isLiveRadio) "LIVE" else FormatUtils.formatDuration(playbackState.durationMs),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Personal Local Volume Slider (Only affects this phone's speaker)
            item {
                StudioCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(dimens.cardPadding)) {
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
                            Icon(
                                Icons.AutoMirrored.Rounded.VolumeUp,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(dimens.iconSize)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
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

            // Offline Guest-to-Host Song Share Card (works even if Host phone has zero local music)
            if (connected != null) {
                item {
                    val isUploading = uploadState is GuestSongUploadState.Uploading
                    val borderTint = when (uploadState) {
                        is GuestSongUploadState.Uploaded -> SyncSuccess.copy(alpha = 0.55f)
                        is GuestSongUploadState.Failed -> SyncError.copy(alpha = 0.55f)
                        else -> MaterialTheme.colorScheme.secondary.copy(alpha = 0.45f)
                    }
                    StudioCard(
                        borderColor = borderTint,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("listener_send_song_card")
                    ) {
                        Column(
                            modifier = Modifier.padding(dimens.cardPadding),
                            verticalArrangement = Arrangement.spacedBy(dimens.itemSpacing)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = when (uploadState) {
                                        is GuestSongUploadState.Uploaded -> Icons.Rounded.CheckCircle
                                        else -> Icons.Rounded.CloudUpload
                                    },
                                    contentDescription = null,
                                    tint = when (uploadState) {
                                        is GuestSongUploadState.Uploaded -> SyncSuccess
                                        is GuestSongUploadState.Failed -> SyncError
                                        else -> MaterialTheme.colorScheme.secondary
                                    },
                                    modifier = Modifier.size(dimens.iconSize + 2.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = when (uploadState) {
                                            is GuestSongUploadState.Uploading ->
                                                "Sending to Host (${(uploadState.progress * 100).toInt()}%)…"
                                            is GuestSongUploadState.Uploaded ->
                                                "Sent to Host!"
                                            is GuestSongUploadState.Failed ->
                                                "Send Failed"
                                            GuestSongUploadState.Idle ->
                                                "Send Song to Party"
                                        },
                                        style = MaterialTheme.typography.titleSmall,
                                        color = when (uploadState) {
                                            is GuestSongUploadState.Uploaded -> SyncSuccess
                                            is GuestSongUploadState.Failed -> SyncError
                                            else -> MaterialTheme.colorScheme.onSurface
                                        }
                                    )
                                    Text(
                                        text = when (uploadState) {
                                            is GuestSongUploadState.Uploading -> uploadState.trackTitle
                                            is GuestSongUploadState.Uploaded ->
                                                "'${uploadState.trackTitle}' is ready on Host's phone — Host can play it for everyone."
                                            is GuestSongUploadState.Failed -> uploadState.message
                                            GuestSongUploadState.Idle ->
                                                "Share an MP3/M4A/WAV from your phone to Host offline so all phones play it together."
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }

                            if (uploadState is GuestSongUploadState.Uploading) {
                                LinearProgressIndicator(
                                    progress = { uploadState.progress.coerceIn(0f, 1f) },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(6.dp),
                                    color = MaterialTheme.colorScheme.secondary
                                )
                            } else {
                                Button(
                                    onClick = { songPickerLauncher.launch(arrayOf("audio/*")) },
                                    enabled = !isUploading,
                                    contentPadding = PaddingValues(horizontal = 10.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(dimens.buttonHeight)
                                        .testTag("listener_send_song_button"),
                                    shape = RoundedCornerShape(dimens.buttonCornerRadius),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.secondary,
                                        contentColor = MaterialTheme.colorScheme.onSecondary
                                    )
                                ) {
                                    Icon(Icons.Rounded.CloudUpload, contentDescription = null, modifier = Modifier.size(dimens.iconSize))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = if (uploadState is GuestSongUploadState.Uploaded) "Send Another Song" else "Send Song to Party",
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(dimens.itemSpacing)
                ) {
                    Button(
                        onClick = onForceResync,
                        contentPadding = PaddingValues(horizontal = 8.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(dimens.buttonHeight)
                            .testTag("listener_force_resync_btn"),
                        shape = RoundedCornerShape(dimens.buttonCornerRadius)
                    ) {
                        Icon(Icons.Rounded.Sync, contentDescription = null, modifier = Modifier.size(dimens.iconSize))
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = stringResource(R.string.player_resync),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    OutlinedButton(
                        onClick = onLeaveParty,
                        contentPadding = PaddingValues(horizontal = 8.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(dimens.buttonHeight)
                            .testTag("listener_leave_party_btn"),
                        shape = RoundedCornerShape(dimens.buttonCornerRadius),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = SyncError)
                    ) {
                        Text(
                            text = stringResource(R.string.party_leave_room),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            item { Spacer(modifier = Modifier.height(dimens.bottomListSpacer)) }
        }
    }
}
