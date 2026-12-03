package com.example.ui.online

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Campaign
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.syncparty.dts.ads.manager.AdMobProductionIds
import app.syncparty.dts.ads.manager.AdState
import com.example.R
import com.example.online.OnlineModuleState
import com.example.ui.components.StatusPill
import com.example.ui.components.StudioCard
import com.example.ui.components.SyncTopBar
import com.example.ui.theme.SyncSuccess
import com.example.ui.theme.SyncWarning

@Composable
fun OnlineMusicScreen(
    onlineState: OnlineModuleState,
    adState: AdState,
    onBack: () -> Unit,
    onRefreshConnectivity: () -> Unit,
    onLoadBanner: () -> Unit,
    onLoadInterstitial: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        SyncTopBar(
            title = stringResource(R.string.online_title),
            subtitle = "Isolated online module • AdMob Production IDs Configured",
            onBack = onBack,
            trailing = {
                IconButton(
                    onClick = onRefreshConnectivity,
                    modifier = Modifier.testTag("online_refresh_btn")
                ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "Refresh internet status")
                }
            }
        )

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 700.dp),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                StudioCard(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Public,
                            contentDescription = null,
                            tint = if (onlineState.isInternetAvailable) SyncSuccess else SyncWarning
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(onlineState.connectionTypeLabel, style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = if (onlineState.isInternetAvailable) {
                                    "Internet detected. AdMob production SDK ready."
                                } else {
                                    "Offline detected. Offline Party Mode operates 100% ad-free."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            item {
                AdMobContainerCard(
                    adState = adState,
                    onLoadBanner = onLoadBanner,
                    onLoadInterstitial = onLoadInterstitial
                )
            }

            item { Spacer(modifier = Modifier.height(64.dp)) }
        }
    }
}

@Composable
fun AdMobContainerCard(
    adState: AdState,
    onLoadBanner: () -> Unit,
    onLoadInterstitial: () -> Unit,
    modifier: Modifier = Modifier
) {
    StudioCard(
        borderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.6f),
        modifier = modifier
            .fillMaxWidth()
            .testTag("online_advertisement_container")
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Rounded.Campaign, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(modifier = Modifier.width(8.dp))
                Text("AdMob Production Container", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                StatusPill(
                    text = adState.name,
                    dotColor = when (adState) {
                        AdState.LOADED -> SyncSuccess
                        AdState.FAILED -> SyncWarning
                        else -> MaterialTheme.colorScheme.secondary
                    }
                )
            }

            Text(
                text = "App ID: ${AdMobProductionIds.APP_ID}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onLoadBanner,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f).testTag("load_banner_btn")
                ) {
                    Text("Load Banner")
                }
                Button(
                    onClick = onLoadInterstitial,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f).testTag("load_interstitial_btn")
                ) {
                    Text("Load Interstitial")
                }
            }

            if (adState == AdState.LOADED) {
                StudioCard(
                    containerColor = MaterialTheme.colorScheme.background,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "AdMob Slot Loaded Successfully",
                            style = MaterialTheme.typography.labelLarge,
                            color = SyncSuccess
                        )
                        Text(
                            text = "Banner Unit ID: ${AdMobProductionIds.BANNER_AD_UNIT_ID}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else if (adState == AdState.OFFLINE_ISOLATED) {
                OutlinedButton(
                    onClick = {},
                    enabled = false,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Ads Isolated (Offline Party Mode Active)")
                }
            }
        }
    }
}
