package com.example.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.HelpOutline
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.Lock
import android.widget.Toast
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.DiscoveredPcServer
import com.example.data.LocalPcServerConfig
import com.example.data.LocalPcServerSpec
import com.example.data.PcDriveVolume
import com.example.data.PcServerShareHelper
import com.example.data.StorageBackendMode
import kotlinx.coroutines.launch

/**
 * Compact 2-way toggle shown on the Home Dashboard & Sync tab so the operator can
 * switch between Google Drive (Cloud) and Local PC Server (Wi-Fi LAN) in one tap.
 */
@Composable
fun StorageDestinationModeToggle(
    activeMode: StorageBackendMode,
    isPcPaired: Boolean,
    pcServerName: String,
    onSelectGoogleDrive: () -> Unit,
    onSelectLocalPc: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            val isDriveActive = activeMode == StorageBackendMode.GOOGLE_DRIVE
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = if (isDriveActive) MaterialTheme.colorScheme.primary else Color.Transparent,
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(onClick = onSelectGoogleDrive)
                    .testTag("storage_mode_google_drive")
            ) {
                Row(
                    modifier = Modifier.padding(vertical = 10.dp, horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Cloud,
                        contentDescription = "Google Drive",
                        tint = if (isDriveActive) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Google Drive",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = if (isDriveActive) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            val isPcActive = activeMode == StorageBackendMode.LOCAL_PC
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = if (isPcActive) Color(0xFF0E7C66) else Color.Transparent,
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(onClick = onSelectLocalPc)
                    .testTag("storage_mode_local_pc")
            ) {
                Row(
                    modifier = Modifier.padding(vertical = 10.dp, horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = if (isPcPaired) Icons.Default.Computer else Icons.Default.Wifi,
                        contentDescription = "PC Local Drive",
                        tint = if (isPcActive) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (isPcPaired && pcServerName.isNotBlank()) {
                            "PC • ${pcServerName.take(10)}"
                        } else if (isPcPaired) {
                            "PC Wi-Fi"
                        } else {
                            "PC Wi-Fi (Pair)"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = if (isPcActive) Color.White else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

/**
 * Full PC Local Drive (Wi-Fi LAN) pairing, auto-discovery, status, and folder management card
 * rendered inside the Sync tab alongside Google Drive Sync.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LocalPcSyncManagementCard(
    activeMode: StorageBackendMode,
    pcConfig: LocalPcServerConfig,
    isPcReady: Boolean,
    pcFolderName: String,
    discoveredServers: List<DiscoveredPcServer>,
    isScanning: Boolean,
    connectionState: PcConnectionUiState,
    pcDrives: List<PcDriveVolume> = emptyList(),
    isLoadingDrives: Boolean = false,
    isSwitchingDrive: Boolean = false,
    onLoadDrives: () -> Unit = {},
    onSwitchDrive: (PcDriveVolume) -> Unit = {},
    onSelectBackendMode: (StorageBackendMode) -> Unit,
    onScanWifi: () -> Unit,
    onPairPc: (host: String, port: String, pin: String, useHttps: Boolean, pinnedFp: String) -> Unit,
    onTestConnection: () -> Unit,
    onChangePcFolder: () -> Unit,
    onUnpairPc: () -> Unit,
    onDismissNotice: () -> Unit
) {
    var hostInput by rememberSaveable(pcConfig.host) { mutableStateOf(pcConfig.host) }
    var portInput by rememberSaveable(pcConfig.port) {
        mutableStateOf(if (pcConfig.port > 0) pcConfig.port.toString() else LocalPcServerSpec.DEFAULT_PORT.toString())
    }
    var pinInput by rememberSaveable { mutableStateOf("") }
    var useHttps by rememberSaveable(pcConfig.useHttps) { mutableStateOf(pcConfig.useHttps) }
    var selectedDiscoveredFp by rememberSaveable { mutableStateOf("") }
    var showSetupGuide by remember { mutableStateOf(false) }
    var isSharingServerFiles by remember { mutableStateOf(false) }
    val localContext = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    val isPairing = connectionState is PcConnectionUiState.Pairing
    val isTesting = connectionState is PcConnectionUiState.Testing
    val emeraldAccent = Color(0xFF0E7C66)

    val shareZipKit: () -> Unit = {
        if (!isSharingServerFiles) {
            isSharingServerFiles = true
            coroutineScope.launch {
                val res = PcServerShareHelper.shareServerKitZip(localContext)
                isSharingServerFiles = false
                res.onFailure { err ->
                    Toast.makeText(
                        localContext,
                        err.localizedMessage ?: "Could not prepare PC server bundle",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    val sharePythonScript: () -> Unit = {
        if (!isSharingServerFiles) {
            isSharingServerFiles = true
            coroutineScope.launch {
                val res = PcServerShareHelper.sharePythonScriptOnly(localContext)
                isSharingServerFiles = false
                res.onFailure { err ->
                    Toast.makeText(
                        localContext,
                        err.localizedMessage ?: "Could not share dasmo_pc_server.py",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(24.dp),
        border = if (activeMode == StorageBackendMode.LOCAL_PC) {
            BorderStroke(1.5.dp, emeraldAccent.copy(alpha = 0.65f))
        } else {
            BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        },
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("local_pc_sync_card")
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(emeraldAccent.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Computer,
                            contentDescription = "PC Local Drive",
                            tint = emeraldAccent,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Column {
                        Text(
                            text = "PC Local Drive (Wi-Fi)",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = if (isPcReady) {
                                "Direct LAN server • Zero Google Drive quota used"
                            } else {
                                "Send & browse files directly on your PC over same Wi-Fi"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                TextButton(
                    onClick = { showSetupGuide = true },
                    modifier = Modifier.testTag("pc_setup_guide_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.HelpOutline,
                        contentDescription = "PC Setup Guide",
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Guide", fontWeight = FontWeight.Bold)
                }
            }

            // Status / Error Feedback
            when (connectionState) {
                is PcConnectionUiState.Connected -> {
                    val h = connectionState.health
                    val freeLabel = if (h.freeSpaceBytes > 0L) {
                        " • ${LocalPcServerSpec.formatByteSize(h.freeSpaceBytes)} free"
                    } else ""
                    Surface(
                        color = emeraldAccent.copy(alpha = 0.12f),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, emeraldAccent.copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.CheckCircle,
                                contentDescription = "Connected",
                                tint = emeraldAccent,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "Online: ${h.serverName} (${h.rootLabel})$freeLabel",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold,
                                color = emeraldAccent
                            )
                        }
                    }
                }
                is PcConnectionUiState.Error -> {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Warning,
                                contentDescription = "Error",
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = connectionState.message,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                onClick = onDismissNotice,
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                            ) {
                                Text("OK", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
                else -> Unit
            }

            if (isPcReady) {
                // Paired State Summary
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = pcConfig.displayName,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.ExtraBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Surface(
                                color = emeraldAccent.copy(alpha = 0.16f),
                                shape = RoundedCornerShape(6.dp),
                                border = BorderStroke(1.dp, emeraldAccent.copy(alpha = 0.45f))
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Security,
                                        contentDescription = null,
                                        tint = emeraldAccent,
                                        modifier = Modifier.size(12.dp)
                                    )
                                    Text(
                                        text = if (pcConfig.useHttps) "TLS PINNED • HMAC" else "LAN SIGNED • HMAC",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = emeraldAccent
                                    )
                                }
                            }
                        }
                        Text(
                            text = "Address: ${pcConfig.host}:${pcConfig.port}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "Shared PC Drive: ${pcConfig.rootLabel}",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                // Switch Entire PC Drive Remotely (Persists Across PC Restart)
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Storage,
                                contentDescription = "PC Drives",
                                tint = emeraldAccent,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "PC DRIVES (SWITCH ANY DRIVE)",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        TextButton(
                            onClick = onLoadDrives,
                            enabled = !isLoadingDrives && !isSwitchingDrive,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("refresh_pc_drives_button")
                        ) {
                            if (isLoadingDrives) {
                                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(14.dp))
                            }
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(if (pcDrives.isEmpty()) "Load Drives" else "Refresh", fontWeight = FontWeight.Bold)
                        }
                    }

                    if (pcDrives.isNotEmpty()) {
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            pcDrives.forEach { volume ->
                                val freeText = if (volume.freeSpaceBytes > 0L) {
                                    " • ${LocalPcServerSpec.formatByteSize(volume.freeSpaceBytes)} free"
                                } else ""
                                Surface(
                                    onClick = { onSwitchDrive(volume) },
                                    enabled = !isSwitchingDrive && !volume.isActive,
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (volume.isActive) {
                                        emeraldAccent.copy(alpha = 0.16f)
                                    } else {
                                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                                    },
                                    border = BorderStroke(
                                        width = if (volume.isActive) 1.5.dp else 1.dp,
                                        color = if (volume.isActive) emeraldAccent else MaterialTheme.colorScheme.outlineVariant
                                    ),
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("pc_drive_chip_${volume.label.lowercase().replace(Regex("[^a-z0-9]+"), "_")}")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        if (volume.isActive) {
                                            Icon(
                                                imageVector = Icons.Default.CheckCircle,
                                                contentDescription = "Active PC Drive",
                                                tint = emeraldAccent,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                        Text(
                                            text = "${volume.label}$freeText",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = if (volume.isActive) FontWeight.ExtraBold else FontWeight.SemiBold,
                                            color = if (volume.isActive) emeraldAccent else MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                }
                            }
                        }
                        if (isSwitchingDrive) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                                Text(
                                    text = "Switching PC drive & saving for restarts...",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        } else {
                            Text(
                                text = "Selected drive is saved on your PC and stays active after restarts.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    } else if (!isLoadingDrives) {
                        Text(
                            text = "Tap Load Drives to switch between C:, D:, E:, or other PC drives from your phone.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                // Active Destination Folder on PC
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            text = "PC DESTINATION FOLDER",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = pcFolderName,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.ExtraBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Button(
                        onClick = {
                            if (activeMode != StorageBackendMode.LOCAL_PC) {
                                onSelectBackendMode(StorageBackendMode.LOCAL_PC)
                            }
                            onChangePcFolder()
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = emeraldAccent.copy(alpha = 0.16f),
                            contentColor = emeraldAccent
                        ),
                        modifier = Modifier.testTag("change_pc_folder_button")
                    ) {
                        Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Change", fontWeight = FontWeight.Bold)
                    }
                }

                // Actions Row: Use PC Mode / Test / Unpair
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onTestConnection,
                        enabled = !isTesting,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("test_pc_connection_button")
                    ) {
                        if (isTesting) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Test PC", fontWeight = FontWeight.Bold)
                    }

                    OutlinedButton(
                        onClick = onUnpairPc,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f)),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("unpair_pc_button")
                    ) {
                        Icon(Icons.Default.LinkOff, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Unpair PC", fontWeight = FontWeight.Bold)
                    }
                }

                if (activeMode != StorageBackendMode.LOCAL_PC) {
                    Button(
                        onClick = { onSelectBackendMode(StorageBackendMode.LOCAL_PC) },
                        colors = ButtonDefaults.buttonColors(containerColor = emeraldAccent),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("switch_to_pc_mode_button")
                    ) {
                        Text("Switch Uploads & Files to This PC", fontWeight = FontWeight.Bold, color = Color.White)
                    }
                }

                TextButton(
                    onClick = shareZipKit,
                    enabled = !isSharingServerFiles,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("share_pc_server_paired_button")
                ) {
                    Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Send PC Server Kit to Another PC (WhatsApp / Share)", fontWeight = FontWeight.SemiBold)
                }
            } else {
                // First-Time PC Setup: Share Server Files directly to PC via WhatsApp / Telegram / Any App
                Surface(
                    color = emeraldAccent.copy(alpha = 0.08f),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, emeraldAccent.copy(alpha = 0.30f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "FIRST-TIME SETUP: SEND SERVER FILES TO YOUR PC",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.ExtraBold,
                            color = emeraldAccent
                        )
                        Text(
                            text = "Don't have the server on your PC yet? Send the server bundle directly via WhatsApp, Telegram, Email, or Nearby Share.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = shareZipKit,
                                enabled = !isSharingServerFiles,
                                colors = ButtonDefaults.buttonColors(containerColor = emeraldAccent),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                modifier = Modifier
                                    .weight(1.35f)
                                    .testTag("share_pc_server_zip_button")
                            ) {
                                if (isSharingServerFiles) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(15.dp),
                                        strokeWidth = 2.dp,
                                        color = Color.White
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Default.Share,
                                        contentDescription = "Share PC Server ZIP",
                                        tint = Color.White,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "Send Server ZIP",
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            OutlinedButton(
                                onClick = sharePythonScript,
                                enabled = !isSharingServerFiles,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("share_pc_server_py_button")
                            ) {
                                Text(
                                    text = "Send .py",
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }

                // Pairing Setup Flow
                OutlinedButton(
                    onClick = onScanWifi,
                    enabled = !isScanning && !isPairing,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("scan_lan_pc_button")
                ) {
                    if (isScanning) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Scanning Wi-Fi for PC Servers...", fontWeight = FontWeight.Bold)
                    } else {
                        Icon(Icons.Default.Radar, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Auto-Discover PC on Same Wi-Fi", fontWeight = FontWeight.Bold)
                    }
                }

                // Discovered Servers List
                AnimatedVisibility(visible = discoveredServers.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "FOUND ON YOUR WI-FI (TAP TO SELECT)",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = emeraldAccent
                        )
                        discoveredServers.forEach { server ->
                            val isSelected = hostInput == server.host && portInput == server.port.toString()
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (isSelected) emeraldAccent.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                                border = BorderStroke(
                                    width = if (isSelected) 1.5.dp else 1.dp,
                                    color = if (isSelected) emeraldAccent else MaterialTheme.colorScheme.outlineVariant
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable {
                                        hostInput = server.host
                                        portInput = server.port.toString()
                                        useHttps = server.useHttps
                                        selectedDiscoveredFp = server.certFingerprintSha256
                                    }
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = server.serverName,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = "${server.host}:${server.port} • ${server.rootLabel}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Icon(
                                        imageVector = if (isSelected) Icons.Default.CheckCircle else Icons.Default.Wifi,
                                        contentDescription = null,
                                        tint = emeraldAccent,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = hostInput,
                        onValueChange = { hostInput = it },
                        label = { Text("PC Local IP") },
                        placeholder = { Text("192.168.1.50") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        modifier = Modifier
                            .weight(1.7f)
                            .testTag("pc_host_input"),
                        shape = RoundedCornerShape(12.dp)
                    )
                    OutlinedTextField(
                        value = portInput,
                        onValueChange = { portInput = it.filter { ch -> ch.isDigit() }.take(5) },
                        label = { Text("Port") },
                        placeholder = { Text("8765") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("pc_port_input"),
                        shape = RoundedCornerShape(12.dp)
                    )
                }

                OutlinedTextField(
                    value = pinInput,
                    onValueChange = { pinInput = LocalPcServerSpec.normalizePin(it) },
                    label = { Text("6-Digit Pairing PIN (Shown on PC)") },
                    placeholder = { Text("e.g. 482915") },
                    singleLine = true,
                    leadingIcon = { Icon(Icons.Default.Lock, contentDescription = null) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("pc_pin_input"),
                    shape = RoundedCornerShape(12.dp)
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(
                            text = "HTTPS (TLS Certificate Pinning)",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Enable if your PC server is started with --https TLS mode",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = useHttps,
                        onCheckedChange = { useHttps = it },
                        modifier = Modifier.testTag("pc_https_switch")
                    )
                }

                Button(
                    onClick = {
                        onPairPc(hostInput, portInput, pinInput, useHttps, selectedDiscoveredFp)
                    },
                    enabled = !isPairing && hostInput.isNotBlank() && pinInput.length == 6,
                    colors = ButtonDefaults.buttonColors(containerColor = emeraldAccent),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("pair_pc_button")
                ) {
                    if (isPairing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = Color.White
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Pairing Securely...", fontWeight = FontWeight.Bold, color = Color.White)
                    } else {
                        Icon(Icons.Default.Security, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Pair & Connect PC", fontWeight = FontWeight.Bold, color = Color.White)
                    }
                }
            }
        }
    }

    if (showSetupGuide) {
        PcServerSetupGuideDialog(
            isSharing = isSharingServerFiles,
            onShareZipKit = shareZipKit,
            onSharePythonScript = sharePythonScript,
            onDismiss = { showSetupGuide = false }
        )
    }
}

@Composable
fun PcServerSetupGuideDialog(
    isSharing: Boolean = false,
    onShareZipKit: () -> Unit = {},
    onSharePythonScript: () -> Unit = {},
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Default.Computer, contentDescription = null, tint = Color(0xFF0E7C66))
                Text("PC Local Server Setup", fontWeight = FontWeight.Bold)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Turn any folder or drive on your shop PC into a private, ultra-fast local server — works even without internet!",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                HorizontalDivider()
                GuideStepItem(
                    step = "1",
                    title = "Send & Start Server on Windows PC",
                    detail = "Tap 'Send Server ZIP' below to send the kit via WhatsApp, Telegram, or Email to your PC. Extract it and double-click Start-DasmoPcServer.bat (needs Python 3)."
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onShareZipKit,
                        enabled = !isSharing,
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0E7C66)),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        modifier = Modifier.weight(1.3f)
                    ) {
                        Icon(Icons.Default.Share, contentDescription = null, tint = Color.White, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(5.dp))
                        Text("Send Server ZIP", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = Color.White)
                    }
                    OutlinedButton(
                        onClick = onSharePythonScript,
                        enabled = !isSharing,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Send .py Only", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                    }
                }
                GuideStepItem(
                    step = "2",
                    title = "Choose Your PC Drive / Folder",
                    detail = "Select the folder you want to share (for example D:\\DASMO_SCANS). Only files inside this folder are ever accessible."
                )
                GuideStepItem(
                    step = "3",
                    title = "Pair Once with the 6-Digit PIN",
                    detail = "Connect phone and PC to the same Wi-Fi, tap 'Auto-Discover PC', type the 6-digit PIN shown on your PC, and tap Pair."
                )
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Security: Private LAN IP only, brute-force PIN lockout, per-request HMAC-SHA256 signing, Android Keystore token encryption, and strict folder jail.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) {
                Text("Got It")
            }
        }
    )
}

@Composable
private fun GuideStepItem(step: String, title: String, detail: String) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top
    ) {
        Box(
            modifier = Modifier
                .size(22.dp)
                .clip(CircleShape)
                .background(Color(0xFF0E7C66)),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = step,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = Color.White
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
