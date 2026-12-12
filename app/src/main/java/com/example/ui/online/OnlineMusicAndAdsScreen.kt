package com.example.ui.online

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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.online.OnlineModuleState
import com.example.online.RadioCatalogState
import com.example.online.RadioCategory
import com.example.online.RadioStation
import com.example.ui.components.NativeAdCardSlot
import com.example.ui.components.StatusPill
import com.example.ui.components.StudioCard
import com.example.ui.components.SyncTopBar
import com.example.ui.theme.LocalSyncPartyDimens
import com.example.ui.theme.SyncSuccess
import com.example.ui.theme.SyncWarning
import com.google.android.gms.ads.nativead.NativeAd

@Composable
fun OnlineMusicScreen(
    onlineState: OnlineModuleState,
    selectedCategory: RadioCategory,
    searchQuery: String,
    radioState: RadioCatalogState,
    currentPlayingTrackId: String?,
    isHostPartyActive: Boolean,
    nativeAd: NativeAd? = null,
    adsEnabled: Boolean,
    onBack: () -> Unit,
    onRefreshConnectivity: () -> Unit,
    onSelectCategory: (RadioCategory) -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onSearchSubmit: () -> Unit,
    onPlayStation: (RadioStation) -> Unit
) {
    val dimens = LocalSyncPartyDimens.current

    LaunchedEffect(Unit) {
        if (radioState is RadioCatalogState.Idle) {
            onSelectCategory(selectedCategory)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        SyncTopBar(
            title = stringResource(R.string.online_title),
            subtitle = if (isHostPartyActive) {
                "Tap any station to broadcast live to all party phones"
            } else {
                "Free Live Radio • Bengali, Bollywood, EDM & Lofi"
            },
            onBack = onBack,
            trailing = {
                IconButton(
                    onClick = {
                        onRefreshConnectivity()
                        if (searchQuery.isNotBlank()) onSearchSubmit() else onSelectCategory(selectedCategory)
                    },
                    modifier = Modifier.testTag("online_refresh_btn")
                ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "Refresh live radio stations")
                }
            }
        )

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .widthIn(max = dimens.contentMaxWidth),
            contentPadding = PaddingValues(horizontal = dimens.screenPadding, vertical = dimens.itemSpacing),
            verticalArrangement = Arrangement.spacedBy(dimens.sectionSpacing)
        ) {
            // Connectivity & Party Live Relay Status Card
            item {
                StudioCard(
                    borderColor = if (onlineState.isInternetAvailable) {
                        SyncSuccess.copy(alpha = 0.45f)
                    } else {
                        SyncWarning.copy(alpha = 0.5f)
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(dimens.cardPadding),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (onlineState.isInternetAvailable) Icons.Rounded.Public else Icons.Rounded.WifiOff,
                            contentDescription = null,
                            tint = if (onlineState.isInternetAvailable) SyncSuccess else SyncWarning,
                            modifier = Modifier.size(dimens.iconSize + 2.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (isHostPartyActive) "Host Live Radio Relay" else onlineState.connectionTypeLabel,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = when {
                                    onlineState.isInternetAvailable && isHostPartyActive ->
                                        "Tap any station — shared live relay streams it simultaneously to your phone and all connected friends."
                                    onlineState.isInternetAvailable ->
                                        "Free public live radio stations — no account or API key needed."
                                    isHostPartyActive ->
                                        "Turn ON Mobile Data (4G/5G) to play Live Radio while Hotspot stays active — avoid toggling Wi-Fi ON if using Hotspot."
                                    else ->
                                        "Turn ON Mobile Data or Wi-Fi internet to browse Live Radio. Offline local music still works anytime."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            // Search Bar
            item {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = onSearchQueryChange,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("radio_search_input"),
                    placeholder = { Text("Search Bengali, Bollywood, EDM, Lofi…", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    singleLine = true,
                    shape = RoundedCornerShape(dimens.buttonCornerRadius),
                    leadingIcon = {
                        Icon(Icons.Rounded.Search, contentDescription = null)
                    },
                    trailingIcon = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (searchQuery.isNotEmpty()) {
                                IconButton(
                                    onClick = {
                                        onSearchQueryChange("")
                                        onSelectCategory(selectedCategory)
                                    },
                                    modifier = Modifier.testTag("radio_search_clear_btn")
                                ) {
                                    Icon(Icons.Rounded.Close, contentDescription = "Clear search")
                                }
                            }
                            IconButton(
                                onClick = onSearchSubmit,
                                modifier = Modifier.testTag("radio_search_submit_btn")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.PlayArrow,
                                    contentDescription = "Search radio stations",
                                    tint = MaterialTheme.colorScheme.secondary
                                )
                            }
                        }
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { onSearchSubmit() })
                )
            }

            // Category Filter Chips
            item {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    items(RadioCategory.entries, key = { it.id }) { category ->
                        val selected = searchQuery.isBlank() && selectedCategory == category
                        FilterChip(
                            selected = selected,
                            onClick = { onSelectCategory(category) },
                            label = { Text(category.label) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.secondary.copy(alpha = 0.22f),
                                selectedLabelColor = MaterialTheme.colorScheme.secondary
                            ),
                            modifier = Modifier.testTag("radio_category_${category.id}")
                        )
                    }
                }
            }

            // Station List States
            when (radioState) {
                RadioCatalogState.Idle,
                RadioCatalogState.Loading -> {
                    item {
                        StudioCard(modifier = Modifier.fillMaxWidth()) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 32.dp, horizontal = 16.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                CircularProgressIndicator(
                                    color = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.size(34.dp)
                                )
                                Text(
                                    text = "Loading live radio stations…",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                is RadioCatalogState.Error -> {
                    item {
                        StudioCard(
                            borderColor = SyncWarning.copy(alpha = 0.45f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(18.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.WifiOff,
                                    contentDescription = null,
                                    tint = SyncWarning,
                                    modifier = Modifier.size(30.dp)
                                )
                                Text(
                                    text = radioState.message,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                OutlinedButton(
                                    onClick = {
                                        if (searchQuery.isNotBlank()) onSearchSubmit() else onSelectCategory(selectedCategory)
                                    },
                                    modifier = Modifier.testTag("radio_retry_btn"),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Retry")
                                }
                            }
                        }
                    }
                }

                is RadioCatalogState.Loaded -> {
                    if (radioState.stations.isEmpty()) {
                        item {
                            StudioCard(modifier = Modifier.fillMaxWidth()) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(20.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = "No active stations found",
                                        style = MaterialTheme.typography.titleMedium
                                    )
                                    Text(
                                        text = "Try another category chip above or search by station name (e.g., Mirchi, Bengali, Hindi, EDM).",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    } else {
                        item {
                            Text(
                                text = "${radioState.stations.size} live stations ready • Tap any station to play",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 4.dp)
                            )
                        }

                        val nativeInsertIndex = if (radioState.stations.size >= 4) 3 else radioState.stations.lastIndex
                        itemsIndexed(radioState.stations, key = { _, s -> s.stationUuid }) { idx, station ->
                            val trackId = station.toPartyTrack().id
                            val isPlayingNow = currentPlayingTrackId == trackId
                            Column(verticalArrangement = Arrangement.spacedBy(dimens.sectionSpacing)) {
                                RadioStationRow(
                                    station = station,
                                    isPlayingNow = isPlayingNow,
                                    onPlay = { onPlayStation(station) }
                                )
                                if (adsEnabled && nativeAd != null && idx == nativeInsertIndex) {
                                    NativeAdCardSlot(
                                        nativeAd = nativeAd,
                                        enabled = adsEnabled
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
private fun RadioStationRow(
    station: RadioStation,
    isPlayingNow: Boolean,
    onPlay: () -> Unit
) {
    val dimens = LocalSyncPartyDimens.current
    val metaLine = buildList {
        if (station.country.isNotBlank()) add(station.country)
        add(station.codec.ifBlank { "MP3" })
        if (station.bitrateKbps > 0) add("${station.bitrateKbps} kbps")
    }.joinToString(" • ")

    StudioCard(
        borderColor = if (isPlayingNow) SyncSuccess.copy(alpha = 0.65f) else MaterialTheme.colorScheme.outlineVariant,
        modifier = Modifier.fillMaxWidth()
    ) {
        Surface(
            onClick = onPlay,
            color = if (isPlayingNow) {
                SyncSuccess.copy(alpha = 0.08f)
            } else {
                MaterialTheme.colorScheme.surface.copy(alpha = 0f)
            },
            modifier = Modifier
                .fillMaxWidth()
                .testTag("radio_station_row_${station.stationUuid}")
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = dimens.cardPadding, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = CircleShape,
                    color = if (isPlayingNow) {
                        SyncSuccess.copy(alpha = 0.2f)
                    } else {
                        MaterialTheme.colorScheme.secondary.copy(alpha = 0.14f)
                    },
                    modifier = Modifier.size(dimens.tileIconBoxSize)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (isPlayingNow) Icons.Rounded.GraphicEq else Icons.Rounded.Radio,
                            contentDescription = null,
                            tint = if (isPlayingNow) SyncSuccess else MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(dimens.iconSize)
                        )
                    }
                }

                Spacer(modifier = Modifier.width(10.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = station.name,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isPlayingNow) SyncSuccess else MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = metaLine,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(modifier = Modifier.width(8.dp))

                if (isPlayingNow) {
                    StatusPill(text = "LIVE", dotColor = SyncSuccess)
                } else {
                    Button(
                        onClick = onPlay,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        shape = RoundedCornerShape(dimens.buttonCornerRadius),
                        modifier = Modifier
                            .height(38.dp)
                            .testTag("radio_play_${station.stationUuid}")
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = "Play ${station.name}", modifier = Modifier.size(dimens.iconSize))
                        Spacer(modifier = Modifier.width(3.dp))
                        Text("Play", maxLines = 1, softWrap = false)
                    }
                }
            }
        }
    }
}
