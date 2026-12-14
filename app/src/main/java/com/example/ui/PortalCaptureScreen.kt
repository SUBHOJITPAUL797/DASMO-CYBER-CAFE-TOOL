package com.example.ui

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Compress
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.CompressionPresetSpec
import com.example.data.DocumentEntity
import com.example.data.PortalCaptureSpec
import com.example.data.PortalDocumentPreset
import com.example.data.PortalMimeMode
import com.example.data.PortalPresetSpec
import com.example.data.PortalProfile
import com.example.data.PortalRequestConfig
import com.example.data.PortalSizeUnit
import java.io.File

sealed interface PortalCaptureStage {
    data object ChoosingSource : PortalCaptureStage

    data class Processing(
        val progressFraction: Float,
        val statusLabel: String
    ) : PortalCaptureStage

    data class Ready(
        val outputFile: File,
        val outputMimeType: String,
        val outputBaseName: String,
        val actualBytes: Long,
        val targetKbBudget: Int,
        val usedAutoEnhance: Boolean,
        val pageCount: Int,
        val previewBitmap: Bitmap?,
        val detectedPersonName: String,
        val detectedDocumentType: String
    ) : PortalCaptureStage

    data class Error(val message: String) : PortalCaptureStage
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PortalCaptureScreen(
    isPickerMode: Boolean,
    requestConfig: PortalRequestConfig,
    targetInputText: String,
    sizeUnit: PortalSizeUnit,
    safeTargetKb: Int,
    customPresetsKb: List<Int> = CompressionPresetSpec.DEFAULT_PRESETS_KB,
    recentTargetSizesKb: List<Int> = emptyList(),
    portalProfiles: List<PortalProfile> = emptyList(),
    activePortalId: String? = null,
    activePortalRuleId: String? = null,
    outputAsPdf: Boolean,
    autoEnhance: Boolean,
    enableLocalOcr: Boolean,
    saveCopyToDasmo: Boolean,
    isFinalizing: Boolean,
    recentDocs: List<DocumentEntity>,
    stage: PortalCaptureStage,
    hasActiveCapturedSource: Boolean,
    onTargetInputChange: (String) -> Unit,
    onSelectPreset: (value: Double, unit: PortalSizeUnit) -> Unit,
    onSelectUnit: (PortalSizeUnit) -> Unit,
    onSelectPortalProfile: (String?) -> Unit = {},
    onSelectPortalDocumentRule: (portalId: String, rule: PortalDocumentPreset) -> Unit = { _, _ -> },
    onSaveCustomPresetKb: ((Int) -> Unit)? = null,
    onToggleOutputPdf: (Boolean) -> Unit,
    onToggleAutoEnhance: (Boolean) -> Unit,
    onToggleEnableLocalOcr: (Boolean) -> Unit,
    onToggleSaveCopyToDasmo: (Boolean) -> Unit,
    onLaunchDocumentScanner: () -> Unit,
    onLaunchQuickCamera: () -> Unit,
    onPickPhoneFile: () -> Unit,
    onSelectRecentDoc: (DocumentEntity) -> Unit,
    onUpdateOutputBaseName: (String) -> Unit,
    onRecompressExistingSource: () -> Unit,
    onSwitchBackToSource: () -> Unit,
    onConfirmReturnOrShare: () -> Unit,
    onSaveCopyOnlyStandalone: () -> Unit,
    onClose: () -> Unit
) {
    val tealAccent = Color(0xFF00BFA5)
    val acceptedRequirementText = when (requestConfig.mimeMode) {
        PortalMimeMode.IMAGE_ONLY -> "Website wants Photo (JPEG)"
        PortalMimeMode.PDF_ONLY -> "Website wants PDF File"
        PortalMimeMode.IMAGE_OR_PDF -> if (isPickerMode) {
            "Accepts Photo or PDF"
        } else {
            "Scan or shrink to exact size"
        }
    }

    var showAdvancedOptions by rememberSaveable { mutableStateOf(false) }
    var showReadyAdjustPanel by rememberSaveable { mutableStateOf(false) }

    BackHandler(enabled = stage !is PortalCaptureStage.ChoosingSource && !isFinalizing) {
        showReadyAdjustPanel = false
        onSwitchBackToSource()
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                ),
                title = {
                    Column {
                        Text(
                            text = if (isPickerMode) "Portal File Picker" else "Direct-Size Capture",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Text(
                            text = acceptedRequirementText,
                            style = MaterialTheme.typography.labelSmall,
                            color = tealAccent
                        )
                    }
                },
                actions = {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier.padding(end = 12.dp)
                    ) {
                        Text(
                            text = "≤ $safeTargetKb KB • ${if (outputAsPdf) "PDF" else "JPEG"}",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.ExtraBold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = onClose,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("portal_close_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close Portal Capture"
                        )
                    }
                }
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding(),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 600.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                AnimatedContent(targetState = stage, label = "portal_capture_stage") { currentStage ->
                    when (currentStage) {
                        is PortalCaptureStage.ChoosingSource -> {
                            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                // STEP 1 CARD: Clean, uncluttered size, portal & format selection
                                PortalRequirementCard(
                                    stepLabel = "1. Set Upload Size & Format",
                                    requestConfig = requestConfig,
                                    targetInputText = targetInputText,
                                    sizeUnit = sizeUnit,
                                    safeTargetKb = safeTargetKb,
                                    customPresetsKb = customPresetsKb,
                                    recentTargetSizesKb = recentTargetSizesKb,
                                    portalProfiles = portalProfiles,
                                    activePortalId = activePortalId,
                                    activePortalRuleId = activePortalRuleId,
                                    outputAsPdf = outputAsPdf,
                                    autoEnhance = autoEnhance,
                                    enableLocalOcr = enableLocalOcr,
                                    showAdvancedOptions = showAdvancedOptions,
                                    tealAccent = tealAccent,
                                    onToggleAdvancedOptions = { showAdvancedOptions = !showAdvancedOptions },
                                    onTargetInputChange = onTargetInputChange,
                                    onSelectPreset = onSelectPreset,
                                    onSelectUnit = onSelectUnit,
                                    onSelectPortalProfile = onSelectPortalProfile,
                                    onSelectPortalDocumentRule = onSelectPortalDocumentRule,
                                    onSaveCustomPresetKb = onSaveCustomPresetKb,
                                    onToggleOutputPdf = onToggleOutputPdf,
                                    onToggleAutoEnhance = onToggleAutoEnhance,
                                    onToggleEnableLocalOcr = onToggleEnableLocalOcr
                                )

                                // STEP 2 CARD: Clear 2-Tier Capture & Pick Actions
                                Surface(
                                    shape = RoundedCornerShape(22.dp),
                                    color = MaterialTheme.colorScheme.surface,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(16.dp),
                                        verticalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = "2. Take Photo or Choose File",
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.ExtraBold
                                            )
                                            Text(
                                                text = if (outputAsPdf) "Makes PDF" else "Makes JPEG",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = tealAccent
                                            )
                                        }

                                        // Primary Hero: Smart Auto-Crop Scanner
                                        Surface(
                                            shape = RoundedCornerShape(18.dp),
                                            color = Color.Transparent,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .heightIn(min = 76.dp)
                                                .clip(RoundedCornerShape(18.dp))
                                                .background(
                                                    Brush.linearGradient(
                                                        listOf(
                                                            MaterialTheme.colorScheme.primary,
                                                            tealAccent
                                                        )
                                                    )
                                                )
                                                .clickable(onClick = onLaunchDocumentScanner)
                                                .testTag("portal_scan_camera_button")
                                        ) {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(46.dp)
                                                        .clip(RoundedCornerShape(14.dp))
                                                        .background(Color.White.copy(alpha = 0.22f)),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Default.DocumentScanner,
                                                        contentDescription = "Auto-Crop Smart Scanner",
                                                        tint = Color.White,
                                                        modifier = Modifier.size(26.dp)
                                                    )
                                                }
                                                Column(
                                                    modifier = Modifier.weight(1f),
                                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                                ) {
                                                    Text(
                                                        text = "Auto-Crop Smart Scanner",
                                                        style = MaterialTheme.typography.titleSmall,
                                                        fontWeight = FontWeight.ExtraBold,
                                                        color = Color.White
                                                    )
                                                    Text(
                                                        text = if (outputAsPdf) {
                                                            "Best for Photo IDs, handwritten notes & multi-page PDFs"
                                                        } else {
                                                            "Auto-crops Photo IDs (front & back) & notes under $safeTargetKb KB"
                                                        },
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = Color.White.copy(alpha = 0.92f)
                                                    )
                                                }
                                                Icon(
                                                    imageVector = Icons.Default.ChevronRight,
                                                    contentDescription = null,
                                                    tint = Color.White
                                                )
                                            }
                                        }

                                        // Secondary Equal 2-Column Options
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            SourceActionCard(
                                                title = "Normal Camera",
                                                subtitle = "Full photo or selfie",
                                                icon = Icons.Default.CameraAlt,
                                                accent = Color(0xFFFF6D3A),
                                                onClick = onLaunchQuickCamera,
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .testTag("portal_quick_camera_button")
                                            )
                                            SourceActionCard(
                                                title = "Phone File / PDF",
                                                subtitle = "Shrink existing file",
                                                icon = Icons.Default.FolderOpen,
                                                accent = tealAccent,
                                                onClick = onPickPhoneFile,
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .testTag("portal_pick_file_button")
                                            )
                                        }
                                    }
                                }

                                // Recent Scans Compact Horizontal Strip (replaces tall vertical list)
                                if (recentDocs.isNotEmpty()) {
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text(
                                            text = "Or Resize a Recent Dasmo Scan",
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        LazyRow(
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            items(recentDocs.take(8), key = { it.id }) { doc ->
                                                val file = File(doc.localFilePath)
                                                val isPdfDoc = doc.fileName.endsWith(".pdf", ignoreCase = true)
                                                Surface(
                                                    shape = RoundedCornerShape(16.dp),
                                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                                                    border = BorderStroke(
                                                        1.dp,
                                                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
                                                    ),
                                                    modifier = Modifier
                                                        .width(190.dp)
                                                        .heightIn(min = 72.dp)
                                                        .clip(RoundedCornerShape(16.dp))
                                                        .clickable { onSelectRecentDoc(doc) }
                                                        .testTag("portal_recent_doc_${doc.id}")
                                                ) {
                                                    Row(
                                                        modifier = Modifier.padding(12.dp),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                                    ) {
                                                        Box(
                                                            modifier = Modifier
                                                                .size(36.dp)
                                                                .clip(RoundedCornerShape(10.dp))
                                                                .background(
                                                                    if (isPdfDoc) Color(0xFFE53935).copy(alpha = 0.16f)
                                                                    else MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                                                                ),
                                                            contentAlignment = Alignment.Center
                                                        ) {
                                                            Icon(
                                                                imageVector = if (isPdfDoc) Icons.Default.PictureAsPdf else Icons.Default.Image,
                                                                contentDescription = null,
                                                                tint = if (isPdfDoc) Color(0xFFE53935) else MaterialTheme.colorScheme.primary,
                                                                modifier = Modifier.size(18.dp)
                                                            )
                                                        }
                                                        Column(modifier = Modifier.weight(1f)) {
                                                            Text(
                                                                text = doc.personName.takeUnless { it.equals("Unknown", true) }
                                                                    ?: doc.documentType,
                                                                style = MaterialTheme.typography.labelMedium,
                                                                fontWeight = FontWeight.Bold,
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis
                                                            )
                                                            Text(
                                                                text = "${doc.documentType} • ${PortalCaptureSpec.formatReadableSize(file.length())}",
                                                                style = MaterialTheme.typography.labelSmall,
                                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        is PortalCaptureStage.Processing -> {
                            Card(
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                                shape = RoundedCornerShape(22.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(24.dp),
                                    verticalArrangement = Arrangement.spacedBy(14.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(56.dp)
                                            .clip(CircleShape)
                                            .background(tealAccent.copy(alpha = 0.16f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Compress,
                                            contentDescription = null,
                                            tint = tealAccent,
                                            modifier = Modifier.size(28.dp)
                                        )
                                    }
                                    Text(
                                        text = currentStage.statusLabel,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold
                                    )
                                    LinearProgressIndicator(
                                        progress = { currentStage.progressFraction.coerceIn(0.05f, 1f) },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(8.dp)
                                            .clip(RoundedCornerShape(4.dp))
                                    )
                                    TextButton(
                                        onClick = onSwitchBackToSource,
                                        modifier = Modifier.minimumInteractiveComponentSize()
                                    ) {
                                        Text("Cancel", fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }
                        }

                        is PortalCaptureStage.Ready -> {
                            val withinBudget = currentStage.actualBytes <= (currentStage.targetKbBudget * 1024L) + 1024L
                            val badgeColor = if (withinBudget) Color(0xFF2E7D32) else Color(0xFFE65100)
                            val extLabel = if (currentStage.outputMimeType == "application/pdf") ".pdf" else ".jpeg"
                            val configDirty = safeTargetKb != currentStage.targetKbBudget ||
                                outputAsPdf != (currentStage.outputMimeType == "application/pdf") ||
                                autoEnhance != currentStage.usedAutoEnhance

                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                // Compact Top Size Summary Bar (expands inline only when user wants to adjust)
                                Surface(
                                    shape = RoundedCornerShape(18.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = "Target: ≤ $safeTargetKb KB • ${if (outputAsPdf) "PDF" else "JPEG"}",
                                                    style = MaterialTheme.typography.labelLarge,
                                                    fontWeight = FontWeight.Bold
                                                )
                                                Text(
                                                    text = if (configDirty) "Modified — tap Re-Compress below" else "Tap Adjust to change KB or PDF/JPEG",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = if (configDirty) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            FilledTonalButton(
                                                onClick = { showReadyAdjustPanel = !showReadyAdjustPanel },
                                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                                modifier = Modifier
                                                    .minimumInteractiveComponentSize()
                                                    .testTag("portal_ready_adjust_btn")
                                            ) {
                                                Icon(
                                                    imageVector = if (showReadyAdjustPanel) Icons.Default.ExpandLess else Icons.Default.Tune,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                                Spacer(Modifier.width(6.dp))
                                                Text(if (showReadyAdjustPanel) "Hide" else "Adjust", fontWeight = FontWeight.Bold)
                                            }
                                        }

                                        AnimatedVisibility(
                                            visible = showReadyAdjustPanel || configDirty,
                                            enter = fadeIn() + expandVertically(),
                                            exit = fadeOut() + shrinkVertically()
                                        ) {
                                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                                                PortalRequirementCard(
                                                    stepLabel = "Adjust Target & Format",
                                                    requestConfig = requestConfig,
                                                    targetInputText = targetInputText,
                                                    sizeUnit = sizeUnit,
                                                    safeTargetKb = safeTargetKb,
                                                    customPresetsKb = customPresetsKb,
                                                    recentTargetSizesKb = recentTargetSizesKb,
                                                    portalProfiles = portalProfiles,
                                                    activePortalId = activePortalId,
                                                    activePortalRuleId = activePortalRuleId,
                                                    outputAsPdf = outputAsPdf,
                                                    autoEnhance = autoEnhance,
                                                    enableLocalOcr = enableLocalOcr,
                                                    showAdvancedOptions = showAdvancedOptions,
                                                    tealAccent = tealAccent,
                                                    onToggleAdvancedOptions = { showAdvancedOptions = !showAdvancedOptions },
                                                    onTargetInputChange = onTargetInputChange,
                                                    onSelectPreset = onSelectPreset,
                                                    onSelectUnit = onSelectUnit,
                                                    onSelectPortalProfile = onSelectPortalProfile,
                                                    onSelectPortalDocumentRule = onSelectPortalDocumentRule,
                                                    onSaveCustomPresetKb = onSaveCustomPresetKb,
                                                    onToggleOutputPdf = onToggleOutputPdf,
                                                    onToggleAutoEnhance = onToggleAutoEnhance,
                                                    onToggleEnableLocalOcr = onToggleEnableLocalOcr
                                                )
                                                if (hasActiveCapturedSource) {
                                                    Button(
                                                        onClick = onRecompressExistingSource,
                                                        enabled = !isFinalizing,
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .minimumInteractiveComponentSize()
                                                            .testTag("portal_recompress_btn")
                                                    ) {
                                                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                                        Spacer(Modifier.width(8.dp))
                                                        Text(
                                                            text = "Apply ${if (outputAsPdf) "PDF" else "JPEG"} (≤ $safeTargetKb KB) Without Retaking",
                                                            fontWeight = FontWeight.ExtraBold
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                // Result-First Ready Card
                                Card(
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                    shape = RoundedCornerShape(22.dp),
                                    border = BorderStroke(1.5.dp, badgeColor.copy(alpha = 0.65f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(16.dp),
                                        verticalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        Surface(
                                            shape = RoundedCornerShape(14.dp),
                                            color = badgeColor.copy(alpha = 0.16f),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                                            ) {
                                                Icon(
                                                    imageVector = if (withinBudget) Icons.Default.CheckCircle else Icons.Default.Tune,
                                                    contentDescription = null,
                                                    tint = if (withinBudget) Color(0xFF4CAF50) else Color(0xFFFF9800)
                                                )
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = if (withinBudget) {
                                                            "Ready: ${PortalCaptureSpec.formatReadableSize(currentStage.actualBytes)} ✓"
                                                        } else {
                                                            "Compressed to ${PortalCaptureSpec.formatReadableSize(currentStage.actualBytes)}"
                                                        },
                                                        style = MaterialTheme.typography.titleSmall,
                                                        fontWeight = FontWeight.ExtraBold
                                                    )
                                                    Text(
                                                        text = if (withinBudget) {
                                                            "Fits under ${currentStage.targetKbBudget} KB • ${currentStage.pageCount} page${if (currentStage.pageCount == 1) "" else "s"}"
                                                        } else {
                                                            "Tap Adjust above to raise limit if website rejects this size"
                                                        },
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                }
                                            }
                                        }

                                        if (currentStage.previewBitmap != null) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .heightIn(min = 150.dp, max = 250.dp)
                                                    .clip(RoundedCornerShape(16.dp))
                                                    .background(Color.Black.copy(alpha = 0.3f)),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Image(
                                                    bitmap = currentStage.previewBitmap.asImageBitmap(),
                                                    contentDescription = "Captured Preview",
                                                    contentScale = ContentScale.Fit,
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .heightIn(max = 250.dp)
                                                )
                                            }
                                        }

                                        if (currentStage.detectedDocumentType.isNotBlank() &&
                                            !currentStage.detectedDocumentType.equals("Document", ignoreCase = true) &&
                                            !currentStage.detectedDocumentType.equals("PDF Document", ignoreCase = true)
                                        ) {
                                            Surface(
                                                shape = RoundedCornerShape(10.dp),
                                                color = tealAccent.copy(alpha = 0.14f)
                                            ) {
                                                Text(
                                                    text = "Detected: ${currentStage.detectedDocumentType}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.Bold,
                                                    color = tealAccent,
                                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                                )
                                            }
                                        }

                                        OutlinedTextField(
                                            value = currentStage.outputBaseName,
                                            onValueChange = onUpdateOutputBaseName,
                                            label = { Text("Upload Filename") },
                                            singleLine = true,
                                            leadingIcon = {
                                                Icon(Icons.Default.Description, contentDescription = null)
                                            },
                                            suffix = {
                                                Text(
                                                    text = extLabel,
                                                    fontWeight = FontWeight.Bold,
                                                    color = MaterialTheme.colorScheme.primary
                                                )
                                            },
                                            shape = RoundedCornerShape(14.dp),
                                            modifier = Modifier.fillMaxWidth()
                                        )

                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .heightIn(min = 48.dp)
                                                .clip(RoundedCornerShape(10.dp))
                                                .clickable { onToggleSaveCopyToDasmo(!saveCopyToDasmo) }
                                                .padding(horizontal = 4.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = "Also save copy in Dasmo & Documents",
                                                style = MaterialTheme.typography.bodySmall,
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier.weight(1f)
                                            )
                                            Switch(
                                                checked = saveCopyToDasmo,
                                                onCheckedChange = onToggleSaveCopyToDasmo
                                            )
                                        }

                                        Button(
                                            onClick = onConfirmReturnOrShare,
                                            enabled = !isFinalizing,
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = Color(0xFF00C853),
                                                contentColor = Color.White
                                            ),
                                            shape = RoundedCornerShape(16.dp),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .heightIn(min = 52.dp)
                                                .testTag("portal_attach_confirm_button")
                                        ) {
                                            Icon(
                                                imageVector = if (isPickerMode) Icons.Default.CloudUpload else Icons.Default.Share,
                                                contentDescription = null
                                            )
                                            Spacer(Modifier.width(8.dp))
                                            Text(
                                                text = when {
                                                    isFinalizing -> "Preparing File..."
                                                    isPickerMode -> "Attach & Upload to Website"
                                                    else -> "Share Sized File"
                                                },
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.ExtraBold
                                            )
                                        }

                                        if (!isPickerMode) {
                                            OutlinedButton(
                                                onClick = onSaveCopyOnlyStandalone,
                                                enabled = !isFinalizing,
                                                shape = RoundedCornerShape(14.dp),
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .minimumInteractiveComponentSize()
                                                    .testTag("portal_save_standalone_btn")
                                            ) {
                                                Text(
                                                    if (isFinalizing) "Saving..." else "Save to Documents & Dasmo History",
                                                    fontWeight = FontWeight.Bold
                                                )
                                            }
                                        }

                                        OutlinedButton(
                                            onClick = {
                                                showReadyAdjustPanel = false
                                                onSwitchBackToSource()
                                            },
                                            enabled = !isFinalizing,
                                            shape = RoundedCornerShape(14.dp),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .minimumInteractiveComponentSize()
                                                .testTag("portal_retake_btn")
                                        ) {
                                            Text("Retake / Pick Different File", fontWeight = FontWeight.SemiBold)
                                        }
                                    }
                                }
                            }
                        }

                        is PortalCaptureStage.Error -> {
                            Card(
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                                shape = RoundedCornerShape(20.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(18.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.ErrorOutline,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onErrorContainer
                                        )
                                        Text(
                                            text = currentStage.message,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onErrorContainer,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                    Button(
                                        onClick = onSwitchBackToSource,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .minimumInteractiveComponentSize()
                                    ) {
                                        Text("Try Again")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PortalRequirementCard(
    stepLabel: String,
    requestConfig: PortalRequestConfig,
    targetInputText: String,
    sizeUnit: PortalSizeUnit,
    safeTargetKb: Int,
    customPresetsKb: List<Int>,
    recentTargetSizesKb: List<Int>,
    portalProfiles: List<PortalProfile>,
    activePortalId: String?,
    activePortalRuleId: String?,
    outputAsPdf: Boolean,
    autoEnhance: Boolean,
    enableLocalOcr: Boolean,
    showAdvancedOptions: Boolean,
    tealAccent: Color,
    onToggleAdvancedOptions: () -> Unit,
    onTargetInputChange: (String) -> Unit,
    onSelectPreset: (value: Double, unit: PortalSizeUnit) -> Unit,
    onSelectUnit: (PortalSizeUnit) -> Unit,
    onSelectPortalProfile: (String?) -> Unit,
    onSelectPortalDocumentRule: (portalId: String, rule: PortalDocumentPreset) -> Unit,
    onSaveCustomPresetKb: ((Int) -> Unit)?,
    onToggleOutputPdf: (Boolean) -> Unit,
    onToggleAutoEnhance: (Boolean) -> Unit,
    onToggleEnableLocalOcr: (Boolean) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            val parsedTarget = targetInputText.toDoubleOrNull()
            val limitSummary = if (parsedTarget != null && parsedTarget > 0.0) {
                PortalCaptureSpec.formatTargetLimitLabel(parsedTarget, sizeUnit)
            } else {
                "$safeTargetKb KB"
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stepLabel,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.ExtraBold
                )
                Text(
                    text = "Limit: $limitSummary",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            // Portal Profile Presets Strip (when user has created portals like e-District in Settings)
            if (portalProfiles.isNotEmpty()) {
                val activePortal = portalProfiles.find { it.id == activePortalId }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        item {
                            FilterChip(
                                selected = activePortal == null,
                                onClick = { onSelectPortalProfile(null) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Default.Tune,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                },
                                label = { Text("Quick Sizes", fontWeight = FontWeight.Bold) },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("portal_picker_general_tab")
                            )
                        }
                        items(portalProfiles, key = { it.id }) { profile ->
                            val isPortalSelected = profile.id == activePortal?.id
                            FilterChip(
                                selected = isPortalSelected,
                                onClick = { onSelectPortalProfile(profile.id) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Default.Public,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                },
                                label = { Text(profile.portalName, fontWeight = FontWeight.Bold) },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("portal_picker_profile_${profile.id}")
                            )
                        }
                    }

                    if (activePortal != null) {
                        if (activePortal.rules.isEmpty()) {
                            Text(
                                text = "No document limits added to ${activePortal.portalName} yet — add them in Settings.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                activePortal.rules.forEach { rule ->
                                    val isRuleActive = rule.id == activePortalRuleId
                                    FilterChip(
                                        selected = isRuleActive,
                                        onClick = { onSelectPortalDocumentRule(activePortal.id, rule) },
                                        leadingIcon = if (isRuleActive) {
                                            {
                                                Icon(
                                                    imageVector = Icons.Default.Check,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            }
                                        } else null,
                                        label = {
                                            Text(
                                                text = "${rule.docName} • ${PortalPresetSpec.formatCompactSize(rule.targetKb)}",
                                                fontWeight = FontWeight.Bold
                                            )
                                        },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = MaterialTheme.colorScheme.primary,
                                            selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                                            selectedLeadingIconColor = MaterialTheme.colorScheme.onPrimary
                                        ),
                                        modifier = Modifier
                                            .minimumInteractiveComponentSize()
                                            .testTag("portal_picker_rule_${rule.id}")
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Last Used compress size quick strip
            if (recentTargetSizesKb.isNotEmpty()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = Icons.Default.History,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "Last used:",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        items(recentTargetSizesKb, key = { "recent_$it" }) { recentKb ->
                            val isSelected = parsedTarget != null &&
                                ((sizeUnit == PortalSizeUnit.KB && kotlin.math.abs(parsedTarget - recentKb) < 0.01) ||
                                    (sizeUnit == PortalSizeUnit.MB && kotlin.math.abs(parsedTarget * 1000.0 - recentKb) < 1.0))
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (isSelected) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                                else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                                border = BorderStroke(
                                    width = 1.dp,
                                    color = if (isSelected) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                                ),
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable {
                                        if (recentKb >= 1000 && recentKb % 1000 == 0) {
                                            onSelectPreset((recentKb / 1000).toDouble(), PortalSizeUnit.MB)
                                        } else {
                                            onSelectPreset(recentKb.toDouble(), PortalSizeUnit.KB)
                                        }
                                    }
                                    .testTag("portal_last_used_$recentKb")
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                                ) {
                                    Text(
                                        text = PortalPresetSpec.formatCompactSize(recentKb),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Preset Size Chips
            val portalPresets = remember(customPresetsKb) {
                CompressionPresetSpec.mergePortalPresets(customPresetsKb)
            }
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                items(portalPresets) { preset ->
                    val isSelected = parsedTarget != null &&
                        kotlin.math.abs(parsedTarget - preset.value) < 0.01 &&
                        sizeUnit == preset.unit
                    FilterChip(
                        selected = isSelected,
                        onClick = { onSelectPreset(preset.value, preset.unit) },
                        label = { Text(text = preset.label, fontWeight = FontWeight.Bold) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                        ),
                        modifier = Modifier.minimumInteractiveComponentSize()
                    )
                }
            }

            // Unified Custom Size Input + Segmented KB/MB Control
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = targetInputText,
                    onValueChange = onTargetInputChange,
                    label = { Text("Custom Limit") },
                    supportingText = {
                        Text(
                            text = "Aims safely ≤ $safeTargetKb KB",
                            style = MaterialTheme.typography.labelSmall
                        )
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = if (sizeUnit == PortalSizeUnit.MB) KeyboardType.Decimal else KeyboardType.Number
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("portal_custom_size_input")
                )

                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Row(modifier = Modifier.padding(3.dp)) {
                        PortalSizeUnit.entries.forEach { unit ->
                            val selected = sizeUnit == unit
                            Surface(
                                shape = RoundedCornerShape(11.dp),
                                color = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .clip(RoundedCornerShape(11.dp))
                                    .clickable { onSelectUnit(unit) }
                            ) {
                                Box(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = unit.name,
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }

            val customTooSmall = parsedTarget != null && sizeUnit == PortalSizeUnit.KB && parsedTarget < 15.0
            val customInvalid = targetInputText.isBlank() || parsedTarget == null || parsedTarget <= 0.0
            val parsedCustomKbInt = if (sizeUnit == PortalSizeUnit.KB) targetInputText.toIntOrNull() else null
            if (onSaveCustomPresetKb != null &&
                parsedCustomKbInt != null &&
                parsedCustomKbInt in CompressionPresetSpec.MIN_PRESET_KB..CompressionPresetSpec.MAX_PRESET_KB &&
                parsedCustomKbInt !in customPresetsKb &&
                customPresetsKb.size < CompressionPresetSpec.MAX_PRESET_COUNT
            ) {
                TextButton(
                    onClick = { onSaveCustomPresetKb(parsedCustomKbInt) },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("portal_save_preset_btn")
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "Save $parsedCustomKbInt KB to Quick Presets",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            if (customInvalid || customTooSmall) {
                Text(
                    text = if (customTooSmall) {
                        "Minimum practical size is 15 KB (auto-adjusted safely)."
                    } else {
                        "Enter a number above 0 (using $safeTargetKb KB safely)."
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.tertiary
                )
            }

            // Format Selector (shown only when website accepts both Photo and PDF)
            if (requestConfig.mimeMode == PortalMimeMode.IMAGE_OR_PDF) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FormatChoiceTile(
                        title = "Photo (JPEG)",
                        icon = Icons.Default.Image,
                        selected = !outputAsPdf,
                        onClick = { onToggleOutputPdf(false) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("portal_format_jpeg_tile")
                    )
                    FormatChoiceTile(
                        title = "PDF File",
                        icon = Icons.Default.PictureAsPdf,
                        selected = outputAsPdf,
                        onClick = { onToggleOutputPdf(true) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("portal_format_pdf_tile")
                    )
                }
            }

            // Collapsible Advanced Scan Options row (keeps primary picker clean & calm)
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .clickable(onClick = onToggleAdvancedOptions)
                    .minimumInteractiveComponentSize()
                    .testTag("portal_scan_options_toggle")
            ) {
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Tune,
                                contentDescription = null,
                                tint = tealAccent,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "Scan & Naming Options",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Text(
                            text = "${if (autoEnhance) "Enhance ON" else "Raw"} • ${if (enableLocalOcr) "OCR ON" else "OCR OFF"}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.width(4.dp))
                        Icon(
                            imageVector = if (showAdvancedOptions) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = "Toggle scan options",
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    AnimatedVisibility(
                        visible = showAdvancedOptions,
                        enter = fadeIn() + expandVertically(),
                        exit = fadeOut() + shrinkVertically()
                    ) {
                        Column(
                            modifier = Modifier.padding(top = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.AutoFixHigh,
                                        contentDescription = null,
                                        tint = tealAccent,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = "Auto-Enhance Clarity",
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                                Switch(
                                    checked = autoEnhance,
                                    onCheckedChange = onToggleAutoEnhance,
                                    modifier = Modifier.testTag("portal_auto_enhance_switch")
                                )
                            }

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.DocumentScanner,
                                        contentDescription = null,
                                        tint = if (enableLocalOcr) tealAccent else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Column {
                                        Text(
                                            text = "Local OCR Auto-Naming",
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Text(
                                            text = if (enableLocalOcr) {
                                                "Detects document type & name on device"
                                            } else {
                                                "Off — keeps default filename"
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                Switch(
                                    checked = enableLocalOcr,
                                    onCheckedChange = onToggleEnableLocalOcr,
                                    modifier = Modifier.testTag("portal_local_ocr_switch")
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FormatChoiceTile(
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
        ),
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun SourceActionCard(
    title: String,
    subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = accent.copy(alpha = 0.12f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
        modifier = modifier
            .heightIn(min = 106.dp)
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(accent.copy(alpha = 0.2f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = title,
                    tint = accent,
                    modifier = Modifier.size(20.dp)
                )
            }
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
