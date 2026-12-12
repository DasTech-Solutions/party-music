package com.example.ui.home

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddCircle
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.common.FormatUtils
import com.example.core.model.ConnectedDevice
import com.example.core.model.PartyRole
import com.example.core.model.PartyRoom
import com.example.core.model.Track
import com.example.network.client.GuestConnectionState
import com.example.network.hotspot.HotspotState
import com.example.online.OnlineModuleState
import com.example.ui.components.NativeAdCardSlot
import com.example.ui.components.StatusPill
import com.example.ui.components.StudioCard
import com.example.ui.components.TrackArtwork
import com.example.ui.theme.LocalSyncPartyDimens
import com.example.ui.theme.SyncSuccess
import com.google.android.gms.ads.nativead.NativeAd

@Composable
fun HomeDashboardScreen(
    role: PartyRole,
    activeHostRoom: PartyRoom?,
    guestState: GuestConnectionState,
    connectedDevices: List<ConnectedDevice>,
    hotspotState: HotspotState,
    recentTracks: List<Track>,
    allTracksCount: Int,
    onlineState: OnlineModuleState,
    nativeAd: NativeAd? = null,
    adsEnabled: Boolean = false,
    onCreateParty: () -> Unit,
    onJoinParty: () -> Unit,
    onQuickScan: () -> Unit,
    onOpenActivePlayer: () -> Unit,
    onOpenDevices: () -> Unit,
    onOpenQrCode: () -> Unit,
    onOpenLibrary: () -> Unit,
    onOpenPlaylists: () -> Unit,
    onOpenOnlineMusic: () -> Unit,
    onOpenSettings: () -> Unit,
    onPlayTrack: (Track) -> Unit
) {
    val dimens = LocalSyncPartyDimens.current
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = dimens.contentMaxWidth),
            contentPadding = PaddingValues(horizontal = dimens.screenPadding, vertical = dimens.sectionSpacing),
            verticalArrangement = Arrangement.spacedBy(dimens.sectionSpacing)
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        StatusPill(
                            text = stringResource(R.string.home_offline_badge),
                            dotColor = SyncSuccess
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = stringResource(R.string.app_name),
                            style = MaterialTheme.typography.displayMedium,
                            color = MaterialTheme.colorScheme.onBackground,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "Local IP: ${hotspotState.localNetwork.ipAddress}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(
                        onClick = onOpenSettings,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("home_settings_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Settings,
                            contentDescription = stringResource(R.string.settings_title),
                            tint = MaterialTheme.colorScheme.onBackground
                        )
                    }
                }
            }

            // Hero Action Card
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(dimens.cardCornerRadius))
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.img_party_hero_1796228543368),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .matchParentSize()
                    )
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(
                                        Color(0xB3080D18),
                                        Color(0xEB080D18)
                                    )
                                )
                            )
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(dimens.cardPadding)
                    ) {
                        Text(
                            text = stringResource(R.string.app_tagline),
                            style = MaterialTheme.typography.headlineMedium,
                            color = Color.White,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Stream your local MP3/AAC/WAV files over local Wi-Fi or Hotspot with zero cloud dependency.",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFFD0DAEB),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(dimens.sectionSpacing))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(dimens.itemSpacing)
                        ) {
                            Button(
                                onClick = onCreateParty,
                                contentPadding = PaddingValues(horizontal = 8.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(dimens.buttonHeight)
                                    .testTag("home_create_party_button"),
                                shape = RoundedCornerShape(dimens.buttonCornerRadius),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.primary
                                )
                            ) {
                                Icon(Icons.Rounded.AddCircle, contentDescription = null, modifier = Modifier.size(dimens.iconSize))
                                Spacer(modifier = Modifier.width(5.dp))
                                Text(
                                    text = stringResource(R.string.home_create_party),
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            OutlinedButton(
                                onClick = onQuickScan,
                                contentPadding = PaddingValues(horizontal = 8.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(dimens.buttonHeight)
                                    .testTag("home_quick_scan_button"),
                                shape = RoundedCornerShape(dimens.buttonCornerRadius),
                                border = androidx.compose.foundation.BorderStroke(
                                    1.2.dp,
                                    MaterialTheme.colorScheme.secondary
                                ),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    contentColor = MaterialTheme.colorScheme.secondary
                                )
                            ) {
                                Icon(Icons.Rounded.QrCodeScanner, contentDescription = null, modifier = Modifier.size(dimens.iconSize))
                                Spacer(modifier = Modifier.width(5.dp))
                                Text(
                                    text = stringResource(R.string.party_quick_scan_button),
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(dimens.itemSpacing))
                        OutlinedButton(
                            onClick = onJoinParty,
                            contentPadding = PaddingValues(horizontal = 10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(dimens.buttonHeight)
                                .testTag("home_join_options_button"),
                            shape = RoundedCornerShape(dimens.buttonCornerRadius),
                            border = androidx.compose.foundation.BorderStroke(
                                1.dp,
                                Color.White.copy(alpha = 0.25f)
                            ),
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = Color(0xFFD0DAEB)
                            )
                        ) {
                            Text(
                                text = "All Join Options (Wi-Fi Direct / LAN / Code)",
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            // Active Session Card (Host or Listener)
            if (role == PartyRole.HOST && activeHostRoom != null) {
                item {
                    StudioCard(
                        containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                        borderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f),
                        onClick = onOpenActivePlayer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("home_active_host_card")
                    ) {
                        Column(modifier = Modifier.padding(dimens.cardPadding)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                StatusPill(text = "HOST LIVE • ${activeHostRoom.roomCode}", dotColor = SyncSuccess)
                                Spacer(modifier = Modifier.weight(1f))
                                Text(
                                    text = "${connectedDevices.size} phone(s)",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    maxLines = 1
                                )
                            }
                            Spacer(modifier = Modifier.height(dimens.itemSpacing))
                            Text(
                                text = activeHostRoom.roomName,
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "Endpoint: ${activeHostRoom.hostIp}:${activeHostRoom.controlPort}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.height(dimens.itemSpacing))
                            Row(horizontalArrangement = Arrangement.spacedBy(dimens.itemSpacing)) {
                                Button(
                                    onClick = onOpenActivePlayer,
                                    contentPadding = PaddingValues(horizontal = 8.dp),
                                    shape = RoundedCornerShape(dimens.buttonCornerRadius),
                                    modifier = Modifier
                                        .weight(1.3f)
                                        .height(dimens.buttonHeight)
                                ) {
                                    Icon(Icons.Rounded.GraphicEq, contentDescription = null, modifier = Modifier.size(dimens.iconSize))
                                    Spacer(modifier = Modifier.width(5.dp))
                                    Text(
                                        text = "Console",
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                OutlinedButton(
                                    onClick = onOpenQrCode,
                                    contentPadding = PaddingValues(horizontal = 8.dp),
                                    shape = RoundedCornerShape(dimens.buttonCornerRadius),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(dimens.buttonHeight)
                                ) {
                                    Text(
                                        text = "Show QR",
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                OutlinedButton(
                                    onClick = onOpenDevices,
                                    contentPadding = PaddingValues(horizontal = 10.dp),
                                    shape = RoundedCornerShape(dimens.buttonCornerRadius),
                                    modifier = Modifier.height(dimens.buttonHeight)
                                ) {
                                    Icon(Icons.Rounded.Devices, contentDescription = "Devices", modifier = Modifier.size(dimens.iconSize))
                                }
                            }
                        }
                    }
                }
            } else if (role == PartyRole.LISTENER) {
                item {
                    val subtitle = when (guestState) {
                        is GuestConnectionState.Connected -> "Synced to ${guestState.hostName} (${guestState.roomCode})"
                        is GuestConnectionState.Connecting -> "Connecting to ${guestState.hostIp}…"
                        is GuestConnectionState.WaitingApproval -> "Awaiting approval from ${guestState.hostName}"
                        is GuestConnectionState.Error -> guestState.message
                        GuestConnectionState.Disconnected -> "Disconnected"
                    }
                    StudioCard(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f),
                        borderColor = MaterialTheme.colorScheme.secondary.copy(alpha = 0.7f),
                        onClick = onOpenActivePlayer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("home_active_listener_card")
                    ) {
                        Row(
                            modifier = Modifier.padding(dimens.cardPadding),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.GraphicEq,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(28.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Listener Session Active",
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Button(
                                onClick = onOpenActivePlayer,
                                contentPadding = PaddingValues(horizontal = 12.dp),
                                shape = RoundedCornerShape(dimens.buttonCornerRadius),
                                modifier = Modifier.height(dimens.buttonHeight)
                            ) {
                                Text("Player", maxLines = 1, softWrap = false)
                            }
                        }
                    }
                }
            }

            // Studio Tools Row (Music Library & Playlists)
            item {
                Text(
                    text = stringResource(R.string.home_quick_actions),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Spacer(modifier = Modifier.height(dimens.itemSpacing))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(dimens.itemSpacing)
                ) {
                    QuickActionTile(
                        title = stringResource(R.string.home_music_library),
                        subtitle = "$allTracksCount local tracks",
                        icon = Icons.Rounded.LibraryMusic,
                        accent = MaterialTheme.colorScheme.primary,
                        testTag = "tile_music_library",
                        onClick = onOpenLibrary,
                        modifier = Modifier.weight(1f)
                    )
                    QuickActionTile(
                        title = stringResource(R.string.home_playlists),
                        subtitle = "Party queues",
                        icon = Icons.Rounded.QueueMusic,
                        accent = MaterialTheme.colorScheme.secondary,
                        testTag = "tile_playlists",
                        onClick = onOpenPlaylists,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // Separate Online Music Module Entry (Strictly isolated from Offline Mode)
            item {
                StudioCard(
                    onClick = onOpenOnlineMusic,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("home_online_music_card")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(dimens.cardPadding),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.secondary.copy(alpha = 0.16f),
                            modifier = Modifier.size(dimens.tileIconBoxSize)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.Public,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.size(dimens.iconSize)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.home_online_music),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${onlineState.connectionTypeLabel} • Live Radio",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        StatusPill(
                            text = if (onlineState.isInternetAvailable) "ONLINE" else "OFFLINE",
                            dotColor = if (onlineState.isInternetAvailable) SyncSuccess else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Native Ad Placement (Strictly hidden when Offline or during active Party/Playback)
            if (adsEnabled && nativeAd != null) {
                item(key = "home_native_ad") {
                    NativeAdCardSlot(
                        nativeAd = nativeAd,
                        enabled = adsEnabled
                    )
                }
            }

            // Recent Local Tracks
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.home_recent_tracks),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "Open Library",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .clickable(onClick = onOpenLibrary)
                            .padding(horizontal = 6.dp, vertical = 4.dp)
                    )
                }
            }

            if (recentTracks.isEmpty()) {
                item {
                    StudioCard(
                        onClick = onOpenLibrary,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(dimens.cardPadding),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.LibraryMusic,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(28.dp)
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = stringResource(R.string.home_no_recent_tracks),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            } else {
                items(recentTracks, key = { it.id }) { track ->
                    StudioCard(
                        onClick = { onPlayTrack(track) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(dimens.cardPadding),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TrackArtwork(
                                artworkUri = track.artworkUri,
                                contentDescription = track.title,
                                size = dimens.listThumbSize
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = track.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${track.artist} • ${FormatUtils.formatDuration(track.durationMs)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                                modifier = Modifier.size(34.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Rounded.PlayArrow,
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

            item { Spacer(modifier = Modifier.height(dimens.bottomListSpacer)) }
        }
    }
}

@Composable
private fun QuickActionTile(
    title: String,
    subtitle: String,
    icon: ImageVector,
    accent: Color,
    testTag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val dimens = LocalSyncPartyDimens.current
    StudioCard(
        onClick = onClick,
        modifier = modifier.testTag(testTag)
    ) {
        Column(modifier = Modifier.padding(dimens.cardPadding)) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = accent.copy(alpha = 0.16f),
                modifier = Modifier.size(dimens.tileIconBoxSize)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(dimens.iconSize)
                    )
                }
            }
            Spacer(modifier = Modifier.height(dimens.itemSpacing))
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
