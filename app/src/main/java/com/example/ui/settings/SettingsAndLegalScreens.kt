package com.example.ui.settings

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
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.PrivacyTip
import androidx.compose.material.icons.rounded.WifiTethering
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.common.FormatUtils
import com.example.core.model.AppSettings
import com.example.core.model.AudioQuality
import com.example.core.model.ConnectionMethod
import com.example.core.model.ThemeMode
import com.example.network.hotspot.HotspotState
import com.example.ui.components.StudioCard
import com.example.ui.components.SyncTopBar

@Composable
fun SettingsScreen(
    settings: AppSettings,
    hotspotState: HotspotState,
    cacheSizeBytes: Long,
    onBack: (() -> Unit)?,
    onUpdateTheme: (ThemeMode) -> Unit,
    onUpdateAudioQuality: (AudioQuality) -> Unit,
    onUpdateConnectionMethod: (ConnectionMethod) -> Unit,
    onUpdateDeviceName: (String) -> Unit,
    onUpdateAutoReconnect: (Boolean) -> Unit,
    onUpdateBackgroundPlayback: (Boolean) -> Unit,
    onUpdateAudioBufferMs: (Int) -> Unit,
    onUpdateNotifications: (Boolean) -> Unit,
    onRefreshCacheSize: () -> Unit,
    onClearCache: () -> Unit,
    onOpenHotspotSetup: () -> Unit,
    onOpenPrivacyPolicy: () -> Unit,
    onOpenAbout: () -> Unit
) {
    var draftDeviceName by remember(settings.deviceName) { mutableStateOf(settings.deviceName) }

    LaunchedEffect(Unit) {
        onRefreshCacheSize()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        SyncTopBar(
            title = stringResource(R.string.settings_title),
            subtitle = "Offline audio, sync buffer & app preferences",
            onBack = onBack
        )

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 700.dp),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Device Identity
            item {
                StudioCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text("Device Name", style = MaterialTheme.typography.titleMedium)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedTextField(
                                value = draftDeviceName,
                                onValueChange = { draftDeviceName = it.take(32) },
                                singleLine = true,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("settings_device_name_input")
                            )
                            Button(
                                onClick = { onUpdateDeviceName(draftDeviceName) },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.testTag("settings_save_device_name_btn")
                            ) {
                                Text("Save")
                            }
                        }
                    }
                }
            }

            // App Theme
            item {
                StudioCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text("App Theme", style = MaterialTheme.typography.titleMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ThemeMode.entries.forEach { mode ->
                                FilterChip(
                                    selected = settings.themeMode == mode,
                                    onClick = { onUpdateTheme(mode) },
                                    label = { Text(mode.label) },
                                    modifier = Modifier.testTag("theme_chip_${mode.name.lowercase()}")
                                )
                            }
                        }
                    }
                }
            }

            // Audio Quality & Buffer
            item {
                StudioCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text("Audio Quality Profile", style = MaterialTheme.typography.titleMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AudioQuality.entries.forEach { q ->
                                FilterChip(
                                    selected = settings.audioQuality == q,
                                    onClick = { onUpdateAudioQuality(q) },
                                    label = { Text(q.label) }
                                )
                            }
                        }
                        Text(
                            text = settings.audioQuality.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Spacer(modifier = Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Sync Pre-Buffer Lead", style = MaterialTheme.typography.titleSmall)
                            Text("${settings.audioBufferMs} ms", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.secondary)
                        }
                        Slider(
                            value = settings.audioBufferMs.toFloat(),
                            onValueChange = { onUpdateAudioBufferMs(it.toInt()) },
                            valueRange = 200f..1200f,
                            steps = 9,
                            modifier = Modifier.testTag("settings_buffer_slider")
                        )
                    }
                }
            }

            // Preferred Connection Method & Hotspot Info
            item {
                StudioCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text("Preferred Connection Method", style = MaterialTheme.typography.titleMedium)
                        ConnectionMethod.entries.forEach { method ->
                            FilterChip(
                                selected = settings.preferredConnectionMethod == method,
                                onClick = { onUpdateConnectionMethod(method) },
                                label = { Text(method.label) }
                            )
                        }
                        Text(
                            text = "Current Local IP: ${hotspotState.localNetwork.ipAddress} (${hotspotState.localNetwork.interfaceName})",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.secondary
                        )
                        OutlinedButton(
                            onClick = onOpenHotspotSetup,
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Rounded.WifiTethering, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Open Hotspot Information & Setup")
                        }
                    }
                }
            }

            // Playback & Reconnect Toggles
            item {
                StudioCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        SettingSwitchRow(
                            title = "Auto Reconnect",
                            subtitle = "Automatically rejoin Host if local Wi-Fi briefly drops",
                            checked = settings.autoReconnect,
                            onCheckedChange = onUpdateAutoReconnect,
                            testTag = "switch_auto_reconnect"
                        )
                        SettingSwitchRow(
                            title = "Background Playback",
                            subtitle = "Keep synchronized audio active when screen turns off",
                            checked = settings.backgroundPlayback,
                            onCheckedChange = onUpdateBackgroundPlayback,
                            testTag = "switch_background_playback"
                        )
                        SettingSwitchRow(
                            title = "Media Notification Controls",
                            subtitle = "Display playback notification controls during active sessions",
                            checked = settings.notificationsEnabled,
                            onCheckedChange = onUpdateNotifications,
                            testTag = "switch_notifications"
                        )
                    }
                }
            }

            // Storage & Legal
            item {
                StudioCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Local Temporary Cache", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    text = FormatUtils.formatBytes(cacheSizeBytes),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.secondary
                                )
                            }
                            OutlinedButton(
                                onClick = onClearCache,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.testTag("settings_clear_cache_btn")
                            ) {
                                Icon(Icons.Rounded.CleaningServices, contentDescription = null)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Clear Cache")
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = onOpenPrivacyPolicy,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("settings_privacy_btn"),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Icon(Icons.Rounded.PrivacyTip, contentDescription = null)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Privacy Policy")
                            }
                            OutlinedButton(
                                onClick = onOpenAbout,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("settings_about_btn"),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Icon(Icons.Rounded.Info, contentDescription = null)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("About")
                            }
                        }
                    }
                }
            }

            item { Spacer(modifier = Modifier.height(72.dp)) }
        }
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag)
        )
    }
}

@Composable
fun AboutSyncPartyScreen(onBack: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        SyncTopBar(
            title = stringResource(R.string.about_title),
            subtitle = "Version 1.0 • Offline-First Multi-Phone Speaker System",
            onBack = onBack
        )

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                StudioCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text("SyncParty", style = MaterialTheme.typography.headlineLarge)
                        Text(
                            text = stringResource(R.string.app_tagline),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.secondary
                        )
                        Text(
                            text = "SyncParty turns nearby Android smartphones into a coordinated wireless speaker system over your local Wi-Fi or Hotspot without cloud servers, accounts, or internet requirements.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            item {
                StudioCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("Technical Architecture", style = MaterialTheme.typography.titleMedium)
                        Text("• Transport: Local TCP Control + HTTP Range LAN Audio Passthrough + UDP Monotonic Clock Sync", style = MaterialTheme.typography.bodySmall)
                        Text("• Playback Engine: AndroidX Media3 ExoPlayer with scheduled future starts and adaptive drift correction", style = MaterialTheme.typography.bodySmall)
                        Text("• Scaling: Dynamic client tracking with real-time bandwidth, RTT, and heap pressure monitoring", style = MaterialTheme.typography.bodySmall)
                        Text("• Honest Sync Note: Real-world hardware audio pipelines and Wi-Fi jitter introduce small variance across manufacturers; SyncParty measures and minimizes drift continuously.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
fun PrivacyPolicyScreen(onBack: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        SyncTopBar(
            title = stringResource(R.string.privacy_title),
            subtitle = "Clear separation between Offline & Online modes",
            onBack = onBack
        )

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                StudioCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("1. Offline Party Mode (Local Only)", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "Offline Party Mode operates strictly inside your local Wi-Fi or Hotspot network. No accounts, logins, analytics, advertisements, or external cloud servers are used. Local music files selected by the Host are streamed exclusively to authenticated phones on your local network and are never uploaded externally.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            item {
                StudioCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("2. Permissions & Temporary Credentials", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "• Camera: Used strictly for scanning SyncParty Room QR codes.\n• Nearby Wi-Fi / Local Network: Used to detect local IP interfaces, run Local-Only Hotspot, and discover nearby party rooms.\n• Storage Access Framework / Media Audio: Used solely to read audio tracks you explicitly choose.\n• Session tokens and 6-digit room codes are generated randomly in memory and cleared when a party closes.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            item {
                StudioCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("3. Separate Online Music Mode & Advertising", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "Online Music Mode is an optional, strictly isolated module that only activates when Internet is available and you choose to open it. Advertising containers (such as Google AdMob test slots) are disabled completely during Offline Party Mode and never interrupt active synchronized playback.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}
