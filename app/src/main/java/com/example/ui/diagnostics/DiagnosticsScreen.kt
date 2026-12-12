package com.example.ui.diagnostics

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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.common.DiagnosticLogger
import com.example.core.common.FormatUtils
import com.example.core.model.DiagnosticLogEntry
import com.example.core.model.NetworkHealth
import com.example.core.model.SyncDiagnostics
import com.example.ui.components.StatusPill
import com.example.ui.components.StudioCard
import com.example.ui.components.SyncTopBar
import com.example.ui.theme.LocalSyncPartyDimens
import com.example.ui.theme.SyncError
import com.example.ui.theme.SyncSuccess
import com.example.ui.theme.SyncWarning

@Composable
fun ConnectionDiagnosticsScreen(
    diagnostics: SyncDiagnostics,
    networkHealth: NetworkHealth,
    logs: List<DiagnosticLogEntry>,
    onBack: () -> Unit,
    onClearLogs: () -> Unit
) {
    val dimens = LocalSyncPartyDimens.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        SyncTopBar(
            title = stringResource(R.string.diagnostics_title),
            subtitle = diagnostics.connectionStateText,
            onBack = onBack,
            trailing = {
                IconButton(
                    onClick = onClearLogs,
                    modifier = Modifier.testTag("diagnostics_clear_logs_button")
                ) {
                    Icon(Icons.Rounded.DeleteSweep, contentDescription = "Clear diagnostic logs")
                }
            }
        )

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = dimens.contentMaxWidth),
            contentPadding = PaddingValues(dimens.screenPadding),
            verticalArrangement = Arrangement.spacedBy(dimens.sectionSpacing)
        ) {
            item {
                StudioCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(dimens.cardPadding),
                        verticalArrangement = Arrangement.spacedBy(dimens.itemSpacing)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Clock & Sync Telemetry",
                                style = MaterialTheme.typography.titleSmall,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            StatusPill(text = diagnostics.role.name, dotColor = MaterialTheme.colorScheme.secondary)
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(dimens.itemSpacing)
                        ) {
                            DiagMetric("Host Pos", FormatUtils.formatDuration(diagnostics.hostPlaybackPositionMs), Modifier.weight(1f))
                            DiagMetric("Client Pos", FormatUtils.formatDuration(diagnostics.clientPlaybackPositionMs), Modifier.weight(1f))
                            DiagMetric("Sync Error", "${diagnostics.estimatedSyncErrorMs} ms", Modifier.weight(1f))
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(dimens.itemSpacing)
                        ) {
                            DiagMetric("Clock Offset", "${diagnostics.clockOffsetMs} ms", Modifier.weight(1f))
                            DiagMetric("Network RTT", "${diagnostics.networkLatencyRttMs} ms", Modifier.weight(1f))
                            DiagMetric("Jitter", "${diagnostics.jitterMs} ms", Modifier.weight(1f))
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(dimens.itemSpacing)
                        ) {
                            DiagMetric("Buffer", "${diagnostics.bufferLevelPercent}%", Modifier.weight(1f))
                            DiagMetric("Drift Fixes", "${diagnostics.driftCorrectionsApplied}", Modifier.weight(1f))
                            DiagMetric("LAN Rate", "${diagnostics.activeStreamBitrateKbps} kbps", Modifier.weight(1f))
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(dimens.itemSpacing)
                        ) {
                            DiagMetric("Pkts Sent", "${diagnostics.packetsSent}", Modifier.weight(1f))
                            DiagMetric("Pkts Recv", "${diagnostics.packetsReceived}", Modifier.weight(1f))
                            DiagMetric("Memory", "${networkHealth.heapUsedMb}/${networkHealth.heapMaxMb} MB", Modifier.weight(1f))
                        }
                    }
                }
            }

            item {
                Text(
                    text = "Developer Event Log (${logs.size})",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onBackground
                )
            }

            if (logs.isEmpty()) {
                item {
                    StudioCard(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = "No events logged yet. Create or join a party to observe real-time socket, streaming, and clock sync telemetry.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(dimens.cardPadding)
                        )
                    }
                }
            } else {
                items(logs) { entry ->
                    val levelColor = when (entry.level) {
                        "ERROR" -> SyncError
                        "WARN" -> SyncWarning
                        else -> SyncSuccess
                    }
                    StudioCard(
                        containerColor = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(dimens.cardPadding),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "[${entry.level}] ${entry.tag}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = levelColor,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = DiagnosticLogger.formatTimestamp(entry.timestampMs),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text(
                                text = entry.message,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface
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
private fun DiagMetric(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
