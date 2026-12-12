package com.example.ui.library

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SortByAlpha
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.R
import com.example.core.common.FormatUtils
import com.example.core.model.Playlist
import com.example.core.model.Track
import com.example.ui.components.NativeAdCardSlot
import com.example.ui.components.StudioCard
import com.example.ui.components.SyncTopBar
import com.example.ui.components.TrackArtwork
import com.example.ui.theme.LocalSyncPartyDimens
import com.example.ui.theme.SyncError
import com.google.android.gms.ads.nativead.NativeAd
import kotlinx.coroutines.flow.Flow

private enum class TrackSortOption(val label: String) {
    RECENT("Recently Added"),
    TITLE("Title A–Z"),
    ARTIST("Artist"),
    DURATION("Duration")
}

@Composable
fun MusicLibraryScreen(
    tracks: List<Track>,
    playlists: List<Playlist>,
    currentTrackId: String?,
    nativeAd: NativeAd? = null,
    adsEnabled: Boolean = false,
    onBack: (() -> Unit)?,
    onImportAudioUris: (List<Uri>) -> Unit,
    onScanDeviceAudio: () -> Unit,
    onPlayTrack: (Track, List<Track>) -> Unit,
    onRemoveTrack: (String) -> Unit,
    onAddTrackToPlaylist: (playlistId: Long, trackId: String) -> Unit,
    onOpenPlaylists: () -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    var sortOption by remember { mutableStateOf(TrackSortOption.RECENT) }
    var trackForPlaylistPicker by remember { mutableStateOf<Track?>(null) }

    val context = LocalContext.current

    // Zero-permission Storage Access Framework picker for MP3, AAC, M4A, WAV, FLAC, OGG
    val safAudioPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) onImportAudioUris(uris)
    }

    val audioPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) onScanDeviceAudio()
    }

    val filteredTracks = remember(tracks, searchQuery, sortOption) {
        val query = searchQuery.trim().lowercase()
        val matched = if (query.isEmpty()) tracks else {
            tracks.filter {
                it.title.lowercase().contains(query) ||
                    it.artist.lowercase().contains(query) ||
                    it.album.lowercase().contains(query)
            }
        }
        when (sortOption) {
            TrackSortOption.RECENT -> matched.sortedByDescending { it.addedAtMs }
            TrackSortOption.TITLE -> matched.sortedBy { it.title.lowercase() }
            TrackSortOption.ARTIST -> matched.sortedBy { it.artist.lowercase() }
            TrackSortOption.DURATION -> matched.sortedByDescending { it.durationMs }
        }
    }

    val dimens = LocalSyncPartyDimens.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        SyncTopBar(
            title = stringResource(R.string.library_title),
            subtitle = "${tracks.size} local track(s) • MP3 / AAC / M4A / WAV",
            onBack = onBack,
            trailing = {
                OutlinedButton(
                    onClick = onOpenPlaylists,
                    contentPadding = PaddingValues(horizontal = 10.dp),
                    shape = RoundedCornerShape(dimens.buttonCornerRadius),
                    modifier = Modifier
                        .height(40.dp)
                        .testTag("library_open_playlists_btn")
                ) {
                    Icon(Icons.Rounded.QueueMusic, contentDescription = null, modifier = Modifier.size(dimens.iconSize))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Playlists", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                }
            }
        )

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = dimens.contentMaxWidth),
            contentPadding = PaddingValues(horizontal = dimens.screenPadding, vertical = dimens.itemSpacing),
            verticalArrangement = Arrangement.spacedBy(dimens.sectionSpacing)
        ) {
            // Action Row: SAF Zero-Permission Import + MediaStore Audio Scan
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(dimens.itemSpacing)
                ) {
                    Button(
                        onClick = { safAudioPicker.launch(arrayOf("audio/*")) },
                        contentPadding = PaddingValues(horizontal = 8.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(dimens.buttonHeight)
                            .testTag("library_import_saf_button"),
                        shape = RoundedCornerShape(dimens.buttonCornerRadius)
                    ) {
                        Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(dimens.iconSize))
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = stringResource(R.string.library_import_audio),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                val granted = ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.READ_MEDIA_AUDIO
                                ) == PackageManager.PERMISSION_GRANTED
                                if (granted) onScanDeviceAudio()
                                else audioPermissionLauncher.launch(Manifest.permission.READ_MEDIA_AUDIO)
                            } else {
                                // On older APIs, launch SAF directly to avoid broad legacy storage permissions
                                safAudioPicker.launch(arrayOf("audio/*"))
                            }
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(dimens.buttonHeight)
                            .testTag("library_scan_device_button"),
                        shape = RoundedCornerShape(dimens.buttonCornerRadius)
                    ) {
                        Icon(Icons.Rounded.AudioFile, contentDescription = null, modifier = Modifier.size(dimens.iconSize))
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = stringResource(R.string.library_scan_device),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // Search & Sort
            item {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text(stringResource(R.string.library_search_hint), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    singleLine = true,
                    shape = RoundedCornerShape(dimens.buttonCornerRadius),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("library_search_input")
                )
                Spacer(modifier = Modifier.height(dimens.itemSpacing))
                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    item {
                        Icon(
                            imageVector = Icons.Rounded.SortByAlpha,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(dimens.iconSize)
                        )
                    }
                    items(TrackSortOption.entries) { option ->
                        FilterChip(
                            selected = sortOption == option,
                            onClick = { sortOption = option },
                            label = {
                                Text(
                                    text = option.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        )
                    }
                }
            }

            if (filteredTracks.isEmpty()) {
                item {
                    StudioCard(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(dimens.cardPadding + 6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AudioFile,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(36.dp)
                            )
                            Spacer(modifier = Modifier.height(dimens.itemSpacing))
                            Text(
                                text = if (tracks.isEmpty()) "Your Local Music Library is Empty" else "No matching tracks",
                                style = MaterialTheme.typography.titleMedium
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Tap 'Add Audio Files' to import MP3, AAC, M4A, or WAV songs from your phone storage.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                if (adsEnabled && nativeAd != null) {
                    item(key = "library_empty_native_ad") {
                        NativeAdCardSlot(
                            nativeAd = nativeAd,
                            enabled = adsEnabled
                        )
                    }
                }
            } else {
                val nativeInsertIndex = if (filteredTracks.size >= 3) 2 else filteredTracks.lastIndex
                itemsIndexed(filteredTracks, key = { _, t -> t.id }) { idx, track ->
                    val isCurrent = track.id == currentTrackId
                    Column(verticalArrangement = Arrangement.spacedBy(dimens.sectionSpacing)) {
                        StudioCard(
                            borderColor = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.4f),
                            onClick = { onPlayTrack(track, filteredTracks) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("library_track_${track.id}")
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
                                        color = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${track.artist} • ${track.album}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${FormatUtils.formatDuration(track.durationMs)} • ${FormatUtils.formatBytes(track.sizeBytes)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.secondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                IconButton(
                                    onClick = { trackForPlaylistPicker = track },
                                    modifier = Modifier.size(40.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.PlaylistAdd,
                                        contentDescription = "Add ${track.title} to playlist",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                                IconButton(
                                    onClick = { onRemoveTrack(track.id) },
                                    modifier = Modifier.size(40.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.DeleteOutline,
                                        contentDescription = "Remove ${track.title}",
                                        tint = SyncError.copy(alpha = 0.8f),
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }

                        if (adsEnabled && nativeAd != null && idx == nativeInsertIndex) {
                            NativeAdCardSlot(
                                nativeAd = nativeAd,
                                enabled = adsEnabled
                            )
                        }
                    }
                }
            }

            item { Spacer(modifier = Modifier.height(dimens.bottomListSpacer)) }
        }
    }

    // Add-to-Playlist Picker Dialog
    trackForPlaylistPicker?.let { selectedTrack ->
        AlertDialog(
            onDismissRequest = { trackForPlaylistPicker = null },
            title = { Text("Add to Playlist") },
            text = {
                if (playlists.isEmpty()) {
                    Text("No playlists yet. Open Playlists to create your first party queue.")
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        playlists.forEach { pl ->
                            StudioCard(
                                onClick = {
                                    onAddTrackToPlaylist(pl.id, selectedTrack.id)
                                    trackForPlaylistPicker = null
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.Rounded.QueueMusic, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Text("${pl.name} (${pl.trackCount})", style = MaterialTheme.typography.titleSmall)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { trackForPlaylistPicker = null }) { Text("Close") }
            }
        )
    }
}

@Composable
fun PlaylistScreen(
    playlists: List<Playlist>,
    nativeAd: NativeAd? = null,
    adsEnabled: Boolean = false,
    observePlaylistTracks: (Long) -> Flow<List<Track>>,
    onBack: () -> Unit,
    onCreatePlaylist: (String, String) -> Unit,
    onDeletePlaylist: (Long) -> Unit,
    onRemoveTrackFromPlaylist: (Long, String) -> Unit,
    onPlayTrack: (Track, List<Track>) -> Unit
) {
    val dimens = LocalSyncPartyDimens.current
    var showCreateDialog by remember { mutableStateOf(false) }
    var selectedPlaylist by remember { mutableStateOf<Playlist?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        SyncTopBar(
            title = selectedPlaylist?.name ?: "Party Playlists",
            subtitle = if (selectedPlaylist != null) "Tap any track to stream to all synced phones" else "${playlists.size} local playlist(s)",
            onBack = {
                if (selectedPlaylist != null) selectedPlaylist = null else onBack()
            },
            trailing = {
                if (selectedPlaylist == null) {
                    Button(
                        onClick = { showCreateDialog = true },
                        contentPadding = PaddingValues(horizontal = 10.dp),
                        shape = RoundedCornerShape(dimens.buttonCornerRadius),
                        modifier = Modifier
                            .height(40.dp)
                            .testTag("create_playlist_button")
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(dimens.iconSize))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("New", maxLines = 1, softWrap = false)
                    }
                }
            }
        )

        val currentPlaylist = selectedPlaylist
        if (currentPlaylist != null) {
            val playlistTracks by observePlaylistTracks(currentPlaylist.id).collectAsState(initial = emptyList())
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = dimens.contentMaxWidth),
                contentPadding = PaddingValues(dimens.screenPadding),
                verticalArrangement = Arrangement.spacedBy(dimens.itemSpacing)
            ) {
                if (playlistTracks.isNotEmpty()) {
                    item {
                        Button(
                            onClick = { onPlayTrack(playlistTracks.first(), playlistTracks) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(dimens.buttonHeight)
                                .testTag("play_entire_playlist_button"),
                            shape = RoundedCornerShape(dimens.buttonCornerRadius)
                        ) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(dimens.iconSize))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Play Queue (${playlistTracks.size} tracks)", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                if (playlistTracks.isEmpty()) {
                    item {
                        StudioCard(modifier = Modifier.fillMaxWidth()) {
                            Text(
                                text = "This playlist is empty. Open Local Music Library and tap the playlist icon next to any song to add it here.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(dimens.cardPadding)
                            )
                        }
                    }
                } else {
                    items(playlistTracks, key = { it.id }) { track ->
                        StudioCard(
                            onClick = { onPlayTrack(track, playlistTracks) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(dimens.cardPadding),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                TrackArtwork(track.artworkUri, track.title, dimens.listThumbSize)
                                Spacer(modifier = Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(track.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(track.artist, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                IconButton(onClick = { onRemoveTrackFromPlaylist(currentPlaylist.id, track.id) }) {
                                    Icon(Icons.Rounded.DeleteOutline, contentDescription = "Remove from playlist", tint = SyncError)
                                }
                            }
                        }
                    }
                }
                item { Spacer(modifier = Modifier.height(dimens.bottomListSpacer)) }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = dimens.contentMaxWidth),
                contentPadding = PaddingValues(dimens.screenPadding),
                verticalArrangement = Arrangement.spacedBy(dimens.sectionSpacing)
            ) {
                if (playlists.isEmpty()) {
                    item {
                        StudioCard(modifier = Modifier.fillMaxWidth()) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(dimens.cardPadding + 6.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Icon(Icons.Rounded.QueueMusic, contentDescription = null, tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(36.dp))
                                Spacer(modifier = Modifier.height(dimens.itemSpacing))
                                Text("No Party Playlists Yet", style = MaterialTheme.typography.titleMedium)
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = "Create custom queues for house parties, road trips, or chill sessions.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                } else {
                    items(playlists, key = { it.id }) { pl ->
                        StudioCard(
                            onClick = { selectedPlaylist = pl },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("playlist_card_${pl.id}")
                        ) {
                            Row(
                                modifier = Modifier.padding(dimens.cardPadding),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(dimens.listThumbSize)
                                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f), RoundedCornerShape(10.dp)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(Icons.Rounded.QueueMusic, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(dimens.iconSize))
                                }
                                Spacer(modifier = Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(pl.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        text = "${pl.trackCount} track(s)" + if (pl.description.isNotBlank()) " • ${pl.description}" else "",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                IconButton(onClick = { onDeletePlaylist(pl.id) }) {
                                    Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete ${pl.name}", tint = SyncError)
                                }
                            }
                        }
                    }
                }
                if (adsEnabled && nativeAd != null) {
                    item(key = "playlists_native_ad") {
                        NativeAdCardSlot(
                            nativeAd = nativeAd,
                            enabled = adsEnabled
                        )
                    }
                }
                item { Spacer(modifier = Modifier.height(dimens.bottomListSpacer)) }
            }
        }
    }

    if (showCreateDialog) {
        var name by remember { mutableStateOf("") }
        var desc by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showCreateDialog = false },
            title = { Text("Create Party Playlist") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it.take(36) },
                        label = { Text("Playlist Name") },
                        singleLine = true,
                        modifier = Modifier.testTag("new_playlist_name_input")
                    )
                    OutlinedTextField(
                        value = desc,
                        onValueChange = { desc = it.take(80) },
                        label = { Text("Description (optional)") },
                        singleLine = true
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (name.isNotBlank()) {
                            onCreatePlaylist(name, desc)
                            showCreateDialog = false
                        }
                    },
                    modifier = Modifier.testTag("confirm_create_playlist_button")
                ) {
                    Text("Create")
                }
            },
            dismissButton = {
                TextButton(onClick = { showCreateDialog = false }) { Text("Cancel") }
            }
        )
    }
}
